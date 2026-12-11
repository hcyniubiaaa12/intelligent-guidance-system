package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.dto.SseEvents;
import com.guide.chat.entity.ChatCheckpoint;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.CheckpointStage;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.support.ChatText;
import com.guide.chat.support.EvidenceBudget;
import com.guide.chat.support.JsonStringFieldStreamer;
import com.guide.chat.support.StreamGate;
import com.guide.chat.tool.AgentTool;
import com.guide.chat.tool.AgentToolContext;
import com.guide.chat.tool.RagSearchResult;
import com.guide.chat.tool.RagSearchTool;
import com.guide.chat.tool.RecentVisitsTool;
import com.guide.chat.tool.RegisterDeptTool;
import com.guide.chat.tool.TerminalTools;
import com.guide.chat.tool.ToolExecution;
import com.guide.chat.tool.ToolRegistry;
import com.guide.common.api.ErrorCode;
import com.guide.common.config.PromptProperties;
import com.guide.common.exception.BizException;
import com.guide.common.exception.TurnPausedException;
import com.guide.common.model.ChunkHit;
import com.guide.common.util.CancelToken;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ChatTurnResult;
import com.guide.llm.client.ToolCall;
import com.guide.llm.client.ToolDefinition;
import com.guide.rag.dto.DeptOption;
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

    /** 空输出且无工具调用时的重试提示 */
    private static final String EMPTY_OUTPUT_NUDGE = "请调用工具或直接回答。";

    /** 收尾提示（预算/时间用尽，marker 模式下一次调用不再带工具） */
    private static final String WRAP_UP_NUDGE = "预算已用尽，请基于现有证据作答，不要再调用工具。";

    /** 终态工具模式下的收尾提示：移除只读检索工具，要求直接调用三个终态工具之一 */
    private static final String TERMINAL_WRAP_UP_NUDGE =
            "预算已用尽，请基于现有证据调用终态工具（ask_followup / answer_info / submit_recommendation）收尾，不要再调用检索工具。";

    /** 重复调用的提示语（评测与测试按它识别复用） */
    private static final String DUPLICATE_NOTICE = "已调用过相同工具与参数，返回上次结果（未重复执行）";

    /** 写工具执行前硬超时余量门槛不足时的确定性提示文案（直接短路收尾，绝不降级旧链路） */
    private static final String WRITE_TOOL_TIMEOUT_REPLY =
            "本次响应超时，暂未为您完成挂号。您可以直接点击上方结论卡的『去挂号』自行确认科室，或重新发送『帮我挂号』再试一次。";

    /** 断点续写重叠裁剪最大/最小比对字符窗口 */
    private static final int OVERLAP_WINDOW_MAX = 200;
    private static final int OVERLAP_MIN_CHARS = 2;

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
    private final ActiveTurnRegistry activeTurnRegistry;
    private final CheckpointService checkpointService;
    private final LongSupplier clock;

    /** 本轮在当前线程上的结束形态（兼容既有 void run() 签名供 ChatService 读取） */
    private static final ThreadLocal<TurnOutcome> LAST_OUTCOME = new ThreadLocal<>();

    /** 漏协议补判指令：来自 prompts.yml（{@code prompts.agent.repair-instruction}），改措辞不用改代码 */
    private final String repairInstruction;

    public AgentLoopService(AgentProperties properties, PromptProperties prompts, ChatModel chatModel,
                            ToolRegistry toolRegistry, ToolTraceService traceService,
                            AgentContextBuilder contextBuilder, PromptBuilder promptBuilder,
                            AnswerParser answerParser, LegacyGuidePipeline legacyPipeline,
                            GuideTurnSupport turnSupport, ObjectMapper objectMapper) {
        this(properties, prompts, chatModel, toolRegistry, traceService, contextBuilder, promptBuilder,
                answerParser, legacyPipeline, turnSupport, objectMapper, System::currentTimeMillis);
    }

    /** 兼容既有单测的 12 参测试构造 */
    AgentLoopService(AgentProperties properties, PromptProperties prompts, ChatModel chatModel,
                     ToolRegistry toolRegistry, ToolTraceService traceService,
                     AgentContextBuilder contextBuilder, PromptBuilder promptBuilder,
                     AnswerParser answerParser, LegacyGuidePipeline legacyPipeline,
                     GuideTurnSupport turnSupport, ObjectMapper objectMapper, LongSupplier clock) {
        this(properties, prompts, chatModel, toolRegistry, traceService, contextBuilder, promptBuilder,
                answerParser, legacyPipeline, turnSupport, objectMapper,
                new ActiveTurnRegistry(), null, clock);
    }

    @Autowired
    public AgentLoopService(AgentProperties properties, PromptProperties prompts, ChatModel chatModel,
                            ToolRegistry toolRegistry, ToolTraceService traceService,
                            AgentContextBuilder contextBuilder, PromptBuilder promptBuilder,
                            AnswerParser answerParser, LegacyGuidePipeline legacyPipeline,
                            GuideTurnSupport turnSupport, ObjectMapper objectMapper,
                            ActiveTurnRegistry activeTurnRegistry, CheckpointService checkpointService) {
        this(properties, prompts, chatModel, toolRegistry, traceService, contextBuilder, promptBuilder,
                answerParser, legacyPipeline, turnSupport, objectMapper,
                activeTurnRegistry, checkpointService, System::currentTimeMillis);
    }

    /** 测试缝：注入活动轮次注册表、断点服务与可控时钟 */
    AgentLoopService(AgentProperties properties, PromptProperties prompts, ChatModel chatModel,
                     ToolRegistry toolRegistry, ToolTraceService traceService,
                     AgentContextBuilder contextBuilder, PromptBuilder promptBuilder,
                     AnswerParser answerParser, LegacyGuidePipeline legacyPipeline,
                     GuideTurnSupport turnSupport, ObjectMapper objectMapper,
                     ActiveTurnRegistry activeTurnRegistry, CheckpointService checkpointService,
                     LongSupplier clock) {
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
        this.activeTurnRegistry = activeTurnRegistry == null ? new ActiveTurnRegistry() : activeTurnRegistry;
        this.checkpointService = checkpointService;
        this.clock = clock;
        this.repairInstruction = prompts == null || prompts.getAgent() == null
                ? "" : prompts.getAgent().getRepairInstruction();
    }

    public enum TurnOutcome {
        COMPLETED,
        PAUSED
    }

    static void clearLastOutcome() {
        LAST_OUTCOME.remove();
    }

    static TurnOutcome consumeLastOutcome() {
        TurnOutcome outcome = LAST_OUTCOME.get();
        LAST_OUTCOME.remove();
        return outcome == null ? TurnOutcome.COMPLETED : outcome;
    }

    public TurnOutcome resume(String userId, ChatSession session, ChatCheckpoint checkpoint, SseEmitter emitter) {
        String sessionId = session.getId();
        boolean terminalToolMode = checkpoint.getTerminalToolMode() != null
                ? checkpoint.getTerminalToolMode() == 1 : properties.isTerminalToolMode();
        List<String> parts = checkpointService != null
                ? checkpointService.readParts(checkpoint.getPartsJson()) : List.of();
        boolean mustRetrieve = Integer.valueOf(1).equals(checkpoint.getMustRetrieve());
        String content = contextBuilder.findUserContent(sessionId, checkpoint.getUserMessageId());
        LegacyGuidePipeline.Prepared prepared = legacyPipeline.prepare(userId, session, content, parts);
        legacyPipeline.logPrepared(prepared);

        List<ChatMsg> messages = new ArrayList<>(
                contextBuilder.baseMessages(sessionId, prepared.request(), checkpoint.getUserMessageId(),
                        mustRetrieve, terminalToolMode));
        EvidenceBudget.Snapshot evSnap = checkpointService != null
                ? checkpointService.readEvidence(checkpoint.getEvidenceStateJson()) : null;
        EvidenceBudget evidence = EvidenceBudget.restore(evSnap,
                properties.getEvidenceTokenBudget(), properties.getParentContextTokenBudget());
        CheckpointService.TurnStateSnapshot tsSnap = checkpointService != null
                ? checkpointService.readTurnState(checkpoint.getTurnStateJson()) : null;

        String priorPartial = checkpoint.getPartialReply() == null ? "" : checkpoint.getPartialReply();
        TurnState state = new TurnState(clock.getAsLong(), clock,
                tsSnap == null ? 0L : tsSnap.accumulatedActiveMs(), priorPartial);
        if (tsSnap != null) {
            state.llmCalls = tsSnap.llmCalls();
            state.toolCalls = tsSnap.toolCalls();
            state.executedToolCalls = tsSnap.executedToolCalls();
            state.retrievals = tsSnap.retrievals();
            state.seq = tsSnap.seq();
            state.promptTokens = tsSnap.promptTokens();
            state.completionTokens = tsSnap.completionTokens();
            state.promptCacheHitTokens = tsSnap.promptCacheHitTokens();
        }

        List<ChatToolTrace> existingTraces = traceService.listByMessage(sessionId, checkpoint.getUserMessageId());
        List<GuideService.AgentTraceNode> traces = new ArrayList<>(existingTraces.size());
        Map<String, String> traceResultsByCallId = new LinkedHashMap<>();
        for (ChatToolTrace trace : existingTraces) {
            traces.add(traceNode(
                    trace.getSeq() == null ? 0 : trace.getSeq(),
                    trace.getToolName(),
                    trace.getStatus() == null ? ToolTraceStatus.OK : trace.getStatus(),
                    trace.getLatencyMs() == null ? 0 : trace.getLatencyMs(),
                    trace));
            if (trace.getToolCallId() != null && !trace.getToolCallId().isBlank()) {
                traceResultsByCallId.put(trace.getToolCallId(), trace.getResult() == null ? "{}" : trace.getResult());
            }
        }

        Map<String, String> toolMessageByCallId = (tsSnap != null && tsSnap.toolMessageByCallId() != null)
                ? new LinkedHashMap<>(tsSnap.toolMessageByCallId()) : new LinkedHashMap<>();
        List<ToolCall> executedBatchCalls = checkpointService != null
                ? checkpointService.readToolCalls(checkpoint.getExecutedBatchCallsJson()) : List.of();
        List<ToolCall> pendingToolCalls = checkpointService != null
                ? checkpointService.readToolCalls(checkpoint.getPendingToolCallsJson()) : List.of();

        java.util.Set<String> activeBatchIds = new java.util.HashSet<>();
        for (ToolCall call : executedBatchCalls) {
            if (call.id() != null && !call.id().isBlank()) {
                activeBatchIds.add(call.id());
            }
        }
        for (ChatToolTrace trace : existingTraces) {
            String callId = trace.getToolCallId();
            if (callId != null && activeBatchIds.contains(callId)) {
                continue;
            }
            String replayCallId = (callId != null && !callId.isBlank()) ? callId : ("trace-" + trace.getId());
            String args = isBlank(trace.getArguments()) ? "{}" : trace.getArguments();
            String toolMsg = toolMessageByCallId.getOrDefault(replayCallId,
                    trace.getResult() == null ? "{}" : trace.getResult());
            messages.add(ChatMsg.assistantToolCalls(List.of(new ToolCall(replayCallId, trace.getToolName(), args))));
            messages.add(ChatMsg.tool(replayCallId, toolMsg));
        }

        int pendingStartIndex = Math.max(0, executedBatchCalls.size() - pendingToolCalls.size());
        if (!executedBatchCalls.isEmpty()) {
            messages.add(ChatMsg.assistantToolCalls(executedBatchCalls));
            for (int i = 0; i < pendingStartIndex; i++) {
                ToolCall done = executedBatchCalls.get(i);
                String msg = toolMessageByCallId.getOrDefault(done.id(),
                        traceResultsByCallId.getOrDefault(done.id(), "{}"));
                messages.add(ChatMsg.tool(done.id(), msg));
            }
        }

        LoopContext ctx = new LoopContext(
                userId, session, content, parts, checkpoint.getUserMessageId(), mustRetrieve,
                terminalToolMode, prepared, messages, new AgentToolContext(userId, sessionId, prepared.request()),
                evidence, traces, state,
                tsSnap == null || tsSnap.resultsBySignature() == null
                        ? new LinkedHashMap<>() : new LinkedHashMap<>(tsSnap.resultsBySignature()),
                toolMessageByCallId,
                checkpoint.getId());
        if (tsSnap != null) {
            ctx.toolsAllowed = tsSnap.toolsAllowed();
            ctx.wrapUpInjected = tsSnap.wrapUpInjected();
            ctx.emptyRetried = tsSnap.emptyRetried();
            ctx.callRetried = tsSnap.callRetried();
        }
        return executeLoop(ctx, executedBatchCalls, pendingStartIndex, !pendingToolCalls.isEmpty(), emitter);
    }

    public TurnOutcome runTurn(String userId, ChatSession session, String content, List<String> parts,
                               String userMessageId, boolean mustRetrieve, SseEmitter emitter) {
        String sessionId = session.getId();
        boolean terminalToolMode = properties.isTerminalToolMode();
        LegacyGuidePipeline.Prepared prepared = legacyPipeline.prepare(userId, session, content, parts);
        legacyPipeline.logPrepared(prepared);

        // mustRetrieve 的提示侧放进动态背景（历史之后、当前用户之前），静态 system 保持逐字节稳定
        List<ChatMsg> messages = new ArrayList<>(
                contextBuilder.baseMessages(sessionId, prepared.request(), userMessageId, mustRetrieve,
                        terminalToolMode));
        AgentToolContext toolContext = new AgentToolContext(userId, sessionId, prepared.request());
        EvidenceBudget evidence = new EvidenceBudget(
                properties.getEvidenceTokenBudget(), properties.getParentContextTokenBudget());
        List<GuideService.AgentTraceNode> traces = new ArrayList<>();
        TurnState state = new TurnState(clock.getAsLong(), clock, 0L, "");
        LoopContext ctx = new LoopContext(
                userId, session, content, parts, userMessageId, mustRetrieve,
                terminalToolMode, prepared, messages, toolContext, evidence, traces, state,
                new LinkedHashMap<>(), new LinkedHashMap<>(), null);
        return executeLoop(ctx, List.of(), 0, false, emitter);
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

    public void run(String userId, ChatSession session, String content, List<String> parts,
                    String userMessageId, boolean mustRetrieve, SseEmitter emitter) {
        TurnOutcome outcome = runTurn(userId, session, content, parts, userMessageId, mustRetrieve, emitter);
        LAST_OUTCOME.set(outcome);
    }

    private TurnOutcome executeLoop(LoopContext ctx, List<ToolCall> initialBatchCalls, int initialBatchStart,
                                    boolean hasPendingTools, SseEmitter emitter) {
        String sessionId = ctx.session.getId();
        ActiveTurnRegistry.ActiveTurn activeTurn = activeTurnRegistry.register(sessionId, ctx.userId);
        ctx.activeTurnId = activeTurn.turnId();
        CancelToken cancelToken = activeTurn.cancelToken();
        try {
            return executeLoopWithToken(ctx, initialBatchCalls, initialBatchStart, hasPendingTools,
                    emitter, cancelToken);
        } finally {
            activeTurnRegistry.unregister(sessionId, activeTurn.turnId());
        }
    }

    private TurnOutcome executeLoopWithToken(LoopContext ctx, List<ToolCall> initialBatchCalls,
                                             int initialBatchStart, boolean hasPendingTools,
                                             SseEmitter emitter, CancelToken cancelToken) {
        String sessionId = ctx.session.getId();
        TurnState state = ctx.state;
        EvidenceBudget evidence = ctx.evidence;
        List<ChatMsg> messages = ctx.messages;

        send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "analyzing", null));
        log.info("agent {}开始（模式={}）：预算 工具≤{} 检索≤{} 往返≤{}｜证据 {} token｜软 {} ms 硬 {} ms",
                ctx.checkpointId == null ? "循环" : "断点恢复",
                ctx.terminalToolMode ? "terminal-tool" : "marker",
                properties.getMaxToolCalls(), properties.getMaxRetrievals(), properties.getMaxLlmRounds(),
                properties.getEvidenceTokenBudget(), properties.getTimeSoftMs(), properties.getTimeHardMs());

        if (hasPendingTools) {
            BatchOutcome pendingOutcome = executeToolBatch(
                    ctx, initialBatchCalls, initialBatchStart, emitter, cancelToken);
            if (pendingOutcome == BatchOutcome.PAUSED) {
                return TurnOutcome.PAUSED;
            }
            if (pendingOutcome == BatchOutcome.WRITE_TIMEOUT) {
                markCheckpointCompleted(ctx);
                return TurnOutcome.COMPLETED;
            }
            if (pendingOutcome == BatchOutcome.COMMITTED_CANCELLED) {
                markCheckpointCompleted(ctx);
                finishCommittedWrapUp("代挂已提交且收到暂停信号，直接交付挂号确认",
                        sessionId, state, emitter, state.totalVisible());
                return TurnOutcome.COMPLETED;
            }
            applyPostBatchBudgetCheck(ctx);
        }

        if (!isBlank(state.priorPartialReply) && !ctx.continuationPromptInjected) {
            ctx.continuationPromptInjected = true;
            messages.add(ChatMsg.user(buildContinuationInstruction(state.priorPartialReply, ctx.terminalToolMode)));
        }

        boolean hardTimedOut = false;
        ChatTurnResult finalResult = null;
        ToolCall finalTerminalCall = null;
        String streamedTerminalReply = "";
        boolean validAnswer = false;
        String invalidReason = null;

        while (true) {
            if (cancelToken.isCancelled()) {
                if (state.committedBooking != null) {
                    markCheckpointCompleted(ctx);
                    finishCommittedWrapUp("代挂已提交且收到暂停信号",
                            sessionId, state, emitter, state.totalVisible());
                    return TurnOutcome.COMPLETED;
                }
                CheckpointStage stage = pauseStage(state);
                saveCheckpointAndEmitPaused(ctx, stage, List.of(), List.of(), emitter);
                return TurnOutcome.PAUSED;
            }
            long elapsed = state.elapsed();
            if (elapsed >= properties.getTimeHardMs()) {
                hardTimedOut = true;
                invalidReason = "硬超时（" + elapsed + " ms）";
                log.warn("agent 硬超时（{} ms），终止循环", elapsed);
                break;
            }
            if (elapsed >= properties.getTimeSoftMs() && ctx.toolsAllowed) {
                ctx.toolsAllowed = false;
                ctx.wrapUpInjected = injectWrapUp(messages, ctx.wrapUpInjected, ctx.terminalToolMode);
                log.warn("agent 软超时（{} ms），下一次调用不再带只读工具并收尾", elapsed);
            }
            if (state.llmCalls >= properties.getMaxLlmRounds()) {
                invalidReason = "模型往返预算用尽（" + state.llmCalls + " 次）";
                log.warn("agent 模型往返预算用尽（{} 次）仍无终答", state.llmCalls);
                break;
            }
            // 最后一次模型往返不再带只读工具：无论模型想做什么，都必须给终答
            boolean allowTools = ctx.toolsAllowed && state.llmCalls < properties.getMaxLlmRounds() - 1;
            if (!allowTools) {
                ctx.wrapUpInjected = injectWrapUp(messages, ctx.wrapUpInjected, ctx.terminalToolMode);
            }
            if (state.llmCalls > 0) {
                send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "answering", null));
            }

            ModelCallOutcome outcome;
            try {
                outcome = callModel(messages, allowTools, ctx.terminalToolMode, emitter, sessionId, state, cancelToken);
            } catch (TurnPausedException paused) {
                if (state.committedBooking != null) {
                    markCheckpointCompleted(ctx);
                    finishCommittedWrapUp("代挂已提交但模型收尾期间收到暂停信号",
                            sessionId, state, emitter, state.totalVisible());
                    return TurnOutcome.COMPLETED;
                }
                CheckpointStage stage = pauseStage(state);
                saveCheckpointAndEmitPaused(ctx, stage, List.of(), List.of(), emitter);
                return TurnOutcome.PAUSED;
            } catch (RuntimeException e) {
                if (isDisconnect(e)) {
                    throw e;
                }
                // 失败的往返也计入预算：重试不是白送的
                state.llmCalls++;
                log.warn("agent 模型调用失败：{}｜已向用户输出={}｜本轮已执行工具={}｜已提交代挂={}",
                        e.getMessage(), state.deltaSent, state.executedToolCalls, state.committedBooking != null);
                if (state.committedBooking != null) {
                    markCheckpointCompleted(ctx);
                    finishCommittedWrapUp("代挂已提交但模型收尾调用异常：" + e.getMessage(),
                            sessionId, state, emitter, state.totalVisible());
                    return TurnOutcome.COMPLETED;
                }
                if (!state.deltaSent && state.executedToolCalls == 0) {
                    if (!ctx.callRetried) {
                        ctx.callRetried = true;
                        log.warn("模型调用失败且用户尚未看到内容、本轮未执行工具：重试 1 次");
                        continue;
                    }
                    if (state.elapsed() < properties.getTimeHardMs()) {
                        markCheckpointCompleted(ctx);
                        fallbackToLegacy("模型调用重试仍失败：" + e.getMessage(),
                                ctx.userId, ctx.session, ctx.content, ctx.parts, state, emitter, false);
                        return TurnOutcome.COMPLETED;
                    }
                }
                // 已输出内容或已执行工具：绝不重复生成，error + done
                markCheckpointCompleted(ctx);
                failAndFinish("服务暂时不可用，请稍后重试；您也可以重新描述一次症状。",
                        sessionId, state, emitter, false);
                return TurnOutcome.COMPLETED;
            }
            ChatTurnResult result = outcome.result();
            state.llmCalls++;
            if (result.usage() != null) {
                state.promptTokens = add(state.promptTokens, result.usage().promptTokens());
                state.completionTokens = add(state.completionTokens, result.usage().completionTokens());
                state.promptCacheHitTokens = add(state.promptCacheHitTokens, result.usage().promptCacheHitTokens());
            }

            // 终态工具模式下把 tool_calls 拆成「业务只读工具」与「终态提交工具」两类
            ToolCall terminalCall = null;
            List<ToolCall> readCalls = result.toolCalls();
            if (ctx.terminalToolMode && result.hasToolCalls()) {
                List<ToolCall> filtered = new ArrayList<>(result.toolCalls().size());
                for (ToolCall call : result.toolCalls()) {
                    if (terminalCall == null && TerminalTools.isTerminal(call.name())) {
                        terminalCall = call;
                    } else {
                        filtered.add(call);
                    }
                }
                readCalls = filtered;
            }

            if (state.elapsed() >= properties.getTimeHardMs()) {
                hardTimedOut = true;
                invalidReason = "硬超时（" + state.elapsed() + " ms）";
                if (terminalCall != null) {
                    finalResult = result;
                    finalTerminalCall = terminalCall;
                    streamedTerminalReply = outcome.streamedTerminalReply();
                    validAnswer = true;
                } else if (!result.hasToolCalls() && !isBlank(result.content())) {
                    // 终答已经拿到：即便越过硬超时也照常交付，不丢弃用户已经看到的内容
                    finalResult = result;
                    validAnswer = true;
                }
                log.warn("agent 硬超时（{} ms），终止循环", state.elapsed());
                break;
            }
            if (terminalCall != null && (readCalls.isEmpty() || state.deltaSent)) {
                finalResult = result;
                finalTerminalCall = terminalCall;
                streamedTerminalReply = outcome.streamedTerminalReply();
                validAnswer = true;
                break;
            }
            if (!result.hasToolCalls()) {
                if (isBlank(result.content())) {
                    if (state.committedBooking != null) {
                        invalidReason = "代挂已提交但模型收尾返回空内容";
                        log.warn("代挂已提交且模型返回空内容：禁止重试，直接走确定性收尾兜底");
                        break;
                    }
                    if (!ctx.emptyRetried) {
                        ctx.emptyRetried = true;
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
                // 已进入收尾轮仍请求只读工具：不再执行，也拿不到终答
                invalidReason = "收尾轮仍请求工具";
                log.warn("模型在收尾轮仍请求工具：不再执行，按无有效回答处理");
                break;
            }

            messages.add(ChatMsg.assistantToolCalls(readCalls));
            BatchOutcome batchOutcome = executeToolBatch(ctx, readCalls, 0, emitter, cancelToken);
            if (batchOutcome == BatchOutcome.PAUSED) {
                return TurnOutcome.PAUSED;
            }
            if (batchOutcome == BatchOutcome.WRITE_TIMEOUT) {
                markCheckpointCompleted(ctx);
                return TurnOutcome.COMPLETED;
            }
            if (batchOutcome == BatchOutcome.COMMITTED_CANCELLED) {
                markCheckpointCompleted(ctx);
                finishCommittedWrapUp("代挂已提交且收到暂停信号，直接交付挂号确认",
                        sessionId, state, emitter, state.totalVisible());
                return TurnOutcome.COMPLETED;
            }
            applyPostBatchBudgetCheck(ctx);
        }

        // —— 循环出口 ——
        markCheckpointCompleted(ctx);
        if (!validAnswer) {
            if (state.committedBooking != null) {
                finishCommittedWrapUp(invalidReason == null ? "代挂已提交但模型未产出有效收尾回复" : invalidReason,
                        sessionId, state, emitter, state.totalVisible());
                return TurnOutcome.COMPLETED;
            }
            // 预算/时间耗尽、空输出重试仍空、收尾轮仍要工具：用户没看到内容且未过硬超时才兜底
            if (!state.deltaSent && !hardTimedOut) {
                fallbackToLegacy(invalidReason == null ? "本轮未产生有效回答" : invalidReason,
                        ctx.userId, ctx.session, ctx.content, ctx.parts, state, emitter, false);
                return TurnOutcome.COMPLETED;
            }
            if (state.hasPriorPartial()) {
                plainAssistantAndDone(sessionId, state.totalVisible(), state, emitter, false,
                        "[checkpoint] 续跑未产出完整终答，将已下发正文作为普通助手消息收尾");
                return TurnOutcome.COMPLETED;
            }
            failAndFinish("本轮未能生成可用的导诊结果，请稍后重试；您也可以重新描述一次症状。",
                    sessionId, state, emitter, false);
            return TurnOutcome.COMPLETED;
        }

        RagAnswer answer;
        String finishRaw;
        if (finalTerminalCall != null) {
            RagAnswer.Verdict expected = TerminalTools.verdictOf(finalTerminalCall.name());
            String args = finalTerminalCall.arguments() == null ? "" : finalTerminalCall.arguments();
            answer = answerParser.parseTerminalTool(expected, args);
            finishRaw = finalTerminalCall.name() + ":" + args;
            if (answer.verdict() != RagAnswer.Verdict.UNKNOWN) {
                // 非流式桩或模型未触发 onToolArgDelta 时，补发 RECOMMEND 正文气泡，避免卡片前无解释正文
                if (!state.segmentDeltaSent && answer.verdict() == RagAnswer.Verdict.RECOMMEND
                        && answer.reply() != null && !answer.reply().isBlank()) {
                    String toEmit = state.hasPriorPartial()
                            ? trimOverlapOnly(state.priorPartialReply, answer.reply())
                            : answer.reply();
                    emitVisible(emitter, sessionId, toEmit, state);
                }
            } else {
                // 终态工具参数畸形/截断：把已流式推出的正文交回下方 JSON Mode 补判与无错降级安全网
                String visibleFallback = answer.reply() != null && !answer.reply().isBlank()
                        ? answer.reply() : streamedTerminalReply;
                answer = RagAnswer.unknown(visibleFallback == null ? "" : visibleFallback);
            }
        } else {
            String finalContent = finalResult.content() == null ? "" : finalResult.content();
            answer = answerParser.parse(finalContent);
            finishRaw = finalContent;
        }
        if (state.hasPriorPartial()) {
            answer = withReply(answer, mergeReplies(state.priorPartialReply, answer.reply()));
        }
        if (answer.verdict() == RagAnswer.Verdict.UNKNOWN) {
            String reply = answer.reply() == null ? "" : answer.reply();
            if (state.committedBooking != null) {
                finishCommittedWrapUp("代挂已提交但模型收尾输出不可解析", sessionId, state, emitter, reply);
                return TurnOutcome.COMPLETED;
            }
            // 有可见正文才值得补判：模型已经对患者说完一段话，只是漏了协议尾巴。
            // 硬超时已触发的轮次不再补判——正文照常交付，但绝不为此再起一次阻塞调用。
            if (!reply.isBlank()) {
                if (hardTimedOut) {
                    log.warn("[repair] 硬超时后跳过后台补判，直接降级普通助手消息");
                } else {
                    RepairOutcome repaired = repairVerdict(messages, reply, state);
                    if (repaired != null) {
                        log.warn("[repair] agent 终答漏写协议，后台 JSON Mode 补判恢复：verdict={}｜原正文 {} 字",
                                repaired.answer().verdict(), reply.length());
                        answer = repaired.answer();
                        finishRaw = repaired.rawOutput();
                    }
                }
            }
            if (answer.verdict() == RagAnswer.Verdict.UNKNOWN) {
                // 极端兜底：补判失败 / 仍不可解析。正文已经展示给患者，绝不弹 error 红框：
                // 当普通助手消息落库并正常结束（不占追问轮次、不出结论卡）。
                if (reply.isBlank()) {
                    // 没有可见正文可落库：维持既有「无有效回答」矩阵（用户未看到内容时仍可降级旧链路）
                    if (!state.deltaSent) {
                        fallbackToLegacy("模型未按协议返回可见正文", ctx.userId, ctx.session, ctx.content, ctx.parts,
                                state, emitter, false);
                        return TurnOutcome.COMPLETED;
                    }
                    failAndFinish("本轮未能生成可用的导诊结果，请稍后重试；您也可以重新描述一次症状。",
                            sessionId, state, emitter, false);
                    return TurnOutcome.COMPLETED;
                }
                plainAssistantAndDone(sessionId, reply, state, emitter, false,
                        "[repair] 补判失败/跳过，已降级为普通助手消息（不占追问轮次、不出结论卡、不发 error）");
                return TurnOutcome.COMPLETED;
            }
        }

        // 防线 3：代挂已提交后豁免全部零检索出口硬闸（RECOMMEND / forceConclusion / mustRetrieve），
        // 严禁降级旧链路；不论模型终答声明何种 verdict，一律按普通助手消息（MessageRole.AI）收尾：
        // ① 避免把代挂确认气泡标成面向知识库复述的「导诊助手 · 资料」（MessageRole.INFO）；
        // ② 绝不在已关闭会话上再创建第二条 GuideRecord。
        if (state.committedBooking != null) {
            if (isBlank(answer.reply())) {
                finishCommittedWrapUp("代挂已提交但模型终答正文为空", sessionId, state, emitter, null);
                return TurnOutcome.COMPLETED;
            }
            if (!state.deltaSent) {
                emitVisible(emitter, sessionId, answer.reply(), state);
            }
            boolean abnormalVerdict = answer.verdict() != RagAnswer.Verdict.INFO;
            if (!abnormalVerdict) {
                log.info("agent 循环结束（代挂收尾）：往返 {}｜工具 {}｜检索 {}｜token {}/{}（缓存命中 {}）｜总耗时 {} ms｜判定=AI",
                        state.llmCalls, state.toolCalls, state.retrievals,
                        state.promptTokens, state.completionTokens, state.promptCacheHitTokens,
                        state.totalActiveMs());
            }
            String reason = abnormalVerdict
                    ? "[booking] 代挂已提交，忽略终答判定 " + answer.verdict()
                            + " 并按普通回复收尾（不再生成第二条导诊记录）"
                    : "[booking] 代挂已提交，按普通助手消息收尾";
            plainAssistantAndDone(sessionId, answer.reply(), state, emitter, true, reason, abnormalVerdict);
            return TurnOutcome.COMPLETED;
        }

        // 出口硬闸（工单 03）：检索是结论卡的地基，不能只看入口术语白名单。
        // 这里用**本轮最终判定**（可能来自补判恢复）而非 mustRetrieve 做判据。
        boolean zeroRetrieval = state.retrievals == 0;

        // 硬闸①：只要最终判定是 RECOMMEND，本轮检索次数为 0 就一律拦截——不论 mustRetrieve 真假。
        if (answer.verdict() == RagAnswer.Verdict.RECOMMEND && zeroRetrieval) {
            log.warn("[guard] 推荐结论未经知识库检索（retrievals=0），拦截：已向用户输出={}", state.deltaSent);
            guardZeroRetrievalConclusion(ctx.userId, ctx.session, ctx.content, ctx.parts, ctx.prepared,
                    ctx.toolContext, answer, finishRaw, ctx.traces, state, emitter, "推荐结论未经知识库检索", true);
            return TurnOutcome.COMPLETED;
        }

        // 硬闸②：追问满上限（forceConclusion）且本轮未检索时，即使模型返回 ASK，也不能直接
        // 走零检索兜底——saveConclusion 在无证据时会回落「第一个启用科室」，那正是要收口的缺口。
        if (ctx.prepared.forceConclusion() && zeroRetrieval) {
            log.warn("[guard] 强制结论轮未检索（retrievals=0，verdict={}），先强制检索", answer.verdict());
            guardZeroRetrievalConclusion(ctx.userId, ctx.session, ctx.content, ctx.parts, ctx.prepared,
                    ctx.toolContext, answer, finishRaw, ctx.traces, state, emitter, "强制结论前未检索", false);
            return TurnOutcome.COMPLETED;
        }

        // 保留的安全下限：mustRetrieve 且最终判定为 INFO（非 ASK）却一次检索都没调。
        // RECOMMEND 已被硬闸①接管，这里只兜资料回答/其他非追问判定；
        // 已向患者下发正文时绝不弹 error 红框，降级普通助手消息 + done。
        if (ctx.mustRetrieve && zeroRetrieval && answer.verdict() != RagAnswer.Verdict.ASK) {
            log.warn("[mustRetrieve] 医疗/症状类问题未调用 rag_search 且最终判定={}（违规）", answer.verdict());
            if (!state.deltaSent) {
                fallbackToLegacy("必须检索却未检索", ctx.userId, ctx.session, ctx.content, ctx.parts,
                        state, emitter, true);
                return TurnOutcome.COMPLETED;
            }
            finishAsPlainMessage(sessionId, answer, state, emitter, true,
                    "[mustRetrieve] 医疗/症状类问题未检索但正文已展示，已降级为普通助手消息（不发 error）");
            return TurnOutcome.COMPLETED;
        }

        sendMeta(emitter, sessionId, state, false, true);
        String memoryText = promptBuilder.memoryBlock(ctx.prepared.request(), evidence.memoryHits());
        RagContext conclusionContext = evidence.toContext(ctx.content, memoryText,
                ctx.prepared.request().memoryThreshold());
        log.info("agent 循环结束：往返 {}｜工具 {}｜检索 {}｜证据 {} 条{}｜token {}/{}（缓存命中 {}）｜总耗时 {} ms｜判定={}",
                state.llmCalls, state.toolCalls, state.retrievals, evidence.entries().size(),
                evidence.isTruncated() ? "（已截断）" : "", state.promptTokens, state.completionTokens,
                state.promptCacheHitTokens, state.totalActiveMs(), answer.verdict());
        legacyPipeline.finish(ctx.session, conclusionContext, finishRaw, answer,
                legacyPipeline.snapshot(ctx.prepared), ctx.prepared.forceConclusion(), true, ctx.traces,
                evidence.isTruncated() ? evidence.alertChunks() : null, emitter);
        return TurnOutcome.COMPLETED;
    }

    /** 执行一个批次的工具调用（支持从断点位置续跑与中途取消拦截） */
    private BatchOutcome executeToolBatch(LoopContext ctx, List<ToolCall> fullBatchCalls, int startIndex,
                                          SseEmitter emitter, CancelToken cancelToken) {
        String sessionId = ctx.session.getId();
        TurnState state = ctx.state;
        EvidenceBudget evidence = ctx.evidence;

        for (int i = startIndex; i < fullBatchCalls.size(); i++) {
            if (cancelToken.isCancelled()) {
                if (state.committedBooking != null) {
                    return BatchOutcome.COMMITTED_CANCELLED;
                }
                List<ToolCall> pending = new ArrayList<>(fullBatchCalls.subList(i, fullBatchCalls.size()));
                saveCheckpointAndEmitPaused(ctx, CheckpointStage.TOOL_RUNNING, pending, fullBatchCalls, emitter);
                return BatchOutcome.PAUSED;
            }

            ToolCall call = fullBatchCalls.get(i);
            boolean isRag = RagSearchTool.NAME.equals(call.name());
            boolean isRegister = RegisterDeptTool.NAME.equals(call.name());
            String signature = signature(call);
            ctx.consecutiveIdentical = signature.equals(ctx.previousSignature) ? ctx.consecutiveIdentical + 1 : 1;
            ctx.previousSignature = signature;

            // 防线 2+3：本轮已提交代挂后若模型再次发出 register_dept（含同批多调用不同参数），
            // 直接短路返回幂等成功结果，绝不二次写库，也不重复下发代挂卡 payload。
            if (isRegister && state.committedBooking != null) {
                state.toolCalls++;
                state.seq++;
                String idempotentJson = idempotentBookingJson(state.committedBooking);
                ChatToolTrace trace = traceService.record(sessionId, ctx.userMessageId, state.seq, call.id(),
                        call.name(), call.arguments(), idempotentJson, ToolTraceStatus.OK, null, 0);
                ctx.traces.add(traceNode(state.seq, call.name(), ToolTraceStatus.OK, 0, trace));
                ctx.messages.add(ChatMsg.tool(call.id(), idempotentJson));
                ctx.toolMessageByCallId.put(call.id(), idempotentJson);
                send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "tool", call.name()));
                send(emitter, SseEvents.TOOL_CALL, new SseEvents.ToolCallEvent(sessionId, call.id(), call.name()));
                send(emitter, SseEvents.TOOL_RESULT,
                        new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), true, 0));
                log.warn("[tool={}] 本轮已完成代挂，跳过重复执行并返回幂等结果（未重复写库）", call.name());
                continue;
            }

            // 证据预算已截断 / 收尾阶段 / 工具或检索次数用尽：不再执行
            boolean canExecute = ctx.toolsAllowed
                    && !evidence.isTruncated()
                    && state.toolCalls < properties.getMaxToolCalls()
                    && (!isRag || state.retrievals < properties.getMaxRetrievals());
            if (!canExecute) {
                state.seq++;
                String reason = refusalReason(ctx.toolsAllowed, evidence, isRag, state);
                String budgetJson = errorJson(reason + "：" + call.name());
                ChatToolTrace trace = traceService.record(sessionId, ctx.userMessageId, state.seq, call.id(),
                        call.name(), call.arguments(), budgetJson, ToolTraceStatus.BUDGET, reason, 0);
                ctx.traces.add(traceNode(state.seq, call.name(), ToolTraceStatus.BUDGET, 0, trace));
                ctx.messages.add(ChatMsg.tool(call.id(), budgetJson));
                ctx.toolMessageByCallId.put(call.id(), budgetJson);
                send(emitter, SseEvents.TOOL_RESULT,
                        new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), false, 0));
                ctx.toolsAllowed = false;
                log.info("[tool={}] 工具未执行：{}｜工具 {} 次｜检索 {} 次",
                        call.name(), reason, state.toolCalls, state.retrievals);
                continue;
            }

            // 防线 4 + 暂停红线：未执行的 register_dept 遇到取消信号坚决拦截；未取消再检查剩余硬超时余量
            if (isRegister) {
                if (cancelToken.isCancelled()) {
                    List<ToolCall> pending = new ArrayList<>(fullBatchCalls.subList(i, fullBatchCalls.size()));
                    saveCheckpointAndEmitPaused(ctx, CheckpointStage.TOOL_RUNNING, pending, fullBatchCalls, emitter);
                    return BatchOutcome.PAUSED;
                }
                long remainingMs = properties.getTimeHardMs() - state.elapsed();
                if (remainingMs < properties.getWriteToolMinRemainingMs()) {
                    state.seq++;
                    String reason = "硬超时余量不足（剩余 " + remainingMs + " ms < "
                            + properties.getWriteToolMinRemainingMs() + " ms），拒绝执行写工具";
                    String budgetJson = errorJson(reason);
                    ChatToolTrace trace = traceService.record(sessionId, ctx.userMessageId, state.seq, call.id(),
                            call.name(), call.arguments(), budgetJson, ToolTraceStatus.BUDGET, reason, 0);
                    ctx.traces.add(traceNode(state.seq, call.name(), ToolTraceStatus.BUDGET, 0, trace));
                    send(emitter, SseEvents.TOOL_RESULT,
                            new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), false, 0));
                    log.warn("[tool={}] {}，直接短路下发超时提示（不写库、不降级旧链路）", call.name(), reason);
                    emitVisible(emitter, sessionId, WRITE_TOOL_TIMEOUT_REPLY, state);
                    sendMeta(emitter, sessionId, state, false, false);
                    turnSupport.saveMessage(sessionId, MessageRole.AI, WRITE_TOOL_TIMEOUT_REPLY);
                    send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
                    return BatchOutcome.WRITE_TIMEOUT;
                }
            }

            String previousResult = ctx.resultsBySignature.get(signature);
            if (previousResult != null) {
                state.toolCalls++;
                state.seq++;
                String duplicateJson = duplicateJson(previousResult);
                ChatToolTrace trace = traceService.record(sessionId, ctx.userMessageId, state.seq, call.id(),
                        call.name(), call.arguments(), duplicateJson, ToolTraceStatus.OK, null, 0);
                ctx.traces.add(traceNode(state.seq, call.name(), ToolTraceStatus.OK, 0, trace));
                ctx.messages.add(ChatMsg.tool(call.id(), duplicateJson));
                ctx.toolMessageByCallId.put(call.id(), duplicateJson);
                send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "tool", call.name()));
                send(emitter, SseEvents.TOOL_CALL, new SseEvents.ToolCallEvent(sessionId, call.id(), call.name()));
                send(emitter, SseEvents.TOOL_RESULT,
                        new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), true, 0));
                log.warn("[tool={}] 重复相同调用（连续 {} 次），返回上次结果，未重复执行",
                        call.name(), ctx.consecutiveIdentical);
                if (ctx.consecutiveIdentical >= MAX_IDENTICAL_CALLS) {
                    ctx.toolsAllowed = false;
                    ctx.wrapUpInjected = injectWrapUp(ctx.messages, ctx.wrapUpInjected, ctx.terminalToolMode);
                    log.warn("[tool={}] 连续 {} 次相同调用，强制收尾（下一次调用不再带只读工具）",
                            call.name(), ctx.consecutiveIdentical);
                }
                continue;
            }

            send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "tool", call.name()));
            send(emitter, SseEvents.TOOL_CALL, new SseEvents.ToolCallEvent(sessionId, call.id(), call.name()));
            TimedToolExecution execution = execute(ctx.toolContext, call);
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
                fullResultJson = fullRagResultJson(execution.result().ragSearch());
                EvidenceBudget.CallView view = evidence.add(execution.result().ragSearch());
                truncated = view.truncated();
                toolMessageJson = callViewJson(view);
            } else if (execution.result().ok()) {
                fullResultJson = execution.result().resultJson();
                toolMessageJson = fullResultJson;
            } else {
                String structuredError = execution.result().resultJson();
                fullResultJson = (structuredError != null && !structuredError.isBlank())
                        ? structuredError : errorJson(execution.result().errorMessage());
                toolMessageJson = fullResultJson;
            }
            ctx.resultsBySignature.put(signature, toolMessageJson);
            if (isRegister && execution.result().ok()) {
                CommittedBooking parsedBooking = parseCommittedBooking(fullResultJson);
                if (parsedBooking != null) {
                    state.committedBooking = parsedBooking;
                }
            }

            state.seq++;
            ToolTraceStatus status = execution.result().ok() ? ToolTraceStatus.OK : ToolTraceStatus.ERROR;
            ChatToolTrace trace = traceService.record(sessionId, ctx.userMessageId, state.seq, call.id(),
                    call.name(), call.arguments(), fullResultJson, status,
                    execution.result().ok() ? null : execution.result().errorMessage(), latency);
            ctx.traces.add(traceNode(state.seq, call.name(), status, latency, trace));
            ctx.messages.add(ChatMsg.tool(call.id(), toolMessageJson));
            ctx.toolMessageByCallId.put(call.id(), toolMessageJson);
            Object toolPayload = execution.result().ok()
                    ? extractToolPayload(call.name(), fullResultJson) : null;
            send(emitter, SseEvents.TOOL_RESULT,
                    toolPayload == null
                            ? new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(),
                                    execution.result().ok(), latency)
                            : new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(),
                                    true, latency, toolPayload));
            log.info("[tool={}] 完成：ok={}｜耗时 {} ms｜已纳入证据 {} 条｜截断={}｜本工具调用 {} / 检索 {}",
                    call.name(), execution.result().ok(), latency, evidence.entries().size(),
                    truncated, state.toolCalls, state.retrievals);

            if (!execution.result().ok()) {
                log.warn("[tool={}] 错误结果已回给模型：{}", call.name(), execution.result().errorMessage());
            }
            if (truncated) {
                ctx.toolsAllowed = false;
            }
            if (cancelToken.isCancelled()) {
                if (state.committedBooking != null) {
                    return BatchOutcome.COMMITTED_CANCELLED;
                }
                if (i + 1 < fullBatchCalls.size()) {
                    List<ToolCall> pending = new ArrayList<>(fullBatchCalls.subList(i + 1, fullBatchCalls.size()));
                    saveCheckpointAndEmitPaused(ctx, CheckpointStage.TOOL_RUNNING, pending, fullBatchCalls, emitter);
                    return BatchOutcome.PAUSED;
                }
            }
        }
        return BatchOutcome.DONE;
    }

    private void applyPostBatchBudgetCheck(LoopContext ctx) {
        long elapsedAfter = ctx.state.elapsed();
        if (ctx.state.toolCalls >= properties.getMaxToolCalls()
                || ctx.state.retrievals >= properties.getMaxRetrievals()
                || ctx.evidence.isTruncated()
                || elapsedAfter >= properties.getTimeSoftMs()) {
            ctx.toolsAllowed = false;
            ctx.wrapUpInjected = injectWrapUp(ctx.messages, ctx.wrapUpInjected, ctx.terminalToolMode);
        }
    }

    private CheckpointStage pauseStage(TurnState state) {
        return (state.deltaSent || !isBlank(state.priorPartialReply))
                ? CheckpointStage.STREAMING_OUTPUT
                : CheckpointStage.BEFORE_LLM;
    }

    private void saveCheckpointAndEmitPaused(LoopContext ctx, CheckpointStage stage,
                                             List<ToolCall> pendingToolCalls,
                                             List<ToolCall> executedBatchCalls,
                                             SseEmitter emitter) {
        String sessionId = ctx.session.getId();
        String partialReply = ctx.state.totalVisible();
        String cpId;
        if (checkpointService != null) {
            ChatCheckpoint cp = new ChatCheckpoint();
            cp.setId(ctx.checkpointId);
            cp.setSessionId(sessionId);
            cp.setUserId(ctx.userId);
            cp.setUserMessageId(ctx.userMessageId == null ? "" : ctx.userMessageId);
            cp.setStage(stage);
            cp.setPartsJson(checkpointService.writeParts(ctx.parts));
            cp.setMustRetrieve(ctx.mustRetrieve ? 1 : 0);
            cp.setTerminalToolMode(ctx.terminalToolMode ? 1 : 0);
            cp.setPartialReply(partialReply);
            cp.setPendingToolCallsJson(checkpointService.writeToolCalls(pendingToolCalls));
            cp.setExecutedBatchCallsJson(checkpointService.writeToolCalls(executedBatchCalls));
            cp.setEvidenceStateJson(checkpointService.writeEvidence(ctx.evidence.snapshot()));
            cp.setTurnStateJson(checkpointService.writeTurnState(new CheckpointService.TurnStateSnapshot(
                    ctx.state.llmCalls, ctx.state.toolCalls, ctx.state.executedToolCalls,
                    ctx.state.retrievals, ctx.state.seq, ctx.state.promptTokens,
                    ctx.state.completionTokens, ctx.state.promptCacheHitTokens,
                    ctx.toolsAllowed, ctx.wrapUpInjected, ctx.emptyRetried, ctx.callRetried,
                    Map.copyOf(ctx.resultsBySignature), ctx.state.totalActiveMs(),
                    Map.copyOf(ctx.toolMessageByCallId))));
            ChatCheckpoint saved = checkpointService.saveOrUpdatePaused(cp);
            cpId = saved.getId();
            ctx.checkpointId = cpId;
        } else {
            cpId = ctx.checkpointId != null ? ctx.checkpointId : IdWorker.getIdStr();
        }
        // 先释放活动轮次占位再下发 paused 事件，避免客户端收到事件后秒点「继续回答」撞上旧轮次的 CHAT_TURN_BUSY
        if (ctx.activeTurnId != null) {
            activeTurnRegistry.unregister(sessionId, ctx.activeTurnId);
        }
        try {
            send(emitter, SseEvents.PAUSED, new SseEvents.PausedEvent(
                    sessionId, cpId, stage.getCode(), partialReply, true));
        } catch (BizException e) {
            if (!isDisconnect(e)) {
                throw e;
            }
            log.info("断点已持久化但客户端已先一步断开 SSE：sessionId={} checkpointId={}", sessionId, cpId);
        }
        log.info("agent 已暂停落库：sessionId={} checkpointId={} stage={} 已输出 {} 字 待跑工具 {} 个",
                sessionId, cpId, stage.getCode(), partialReply.length(),
                pendingToolCalls == null ? 0 : pendingToolCalls.size());
    }

    private void markCheckpointCompleted(LoopContext ctx) {
        if (checkpointService != null && ctx.checkpointId != null) {
            checkpointService.markCompleted(ctx.checkpointId, ctx.session.getId());
        }
    }

    private String buildContinuationInstruction(String priorPartialReply, boolean terminalToolMode) {
        String tailHint = terminalToolMode
                ? "并调用对应的终态工具（ask_followup / answer_info / submit_recommendation）提交完整结构化结果"
                  + "（终态工具的 reply 字段只写续写部分即可，不要重复前半段）。"
                : "并在结尾按规定输出结论分隔符与 JSON 对象。";
        return "【断点续写指令】上一轮回答在输出中途被患者暂停，以下前半段内容已展示给患者。"
                + "请不要重复已输出的前半段内容，直接从断点处自然衔接续写剩余内容，" + tailHint
                + "\n【已展示给患者的前半段】\n" + priorPartialReply;
    }

    /**
     * 后台静默补判：模型终答有正文但漏写协议时，用一次**非流式 JSON Mode** 调用
     * 只补回 verdict 与结构化结论；**不向用户下发任何 delta**。
     *
     * <p>补判 token 计入本轮 meta。返回 {@code null} 表示调用失败或结果仍不可解析，
     * 由调用方降级为普通助手消息（绝不向前端发 error）。
     */
    private RepairOutcome repairVerdict(List<ChatMsg> messages, String visibleReply, TurnState state) {
        List<ChatMsg> repairMessages = new ArrayList<>(messages);
        repairMessages.add(ChatMsg.assistant(visibleReply));
        repairMessages.add(ChatMsg.user(repairInstruction));
        ChatTurnResult repair;
        state.llmCalls++;
        try {
            repair = chatModel.chatJson(repairMessages);
        } catch (RuntimeException e) {
            if (isDisconnect(e)) {
                throw e;
            }
            log.warn("[repair] 后台 JSON Mode 补判调用失败：{}", e.getMessage());
            return null;
        }
        if (repair.usage() != null) {
            state.promptTokens = add(state.promptTokens, repair.usage().promptTokens());
            state.completionTokens = add(state.completionTokens, repair.usage().completionTokens());
            state.promptCacheHitTokens = add(state.promptCacheHitTokens, repair.usage().promptCacheHitTokens());
        }
        String json = repair.content();
        if (isBlank(json)) {
            log.warn("[repair] 后台 JSON Mode 补判返回空内容");
            return null;
        }
        // 与原可见正文拼合后交给同一解析器，恢复出的判定走既有 finish 分流（与正常轮逐字同构）
        String combined = visibleReply + "\n" + AnswerParser.MARKER + "\n" + json;
        RagAnswer recovered = answerParser.parse(combined);
        if (recovered.verdict() == RagAnswer.Verdict.UNKNOWN) {
            log.warn("[repair] 后台补判结果仍不可解析：{}", ChatText.abbreviate(json, 120));
            return null;
        }
        return new RepairOutcome(recovered, combined);
    }

    /**
     * 出口硬闸的强制检索：复用 {@code rag_search} 工具的既有检索路径（RagService.retrieve），
     * **不向前端重发任何 delta**，只为结论卡补一份真实证据。
     *
     * <p>计入本轮 {@code retrievals}（meta 如实反映补检发生过），但**不**计入模型工具调用次数、
     * 不写工具轨迹——它不是模型发起的工具动作，而是系统的出口兜底。
     *
     * @return 有片段的检索结果；工具缺失 / 调用失败 / 零命中时返回 {@code null}
     */
    private RagContext forceRetrieve(String content, AgentToolContext toolContext, TurnState state) {
        AgentTool ragTool = toolRegistry.find(RagSearchTool.NAME);
        if (ragTool == null) {
            log.warn("[guard] 强制检索失败：工具注册表缺少 {}", RagSearchTool.NAME);
            return null;
        }
        String arguments;
        try {
            ObjectNode args = objectMapper.createObjectNode();
            args.put("query", content);
            arguments = args.toString();
        } catch (RuntimeException e) {
            log.warn("[guard] 强制检索参数构造失败：{}", e.getMessage());
            return null;
        }
        state.retrievals++;
        TimedToolExecution execution = execute(toolContext,
                new ToolCall("guard-" + (state.seq + 1), RagSearchTool.NAME, arguments));
        ToolExecution result = execution.result();
        if (!result.ok() || result.ragSearch() == null) {
            log.warn("[guard] 强制检索未成功：{}", result.errorMessage());
            return null;
        }
        RagContext context = forcedContext(result.ragSearch());
        if (context == null) {
            log.warn("[guard] 强制检索零命中：query={}", ChatText.abbreviate(content, 60));
            return null;
        }
        log.info("[guard] 强制检索完成：命中 {} 条，耗时 {} ms", context.chunks().size(),
                execution.latencyMs());
        return context;
    }

    /**
     * 强制检索的上下文：优先用工具返回的原始 {@link RagContext}；若适配层只回结构化 hits
     * （raw 为空），按 hits 重建——保证结论卡兜底科室始终来自**真实命中片段**，不回落默认科室。
     */
    private RagContext forcedContext(RagSearchResult result) {
        if (result.raw() != null && !result.raw().isEmpty()) {
            return result.raw();
        }
        List<ChunkHit> chunks = new ArrayList<>();
        for (RagSearchResult.RagHit hit : result.hits()) {
            chunks.add(new ChunkHit(hit.chunkId(), hit.deptId(), hit.title(), hit.content(), hit.score()));
        }
        if (chunks.isEmpty()) {
            return null;
        }
        return new RagContext(result.query(), result.query(), chunks, 0, 0);
    }

    /** 硬闸强制检索后出结论：meta 一次、结论分流复用旧链路（forceConclusion 时强制出卡）。 */
    private void finishWithContext(ChatSession session, LegacyGuidePipeline.Prepared prepared,
                                   RagAnswer answer, String finishRaw, RagContext conclusionContext,
                                   List<GuideService.AgentTraceNode> traces, SseEmitter emitter,
                                   TurnState state) {
        sendMeta(emitter, session.getId(), state, false, true);
        log.info("agent 循环结束（出口硬闸强制检索）：往返 {}｜工具 {}｜检索 {}｜证据 {} 条｜判定={}",
                state.llmCalls, state.toolCalls, state.retrievals, conclusionContext.chunks().size(),
                answer.verdict());
        legacyPipeline.finish(session, conclusionContext, finishRaw, answer,
                legacyPipeline.snapshot(prepared), prepared.forceConclusion(), true, traces, emitter);
    }

    /**
     * 出口硬闸的共用收敛（硬闸①②）：检索是结论卡的地基。
     *
     * <p>未下发 delta：降级旧链路强制检索；已下发 delta：后台补检一次，拿到片段再出卡。
     * 补检零命中，或（HC① 要求时）命中片段完全不支撑模型推荐的科室，都降级普通 AI 消息 + done，
     * **绝不产出零检索 / 无依据推荐卡**。
     *
     * @param requireGroundedDept true 时要求推荐科室至少被一条强制命中片段支撑（RECOMMEND 硬闸）
     */
    private void guardZeroRetrievalConclusion(String userId, ChatSession session, String content,
                                              List<String> parts, LegacyGuidePipeline.Prepared prepared,
                                              AgentToolContext toolContext, RagAnswer answer,
                                              String finishRaw,
                                              List<GuideService.AgentTraceNode> traces,
                                              TurnState state, SseEmitter emitter,
                                              String fallbackReason, boolean requireGroundedDept) {
        if (!state.deltaSent) {
            fallbackToLegacy(fallbackReason, userId, session, content, parts, state, emitter, true);
            return;
        }
        RagContext forced = forceRetrieve(content, toolContext, state);
        if (forced == null) {
            finishAsPlainMessage(session.getId(), answer, state, emitter, true,
                    "[guard] 强制检索未获得可用证据，已降级为普通助手消息（不产出零检索推荐卡）");
            return;
        }
        if (requireGroundedDept && !recommendedDeptGrounded(answer, prepared.request().deptOptions(), forced)) {
            log.warn("[guard] 强制检索片段不支撑推荐科室「{}」，不出无依据推荐卡",
                    recommendedDept(answer));
            finishAsPlainMessage(session.getId(), answer, state, emitter, true,
                    "[guard] 强制检索未命中推荐科室的证据，已降级为普通助手消息（不产出无依据推荐卡）");
            return;
        }
        finishWithContext(session, prepared, answer, finishRaw, forced, traces, emitter, state);
    }

    /** 推荐科室（Top3 归一化后的首位；结论主体）。 */
    private String recommendedDept(RagAnswer answer) {
        if (answer.top3() == null || answer.top3().isEmpty()) {
            return null;
        }
        return answer.top3().get(0).dept();
    }

    /**
     * 推荐科室是否被强制检索命中片段支撑：科室名 → 候选科室 id（chat 层唯一来源），
     * 再看命中片段的 {@code deptId} 是否包含它。映射不到或一条都不匹配都算未支撑。
     */
    private boolean recommendedDeptGrounded(RagAnswer answer, List<DeptOption> options,
                                            RagContext forced) {
        String deptName = recommendedDept(answer);
        if (deptName == null || deptName.isBlank()) {
            return false;
        }
        String deptId = options.stream()
                .filter(option -> deptName.equals(option.name()))
                .map(DeptOption::id)
                .findFirst()
                .orElse(null);
        if (deptId == null) {
            return false;
        }
        return forced.chunks().stream().anyMatch(chunk -> deptId.equals(chunk.deptId()));
    }

    /**
     * 硬闸补检仍拿不到可用证据时的安全收敛：正文已经展示给患者，绝不弹 error、也绝不出零检索卡，
     * 只把正文落成普通助手消息并结束本轮（不占追问轮次、不动会话状态）。
     */
    private void finishAsPlainMessage(String sessionId, RagAnswer answer, TurnState state,
                                      SseEmitter emitter, boolean parseOk, String reason) {
        String reply = answer.reply() == null ? "" : answer.reply();
        plainAssistantAndDone(sessionId, reply, state, emitter, parseOk, reason);
    }

    /** 普通 AI 消息落库 + meta + done 的唯一出口；正文为空时才走不可降级的失败出口。 */
    private void plainAssistantAndDone(String sessionId, String reply, TurnState state,
                                       SseEmitter emitter, boolean parseOk, String reason) {
        plainAssistantAndDone(sessionId, reply, state, emitter, parseOk, reason, true);
    }

    private void plainAssistantAndDone(String sessionId, String reply, TurnState state,
                                       SseEmitter emitter, boolean parseOk, String reason, boolean warn) {
        if (reply == null || reply.isBlank()) {
            failAndFinish("本轮未能生成可用的导诊结果，请稍后重试；您也可以重新描述一次症状。",
                    sessionId, state, emitter, parseOk);
            return;
        }
        sendMeta(emitter, sessionId, state, false, parseOk);
        turnSupport.saveMessage(sessionId, MessageRole.AI, reply);
        send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
        if (warn) {
            log.warn("{}：{} 字", reason, reply.length());
        } else {
            log.info("{}：{} 字", reason, reply.length());
        }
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

    /**
     * 防线 3 确定性收尾兜底：代挂已提交后若模型超时、报错或返回空/不可解析输出，
     * 严禁重试、严禁降级旧链路、绝不发 {@code error}，直接由已落库的代挂事实拼装确定性收尾文案
     * （含已挂科室、位置、支持修改 1 次提示及原卡全部硬警报原文），发 {@code delta + meta(fallback=false) + done(false)} 并落库。
     */
    private void finishCommittedWrapUp(String reason, String sessionId, TurnState state,
                                       SseEmitter emitter, String partialReply) {
        String wrapUp = buildCommittedWrapUp(state.committedBooking);
        String persisted;
        if (state.deltaSent) {
            emitVisible(emitter, sessionId, "\n\n" + wrapUp, state);
            persisted = isBlank(partialReply) ? wrapUp : partialReply.stripTrailing() + "\n\n" + wrapUp;
        } else {
            emitVisible(emitter, sessionId, wrapUp, state);
            persisted = wrapUp;
        }
        sendMeta(emitter, sessionId, state, false, false);
        turnSupport.saveMessage(sessionId, MessageRole.AI, persisted);
        send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
        log.warn("[booking-wrapup] {}：已下发确定性收尾文案（{} 字，不重试、不降级旧链路、不发 error）",
                reason, wrapUp.length());
    }

    /** 根据已提交代挂事实拼装确定性收尾文案（科室、位置、可改 1 次提示与硬警报原文） */
    private String buildCommittedWrapUp(CommittedBooking booking) {
        StringBuilder sb = new StringBuilder();
        sb.append("已为您完成挂号：").append(booking.deptName());
        if (!isBlank(booking.location())) {
            sb.append("（").append(booking.location()).append("）");
        }
        sb.append("。本次为对话内代挂，如需调整，可在『修改科室』中自行修改 1 次科室。");
        if (booking.alerts() != null && !booking.alerts().isEmpty()) {
            sb.append("\n重要安全提醒（请就诊时务必告知医生）：");
            for (String alert : booking.alerts()) {
                if (!isBlank(alert)) {
                    sb.append("\n- ").append(alert.trim());
                }
            }
        }
        return sb.toString();
    }

    /** 本轮 meta：所有出口都走它，保证恰好一次（统计累计活跃处理耗时，不含暂停等待墙钟） */
    private void sendMeta(SseEmitter emitter, String sessionId, TurnState state,
                          boolean fallback, boolean parseOk) {
        if (state.metaSent) {
            return;
        }
        state.metaSent = true;
        send(emitter, SseEvents.META, new SseEvents.MetaEvent(sessionId, state.llmCalls, state.toolCalls,
                state.retrievals, state.promptTokens, state.completionTokens, state.promptCacheHitTokens,
                state.totalActiveMs(), fallback, parseOk));
    }

    /** 一次流式模型调用：正文短缓冲；终态工具模式下同步从工具参数首字段 reply 实时流式推送 delta */
    private ModelCallOutcome callModel(List<ChatMsg> messages, boolean allowTools, boolean terminalToolMode,
                                       SseEmitter emitter, String sessionId, TurnState state,
                                       CancelToken cancelToken) {
        OverlapTrimmer overlapTrimmer = new OverlapTrimmer(
                state.hasPriorPartial() && !state.segmentDeltaSent ? state.priorPartialReply : "",
                text -> emitVisible(emitter, sessionId, text, state));
        StreamGate gate = new StreamGate(AnswerParser.MARKER);
        ShortBuffer buffer = new ShortBuffer(delta -> {
            String visible = gate.accept(delta);
            overlapTrimmer.accept(visible);
        });
        JsonStringFieldStreamer replyStreamer = terminalToolMode
                ? new JsonStringFieldStreamer("reply", overlapTrimmer::accept)
                : null;
        List<ToolDefinition> requestTools;
        String toolChoice;
        List<ToolDefinition> baseTools = !allowTools ? List.of()
                : (state.committedBooking != null
                        ? toolRegistry.definitionsExcluding(RegisterDeptTool.NAME)
                        : toolRegistry.definitions());
        if (terminalToolMode) {
            List<ToolDefinition> combined = new ArrayList<>(baseTools.size() + TerminalTools.definitions().size());
            combined.addAll(baseTools);
            combined.addAll(TerminalTools.definitions());
            requestTools = combined;
            toolChoice = "auto";
        } else {
            requestTools = baseTools;
            toolChoice = baseTools.isEmpty() ? null : "auto";
        }
        ChatTurnResult result = replyStreamer == null
                ? chatModel.chatTurnStream(messages, requestTools, toolChoice, buffer::accept, null, cancelToken)
                : chatModel.chatTurnStream(messages, requestTools, toolChoice, buffer::accept,
                        (toolName, argChunk) -> {
                            if (TerminalTools.isTerminal(toolName)) {
                                replyStreamer.accept(argChunk);
                            }
                        }, cancelToken);
        if (!result.hasToolCalls()) {
            // 测试桩/非增量响应：模型没走 onDelta 时，把完整正文补进闸门
            if (!buffer.receivedAny() && result.content() != null && !result.content().isEmpty()) {
                buffer.accept(result.content());
            }
            buffer.flush();
            String tail = gate.flush();
            overlapTrimmer.accept(tail);
        } else {
            boolean received = buffer.receivedAny();
            buffer.discardRemaining();
            if (received) {
                // 已知风险：模型先输出正文再调工具时，>80 字的部分可能已下发
                log.warn("模型在工具调用前输出了正文，未下发缓冲已丢弃（已下发部分见 delta）");
            }
        }
        overlapTrimmer.flush();
        return new ModelCallOutcome(result, replyStreamer == null ? "" : replyStreamer.emitted());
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

    /** 把工具结果渲染成给模型看的 JSON（含注号前缀、独立父块背景区与截断标记） */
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
        if (!view.parentContexts().isEmpty()) {
            root.put("backgroundNote", EvidenceBudget.PARENT_CONTEXT_NOTICE);
            ArrayNode backgrounds = root.putArray("backgroundContexts");
            for (EvidenceBudget.RenderedParent parent : view.parentContexts()) {
                ObjectNode node = backgrounds.addObject();
                node.put("parentId", parent.parentId());
                node.put("title", parent.title());
                node.put("content", parent.content());
            }
            if (view.parentTruncated()) {
                root.put("backgroundTruncated", true);
            }
        }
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
        RagSearchTool.writeParentContexts(root, result.parentContexts());
        root.put("truncated", false);
        return root.toString();
    }

    /**
     * 抽取需要实时展示给患者的轻量工具卡片载荷：
     * <ul>
     *   <li>{@code recent_visits}：命中记录非空时返回 {@code {"visits":[...]}}；</li>
     *   <li>{@code register_dept}：代挂成功（{@code ok == true}）时返回轻量代挂卡结构
     *       {@code {recordId, deptId, deptName, location, registerSource, modifiable, isTop1, alerts}}；</li>
     *   <li>其余工具（如 {@code rag_search}）一律返回 {@code null}，不向 SSE 灌入大块内部片段。</li>
     * </ul>
     */
    private Object extractToolPayload(String toolName, String fullResultJson) {
        if (fullResultJson == null || fullResultJson.isBlank()) {
            return null;
        }
        if (RegisterDeptTool.NAME.equals(toolName)) {
            return extractRegisterPayload(fullResultJson);
        }
        if (!RecentVisitsTool.NAME.equals(toolName)) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(fullResultJson);
            com.fasterxml.jackson.databind.JsonNode visitsNode = root.path("visits");
            if (!visitsNode.isArray() || visitsNode.isEmpty()) {
                return null;
            }
            List<Map<String, Object>> visits = new ArrayList<>(visitsNode.size());
            for (com.fasterxml.jackson.databind.JsonNode n : visitsNode) {
                String actualDept = n.path("actualDept").isTextual() ? n.path("actualDept").asText() : null;
                String recDept = n.path("recommendedDept").isTextual() ? n.path("recommendedDept").asText() : null;
                if (actualDept == null && recDept == null) {
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                if (n.path("sessionId").isTextual() && !n.path("sessionId").asText().isBlank()) {
                    item.put("sessionId", n.path("sessionId").asText());
                }
                item.put("time", n.path("time").isTextual() ? n.path("time").asText() : null);
                item.put("recommendedDept", recDept);
                item.put("actualDept", actualDept);
                item.put("followedRecommendation", n.path("followedRecommendation").asBoolean(false));
                visits.add(item);
            }
            return visits.isEmpty() ? null : Map.of("visits", visits);
        } catch (Exception e) {
            log.debug("[tool={}] 解析卡片载荷失败，降级为纯文本展示：{}", toolName, e.getMessage());
            return null;
        }
    }

    /** 抽取 {@code register_dept} 成功结果的轻量代挂成功卡载荷 */
    private Object extractRegisterPayload(String fullResultJson) {
        CommittedBooking booking = parseCommittedBooking(fullResultJson);
        if (booking == null) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recordId", booking.recordId());
        payload.put("deptId", booking.deptId());
        payload.put("deptName", booking.deptName());
        payload.put("location", booking.location());
        payload.put("registerSource", booking.registerSource());
        payload.put("modifiable", booking.modifiable());
        payload.put("isTop1", booking.isTop1());
        payload.put("alerts", booking.alerts());
        return payload;
    }

    /** 解析 {@code register_dept} 成功结果为结构化已提交记录（驱动副作用锁、幂等回包与确定性收尾兜底） */
    private CommittedBooking parseCommittedBooking(String fullResultJson) {
        if (fullResultJson == null || fullResultJson.isBlank()) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(fullResultJson);
            if (!root.path("ok").asBoolean(false)) {
                return null;
            }
            String recordId = root.path("recordId").isTextual() ? root.path("recordId").asText() : null;
            String deptId = root.path("deptId").isTextual() ? root.path("deptId").asText() : null;
            String deptName = root.path("deptName").isTextual() ? root.path("deptName").asText() : null;
            if (recordId == null || deptId == null || deptName == null) {
                return null;
            }
            String location = root.path("location").isTextual() ? root.path("location").asText() : null;
            String registerSource = root.path("registerSource").isTextual()
                    ? root.path("registerSource").asText() : null;
            boolean modifiable = root.path("modifiable").asBoolean(false);
            boolean isTop1 = root.path("isTop1").asBoolean(false);
            List<String> alerts = new ArrayList<>();
            com.fasterxml.jackson.databind.JsonNode alertsNode = root.path("alerts");
            if (alertsNode.isArray()) {
                for (com.fasterxml.jackson.databind.JsonNode item : alertsNode) {
                    if (item.isTextual() && !item.asText().isBlank()) {
                        alerts.add(item.asText());
                    }
                }
            }
            return new CommittedBooking(recordId, deptId, deptName, location, registerSource,
                    modifiable, isTop1, List.copyOf(alerts));
        } catch (Exception e) {
            log.debug("[tool={}] 解析代挂载荷失败：{}", RegisterDeptTool.NAME, e.getMessage());
            return null;
        }
    }

    /** 同轮重复调 {@code register_dept} 的幂等结果 JSON（未二次写库，提示模型直接收尾） */
    private String idempotentBookingJson(CommittedBooking booking) {
        return RegisterDeptTool.toBookingResultJson(objectMapper, true,
                "本次会话已完成代挂，请勿重复挂号，直接向患者确认结果并收尾。",
                booking.recordId(), booking.deptId(), booking.deptName(), booking.location(),
                booking.registerSource(), booking.modifiable(), booking.isTop1(), booking.alerts());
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
    private boolean injectWrapUp(List<ChatMsg> messages, boolean alreadyInjected, boolean terminalToolMode) {
        if (alreadyInjected) {
            return true;
        }
        messages.add(ChatMsg.system(terminalToolMode ? TERMINAL_WRAP_UP_NUDGE : WRAP_UP_NUDGE));
        return true;
    }

    /** 只有真正下发给用户的 delta 才置位：降级判断与断点输出追踪的唯一依据 */
    private void emitVisible(SseEmitter emitter, String sessionId, String text, TurnState state) {
        if (text == null || text.isEmpty()) {
            return;
        }
        state.deltaSent = true;
        state.segmentDeltaSent = true;
        state.currentSegmentVisible.append(text);
        turnSupport.emitText(emitter, sessionId, text);
    }

    private static com.guide.rag.dto.RagAnswer withReply(com.guide.rag.dto.RagAnswer answer, String mergedReply) {
        if (answer == null) {
            return com.guide.rag.dto.RagAnswer.unknown(mergedReply);
        }
        return new com.guide.rag.dto.RagAnswer(answer.verdict(), mergedReply, answer.top3(), answer.note(),
                answer.cites(), answer.confidence(), answer.confidenceValid(), answer.alerts());
    }

    private static String mergeReplies(String prior, String resumed) {
        if (prior == null || prior.isEmpty()) {
            return resumed == null ? "" : resumed;
        }
        if (resumed == null || resumed.isEmpty()) {
            return prior;
        }
        return prior + resumed.substring(overlapLength(prior, resumed));
    }

    private static String trimOverlapOnly(String prior, String resumed) {
        if (prior == null || prior.isEmpty() || resumed == null || resumed.isEmpty()) {
            return resumed == null ? "" : resumed;
        }
        return resumed.substring(overlapLength(prior, resumed));
    }

    private static int overlapLength(String prior, String resumed) {
        String tail = prior.substring(Math.max(0, prior.length() - OVERLAP_WINDOW_MAX));
        return suffixPrefixOverlap(tail, resumed);
    }

    private static int suffixPrefixOverlap(String tail, String incoming) {
        int max = Math.min(tail.length(), incoming.length());
        for (int len = max; len >= OVERLAP_MIN_CHARS; len--) {
            if (tail.regionMatches(tail.length() - len, incoming, 0, len)) {
                return len;
            }
        }
        return 0;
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

    /** 客户端断开（SSE 写失败，专用错误码 SSE_DISCONNECT）不是模型失败：不重试、不降级，直接终止。
     *  INTERNAL_ERROR 不能当断开判据——请求体序列化失败（HttpJson）也抛它，但那要走重试/降级矩阵。 */
    private boolean isDisconnect(RuntimeException e) {
        return e instanceof BizException biz && biz.getCode() == ErrorCode.SSE_DISCONNECT.getCode();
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

    /** 补判恢复结果：规范判定 + 与原可见正文拼合后的原始输出（结论证据快照用） */
    private record RepairOutcome(RagAnswer answer, String rawOutput) {
    }

    private enum BatchOutcome {
        DONE,
        PAUSED,
        WRITE_TIMEOUT,
        COMMITTED_CANCELLED
    }

    /** 单轮循环（跨暂停段）可变运行上下文 */
    private static final class LoopContext {
        final String userId;
        final ChatSession session;
        final String content;
        final List<String> parts;
        final String userMessageId;
        final boolean mustRetrieve;
        final boolean terminalToolMode;
        final LegacyGuidePipeline.Prepared prepared;
        final List<ChatMsg> messages;
        final AgentToolContext toolContext;
        final EvidenceBudget evidence;
        final List<GuideService.AgentTraceNode> traces;
        final TurnState state;
        final Map<String, String> resultsBySignature;
        final Map<String, String> toolMessageByCallId;
        String checkpointId;
        String activeTurnId;
        boolean toolsAllowed = true;
        boolean wrapUpInjected = false;
        boolean emptyRetried = false;
        boolean callRetried = false;
        boolean continuationPromptInjected = false;
        String previousSignature = null;
        int consecutiveIdentical = 0;

        LoopContext(String userId, ChatSession session, String content, List<String> parts,
                    String userMessageId, boolean mustRetrieve, boolean terminalToolMode,
                    LegacyGuidePipeline.Prepared prepared, List<ChatMsg> messages,
                    AgentToolContext toolContext, EvidenceBudget evidence,
                    List<GuideService.AgentTraceNode> traces, TurnState state,
                    Map<String, String> resultsBySignature, Map<String, String> toolMessageByCallId,
                    String checkpointId) {
            this.userId = userId;
            this.session = session;
            this.content = content;
            this.parts = parts == null ? List.of() : parts;
            this.userMessageId = userMessageId;
            this.mustRetrieve = mustRetrieve;
            this.terminalToolMode = terminalToolMode;
            this.prepared = prepared;
            this.messages = messages;
            this.toolContext = toolContext;
            this.evidence = evidence;
            this.traces = traces;
            this.state = state;
            this.resultsBySignature = resultsBySignature;
            this.toolMessageByCallId = toolMessageByCallId;
            this.checkpointId = checkpointId;
        }
    }

    /** 本轮循环状态：预算计数、是否已向用户输出、meta 是否已发、已提交的写副作用锁 */
    private static final class TurnState {
        private final long start;
        private final LongSupplier clock;
        private final long accumulatedActiveMs;
        private final String priorPartialReply;
        private final StringBuilder currentSegmentVisible = new StringBuilder();
        private int llmCalls;
        private int toolCalls;
        private int executedToolCalls;
        private int retrievals;
        private int seq;
        private Integer promptTokens;
        private Integer completionTokens;
        private Integer promptCacheHitTokens;
        private boolean deltaSent;
        private boolean segmentDeltaSent;
        private boolean metaSent;
        private CommittedBooking committedBooking;

        private TurnState(long start, LongSupplier clock, long accumulatedActiveMs, String priorPartialReply) {
            this.start = start;
            this.clock = clock;
            this.accumulatedActiveMs = Math.max(0L, accumulatedActiveMs);
            this.priorPartialReply = priorPartialReply == null ? "" : priorPartialReply;
            this.deltaSent = !this.priorPartialReply.isBlank();
        }

        private long elapsed() {
            return Math.max(0, clock.getAsLong() - start);
        }

        private long totalActiveMs() {
            return accumulatedActiveMs + elapsed();
        }

        private boolean hasPriorPartial() {
            return !priorPartialReply.isBlank();
        }

        private String totalVisible() {
            if (priorPartialReply.isEmpty()) {
                return currentSegmentVisible.toString();
            }
            if (currentSegmentVisible.isEmpty()) {
                return priorPartialReply;
            }
            return priorPartialReply + currentSegmentVisible;
        }
    }

    /** 续写首段重叠裁剪器：对比前半段末尾与续写开头重叠字符，避免接续气泡出现重复词句 */
    private static final class OverlapTrimmer {
        private final String tail;
        private final Consumer<String> sink;
        private final StringBuilder pending = new StringBuilder();
        private boolean decided;

        private OverlapTrimmer(String priorPartialReply, Consumer<String> sink) {
            this.sink = sink;
            if (priorPartialReply == null || priorPartialReply.isEmpty()) {
                this.tail = "";
                this.decided = true;
            } else {
                this.tail = priorPartialReply.substring(
                        Math.max(0, priorPartialReply.length() - OVERLAP_WINDOW_MAX));
                this.decided = false;
            }
        }

        void accept(String delta) {
            if (delta == null || delta.isEmpty()) {
                return;
            }
            if (decided) {
                sink.accept(delta);
                return;
            }
            pending.append(delta);
            String candidate = pending.toString();
            if (candidate.length() <= tail.length() && isPrefixOfAnySuffix(tail, candidate)) {
                return;
            }
            resolvePending();
        }

        void flush() {
            if (!decided && pending.length() > 0) {
                resolvePending();
            }
        }

        private void resolvePending() {
            decided = true;
            String candidate = pending.toString();
            pending.setLength(0);
            int overlap = suffixPrefixOverlap(tail, candidate);
            String out = overlap > 0 ? candidate.substring(overlap) : candidate;
            if (!out.isEmpty()) {
                sink.accept(out);
            }
        }

        private static boolean isPrefixOfAnySuffix(String tail, String prefix) {
            int maxStart = tail.length() - prefix.length();
            for (int s = 0; s <= maxStart; s++) {
                if (tail.regionMatches(s, prefix, 0, prefix.length())) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 已落库的对话代挂事实（防线 3 副作用锁与确定性收尾兜底的数据源） */
    private record CommittedBooking(
            String recordId,
            String deptId,
            String deptName,
            String location,
            String registerSource,
            boolean modifiable,
            boolean isTop1,
            List<String> alerts) {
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

    /** 单次模型流式调用结果 + 终态工具参数中已流式推出的 reply 文本（用于参数截断时兜底） */
    private record ModelCallOutcome(ChatTurnResult result, String streamedTerminalReply) {
    }
}
