package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.service.SysConfigService;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.config.ChatExecutorConfig;
import com.guide.chat.dto.ChatDTO;
import com.guide.chat.dto.SseEvents;
import com.guide.chat.entity.ChatCheckpoint;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.enums.CheckpointStatus;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.support.ChatText;
import com.guide.common.api.ErrorCode;
import com.guide.common.event.TurnCompletedEvent;
import com.guide.common.exception.BizException;
import com.guide.kb.entity.Dept;
import com.guide.kb.service.DeptService;
import com.guide.kb.service.MedicalTermService;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

/**
 * 问诊对话编排（链路 A 主链路）。
 * 单轮流：会话状态机 → 消息落库 → 敏感词入口前置校验 → 规则硬门槛 → 旧链路（检索/生成/解析/分流）。
 *
 * <p>SSE 五态：delta（对话流）/ question（追问，不出结论）/ info（资料回答，不出结论也不占轮次）
 * / result（结论卡片）/ done（收尾），异常统一走 error（文案说清原因与下一步）。
 * 三态由模型在结论 JSON 的 verdict 字段里显式声明，见 {@link com.guide.rag.dto.RagAnswer.Verdict}。
 *
 * <p>规则门槛之后的"检索 → 流式生成 → 解析 → verdict 分流"整体由
 * {@link LegacyGuidePipeline} 承载。这样 agent 循环的降级路径可以复用同一段旧链路，
 * 而不必复制一份；本类只保留轮次编排与门禁（会话、用户消息、敏感词、规则）。
 */
@Slf4j
@Service
public class ChatService {

    /** 建流超时：模型流式生成期间可能长时间无数据，取宽松值 */
    private static final long SSE_TIMEOUT_MS = 180_000L;

    /** MDC 键：轮次标记（日志按一次导诊归组用，见 turnTag） */
    private static final String TURN_KEY = "turn";

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final GuideService guideService;
    private final SensitiveGuard sensitiveGuard;
    private final SufficiencyRule sufficiencyRule;
    private final DeptService deptService;
    private final MedicalTermService medicalTermService;
    private final SysConfigService sysConfigService;
    private final ThreadPoolTaskExecutor chatSseExecutor;
    private final ApplicationEventPublisher eventPublisher;
    private final LegacyGuidePipeline legacyGuidePipeline;
    private final AgentLoopService agentLoopService;
    private final AgentProperties agentProperties;
    private final GuideTurnSupport turnSupport;
    private final ActiveTurnRegistry activeTurnRegistry;
    private final CheckpointService checkpointService;

    public ChatService(ChatSessionMapper sessionMapper, ChatMessageMapper messageMapper,
                       GuideService guideService, SensitiveGuard sensitiveGuard,
                       SufficiencyRule sufficiencyRule, DeptService deptService,
                       MedicalTermService medicalTermService, SysConfigService sysConfigService,
                       @Qualifier(ChatExecutorConfig.CHAT_SSE_EXECUTOR) ThreadPoolTaskExecutor chatSseExecutor,
                       ApplicationEventPublisher eventPublisher,
                       LegacyGuidePipeline legacyGuidePipeline, AgentLoopService agentLoopService,
                       AgentProperties agentProperties, GuideTurnSupport turnSupport) {
        this(sessionMapper, messageMapper, guideService, sensitiveGuard, sufficiencyRule, deptService,
                medicalTermService, sysConfigService, chatSseExecutor, eventPublisher, legacyGuidePipeline,
                agentLoopService, agentProperties, turnSupport, new ActiveTurnRegistry(), null);
    }

