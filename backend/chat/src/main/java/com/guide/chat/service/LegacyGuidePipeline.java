package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.chat.dto.SseEvents;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.support.ChatText;
import com.guide.chat.support.RecommendableDepts;
import com.guide.chat.support.StreamGate;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.kb.entity.Dept;
import com.guide.memory.service.MemoryInjectionService;
import com.guide.rag.RagService;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.RagAnswer;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.dto.RagTurn;
import com.guide.rag.support.AnswerParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;

/**
 * 旧链路（legacy pipeline）的单轮入口：检索 → 流式生成 → 解析 → verdict 分流。
 *
 * <p><b>「旧链路」是什么</b>：agent 工具循环上线之前，每一轮导诊都无条件走的固定路径——
 * 由 chat 读档案 / 长期记忆 / 可推荐科室并装配 {@link RagRequest}，经 {@link RagService} 双路召回，
 * 把模型输出经 {@link StreamGate} 逐段下发（自然语言进气泡、{@code ---RESULT---} 后 JSON 截留），
 * 再用 {@link AnswerParser} 解析模型显式声明的 verdict，按 ASK / INFO / UNKNOWN / RECOMMEND
 * 落消息与会话状态，发 question / info / result / done。结论轮由
 * {@link GuideService#saveConclusion} 落导诊记录与证据快照。
 *
 * <p><b>本入口不包含</b>：会话解析、用户消息落库、敏感词入口校验、规则硬门槛。这些属于
 * {@link ChatService} 的轮次编排，必须在调用本入口之前完成。因此 agent 循环的降级路径可以在
 * "用户尚未看到任何内容"时直接调用 {@link #run}，复用与开关关闭时完全相同的检索-生成-解析行为，
 * 不需要复制一份。
 *
 * <p>本方法同步执行并直接向传入的 emitter 发事件；异常原样上抛，由 {@link ChatService#stream}
 * 侧的统一兜底转成 error + done。调用方负责在结束时 complete emitter。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LegacyGuidePipeline {

    /** 送入模型的历史消息条数上限（控制 token 与串话风险） */
    private static final int HISTORY_LIMIT = 8;

    private final ChatMessageMapper messageMapper;
    private final GuideService guideService;
    private final RagService ragService;
    private final AnswerParser answerParser;
    private final HealthProfileService healthProfileService;
    private final MemoryInjectionService memoryInjectionService;
    private final RecommendableDepts recommendableDepts;
    private final SysConfigService sysConfigService;
    private final GuideTurnSupport turnSupport;

    /**
     * 执行旧链路单轮（规则门槛之后）。
     *
     * @param userId  当前用户（读档案 / 记忆用）
     * @param session 已落定且可续聊的会话（ASK 分支会自增其 askRound）
     * @param content 本轮患者原文
     * @param parts   已由 chat 裁决过是否采纳的部位声明（非首轮为空）
     * @param emitter 已建立的 SSE 流
     */
    public void run(String userId, ChatSession session, String content, List<String> parts,
                    SseEmitter emitter) {
        String sessionId = session.getId();
        int askMaxRounds = sysConfigService.getInt(SysConfigService.KEY_ASK_MAX_ROUNDS, 3);
        int askRound = session.getAskRound() == null ? 0 : session.getAskRound();

        // 检索（查询改写 → 双路召回 → RRF → 精排）
        // forceConclusion 的两半都必要：askRound 达到上限只是"该收口了"，而 !hasResult 才是
        // "这条会话还没出过卡、收口有意义"。出卡后不再强制收口的原因（工单 05 ②）：
        // 强制收口会兜底弹第二张卡，而一张补充后兜底出的低置信度卡会把患者原本要挂的那张
        // （高置信度）卡的入口挡掉——前端只有最后一张卡能挂号（Chat.vue 的 can-register）。
        boolean hasResult = session.getHasResult() != null && session.getHasResult() == 1;
        boolean forceConclusion = !hasResult && askRound >= askMaxRounds;
        // 健康档案由 chat 读档后只把**待注入文本**传进 rag（rag 不感知业务状态，不查档案）：
        // 档案已退出检索层，不再有召回串——它只进生成提示词，召回固定两路（主诉向量 + 主诉关键词）。
        // 放在规则门槛之后：被门槛拦下的输入（含"首条主诉过于笼统"）根本不读档案，
        // 档案无从让它们跳过门槛直接出结论。为空即无档案，链路与今天一致。
        HealthProfileService.ChatProfile profile = healthProfileService.assembleForChat(userId);
        String profileText = profile.assembly().profileText().isBlank() ? null : profile.assembly().profileText();
        // 长期记忆（偏好 + 背景召回端口）：关掉自动记忆时两者都为空/空端口，档案完全不受影响。
        // 记忆是旁路：读库失败不能把本轮导诊变成 error（rag 侧召回已有兜底，注入侧也要有）。
        MemoryInjectionService.Injection memory = safeMemoryInjection(userId, sessionId);
        // 候选科室 = 可推荐科室（启用且有切片）：零切片科室对模型不可见，日志一并给出收敛口径
        RecommendableDepts.Snapshot depts = recommendableDepts.snapshot();
        log.info("进入检索：追问轮次 {}/{}｜强制结论={}｜候选科室 {} 个（启用 {}｜可推荐 {}｜无切片剔除 {}）"
                        + "｜健康档案 {}｜记忆偏好 {} 条（背景召回 {}）｜部位声明 {}",
                askRound, askMaxRounds, forceConclusion, depts.recommendableCount(),
                depts.enabledCount(), depts.recommendableCount(), depts.filtered(),
                profileText == null ? "无" : profileText.length() + " 字",
                memory.preferences().size(), memory.recallPort() == null ? "关" : "开",
                parts.isEmpty() ? "无" : String.join("、", parts));
        RagRequest ragRequest = new RagRequest(content, loadHistory(sessionId), deptOptions(depts.recommendable()),
                forceConclusion,
                sysConfigService.getInt(SysConfigService.KEY_RETRIEVE_TOP_K, SysConfigService.DEFAULT_RETRIEVE_TOP_K),
                sysConfigService.getInt(SysConfigService.KEY_RETRIEVE_TOP_N, SysConfigService.DEFAULT_RETRIEVE_TOP_N),
                profileText, parts, memory.preferences(), memory.recallPort(),
                // 与 memory 召回判定读同一个键：快照里记的阈值必须是本轮真正用的那个
                sysConfigService.getDouble(SysConfigService.KEY_MEMORY_BACKGROUND_RECALL_THRESHOLD,
                        SysConfigService.DEFAULT_MEMORY_BACKGROUND_RECALL_THRESHOLD),
                // 记忆注入上限：rag 不依赖 auth，故由 chat 读配置后传入（改库即生效）
                sysConfigService.getInt(SysConfigService.KEY_MEMORY_BLOCK_CHARS,
                        SysConfigService.DEFAULT_MEMORY_BLOCK_CHARS),
                sysConfigService.getInt(SysConfigService.KEY_MEMORY_PREFERENCE_MAX,
                        SysConfigService.DEFAULT_MEMORY_PREFERENCE_MAX),
                sysConfigService.getInt(SysConfigService.KEY_MEMORY_BACKGROUND_RECALL_TOP_K,
                        SysConfigService.DEFAULT_MEMORY_BACKGROUND_RECALL_TOP_K));
        RagContext context = ragService.retrieve(ragRequest);

        // 流式生成：闸门分流——自然语言进气泡，结论 JSON 截留待解析
        StreamGate gate = new StreamGate(AnswerParser.MARKER);
        long[] generation = new long[3];  // [0] 首字时间戳 [1] 分片数 [2] 可见文本字数
        long start = System.currentTimeMillis();
        generation[0] = 0;
        String rawOutput = ragService.streamAnswer(ragRequest, context, delta -> {
            if (generation[0] == 0) {
                generation[0] = System.currentTimeMillis();
            }
            generation[1]++;
            String visible = gate.accept(delta);
            if (!visible.isEmpty()) {
                generation[2] += visible.length();
                turnSupport.emitText(emitter, sessionId, visible);
            }
        });
        String tail = gate.flush();
        if (!tail.isEmpty()) {
            generation[2] += tail.length();
            turnSupport.emitText(emitter, sessionId, tail);
        }
        long generationMs = System.currentTimeMillis() - start;
        long firstTokenMs = generation[0] == 0 ? generationMs : generation[0] - start;
        log.info("模型生成：首字 {} ms｜总耗时 {} ms｜输出 {} 字（可见 {} 字）｜分片 {} 个",
                firstTokenMs, generationMs, rawOutput.length(), generation[2], generation[1]);
        log.debug("模型原始输出：{}", ChatText.abbreviate(rawOutput, 800));

        // 解析与分流：按模型**显式声明**的 verdict 走三条路，见 RagAnswer.Verdict
        RagAnswer answer = answerParser.parse(rawOutput);
        if (answer.verdict() == RagAnswer.Verdict.RECOMMEND && !rawOutput.contains(AnswerParser.MARKER)) {
            // 模型漏输出结论分隔符但 JSON 齐全：JSON 已随 delta 流进气泡，这里只留痕，便于后续调 Prompt
            log.warn("模型未输出结论分隔符，按 JSON 兜底解析（结论 JSON 已随 delta 进入气泡）");
        }
        logAnswer(answer, forceConclusion);
        if (forceConclusion) {
            // 追问预算已用尽：链路 A 的承诺是"问满就问不出也要给结论"（提示词已用 {extra} 要求
            // verdict=RECOMMEND）。模型不配合时**不在这一轮降级**——照旧往下走结论路径，
            // 由 saveConclusion 回落检索片段所属科室兜底，否则这个会话会永远闭不了环
            // （ask_round 已到上限、又永远不出 result，患者挂不上号）
            if (answer.verdict() != RagAnswer.Verdict.RECOMMEND) {
                log.warn("已达追问上限但模型未声明 RECOMMEND（verdict={}），按强制结论兜底下发", answer.verdict());
            }
        } else {
            if (answer.reply().isBlank() && answer.verdict() != RagAnswer.Verdict.RECOMMEND) {
                // 非结论却没给任何文本：对话框里没东西可展示，只能当失败（追问文本为空、资料回答为空）
                throw new BizException(ErrorCode.LLM_CALL_FAILED, "模型未返回可展示内容");
            }
            if (answer.verdict() == RagAnswer.Verdict.ASK) {
                turnSupport.saveMessage(sessionId, MessageRole.QUESTION, answer.reply());
                turnSupport.ask(emitter, session, answer.reply());
                return;
            }
            if (answer.verdict() == RagAnswer.Verdict.INFO) {
                answerInfo(session, answer.reply(), emitter);
                return;
            }
            if (answer.verdict() == RagAnswer.Verdict.UNKNOWN) {
                // 模型没按协议声明：当普通回答发出去，**不占追问轮次、不动会话状态**。
                // 曾经这里等于"追问"——于是一次协议故障被伪装成正常追问，既没信号还白吃一次预算
                log.warn("模型未声明 verdict，本轮按普通回答处理（不占追问轮次）：{}",
                        ChatText.abbreviate(answer.reply(), 120));
                turnSupport.saveMessage(sessionId, MessageRole.AI, answer.reply());
                turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
                return;
            }
        }

        // 结论：科室校验 + 导诊记录落库 + result/done
        GuideService.Conclusion conclusion = guideService.saveConclusion(session, answer, context,
                rawOutput, new GuideService.ProfileSnapshot(profileText, profile.structure()));
        turnSupport.saveMessage(sessionId, MessageRole.AI, answer.reply());
        turnSupport.send(emitter, SseEvents.RESULT, conclusion.payload());
        turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, true));
    }

    /**
     * 资料回答分支（2026-09-30 加）：患者问的是知识库内容而不是描述症状，如实复述片段作答。
     *
     * <p>与追问的区别就三条，每一条都有理由：**不推进 ask_round**（它不需要患者补充信息，
     * 吃追问预算等于偷走分诊的追问机会）、**不改 has_result**（没推荐科室，会话照旧可续聊）、
     * **事件定性为 info 而不是 question**（前端据此换标签，患者不会把资料读成分诊结论）。
     */
    private void answerInfo(ChatSession session, String content, SseEmitter emitter) {
        String sessionId = session.getId();
        log.info("资料回答：{} 字｜追问轮次保持 {}/{}｜不产生结论", content.length(),
                session.getAskRound(), sysConfigService.getInt(SysConfigService.KEY_ASK_MAX_ROUNDS, 3));
        turnSupport.saveMessage(sessionId, MessageRole.INFO, content);
        turnSupport.send(emitter, SseEvents.INFO, new SseEvents.InfoEvent(sessionId, content));
        turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
    }

    /**
     * 解析结果留痕：判定分支、模型自报置信度（含是否通过校验）、Top3、引用注号。
     * 判定按 verdict 三态打，UNKNOWN 单列——它就是「模型没按协议来」的告警面（可 grep `判定=未声明`）。
     */
    private void logAnswer(RagAnswer answer, boolean forceConclusion) {
        switch (answer.verdict()) {
            case ASK -> log.info("结论解析：判定=追问（信息不足{}）｜追问内容 {} 字",
                    forceConclusion ? "，但已到追问上限，将强制出低置信度结论" : "", answer.reply().length());
            case INFO -> log.info("结论解析：判定=资料回答｜回复 {} 字｜不占追问轮次", answer.reply().length());
            case UNKNOWN -> log.warn("结论解析：判定=未声明（模型未按协议给 verdict）｜回复 {} 字｜按普通回答处理",
                    answer.reply().length());
            case RECOMMEND -> {
                StringBuilder top3 = new StringBuilder();
                for (RagAnswer.DeptCandidate candidate : answer.top3()) {
                    top3.append(candidate.dept()).append('=').append(candidate.confidence()).append(' ');
                }
                log.info("结论解析：判定=出结论｜模型自报置信度={}（校验{}）｜Top3 [{}]｜引用注号 {}｜说明 {}",
                        answer.confidence(), answer.confidenceValid() ? "通过" : "未通过→置空走低置信度分流",
                        top3.toString().trim(), answer.cites(), ChatText.abbreviate(answer.note(), 80));
            }
        }
    }

    /** 记忆注入的旁路兜底：失败按「没有记忆」处理，绝不让记忆库抖动拖垮本轮回答 */
    private MemoryInjectionService.Injection safeMemoryInjection(String userId, String sessionId) {
        try {
            return memoryInjectionService.forTurn(userId, sessionId);
        } catch (RuntimeException e) {
            log.warn("长期记忆读取失败，本轮按无记忆处理（档案不受影响）：{}", e.getMessage());
            return new MemoryInjectionService.Injection(List.of(), null);
        }
    }

    /** 历史消息（不含刚落的当前用户消息），role：question/ai → assistant */
    private List<RagTurn> loadHistory(String sessionId) {
        List<ChatMessage> rows = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getCreatedAt)
                .orderByAsc(ChatMessage::getId));
        List<RagTurn> history = new ArrayList<>();
        int end = Math.max(0, rows.size() - 1);
        int from = Math.max(0, end - HISTORY_LIMIT);
        for (ChatMessage row : rows.subList(from, end)) {
            String role = row.getRole() == MessageRole.USER ? "user" : "assistant";
            history.add(new RagTurn(role, row.getContent()));
        }
        return history;
    }

    /**
     * 候选科室清单（= 推荐校验白名单）：**只含可推荐科室**（启用且有切片），带科室简介供 prompt 展示。
     *
     * <p>清单与 {@link GuideService#saveConclusion} 的校验白名单同源（都取自 {@link RecommendableDepts}）：
     * 模型能推荐的 ⇔ 校验能通过的，不出现"推荐了但依据无从展示"的科室。
     */
    private List<DeptOption> deptOptions(List<Dept> depts) {
        List<DeptOption> options = new ArrayList<>();
        for (Dept dept : depts) {
            options.add(new DeptOption(dept.getId(), dept.getName(), dept.getIntro()));
        }
        return options;
    }
}
