package com.guide.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.dto.SseEvents;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.support.ChatText;
import com.guide.chat.support.EvidenceBudget;
import com.guide.chat.support.StreamGate;
import com.guide.chat.tool.AgentTool;
import com.guide.chat.tool.AgentToolContext;
import com.guide.chat.tool.RagSearchTool;
import com.guide.chat.tool.ToolExecution;
import com.guide.chat.tool.ToolRegistry;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ChatTurnResult;
import com.guide.llm.client.ToolCall;
import com.guide.rag.dto.RagAnswer;
import com.guide.rag.dto.RagContext;
import com.guide.rag.support.AnswerParser;
import com.guide.rag.support.PromptBuilder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * agent 单轮工具循环。
 *
 * <p>循环由模型驱动：带工具定义流式调用模型 → 有 tool_calls 就执行并写轨迹 → 把结果按
 * 当前轮证据预算渲染成 tool 消息 → 继续；无 tool_calls 的那一次调用就是最终回答。
 * 所有终止路径（预算耗尽、工具失败、时间超限、解析失败、模型判断不出路由）都必须收敛到
 * 一条明确出口，不允许无限循环；失败与降级的完整矩阵见 {@code run(...)} 的说明。
 *
 * <p>安全边界：本类在敏感词 / 规则门槛之后运行；档案只进 system prompt 与最终证据快照，
 * 不进检索；工具只读；模型的最终输出仍走 {@link LegacyGuidePipeline#finish} 的 verdict 分流，
 * 与旧链路共用同一套落库与事件语义。
 */
@Slf4j
@Service
public class AgentLoopService {

    /** 短缓冲：模型先输出正文再调工具时，最多缓存这么多字；出现 tool_calls 则丢弃未下发部分 */
    private static final int SHORT_BUFFER_CHARS = 80;

    /** 连续多少次相同工具 + 相同参数后强制收尾 */
    private static final int MAX_IDENTICAL_CALLS = 3;

    /** mustRetrieve 的系统提示（安全下限的提示侧） */
    private static final String MUST_RETRIEVE_HINT =
            "本轮属于医疗/症状类问题，必须调用 rag_search 检索知识库后再作答，不得凭记忆直接回答。";

    /** 空输出且无工具调用时的重试提示 */
    private static final String EMPTY_OUTPUT_NUDGE = "请调用工具或直接回答。";

    /** 收尾提示（预算/时间用尽，下一次调用不带工具） */
    private static final String WRAP_UP_NUDGE = "预算已用尽，请基于现有证据作答，不要再调用工具。";

    /** 重复调用的提示语（评测与测试按它识别复用） */
    private static final String DUPLICATE_NOTICE = "已调用过相同工具与参数，返回上次结果（未重复执行）";

    private final AgentProperties properties;
    private final ChatModel chatModel;
    private final ToolRegistry toolRegistry;
    private final ToolTraceService traceService;
    private final AgentContextBuilder contextBuilder;
    private final PromptBuilder promptBuilder;
    private final AnswerParser answerParser;
    private final LegacyGuidePipeline legacyPipeline;
    private final GuideTurnSupport turnSupport;
    private final ObjectMapper objectMapper;
    private final LongSupplier clock;

    @Autowired
    public AgentLoopService(AgentProperties properties, ChatModel chatModel, ToolRegistry toolRegistry,
                            ToolTraceService traceService, AgentContextBuilder contextBuilder,
                            PromptBuilder promptBuilder, AnswerParser answerParser,
                            LegacyGuidePipeline legacyPipeline, GuideTurnSupport turnSupport,
                            ObjectMapper objectMapper) {
        this(properties, chatModel, toolRegistry, traceService, contextBuilder, promptBuilder,
                answerParser, legacyPipeline, turnSupport, objectMapper, System::currentTimeMillis);
    }

    /** 测试缝：注入可控时钟 */
    AgentLoopService(AgentProperties properties, ChatModel chatModel, ToolRegistry toolRegistry,
                     ToolTraceService traceService, AgentContextBuilder contextBuilder,
                     PromptBuilder promptBuilder, AnswerParser answerParser,
                     LegacyGuidePipeline legacyPipeline, GuideTurnSupport turnSupport,
                     ObjectMapper objectMapper, LongSupplier clock) {
        this.properties = properties;
        this.chatModel = chatModel;
        this.toolRegistry = toolRegistry;
        this.traceService = traceService;
        this.contextBuilder = contextBuilder;
        this.promptBuilder = promptBuilder;
        this.answerParser = answerParser;
        this.legacyPipeline = legacyPipeline;
        this.turnSupport = turnSupport;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * 执行一轮 agent 工具循环。
     *
     * @param userMessageId 本轮落库的用户消息 id（工具轨迹挂到它上面，可为 null 仅测试）
     */
    public void run(String userId, ChatSession session, String content, List<String> parts,
                    String userMessageId, SseEmitter emitter) {
        run(userId, session, content, parts, userMessageId, false, emitter);
    }

    /**
     * 执行一轮 agent 工具循环（带安全下限标记）。
     *
     * <p><b>失败与降级矩阵</b>（spec §9 / design §9.1）：
     * <ul>
     *   <li>降级只在「用户尚未看到任何 delta」时发生（{@link TurnState#deltaSent}）；否则
     *       {@code error + done}，绝不出现「半句 + 重新生成」。</li>
     *   <li>mustRetrieve 且最终判定非 ASK 且未调用 {@code rag_search}：记违规，能降级就降级旧链路
     *       强制检索，否则 {@code error + done}。</li>
     *   <li>空内容且无工具调用：追加提示重试 1 次（计入往返预算）；仍空则按「无有效回答」兜底。</li>
     *   <li>重复相同工具 + 相同参数：不重复执行，返回上次结果并提示「已调用过」；连续 3 次强制收尾。</li>
     *   <li>预算/时间耗尽：注入收尾提示并去掉工具；仍无有效回答则兜底或报错。</li>
     *   <li>模型调用失败：未输出且本轮未执行工具时重试 1 次；仍失败兜底；已输出或已执行工具则
     *       {@code error + done}。</li>
     * </ul>
     * 每次降级都恰好发一次 {@code meta}（{@code fallback=true}）并 WARN 留痕；降级的 meta 在旧链路
     * 终态事件（question/info/result + done）<b>之前</b>发出，旧链路负责终态事件、不重复发 done。
     *
     * @param mustRetrieve 本轮是否属于医疗/症状类（{@code MedicalTermService.matches(content)}）。
     *                     为 true 时，循环结束若未调用过 {@code rag_search} 且最终判定不是追问，
     *                     按安全下限记违规并降级旧链路强制检索。
     */
    public void run(String userId, ChatSession session, String content, List<String> parts,
                    String userMessageId, boolean mustRetrieve, SseEmitter emitter) {
        String sessionId = session.getId();
        LegacyGuidePipeline.Prepared prepared = legacyPipeline.prepare(userId, session, content, parts);
        legacyPipeline.logPrepared(prepared);

        List<ChatMsg> messages = new ArrayList<>(
                contextBuilder.baseMessages(sessionId, prepared.request(), userMessageId));
        if (mustRetrieve) {
            // 安全下限的提示侧：即便模型想跳过检索，system 里也明确约束
            messages.add(1, ChatMsg.system(MUST_RETRIEVE_HINT));
        }
        AgentToolContext toolContext = new AgentToolContext(userId, sessionId, prepared.request());
        EvidenceBudget evidence = new EvidenceBudget(properties.getEvidenceTokenBudget());
        List<GuideService.AgentTraceNode> traces = new ArrayList<>();
        TurnState state = new TurnState(clock.getAsLong(), clock);

        boolean toolsAllowed = true;
        boolean wrapUpInjected = false;
        boolean emptyRetried = false;
        boolean callRetried = false;
        boolean hardTimedOut = false;
        Map<String, String> resultsBySignature = new LinkedHashMap<>();
        String previousSignature = null;
        int consecutiveIdentical = 0;
        ChatTurnResult finalResult = null;
        boolean validAnswer = false;
        // 无有效回答的具体原因（进降级 WARN；空值表示走到循环出口时没有可归因的分支）
        String invalidReason = null;

        send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "analyzing", null));
        log.info("agent 循环开始：预算 工具≤{} 检索≤{} 往返≤{}｜证据 {} token｜软 {} ms 硬 {} ms",
                properties.getMaxToolCalls(), properties.getMaxRetrievals(), properties.getMaxLlmRounds(),
                properties.getEvidenceTokenBudget(), properties.getTimeSoftMs(), properties.getTimeHardMs());

        while (true) {
            long elapsed = state.elapsed();
            if (elapsed >= properties.getTimeHardMs()) {
                hardTimedOut = true;
                invalidReason = "硬超时（" + elapsed + " ms）";
                log.warn("agent 硬超时（{} ms），终止循环", elapsed);
                break;
            }
            if (elapsed >= properties.getTimeSoftMs() && toolsAllowed) {
                toolsAllowed = false;
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected);
                log.warn("agent 软超时（{} ms），下一次调用不再带工具并收尾", elapsed);
            }
            if (state.llmCalls >= properties.getMaxLlmRounds()) {
                invalidReason = "模型往返预算用尽（" + state.llmCalls + " 次）";
                log.warn("agent 模型往返预算用尽（{} 次）仍无终答", state.llmCalls);
                break;
            }
            // 最后一次模型往返不再带工具：无论模型想做什么，都必须给终答
            boolean allowTools = toolsAllowed && state.llmCalls < properties.getMaxLlmRounds() - 1;
            if (!allowTools) {
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected);
            }
            if (state.llmCalls > 0) {
                send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "answering", null));
            }

            ChatTurnResult result;
            try {
                result = callModel(messages, allowTools, emitter, sessionId, state);
            } catch (RuntimeException e) {
                if (isDisconnect(e)) {
                    throw e;
                }
                // 失败的往返也计入预算：重试不是白送的
                state.llmCalls++;
                log.warn("agent 模型调用失败：{}｜已向用户输出={}｜本轮已执行工具={}",
                        e.getMessage(), state.deltaSent, state.executedToolCalls);
                if (!state.deltaSent && state.executedToolCalls == 0) {
                    if (!callRetried) {
                        callRetried = true;
                        log.warn("模型调用失败且用户尚未看到内容、本轮未执行工具：重试 1 次");
                        continue;
                    }
                    if (state.elapsed() < properties.getTimeHardMs()) {
                        fallbackToLegacy("模型调用重试仍失败：" + e.getMessage(),
                                userId, session, content, parts, state, emitter, false);
                        return;
                    }
                }
                // 已输出内容或已执行工具：绝不重复生成，error + done
                failAndFinish("服务暂时不可用，请稍后重试；您也可以重新描述一次症状。",
                        sessionId, state, emitter, false);
                return;
            }
            state.llmCalls++;
            if (result.usage() != null) {
                state.promptTokens = add(state.promptTokens, result.usage().promptTokens());
                state.completionTokens = add(state.completionTokens, result.usage().completionTokens());
            }
            if (state.elapsed() >= properties.getTimeHardMs()) {
                hardTimedOut = true;
                invalidReason = "硬超时（" + state.elapsed() + " ms）";
                if (!result.hasToolCalls() && !isBlank(result.content())) {
                    // 终答已经拿到：即便越过硬超时也照常交付，不丢弃用户已经看到的内容
                    finalResult = result;
                    validAnswer = true;
                }
                log.warn("agent 硬超时（{} ms），终止循环", state.elapsed());
                break;
            }
            if (!result.hasToolCalls()) {
                if (isBlank(result.content())) {
                    if (!emptyRetried) {
                        emptyRetried = true;
                        messages.add(ChatMsg.system(EMPTY_OUTPUT_NUDGE));
                        log.warn("模型返回空内容且无工具调用：追加提示后重试 1 次（计入往返预算）");
                        continue;
                    }
                    invalidReason = "空输出重试后仍为空";
                    log.warn("模型重试后仍为空内容且无工具调用");
                    break;
                }
                finalResult = result;
                validAnswer = true;
                break;
            }
            if (!allowTools) {
                // 已进入收尾轮仍请求工具：不再执行，也拿不到终答
                invalidReason = "收尾轮仍请求工具";
                log.warn("模型在收尾轮仍请求工具：不再执行，按无有效回答处理");
                break;
            }

            messages.add(ChatMsg.assistantToolCalls(result.toolCalls()));
            for (ToolCall call : result.toolCalls()) {
                boolean isRag = RagSearchTool.NAME.equals(call.name());
                String signature = signature(call);
                consecutiveIdentical = signature.equals(previousSignature) ? consecutiveIdentical + 1 : 1;
                previousSignature = signature;

                // 证据预算已截断 / 收尾阶段 / 工具或检索次数用尽：不再执行
                boolean canExecute = toolsAllowed
                        && !evidence.isTruncated()
                        && state.toolCalls < properties.getMaxToolCalls()
                        && (!isRag || state.retrievals < properties.getMaxRetrievals());
                if (!canExecute) {
                    // 拒绝也要回填 tool 消息（否则消息序列不合法），并写一条 budget 轨迹
                    state.seq++;
                    String reason = refusalReason(toolsAllowed, evidence, isRag, state);
                    String budgetJson = errorJson(reason + "：" + call.name());
                    ChatToolTrace trace = traceService.record(sessionId, userMessageId, state.seq, call.id(),
                            call.name(), call.arguments(), budgetJson, ToolTraceStatus.BUDGET, reason, 0);
                    traces.add(traceNode(state.seq, call.name(), ToolTraceStatus.BUDGET, 0, trace));
                    messages.add(ChatMsg.tool(call.id(), budgetJson));
                    send(emitter, SseEvents.TOOL_RESULT,
                            new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), false, 0));
                    toolsAllowed = false;
                    log.info("[tool={}] 工具未执行：{}｜工具 {} 次｜检索 {} 次",
                            call.name(), reason, state.toolCalls, state.retrievals);
                    continue;
                }

                String previousResult = resultsBySignature.get(signature);
                if (previousResult != null) {
                    // 重复相同工具 + 相同参数：不重复执行，返回上次结果并提示「已调用过」
                    state.toolCalls++;
                    state.seq++;
                    String duplicateJson = duplicateJson(previousResult);
                    ChatToolTrace trace = traceService.record(sessionId, userMessageId, state.seq, call.id(),
                            call.name(), call.arguments(), duplicateJson, ToolTraceStatus.OK, null, 0);
                    traces.add(traceNode(state.seq, call.name(), ToolTraceStatus.OK, 0, trace));
                    messages.add(ChatMsg.tool(call.id(), duplicateJson));
                    send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "tool", call.name()));
                    send(emitter, SseEvents.TOOL_CALL,
                            new SseEvents.ToolCallEvent(sessionId, call.id(), call.name()));
                    send(emitter, SseEvents.TOOL_RESULT,
                            new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), true, 0));
                    log.warn("[tool={}] 重复相同调用（连续 {} 次），返回上次结果，未重复执行",
                            call.name(), consecutiveIdentical);
                    if (consecutiveIdentical >= MAX_IDENTICAL_CALLS) {
                        toolsAllowed = false;
                        wrapUpInjected = injectWrapUp(messages, wrapUpInjected);
                        log.warn("[tool={}] 连续 {} 次相同调用，强制收尾（下一次调用不再带工具）",
                                call.name(), consecutiveIdentical);
                    }
                    continue;
                }

                send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "tool", call.name()));
                send(emitter, SseEvents.TOOL_CALL,
                        new SseEvents.ToolCallEvent(sessionId, call.id(), call.name()));
                TimedToolExecution execution = execute(toolContext, call);
                long latency = execution.latencyMs();
                state.toolCalls++;
                state.executedToolCalls++;
                if (isRag) {
                    state.retrievals++;
                }

                String fullResultJson;
                String toolMessageJson;
                boolean truncated = false;
                if (execution.result().ok() && execution.result().ragSearch() != null) {
                    // 轨迹存**完整**结果（不受 7k 截断影响），统一从结构化结果重建，不信任工具自报 JSON
                    fullResultJson = fullRagResultJson(execution.result().ragSearch());
                    EvidenceBudget.CallView view = evidence.add(execution.result().ragSearch());
                    truncated = view.truncated();
                    toolMessageJson = callViewJson(view);
                } else if (execution.result().ok()) {
                    fullResultJson = execution.result().resultJson();
                    toolMessageJson = fullResultJson;
                } else {
                    fullResultJson = errorJson(execution.result().errorMessage());
                    toolMessageJson = fullResultJson;
                }
                resultsBySignature.put(signature, toolMessageJson);

                state.seq++;
                ToolTraceStatus status = execution.result().ok() ? ToolTraceStatus.OK : ToolTraceStatus.ERROR;
                ChatToolTrace trace = traceService.record(sessionId, userMessageId, state.seq, call.id(),
                        call.name(), call.arguments(), fullResultJson, status,
                        execution.result().ok() ? null : execution.result().errorMessage(), latency);
                traces.add(traceNode(state.seq, call.name(), status, latency, trace));
                messages.add(ChatMsg.tool(call.id(), toolMessageJson));
                send(emitter, SseEvents.TOOL_RESULT,
                        new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(),
                                execution.result().ok(), latency));
                log.info("[tool={}] 完成：ok={}｜耗时 {} ms｜已纳入证据 {} 条｜截断={}｜本工具调用 {} / 检索 {}",
                        call.name(), execution.result().ok(), latency, evidence.entries().size(),
                        truncated, state.toolCalls, state.retrievals);

                if (!execution.result().ok()) {
                    log.warn("[tool={}] 错误结果已回给模型：{}", call.name(), execution.result().errorMessage());
                }
                if (truncated) {
                    toolsAllowed = false;
                }
            }

            long elapsedAfter = state.elapsed();
            if (state.toolCalls >= properties.getMaxToolCalls()
                    || state.retrievals >= properties.getMaxRetrievals()
                    || evidence.isTruncated()
                    || elapsedAfter >= properties.getTimeSoftMs()) {
                toolsAllowed = false;
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected);
            }
        }

        // —— 循环出口 ——
        if (!validAnswer) {
            // 预算/时间耗尽、空输出重试仍空、收尾轮仍要工具：用户没看到内容且未过硬超时才兜底
            if (!state.deltaSent && !hardTimedOut) {
                fallbackToLegacy(invalidReason == null ? "本轮未产生有效回答" : invalidReason,
                        userId, session, content, parts, state, emitter, false);
                return;
            }
            failAndFinish("本轮未能生成可用的导诊结果，请稍后重试；您也可以重新描述一次症状。",
                    sessionId, state, emitter, false);
            return;
        }

        String finalContent = finalResult.content() == null ? "" : finalResult.content();
        RagAnswer answer = answerParser.parse(finalContent);
        boolean parseOk = answer.verdict() != RagAnswer.Verdict.UNKNOWN;
        if (!parseOk) {
            // 工单要求：解析失败不重试、不出结论卡；已流出的正文照常展示，随后 error + done。
            log.warn("agent 最终输出未按协议返回结论 JSON（不重试、不出结论卡）：{}",
                    ChatText.abbreviate(finalContent, 120));
            failAndFinish("模型未按协议返回结果，请重新描述症状或稍后再试。",
                    sessionId, state, emitter, false);
            return;
        }

        if (mustRetrieve && state.retrievals == 0 && answer.verdict() != RagAnswer.Verdict.ASK) {
            log.warn("[mustRetrieve] 医疗/症状类问题未调用 rag_search 且最终判定={}（违规）", answer.verdict());
            if (!state.deltaSent) {
                fallbackToLegacy("必须检索却未检索", userId, session, content, parts, state, emitter, true);
                return;
            }
            failAndFinish("该问题需要检索知识库后才能回答，请稍后重试；您也可以补充更具体的症状。",
                    sessionId, state, emitter, true);
            return;
        }

        sendMeta(emitter, sessionId, state, false, true);
        String memoryText = promptBuilder.memoryBlock(prepared.request(), evidence.memoryHits());
        RagContext conclusionContext = evidence.toContext(content, memoryText,
                prepared.request().memoryThreshold());
        log.info("agent 循环结束：往返 {}｜工具 {}｜检索 {}｜证据 {} 条{}｜总耗时 {} ms｜判定={}",
                state.llmCalls, state.toolCalls, state.retrievals, evidence.entries().size(),
                evidence.isTruncated() ? "（已截断）" : "", state.elapsed(), answer.verdict());
        legacyPipeline.finish(session, conclusionContext, finalContent, answer,
                legacyPipeline.snapshot(prepared), prepared.forceConclusion(), true, traces, emitter);
    }

    /**
     * 降级旧链路：meta（fallback=true）先发且只发一次，终态事件（question/info/result + done）
     * 全部由 {@link LegacyGuidePipeline#run} 发出；本类不补 done，{@link ChatService} 也不会再跑一次旧链路。
     */
    private void fallbackToLegacy(String reason, String userId, ChatSession session, String content,
                                  List<String> parts, TurnState state, SseEmitter emitter, boolean parseOk) {
        log.warn("[fallback] {}｜sessionId={}｜往返={}｜工具={}｜检索={}｜已输出={}｜耗时={} ms",
                reason, session.getId(), state.llmCalls, state.toolCalls, state.retrievals,
                state.deltaSent, state.elapsed());
        sendMeta(emitter, session.getId(), state, true, parseOk);
        legacyPipeline.run(userId, session, content, parts, emitter);
    }

    /** 不可再降级的失败出口：meta + error + done（各一次） */
    private void failAndFinish(String message, String sessionId, TurnState state,
                               SseEmitter emitter, boolean parseOk) {
        sendMeta(emitter, sessionId, state, false, parseOk);
        send(emitter, SseEvents.ERROR, new SseEvents.ErrorEvent(sessionId, message));
        send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
    }

    /** 本轮 meta：所有出口都走它，保证恰好一次 */
    private void sendMeta(SseEmitter emitter, String sessionId, TurnState state,
                          boolean fallback, boolean parseOk) {
        if (state.metaSent) {
            return;
        }
        state.metaSent = true;
        send(emitter, SseEvents.META, new SseEvents.MetaEvent(sessionId, state.llmCalls, state.toolCalls,
                state.retrievals, state.promptTokens, state.completionTokens, state.elapsed(),
                fallback, parseOk));
    }

    /** 一次流式模型调用：正文短缓冲；出现 tool_calls 则丢弃未下发的缓冲 */
    private ChatTurnResult callModel(List<ChatMsg> messages, boolean allowTools,
                                     SseEmitter emitter, String sessionId, TurnState state) {
        StreamGate gate = new StreamGate(AnswerParser.MARKER);
        ShortBuffer buffer = new ShortBuffer(delta -> {
            String visible = gate.accept(delta);
            emitVisible(emitter, sessionId, visible, state);
        });
        ChatTurnResult result = chatModel.chatTurnStream(messages,
                allowTools ? toolRegistry.definitions() : List.of(),
                allowTools ? "auto" : null, buffer::accept);
        if (!result.hasToolCalls()) {
            // 测试桩/非增量响应：模型没走 onDelta 时，把完整正文补进闸门
            if (!buffer.receivedAny() && result.content() != null && !result.content().isEmpty()) {
                buffer.accept(result.content());
            }
            buffer.flush();
            String tail = gate.flush();
            emitVisible(emitter, sessionId, tail, state);
        } else {
            boolean received = buffer.receivedAny();
            buffer.discardRemaining();
            if (received) {
                // 已知风险：模型先输出正文再调工具时，>80 字的部分可能已下发
                log.warn("模型在工具调用前输出了正文，未下发缓冲已丢弃（已下发部分见 delta）");
            }
        }
        return result;
    }

    /** 执行工具并计时；未知工具 / 参数非法 / 异常都转成错误结果，绝不静默 */
    private TimedToolExecution execute(AgentToolContext context, ToolCall call) {
        long toolStart = clock.getAsLong();
        ToolExecution result;
        try {
            AgentTool tool = toolRegistry.find(call.name());
            if (tool == null) {
                result = ToolExecution.error("未知工具：" + call.name()
                        + "（可用：" + String.join("、", toolRegistry.names()) + "）");
            } else {
                result = tool.execute(context, call.arguments());
            }
        } catch (RuntimeException e) {
            log.warn("[tool={}] 执行异常：{}", call.name(), e.getMessage());
            result = ToolExecution.error("工具执行失败：" + e.getMessage());
        }
        long latency = Math.max(0, clock.getAsLong() - toolStart);
        return new TimedToolExecution(result, latency);
    }

    /** 把工具结果渲染成给模型看的 JSON（含注号前缀与截断标记） */
    private String callViewJson(EvidenceBudget.CallView view) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("query", view.query());
        ArrayNode results = root.putArray("results");
        for (EvidenceBudget.RenderedHit hit : view.hits()) {
            ObjectNode node = results.addObject();
            node.put("no", hit.no());
            node.put("chunkId", hit.chunkId());
            node.put("title", hit.title());
            node.put("score", hit.score());
            node.put("content", hit.content());
        }
        ArrayNode memory = root.putArray("memory");
        view.memory().forEach(memory::add);
        root.put("truncated", view.truncated());
        return root.toString();
    }

    /** 工具完整结果 JSON（轨迹用）：保留全部正文，truncated 恒为 false */
    private String fullRagResultJson(com.guide.chat.tool.RagSearchResult result) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("query", result.query());
        ArrayNode results = root.putArray("results");
        for (com.guide.chat.tool.RagSearchResult.RagHit hit : result.hits()) {
            ObjectNode node = results.addObject();
            node.put("chunkId", hit.chunkId());
            node.put("title", hit.title());
            node.put("score", hit.score());
            node.put("content", hit.content());
        }
        ArrayNode memory = root.putArray("memory");
        result.memory().forEach(item -> memory.add(item.value()));
        root.put("truncated", false);
        return root.toString();
    }

    /** 错误结果 JSON：带上可用工具名，模型可以自行换路 */
    private String errorJson(String message) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("error", message == null ? "工具执行失败" : message);
        ArrayNode tools = root.putArray("availableTools");
        toolRegistry.names().forEach(tools::add);
        return root.toString();
    }

    private GuideService.AgentTraceNode traceNode(int seq, String tool, ToolTraceStatus status,
                                                  long latency, ChatToolTrace trace) {
        return new GuideService.AgentTraceNode(seq, tool, status.getCode(),
                (int) Math.min(Integer.MAX_VALUE, latency), trace == null ? null : trace.getId());
    }

    /** 注入一次收尾提示；已注入过则不动 */
    private boolean injectWrapUp(List<ChatMsg> messages, boolean alreadyInjected) {
        if (alreadyInjected) {
            return true;
        }
        messages.add(ChatMsg.system(WRAP_UP_NUDGE));
        return true;
    }

    /** 只有真正下发给用户的 delta 才置位：降级判断的唯一依据 */
    private void emitVisible(SseEmitter emitter, String sessionId, String text, TurnState state) {
        if (text == null || text.isEmpty()) {
            return;
        }
        state.deltaSent = true;
        turnSupport.emitText(emitter, sessionId, text);
    }

    /** 重复调用判据：工具名 + 参数完全一致 */
    private String signature(ToolCall call) {
        return (call.name() == null ? "" : call.name()) + '\u0000'
                + (call.arguments() == null ? "" : call.arguments());
    }

    /** 重复调用的工具结果：沿用上次结果，附加「已调用过」提示（不重复执行） */
    private String duplicateJson(String previousToolMessageJson) {
        if (previousToolMessageJson == null) {
            return errorJson(DUPLICATE_NOTICE);
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node = objectMapper.readTree(previousToolMessageJson);
            if (node instanceof ObjectNode object) {
                object.put("notice", DUPLICATE_NOTICE);
                return object.toString();
            }
        } catch (Exception ignored) {
            // 非对象 JSON：不能改写就包一层，保证模型仍能读到上次结果
        }
        ObjectNode root = objectMapper.createObjectNode();
        root.put("notice", DUPLICATE_NOTICE);
        root.put("previous", previousToolMessageJson);
        return root.toString();
    }

    /** 工具未执行的原因：区分收尾、证据截断、检索次数与工具次数 */
    private String refusalReason(boolean toolsAllowed, EvidenceBudget evidence, boolean isRag,
                                 TurnState state) {
        if (!toolsAllowed) {
            return "已进入收尾阶段，工具未执行";
        }
        if (evidence.isTruncated()) {
            return "证据预算已用尽，工具未执行";
        }
        if (isRag && state.retrievals >= properties.getMaxRetrievals()) {
            return "检索次数预算已用尽，工具未执行";
        }
        return "工具调用次数预算已用尽，工具未执行";
    }

    /** 客户端断开（SSE 已不可写）不是模型失败：不重试、不降级，直接终止 */
    private boolean isDisconnect(RuntimeException e) {
        return e instanceof BizException biz && biz.getCode() == ErrorCode.INTERNAL_ERROR.getCode();
    }

    private boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private Integer add(Integer sum, Integer value) {
        if (value == null) {
            return sum;
        }
        return sum == null ? value : sum + value;
    }

    private void send(SseEmitter emitter, String event, Object payload) {
        turnSupport.send(emitter, event, payload);
    }

    /** 工具执行结果 + 计时（内部传递用） */
    private record TimedToolExecution(ToolExecution result, long latencyMs) {
    }

    /** 本轮循环状态：预算计数、是否已向用户输出、meta 是否已发 */
    private static final class TurnState {
        private final long start;
        private final LongSupplier clock;
        private int llmCalls;
        private int toolCalls;
        private int executedToolCalls;
        private int retrievals;
        private int seq;
        private Integer promptTokens;
        private Integer completionTokens;
        private boolean deltaSent;
        private boolean metaSent;

        private TurnState(long start, LongSupplier clock) {
            this.start = start;
            this.clock = clock;
        }

        private long elapsed() {
            return Math.max(0, clock.getAsLong() - start);
        }
    }

    /** 正文短缓冲：首 80 字内不立即下发，避免工具调用轮泄露过程文字 */
    private static final class ShortBuffer {
        private final Consumer<String> sink;
        private final StringBuilder buffer = new StringBuilder();
        private boolean receivedAny;

        private ShortBuffer(Consumer<String> sink) {
            this.sink = sink;
        }

        void accept(String delta) {
            if (delta == null || delta.isEmpty()) {
                return;
            }
            receivedAny = true;
            buffer.append(delta);
            if (buffer.length() >= SHORT_BUFFER_CHARS) {
                flush();
            }
        }

        void flush() {
            if (buffer.length() > 0) {
                String text = buffer.toString();
                buffer.setLength(0);
                sink.accept(text);
            }
        }

        boolean receivedAny() {
            return receivedAny;
        }

        void discardRemaining() {
            buffer.setLength(0);
        }
    }
}