    @Autowired
    public ChatService(ChatSessionMapper sessionMapper, ChatMessageMapper messageMapper,
                       GuideService guideService, SensitiveGuard sensitiveGuard,
                       SufficiencyRule sufficiencyRule, DeptService deptService,
                       MedicalTermService medicalTermService, SysConfigService sysConfigService,
                       @Qualifier(ChatExecutorConfig.CHAT_SSE_EXECUTOR) ThreadPoolTaskExecutor chatSseExecutor,
                       ApplicationEventPublisher eventPublisher,
                       LegacyGuidePipeline legacyGuidePipeline, AgentLoopService agentLoopService,
                       AgentProperties agentProperties, GuideTurnSupport turnSupport,
                       ActiveTurnRegistry activeTurnRegistry, CheckpointService checkpointService) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.guideService = guideService;
        this.sensitiveGuard = sensitiveGuard;
        this.sufficiencyRule = sufficiencyRule;
        this.deptService = deptService;
        this.medicalTermService = medicalTermService;
        this.sysConfigService = sysConfigService;
        this.chatSseExecutor = chatSseExecutor;
        this.eventPublisher = eventPublisher;
        this.legacyGuidePipeline = legacyGuidePipeline;
        this.agentLoopService = agentLoopService;
        this.agentProperties = agentProperties;
        this.turnSupport = turnSupport;
        this.activeTurnRegistry = activeTurnRegistry == null ? new ActiveTurnRegistry() : activeTurnRegistry;
        this.checkpointService = checkpointService;
    }

    /** 显式暂停当前会话的流式导诊轮次 */
    public boolean pause(String userId, String sessionId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(sessionId)) {
            return false;
        }
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || !userId.equals(session.getUserId())) {
            return false;
        }
        return activeTurnRegistry.pause(userId, sessionId);
    }

    /** 建立 SSE 流：立即返回 emitter，编排在线程池中执行（与离线入库线程隔离） */
    public SseEmitter stream(String userId, ChatDTO.MessageReq request) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emitter.onTimeout(emitter::complete);
        try {
            chatSseExecutor.execute(() -> {
                try {
                    handle(userId, request, emitter);
                } catch (Exception e) {
                    log.error("导诊流处理异常", e);
                    safeComplete(emitter);
                }
            });
        } catch (RejectedExecutionException e) {
            // 线程池已满（AbortPolicy）：宁可明确报错，也不在 Tomcat 线程里同步跑完模型生成
            // （那样 emitter 尚未交给 MVC，流式渲染会整体失效）
            log.warn("导诊线程池已满，拒绝本轮请求：{}", e.getMessage());
            emitError(emitter, null, "当前问诊人数较多，请稍后再试。");
            safeComplete(emitter);
        }
        return emitter;
    }

    /** 当前发言限制（患者端页面加载 / 窗口聚焦时查询；与入口校验共用 user.mute_until） */
    public ChatDTO.RestrictionVO restriction(String userId) {
        return sensitiveGuard.currentMute(userId)
                .map(mute -> new ChatDTO.RestrictionVO(true, mute.until().toString(),
                        mute.remainingSeconds(), mute.message()))
                .orElseGet(() -> new ChatDTO.RestrictionVO(false, null, 0, null));
    }

    /**
     * 挂号科室范围（患者端挂号页）：**全部启用科室（含零切片科室）**。
     *
     * <p>挂号与「系统有把握推荐」是两件事——新建、语料待上传的科室患者照样能挂号，
     * 只是系统此刻不会主动推荐它。故这里读 {@link DeptService#listEnabled()}，
     * **不**收敛到可推荐科室（候选清单见 {@link LegacyGuidePipeline#run} 的装配）。
     */
    public List<ChatDTO.DeptVO> listDepts() {
        List<ChatDTO.DeptVO> result = new ArrayList<>();
        for (Dept dept : deptService.listEnabled()) {
            result.add(new ChatDTO.DeptVO(dept.getId(), dept.getName(), dept.getLocation(), dept.getIntro()));
        }
        return result;
    }

    /** 挂号确认（写入 actual_dept 与命中标记、会话置 closed） */
    public ChatDTO.RegisterVO confirmRegister(String userId, ChatDTO.RegisterReq request) {
        return guideService.confirmRegister(userId, request);
    }

    /** 代挂记录单次自主改科（允许在已关闭会话下修改 1 次，改后永久锁定为 agent_modified） */
    public ChatDTO.RegisterVO modifyRegister(String userId, ChatDTO.RegisterReq request) {
        return guideService.modifyRegister(userId, request);
    }

    private void handle(String userId, ChatDTO.MessageReq request, SseEmitter emitter) {
        String sessionId = null;
        boolean paused = false;
        long start = System.currentTimeMillis();
        try {
            String content = request.getContent() == null ? "" : request.getContent().trim();
            String resumeId = request.getResumeCheckpointId() == null ? null : request.getResumeCheckpointId().trim();
            ChatCheckpoint explicitResume = resolveExplicitCheckpoint(userId, request.getSessionId(), resumeId);
            SessionResolution resolution = explicitResume != null
                    ? loadContinuableSession(userId, explicitResume.getSessionId())
                    : resolveSession(userId, request.getSessionId());
            ChatSession session = resolution.session();
            sessionId = session.getId();
            // 轮次标记进 MDC：本轮所有日志（含 rag/kb/llm 各层）都带同一个标记，便于顺链排查
            MDC.put(TURN_KEY, turnTag(session));
            // 「本轮是不是该会话的首条主诉」**只算这一处**：两个消费者（声明是否采纳、session 事件带的
            // firstTurn）拿的都是这个值。曾经它在两处各算一次——前端还另按 sessionId 猜了一遍，
            // 结果出结论后接着问的那一轮，后端愿意收、前端却不带，声明就这么静默丢了。
            boolean firstTurn = isFirstTurn(session);
            log.info("会话{}：askRound={} hasResult={} status={} 首轮={}", resolution.created() ? "新建" : "续聊",
                    session.getAskRound(), session.getHasResult(), session.getStatus(), firstTurn);
            boolean completed = handleTurn(userId, session, firstTurn, content,
                    resolveParts(firstTurn, request.getParts()), explicitResume, emitter);
            paused = !completed;
        } catch (BizException e) {
            log.warn("导诊流业务异常：{}", e.getMessage());
            emitError(emitter, sessionId, patientMessage(e));
        } catch (Exception e) {
            log.error("导诊流异常", e);
            emitError(emitter, sessionId, "系统繁忙，请稍后重试；您也可以重新描述一次症状。");
        } finally {
            AgentLoopService.clearLastOutcome();
            log.info("本轮结束：总耗时 {} ms｜已暂停={}", System.currentTimeMillis() - start, paused);
            // 轮次完成是**旁路信号**（memory 的抽取入口）：发布失败绝不能影响本轮的 SSE 与落库。
            // 暂停未收尾的轮次不发布该事件，避免提前消耗会话的长期记忆抽取配额。
            try {
                if (sessionId != null && !paused) {
                    eventPublisher.publishEvent(new TurnCompletedEvent(userId, sessionId));
                }
            } catch (Exception e) {
                log.warn("轮次完成事件发布失败（不影响本轮对话）：sessionId={} 原因={}", sessionId, e.getMessage());
            }
            MDC.remove(TURN_KEY);
            safeComplete(emitter);
        }
    }

    private ChatCheckpoint resolveExplicitCheckpoint(String userId, String requestedSessionId, String resumeId) {
        if (!StringUtils.hasText(resumeId)) {
            return null;
        }
        if (!agentProperties.isEnabled() || checkpointService == null) {
            throw new BizException(ErrorCode.CHECKPOINT_NOT_FOUND);
        }
        ChatCheckpoint cp = checkpointService.findByIdForUser(resumeId, userId, requestedSessionId);
        if (cp == null) {
            throw new BizException(ErrorCode.CHECKPOINT_NOT_FOUND);
        }
        if (cp.getStatus() != CheckpointStatus.PAUSED) {
            throw new BizException(ErrorCode.CHECKPOINT_CONFLICT);
        }
        return cp;
    }

    /**
     * 部位声明<b>只在新会话的首条输入生效</b>，其余轮一律丢弃。
     *
     * <p>参数是**算好的首轮判定**（调用方算一次，同时喂 session 事件），不在这里再判一遍：
     * 同一个值服务两个消费者时，只许有一处算它。
     *
     * <p>前端带不带声明是它自己的事（按"我手里有没有还没提交的声明"决定）；**接不接纳在后端**——
     * 追问轮即便带了也在这里丢弃，避免把同一条已知信息反复注入：多余的注入会让模型觉得患者
     * 在强调位置，进而在不该出结论时先给结论。
     *
     * <p>丢弃而不是报错：多带一个可选字段不该让患者的这一轮导诊失败。
     */
    private List<String> resolveParts(boolean firstTurn, List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        if (!firstTurn) {
            // 具体是哪个会话状态（askRound / hasResult）由上面那行「会话新建/续聊：…首轮=false」给
            log.info("部位声明丢弃：本轮非首条主诉，位置信息上下文里已有");
            return List.of();
        }
        return requested;
    }

    /** 单轮编排主体：会话落定后执行；返回 true 表示本轮正常完成，false 表示以暂停断点收尾 */
    private boolean handleTurn(String userId, ChatSession session, boolean firstTurn, String content,
                               List<String> parts, ChatCheckpoint explicitResume, SseEmitter emitter) {
        String sessionId = session.getId();
        log.info("患者输入：{}", ChatText.abbreviate(content, 120));
        turnSupport.send(emitter, SseEvents.SESSION, new SseEvents.SessionEvent(sessionId, firstTurn));

        // ① 敏感词入口前置校验（先于断点恢复分流、用户消息落库与信息充足性判定）
        SensitiveGuard.GuardResult guard = sensitiveGuard.check(userId, sessionId, content);
        if (guard.action() == SensitiveGuard.GuardResult.Action.MUTED) {
            // 刚跨过禁言线的那条发言保留（患者能看到自己刚说的话）；已在禁言期的重试不落库，
            // 否则旧标签页每点一次发送就多一条无回复的孤儿消息。
            if (guard.justMuted() && StringUtils.hasText(content)) {
                turnSupport.saveMessage(sessionId, MessageRole.USER, content);
            }
            log.info("入口校验：用户处于禁言期（至 {}，约剩 {} 秒），本轮不进入导诊",
                    guard.muteUntil(), guard.remainingSeconds());
            // 不再把禁言话术当助手气泡发给患者——输入区换成禁用态 + 倒计时，
            // 结构化载荷让前端不必解析自然语言，也不会重复生成一条助手回复。
            turnSupport.send(emitter, SseEvents.MUTED, new SseEvents.MutedEvent(sessionId,
                    guard.muteUntil() == null ? null : guard.muteUntil().toString(),
                    guard.remainingSeconds(), guard.muteMessage()));
            turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
            return true;
        }
        if (guard.action() == SensitiveGuard.GuardResult.Action.BLOCKED) {
            if (StringUtils.hasText(content)) {
                turnSupport.saveMessage(sessionId, MessageRole.USER, content);
            }
            log.info("入口校验：命中禁止词「{}」，拦截并返回固定引导（未调模型）", guard.word());
            turnSupport.saveMessage(sessionId, MessageRole.AI, guard.reply());
            turnSupport.emitText(emitter, sessionId, guard.reply());
            // 跨过警告线时补一条处置提示：拦截话术说"请描述症状"，警告说"注意用语"，两件事都要说到
            emitNotice(emitter, sessionId, guard.notice());
            turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
            return true;
        }
        log.info("入口校验：{}", guard.action() == SensitiveGuard.GuardResult.Action.WATCHED
                ? "命中观察词「" + guard.word() + "」，放行并留痕" : "通过（无禁止词命中）");

        // ①.5 断点恢复 / 补充打断分流（置于规则硬门槛之前，避免「继续」被拦截且不落重复 USER 消息）
        if (agentProperties.isEnabled() && checkpointService != null) {
            if (explicitResume != null) {
                log.info("断点续跑（显式按钮）：checkpointId={}", explicitResume.getId());
                emitNotice(emitter, sessionId, guard.notice());
                return executeResume(userId, session, explicitResume, emitter);
            }
            ChatCheckpoint paused = checkpointService.findLatestPaused(sessionId);
            if (paused != null) {
                if (checkpointService.isPureResumeIntent(content)) {
                    log.info("断点续跑（自然语言指令）：checkpointId={}", paused.getId());
                    emitNotice(emitter, sessionId, guard.notice());
                    return executeResume(userId, session, paused, emitter);
                }
                if (checkpointService.tryDiscardPaused(paused.getId(), sessionId)
                        && StringUtils.hasText(paused.getPartialReply())) {
                    turnSupport.saveMessage(sessionId, MessageRole.AI,
                            paused.getPartialReply() + "\n（已暂停）");
                }
                log.info("患者在暂停态补充新信息，已收敛旧断点并开启新一轮：discardedCheckpointId={}", paused.getId());
            }
        }

        // 用户消息 id 是工具轨迹的轮次锚点（chat_tool_trace.message_id），agent 路径要用
        ChatMessage userMessage = turnSupport.saveMessage(sessionId, MessageRole.USER, content);
        // 观察词先落患者发言，再提示、再正常回答，保证回放顺序与实时气泡一致。
        emitNotice(emitter, sessionId, guard.notice());

        // ② 规则硬门槛：确定性无效输入 / 首条主诉过于笼统 → 模板追问，不调模型
        int askMaxRounds = sysConfigService.getInt(SysConfigService.KEY_ASK_MAX_ROUNDS, 3);
        int askRound = session.getAskRound() == null ? 0 : session.getAskRound();
        GateHit gateHit = ruleGate(firstTurn, content, askRound, askMaxRounds);
        if (gateHit != null) {
            // 连发无效输入时换第二档话术（否则患者看到同一句复读）——按"本会话是否已回过模板追问"切档
            String question = templateQuestionAsked(sessionId, sufficiencyRule.templateQuestion())
                    ? sufficiencyRule.templateQuestionRepeat()
                    : sufficiencyRule.templateQuestion();
            log.info("规则门槛：{}｜追问轮次 {}/{}，模板追问（未调模型/未检索，{}）",
                    gateHit.reason(), askRound, askMaxRounds,
                    gateHit.consumesRound() ? "计入追问轮次" : "**不计入**追问轮次");
            turnSupport.saveMessage(sessionId, MessageRole.QUESTION, question);
            if (gateHit.consumesRound()) {
                turnSupport.ask(emitter, session, question);
            } else {
                turnSupport.askWithoutBudget(emitter, session, question, askRound);
            }
            return true;
        }

        // ③④⑤⑥ 检索 → 流式生成 → 解析 → verdict 分流。
        if (agentProperties.isEnabled()) {
            boolean mustRetrieve = medicalTermService.matches(content) || !parts.isEmpty();
            AgentLoopService.clearLastOutcome();
            agentLoopService.run(userId, session, content, parts, userMessage.getId(),
                    mustRetrieve, emitter);
            return AgentLoopService.consumeLastOutcome() != AgentLoopService.TurnOutcome.PAUSED;
        }
        legacyGuidePipeline.run(userId, session, content, parts, emitter);
        return true;
    }

    private boolean executeResume(String userId, ChatSession session, ChatCheckpoint checkpoint, SseEmitter emitter) {
        String sessionId = session.getId();
        if (!checkpointService.tryClaimForResume(checkpoint.getId(), sessionId)) {
            throw new BizException(ErrorCode.CHECKPOINT_CONFLICT);
        }
        boolean settled = false;
        try {
            boolean completed = agentLoopService.resume(userId, session, checkpoint, emitter)
                    != AgentLoopService.TurnOutcome.PAUSED;
            settled = true;
            return completed;
        } finally {
            if (!settled) {
                // 若因并发活跃流互斥、SSE 断连或未捕获异常提前退出，释放 resuming 回 paused
                checkpointService.releaseResumingToPaused(checkpoint.getId(), sessionId);
            }
        }
    }

    /** 显式指定断点恢复时，必须命中本人且仍在进行中的原会话——绝不回落新建空会话 */
    private SessionResolution loadContinuableSession(String userId, String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            throw new BizException(ErrorCode.CHECKPOINT_NOT_FOUND);
        }
        ChatSession existing = sessionMapper.selectById(sessionId);
        if (existing == null || !userId.equals(existing.getUserId()) || !existing.continuable()) {
            throw new BizException(ErrorCode.CHECKPOINT_NOT_FOUND);
        }
        if (existing.getArchived() != null && existing.getArchived() == 1) {
            existing.setArchived(0);
            sessionMapper.updateById(existing);
            log.info("归档会话断点续聊，已自动取回主区：sessionId={}", existing.getId());
        }
        return new SessionResolution(existing, false);
    }

    /**
     * 会话状态机（新主诉判定**单信号**：只认挂号）：请求带的会话未关闭（ongoing）则续聊，
     * 否则开新会话——判定是状态机字段，不做模型语义判断。
     *
     * <p>出结论不再是边界（2026-10-14 定案，工单 05）：出卡之后患者再说话仍是同一次就诊的续聊，
     * 不新建会话、不要求重新声明部位。
     */
    private SessionResolution resolveSession(String userId, String sessionId) {
        if (StringUtils.hasText(sessionId)) {
            ChatSession existing = sessionMapper.selectById(sessionId);
            if (existing != null && userId.equals(existing.getUserId()) && existing.continuable()) {
                if (existing.getArchived() != null && existing.getArchived() == 1) {
                    // 患者又在归档会话里说话了：它立刻不该待在收纳区，自动取回主区。
                    // 只点开回放不会触发（那条路走 sessionDetail，不发消息），所以「看一眼」不会把归档打散
                    existing.setArchived(0);
                    sessionMapper.updateById(existing);
                    log.info("归档会话续聊，已自动取回主区：sessionId={}", existing.getId());
                }
                return new SessionResolution(existing, false);
            }
        }
        ChatSession created = new ChatSession();
        created.setUserId(userId);
        created.setStatus(SessionStatus.ONGOING);
        created.setAskRound(0);
        created.setHasResult(0);
        sessionMapper.insert(created);
        return new SessionResolution(created, true);
    }

    /**
     * 轮次标记（MDC）：会话后 6 位 + 本轮序号，例如 s666690-r2。
     * 一轮导诊跨 chat/rag/kb/llm 多层，日志按它归组才看得清顺序。
     */
    private String turnTag(ChatSession session) {
        String id = session.getId();
        String shortId = id.length() > 6 ? id.substring(id.length() - 6) : id;
        int round = (session.getAskRound() == null ? 0 : session.getAskRound()) + 1;
        return "s" + shortId + "-r" + round;
    }

    /** 会话解析结果：created=true 表示本轮开了新会话 */
    private record SessionResolution(ChatSession session, boolean created) {
    }

    /**
     * 是否仍是本会话的首条主诉：**首轮只算会话的第一条**（askRound==0 且 has_result!=1）。
     *
     * <p>为什么用状态机信号而不是消息条数——被敏感词拦截的消息也会落库，按条数判定会让规则门槛在拦截后失效。
     *
     * <p><b>为什么 {@code has_result != 1} 这一半必须保留（工单 05 ② 的咬合点）</b>：
     * {@code saveConclusion} 出卡时会把 {@code ask_round} 归零，于是"出卡后的下一轮"必然满足
     * {@code askRound==0}——若这里只看 {@code askRound==0}，那一轮就会被判成**首轮** ⇒ 声明被重新采纳、
     * 模板追问回来（位置信息其实早已在上下文里，见 {@link #resolveParts} 的注释）。
     * 保留之后它的语义自洽：**首轮 = 会话的第一条**（会话首条也可能直接出结论，此时 askRound==0 而 has_result==1）。
     */
    private boolean isFirstTurn(ChatSession session) {
        int askRound = session.getAskRound() == null ? 0 : session.getAskRound();
        return askRound == 0 && (session.getHasResult() == null || session.getHasResult() == 0);
    }

    /**
     * 规则硬门槛判定：返回 null 表示放行，否则带上"是否消耗追问预算"。
     *
     * <p>① 确定性无效输入（语气词/寒暄/说不出/纯符号）——不区分轮次，且**不计追问预算**；
     * ② 首条主诉过于笼统（过短且未命中术语）——只对自由陈述生效，**计追问预算**。
     * 应答轮不叠加内容门槛，理由见 {@link SufficiencyRule} 类注释。
     *
     * <p><b>两类为什么会走到同一个出口、却必须在预算上分开</b>（2026-09-30 改）：
     * {@code ask_round} 的语义是"**针对患者这次回答**追问了几次"，而无效输入的模板追问是一句
     * 通用话术、不针对任何回答，扣预算属于错配。实测后果（用户报的）：连发 5 次「你好」把预算吃光 →
     * 让路护栏放行 → {@code forceConclusion} 要求模型"必须出结论" → 患者从未描述过症状，模型只能编：
     * 置信度 0.15、{@code cites} 为空、说明里自己写着"无依据的临时占位建议"，而系统照样给了推荐卡与
     * 挂号入口，还把这条假记录写进了盲区榜。<b>模板追问不吃预算，"强制出结论"的前提（患者确实描述过
     * 症状、只是信息不全）才成立。</b>
     *
     * <p><b>护栏</b>：追问预算（ask_max_rounds）用尽后规则一律让路。规则门槛位于
     * forceConclusion 判定之前，若继续拦，askRound 只涨而永远走不到检索分支，
     * forceConclusion 永不触发，会话会卡死在"回答 → 被问同一句 → 再回答"的循环里。
     * （现在只有 ② 会涨轮次，护栏就是为它留的。）
     */
    private GateHit ruleGate(boolean firstTurn, String content, int askRound, int askMaxRounds) {
        if (askRound >= askMaxRounds) {
            return null;
        }
        if (sufficiencyRule.noSignal(content)) {
            return new GateHit("确定性无效输入", false);
        }
        if (firstTurn && sufficiencyRule.tooVague(content)) {
            return new GateHit("首条主诉过于笼统（未命中术语且过短）", true);
        }
        return null;
    }

    /** 规则门槛命中结果：原因 + 是否消耗追问预算 */
    private record GateHit(String reason, boolean consumesRound) {
    }

    /**
     * 本会话是否已经回过一次模板追问——决定用第一档还是第二档话术。
     *
     * <p>用**消息本身**判断而不是加计数器：计数器要么给 chat_session 加字段（要 ALTER），
     * 要么存内存（多实例与重启即失真）。这条路径不调模型、不检索，一次 count 可以接受。
     */
    private boolean templateQuestionAsked(String sessionId, String template) {
        return messageMapper.selectCount(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getRole, MessageRole.QUESTION)
                .eq(ChatMessage::getContent, template)) > 0;
    }

    /**
     * 处置提示（警告）单独一条气泡：与答案分开，患者不会把它读成诊断结论的一部分。
     * 也落库，好让后续轮次的历史里带着这次提醒（模型不必再重复处理这个问题）。
     *
     * <p>用独立的 notice 事件而不是塞进 delta：delta 是「同一个气泡的增量」，
     * 提示混进去会和紧接着的答案粘成一段话（前端无法再拆分）。
     */
    private void emitNotice(SseEmitter emitter, String sessionId, String notice) {
        if (notice == null || notice.isBlank()) {
            return;
        }
        turnSupport.saveMessage(sessionId, MessageRole.NOTICE, notice);
        turnSupport.send(emitter, SseEvents.NOTICE, new SseEvents.NoticeEvent(sessionId, notice));
    }

    /**
     * 异常 → 患者可见文案：业务异常（如知识库无可用科室）原样透出，
     * 模型/系统类异常换成面向患者的说法——异常原文里有上游响应体、配置项名甚至 Key 片段，
     * 只能进日志，不能进患者气泡。
     */
    private String patientMessage(BizException e) {
        return switch (e.getCode()) {
            case 4000 -> e.getMessage();                       // RAG_EMPTY：知识库暂无相关内容
            case 3001, 3003, 3004, 3005 -> e.getMessage();     // SENSITIVE_BLOCKED / 并发或断点提示
            default -> "服务暂时不可用，请稍后重试；您也可以重新描述一次症状。";
        };
    }

    /** 错误事件推送：本身就是兜底路径，推送失败只记日志不抛 */
    private void emitError(SseEmitter emitter, String sessionId, String message) {
        try {
            turnSupport.send(emitter, SseEvents.ERROR, new SseEvents.ErrorEvent(sessionId, message));
            turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
        } catch (Exception e) {
            log.debug("错误事件推送失败（客户端可能已断开）：{}", e.getMessage());
        }
    }

    private void safeComplete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // 客户端已断开或已结束，忽略
        }
    }
}
