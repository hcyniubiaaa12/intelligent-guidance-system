package com.guide.chat.service;

import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.chat.dto.SseEvents;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.support.ChatHistory;
import com.guide.chat.support.ChatText;
import com.guide.chat.support.RecommendableDepts;
import com.guide.chat.support.StreamGate;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.model.ChunkHit;
import com.guide.kb.entity.Dept;
import com.guide.memory.service.MemoryInjectionService;
import com.guide.rag.RagService;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.RagAnswer;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.support.AnswerParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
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
 * {@link ChatService} 的轮次编排，必须在调用本入口之前完成。
 *
 * <p>本类同时给 agent 循环提供两块可复用能力：
 * {@link #prepare}（装配档案/偏好/科室/RagRequest）与
 * {@link #finish}（解析后的 verdict 分流）。agent 与旧链路共用同一套装配与分流，避免两处漂移。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LegacyGuidePipeline {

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
     * 旧链路是否附带父块背景上下文（可在不重建文档的前提下独立开关，默认 true）。
     * 非 final 以保持 9 参构造器对既有单测完全兼容。
     */
    @Value("${guide.rag.legacy-parent-context-enabled:true}")
    private boolean legacyParentContextEnabled = true;

    public boolean isLegacyParentContextEnabled() {
        return legacyParentContextEnabled;
    }

    public void setLegacyParentContextEnabled(boolean legacyParentContextEnabled) {
        this.legacyParentContextEnabled = legacyParentContextEnabled;
    }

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
        Prepared prepared = prepare(userId, session, content, parts);
        logPrepared(prepared);
        RagRequest retrieveRequest = prepared.request().withIncludeParentContexts(legacyParentContextEnabled);
        RagContext context = ragService.retrieve(retrieveRequest);

        // 流式生成：闸门分流——自然语言进气泡，结论 JSON 截留待解析
        StreamGate gate = new StreamGate(AnswerParser.MARKER);
        long[] generation = new long[3];  // [0] 首字时间戳 [1] 分片数 [2] 可见文本字数
        long start = System.currentTimeMillis();
        generation[0] = 0;
        String rawOutput = ragService.streamAnswer(prepared.request(), context, delta -> {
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

        RagAnswer answer = answerParser.parse(rawOutput);
        if (answer.verdict() == RagAnswer.Verdict.RECOMMEND && !rawOutput.contains(AnswerParser.MARKER)) {
            log.warn("模型未输出结论分隔符，按 JSON 兜底解析（结论 JSON 已随 delta 进入气泡）");
        }
        finish(session, context, rawOutput, answer, snapshot(prepared), prepared.forceConclusion(),
                false, List.of(), emitter);
    }

    /**
     * 装配本轮检索上下文（旧链路与 agent 共用）：档案 / 长期记忆 / 可推荐科室 / RagRequest。
     *
     * <p>档案只把**待注入文本**传进 rag（rag 不感知业务状态，不查档案）；记忆是旁路，读失败按无记忆处理。
     */
    public Prepared prepare(String userId, ChatSession session, String content, List<String> parts) {
        String sessionId = session.getId();
        int askMaxRounds = sysConfigService.getInt(SysConfigService.KEY_ASK_MAX_ROUNDS, 3);
        int askRound = session.getAskRound() == null ? 0 : session.getAskRound();
        boolean hasResult = session.getHasResult() != null && session.getHasResult() == 1;
        boolean forceConclusion = !hasResult && askRound >= askMaxRounds;

        HealthProfileService.ChatProfile profile = healthProfileService.assembleForChat(userId);
        String profileText = profile.assembly().profileText().isBlank() ? null : profile.assembly().profileText();
        MemoryInjectionService.Injection memory = safeMemoryInjection(userId, sessionId);
        RecommendableDepts.Snapshot depts = recommendableDepts.snapshot();

        RagRequest ragRequest = new RagRequest(content, ChatHistory.load(messageMapper, sessionId),
                deptOptions(depts.recommendable()), forceConclusion,
                sysConfigService.getInt(SysConfigService.KEY_RETRIEVE_TOP_K, SysConfigService.DEFAULT_RETRIEVE_TOP_K),
                sysConfigService.getInt(SysConfigService.KEY_RETRIEVE_TOP_N, SysConfigService.DEFAULT_RETRIEVE_TOP_N),
                profileText, parts, memory.preferences(), memory.recallPort(),
                sysConfigService.getDouble(SysConfigService.KEY_MEMORY_BACKGROUND_RECALL_THRESHOLD,
                        SysConfigService.DEFAULT_MEMORY_BACKGROUND_RECALL_THRESHOLD),
                sysConfigService.getInt(SysConfigService.KEY_MEMORY_BLOCK_CHARS,
                        SysConfigService.DEFAULT_MEMORY_BLOCK_CHARS),
                sysConfigService.getInt(SysConfigService.KEY_MEMORY_PREFERENCE_MAX,
                        SysConfigService.DEFAULT_MEMORY_PREFERENCE_MAX),
                sysConfigService.getInt(SysConfigService.KEY_MEMORY_BACKGROUND_RECALL_TOP_K,
                        SysConfigService.DEFAULT_MEMORY_BACKGROUND_RECALL_TOP_K));
        return new Prepared(ragRequest, profile, memory, depts, askRound, askMaxRounds, forceConclusion);
    }

    /** 本轮装配摘要（旧链路 INFO 日志；agent 路径同样复用） */
    public void logPrepared(Prepared prepared) {
        HealthProfileService.ChatProfile profile = prepared.profile();
        log.info("进入检索：追问轮次 {}/{}｜强制结论={}｜候选科室 {} 个（启用 {}｜可推荐 {}｜无切片剔除 {}）"
                        + "｜健康档案 {}｜记忆偏好 {} 条（背景召回 {}）｜部位声明 {}",
                prepared.askRound(), prepared.askMaxRounds(), prepared.forceConclusion(),
                prepared.depts().recommendableCount(), prepared.depts().enabledCount(),
                prepared.depts().recommendableCount(), prepared.depts().filtered(),
                profile.assembly().profileText().isBlank() ? "无" : profile.assembly().profileText().length() + " 字",
                prepared.memory().preferences().size(),
                prepared.memory().recallPort() == null ? "关" : "开",
                prepared.request().parts().isEmpty() ? "无" : String.join("、", prepared.request().parts()));
    }

    /**
     * 解析后的 verdict 分流（旧链路与 agent 共用）。
     *
     * <p>agent 与旧链路的唯一差别在 {@code unknownAsError}：旧链路把 UNKNOWN 当普通回答
     * （历史行为），agent 按工单要求直接 {@code error + done}、不出结论卡。因此 agent 在调用前
     * 自行判 UNKNOWN 并负责收尾，本方法在 {@code unknownAsError=true} 时**不做任何输出**。
     *
     * @param traces 工具轨迹摘要；为空时走 5 参旧方法（旧链路证据快照与今天逐字节一致）
     */
    public void finish(ChatSession session, RagContext context, String rawOutput, RagAnswer answer,
                       GuideService.ProfileSnapshot profile, boolean forceConclusion,
                       boolean unknownAsError, List<GuideService.AgentTraceNode> traces,
                       SseEmitter emitter) {
        finish(session, context, rawOutput, answer, profile, forceConclusion, unknownAsError,
                traces, null, emitter);
    }

    /**
     * 解析后的 verdict 分流（带未截断硬警报片段重载，供 agent 链路在 7k 预算裁剪时兜住尾部过敏/用药冲突）。
     */
    public void finish(ChatSession session, RagContext context, String rawOutput, RagAnswer answer,
                       GuideService.ProfileSnapshot profile, boolean forceConclusion,
                       boolean unknownAsError, List<GuideService.AgentTraceNode> traces,
                       List<ChunkHit> alertChunks, SseEmitter emitter) {
        String sessionId = session.getId();
        logAnswer(answer, forceConclusion);
        if (forceConclusion) {
            // 追问预算已用尽：链路 A 的承诺是"问满就问不出也要给结论"（提示词已用 {extra} 要求
            // verdict=RECOMMEND）。模型不配合时**不在这一轮降级**——照旧往下走结论路径，
            // 由 saveConclusion 回落检索片段所属科室兜底，否则这个会话会永远闭不了环
            if (answer.verdict() != RagAnswer.Verdict.RECOMMEND) {
                log.warn("已达追问上限但模型未声明 RECOMMEND（verdict={}），按强制结论兜底下发", answer.verdict());
            }
        } else {
            if (answer.reply().isBlank() && answer.verdict() != RagAnswer.Verdict.RECOMMEND) {
                // 非结论却没给任何文本：对话框里没东西可展示，只能当失败（追问文本为空、资料回答为空）
                throw new BizException(ErrorCode.LLM_CALL_FAILED, "模型未返回可展示内容");
            }
            if (answer.verdict() == RagAnswer.Verdict.ASK) {
                turnSupport.saveQuestion(session, answer.reply(), true,
                        sysConfigService.getInt(SysConfigService.KEY_ASK_MAX_ROUNDS, 3));
                turnSupport.emitQuestion(emitter, session, answer.reply());
                return;
            }
            if (answer.verdict() == RagAnswer.Verdict.INFO) {
                answerInfo(session, answer.reply(), emitter);
                return;
            }
            if (answer.verdict() == RagAnswer.Verdict.UNKNOWN) {
                if (unknownAsError) {
                    // agent 路径：正文已流出，由调用方发 error + done；这里不落消息、不出结论
                    return;
                }
                // 旧链路：模型没按协议声明，当普通回答发出去，**不占追问轮次、不动会话状态**
                log.warn("模型未声明 verdict，本轮按普通回答处理（不占追问轮次）：{}",
                        ChatText.abbreviate(answer.reply(), 120));
                turnSupport.saveMessage(sessionId, MessageRole.AI, answer.reply());
                turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
                return;
            }
        }

        // 结论：科室校验 + 导诊记录落库 + result/done。
        // agent 路径（unknownAsError=true）即使没调工具也走带轨迹的重载——证据快照要有 agent_trace 节点；
        // 仅在 7k 预算发生裁剪时走 7 参重载传入未截断片段供硬警报兜底；旧链路仍走 5 参方法，快照与今天逐字节一致。
        GuideService.Conclusion conclusion;
        if (alertChunks != null && !alertChunks.isEmpty()) {
            conclusion = guideService.saveConclusion(session, answer, context, rawOutput, profile,
                    traces == null ? List.of() : traces, alertChunks);
        } else if (unknownAsError || (traces != null && !traces.isEmpty())) {
            conclusion = guideService.saveConclusion(session, answer, context, rawOutput, profile,
                    traces == null ? List.of() : traces);
        } else {
            conclusion = guideService.saveConclusion(session, answer, context, rawOutput, profile);
        }
        turnSupport.saveMessage(sessionId, MessageRole.AI, answer.reply());
        turnSupport.send(emitter, SseEvents.RESULT, conclusion.payload());
        turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, true));
    }

    /** 本轮档案快照输入（证据快照 profile 节点用） */
    public GuideService.ProfileSnapshot snapshot(Prepared prepared) {
        String profileText = prepared.request().profileText();
        return new GuideService.ProfileSnapshot(profileText, prepared.profile().structure());
    }

    /**
     * 资料回答分支（2026-09-30 加）：患者问的是知识库内容而不是描述症状，如实复述片段作答。
     */
    private void answerInfo(ChatSession session, String content, SseEmitter emitter) {
        String sessionId = session.getId();
        log.info("资料回答：{} 字｜追问轮次保持 {}/{}｜不产生结论", content.length(),
                session.getAskRound(), sysConfigService.getInt(SysConfigService.KEY_ASK_MAX_ROUNDS, 3));
        turnSupport.saveMessage(sessionId, MessageRole.INFO, content);
        turnSupport.send(emitter, SseEvents.INFO, new SseEvents.InfoEvent(sessionId, content));
        turnSupport.send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
    }

    /** 解析结果留痕：判定分支、模型自报置信度（含是否校验）、Top3、引用注号。 */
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

    /**
     * 候选科室清单（= 推荐校验白名单）：**只含可推荐科室**（启用且有切片），带科室简介供 prompt 展示。
     */
    private List<DeptOption> deptOptions(List<Dept> depts) {
        List<DeptOption> options = new ArrayList<>();
        for (Dept dept : depts) {
            options.add(new DeptOption(dept.getId(), dept.getName(), dept.getIntro()));
        }
        return options;
    }

    /**
     * 本轮装配结果（旧链路 run 与 agent 循环共用）。
     */
    public record Prepared(RagRequest request, HealthProfileService.ChatProfile profile,
                           MemoryInjectionService.Injection memory, RecommendableDepts.Snapshot depts,
                           int askRound, int askMaxRounds, boolean forceConclusion) {
    }
}
