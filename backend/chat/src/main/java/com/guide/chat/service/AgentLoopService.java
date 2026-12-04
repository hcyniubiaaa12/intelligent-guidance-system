package com.guide.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.dto.SseEvents;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.ChatToolTrace;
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
import com.guide.common.model.ChunkHit;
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

    /** 写工具执行前硬超时余量不足时的确定性提示文案（直接短路收尾，绝不降级旧链路） */
    private static final String WRITE_TOOL_TIMEOUT_REPLY =
            "本次响应超时，暂未为您完成挂号。您可以直接点击上方结论卡的『去挂号』自行确认科室，或重新发送『帮我挂号』再试一次。";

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

    /** 漏协议补判指令：来自 prompts.yml（{@code prompts.agent.repair-instruction}），改措辞不用改代码 */
    private final String repairInstruction;

    @Autowired
    public AgentLoopService(AgentProperties properties, PromptProperties prompts, ChatModel chatModel,
                            ToolRegistry toolRegistry, ToolTraceService traceService,
                            AgentContextBuilder contextBuilder, PromptBuilder promptBuilder,
                            AnswerParser answerParser, LegacyGuidePipeline legacyPipeline,
                            GuideTurnSupport turnSupport, ObjectMapper objectMapper) {
        this(properties, prompts, chatModel, toolRegistry, traceService, contextBuilder, promptBuilder,
                answerParser, legacyPipeline, turnSupport, objectMapper, System::currentTimeMillis);
    }

    /** 测试缝：注入可控时钟 */
    AgentLoopService(AgentProperties properties, PromptProperties prompts, ChatModel chatModel,
                     ToolRegistry toolRegistry, ToolTraceService traceService,
                     AgentContextBuilder contextBuilder, PromptBuilder promptBuilder,
                     AnswerParser answerParser, LegacyGuidePipeline legacyPipeline,
                     GuideTurnSupport turnSupport, ObjectMapper objectMapper, LongSupplier clock) {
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
        this.repairInstruction = prompts == null || prompts.getAgent() == null
                ? "" : prompts.getAgent().getRepairInstruction();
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
     *   <li>非协议类致命故障的降级只在「用户尚未看到任何 delta」时发生（{@link TurnState#deltaSent}）；
     *       否则 {@code error + done}，绝不出现「半句 + 重新生成」。</li>
     *   <li>协议漏写（终答有可见正文但解析为 {@code UNKNOWN}）：不重发正文，后台静默 JSON Mode
     *       补判（`chatJson`）；硬超时已触发的轮次跳过补判，避免再起一次阻塞调用。补判失败 /
     *       仍不可解析时降级为普通 AI 消息 + {@code done}（{@code parseOk=false}），**绝不发 error**。</li>
     *   <li>出口硬闸（结论卡的地基）：<b>0 检索不产卡</b>——最终判定 RECOMMEND 且本轮回合
     *       {@code retrievals == 0}、追问满上限 {@code forceConclusion} 且零检索、或 mustRetrieve
     *       且最终定为 INFO 且零检索。未下发 delta 时降级旧链路强制检索；已下发 delta 时后台补检
     *       （零命中，或推荐科室不被命中片段支撑，降级普通 AI 消息），绝不产出零检索 / 无依据推荐卡。</li>
     *   <li>空内容且无工具调用：追加提示重试 1 次（计入往返预算）；仍空则按「无有效回答」兜底。</li>
     *   <li>重复相同工具 + 相同参数：不重复执行，返回上次结果并提示「已调用过」；连续 3 次强制收尾。</li>
     *   <li>预算/时间耗尽：注入收尾提示并去掉工具；仍无有效回答则兜底或报错。</li>
     *   <li>模型调用失败：未输出且本轮未执行工具时重试 1 次；仍失败兜底；已输出或已执行工具则
     *       {@code error + done}。</li>
     * </ul>
     * 每次降级都恰好发一次 {@code meta}（{@code fallback=true}）并 WARN 留痕；降级的 meta 在旧链路
     * 终态事件（question/info/result + done）<b>之前</b>发出，旧链路负责终态事件、不重复发 done。
     *
     * @param mustRetrieve 本轮是否属于医疗/症状类，由调用方按
     *                     {@code MedicalTermService.matches(content) || !parts.isEmpty()} 计算
     *                     （术语白名单命中 **或** 本轮采纳了部位声明）。为 true 时，循环结束若未调用过
     *                     {@code rag_search} 且最终判定不是追问，按安全下限处理：未下发 delta 降级旧链路，
     *                     已下发 delta 则不再弹 error，降级普通 AI 消息。
     */
    public void run(String userId, ChatSession session, String content, List<String> parts,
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
        ToolCall finalTerminalCall = null;
        String streamedTerminalReply = "";
        boolean validAnswer = false;
        // 无有效回答的具体原因（进降级 WARN；空值表示走到循环出口时没有可归因的分支）
        String invalidReason = null;

        send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "analyzing", null));
        log.info("agent 循环开始（模式={}）：预算 工具≤{} 检索≤{} 往返≤{}｜证据 {} token｜软 {} ms 硬 {} ms",
                terminalToolMode ? "terminal-tool" : "marker",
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
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected, terminalToolMode);
                log.warn("agent 软超时（{} ms），下一次调用不再带只读工具并收尾", elapsed);
            }
            if (state.llmCalls >= properties.getMaxLlmRounds()) {
                invalidReason = "模型往返预算用尽（" + state.llmCalls + " 次）";
                log.warn("agent 模型往返预算用尽（{} 次）仍无终答", state.llmCalls);
                break;
            }
            // 最后一次模型往返不再带只读工具：无论模型想做什么，都必须给终答
            boolean allowTools = toolsAllowed && state.llmCalls < properties.getMaxLlmRounds() - 1;
            if (!allowTools) {
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected, terminalToolMode);
            }
            if (state.llmCalls > 0) {
                send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "answering", null));
            }

            ModelCallOutcome outcome;
            try {
                outcome = callModel(messages, allowTools, terminalToolMode, emitter, sessionId, state);
            } catch (RuntimeException e) {
                if (isDisconnect(e)) {
                    throw e;
                }
                // 失败的往返也计入预算：重试不是白送的
                state.llmCalls++;
                log.warn("agent 模型调用失败：{}｜已向用户输出={}｜本轮已执行工具={}｜已提交代挂={}",
                        e.getMessage(), state.deltaSent, state.executedToolCalls, state.committedBooking != null);
                if (state.committedBooking != null) {
                    finishCommittedWrapUp("代挂已提交但模型收尾调用异常：" + e.getMessage(),
                            sessionId, state, emitter, null);
                    return;
                }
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
            if (terminalToolMode && result.hasToolCalls()) {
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
                // 已进入收尾轮仍请求只读工具：不再执行，也拿不到终答
                invalidReason = "收尾轮仍请求工具";
                log.warn("模型在收尾轮仍请求工具：不再执行，按无有效回答处理");
                break;
            }

            messages.add(ChatMsg.assistantToolCalls(readCalls));
            for (ToolCall call : readCalls) {
                boolean isRag = RagSearchTool.NAME.equals(call.name());
                boolean isRegister = RegisterDeptTool.NAME.equals(call.name());
                String signature = signature(call);
                consecutiveIdentical = signature.equals(previousSignature) ? consecutiveIdentical + 1 : 1;
                previousSignature = signature;

                // 防线 2+3：本轮已提交代挂后若模型再次发出 register_dept（含同批多调用不同参数），
                // 直接短路返回幂等成功结果，绝不二次写库，也不重复下发代挂卡 payload。
                if (isRegister && state.committedBooking != null) {
                    state.toolCalls++;
                    state.seq++;
                    String idempotentJson = idempotentBookingJson(state.committedBooking);
                    ChatToolTrace trace = traceService.record(sessionId, userMessageId, state.seq, call.id(),
                            call.name(), call.arguments(), idempotentJson, ToolTraceStatus.OK, null, 0);
                    traces.add(traceNode(state.seq, call.name(), ToolTraceStatus.OK, 0, trace));
                    messages.add(ChatMsg.tool(call.id(), idempotentJson));
                    send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "tool", call.name()));
                    send(emitter, SseEvents.TOOL_CALL,
                            new SseEvents.ToolCallEvent(sessionId, call.id(), call.name()));
                    send(emitter, SseEvents.TOOL_RESULT,
                            new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), true, 0));
                    log.warn("[tool={}] 本轮已完成代挂，跳过重复执行并返回幂等结果（未重复写库）", call.name());
                    continue;
                }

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

                // 防线 4：写工具执行前硬超时余量预检（剩余 < writeToolMinRemainingMs 直接拒绝写库并短路收尾，不降级旧链路）
                if (isRegister) {
                    long remainingMs = properties.getTimeHardMs() - state.elapsed();
                    if (remainingMs < properties.getWriteToolMinRemainingMs()) {
                        state.seq++;
                        String reason = "硬超时余量不足（剩余 " + remainingMs + " ms < "
                                + properties.getWriteToolMinRemainingMs() + " ms），拒绝执行写工具";
                        String budgetJson = errorJson(reason);
                        ChatToolTrace trace = traceService.record(sessionId, userMessageId, state.seq, call.id(),
                                call.name(), call.arguments(), budgetJson, ToolTraceStatus.BUDGET, reason, 0);
                        traces.add(traceNode(state.seq, call.name(), ToolTraceStatus.BUDGET, 0, trace));
                        send(emitter, SseEvents.TOOL_RESULT,
                                new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), false, 0));
                        log.warn("[tool={}] {}，直接短路下发超时提示（不写库、不降级旧链路）", call.name(), reason);
                        emitVisible(emitter, sessionId, WRITE_TOOL_TIMEOUT_REPLY, state);
                        sendMeta(emitter, sessionId, state, false, false);
                        turnSupport.saveMessage(sessionId, MessageRole.AI, WRITE_TOOL_TIMEOUT_REPLY);
                        send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
                        return;
                    }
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
                        wrapUpInjected = injectWrapUp(messages, wrapUpInjected, terminalToolMode);
                        log.warn("[tool={}] 连续 {} 次相同调用，强制收尾（下一次调用不再带只读工具）",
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
                    String structuredError = execution.result().resultJson();
                    fullResultJson = (structuredError != null && !structuredError.isBlank())
                            ? structuredError : errorJson(execution.result().errorMessage());
                    toolMessageJson = fullResultJson;
                }
                resultsBySignature.put(signature, toolMessageJson);
                if (isRegister && execution.result().ok()) {
                    CommittedBooking parsedBooking = parseCommittedBooking(fullResultJson);
                    if (parsedBooking != null) {
                        state.committedBooking = parsedBooking;
                    }
                }

                state.seq++;
                ToolTraceStatus status = execution.result().ok() ? ToolTraceStatus.OK : ToolTraceStatus.ERROR;
                ChatToolTrace trace = traceService.record(sessionId, userMessageId, state.seq, call.id(),
                        call.name(), call.arguments(), fullResultJson, status,
                        execution.result().ok() ? null : execution.result().errorMessage(), latency);
                traces.add(traceNode(state.seq, call.name(), status, latency, trace));
                messages.add(ChatMsg.tool(call.id(), toolMessageJson));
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
                    toolsAllowed = false;
                }
            }

            long elapsedAfter = state.elapsed();
            if (state.toolCalls >= properties.getMaxToolCalls()
                    || state.retrievals >= properties.getMaxRetrievals()
                    || evidence.isTruncated()
                    || elapsedAfter >= properties.getTimeSoftMs()) {
                toolsAllowed = false;
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected, terminalToolMode);
            }
        }

        // —— 循环出口 ——
        if (!validAnswer) {
            if (state.committedBooking != null) {
                finishCommittedWrapUp(invalidReason == null ? "代挂已提交但模型未产出有效收尾回复" : invalidReason,
                        sessionId, state, emitter, null);
                return;
            }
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

        RagAnswer answer;
        String finishRaw;
        if (finalTerminalCall != null) {
            RagAnswer.Verdict expected = TerminalTools.verdictOf(finalTerminalCall.name());
            String args = finalTerminalCall.arguments() == null ? "" : finalTerminalCall.arguments();
            answer = answerParser.parseTerminalTool(expected, args);
            finishRaw = finalTerminalCall.name() + ":" + args;
            if (answer.verdict() != RagAnswer.Verdict.UNKNOWN) {
                // 非流式桩或模型未触发 onToolArgDelta 时，补发 RECOMMEND 正文气泡，避免卡片前无解释正文
                if (!state.deltaSent && answer.verdict() == RagAnswer.Verdict.RECOMMEND
                        && answer.reply() != null && !answer.reply().isBlank()) {
                    emitVisible(emitter, sessionId, answer.reply(), state);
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
        if (answer.verdict() == RagAnswer.Verdict.UNKNOWN) {
            String reply = answer.reply() == null ? "" : answer.reply();
            if (state.committedBooking != null) {
                finishCommittedWrapUp("代挂已提交但模型收尾输出不可解析", sessionId, state, emitter, reply);
                return;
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
                        fallbackToLegacy("模型未按协议返回可见正文", userId, session, content, parts,
                                state, emitter, false);
                        return;
                    }
                    failAndFinish("本轮未能生成可用的导诊结果，请稍后重试；您也可以重新描述一次症状。",
                            sessionId, state, emitter, false);
                    return;
                }
                plainAssistantAndDone(sessionId, reply, state, emitter, false,
                        "[repair] 补判失败/跳过，已降级为普通助手消息（不占追问轮次、不出结论卡、不发 error）");
                return;
            }
        }

        // 防线 3：代挂已提交后豁免全部零检索出口硬闸（RECOMMEND / forceConclusion / mustRetrieve），
        // 严禁降级旧链路；若模型误返回 RECOMMEND 或 ASK，绝不在已关闭会话上再创建第二条 GuideRecord。
        if (state.committedBooking != null) {
            if (isBlank(answer.reply())) {
                finishCommittedWrapUp("代挂已提交但模型终答正文为空", sessionId, state, emitter, null);
                return;
            }
            if (answer.verdict() != RagAnswer.Verdict.INFO) {
                if (!state.deltaSent) {
                    emitVisible(emitter, sessionId, answer.reply(), state);
                }
                plainAssistantAndDone(sessionId, answer.reply(), state, emitter, true,
                        "[booking] 代挂已提交，忽略终答判定 " + answer.verdict()
                                + " 并按普通回复收尾（不再生成第二条导诊记录）");
                return;
            }
            sendMeta(emitter, sessionId, state, false, true);
            String memoryText = promptBuilder.memoryBlock(prepared.request(), evidence.memoryHits());
            RagContext conclusionContext = evidence.toContext(content, memoryText,
                    prepared.request().memoryThreshold());
            log.info("agent 循环结束（代挂收尾）：往返 {}｜工具 {}｜检索 {}｜token {}/{}（缓存命中 {}）｜总耗时 {} ms｜判定=INFO",
                    state.llmCalls, state.toolCalls, state.retrievals,
                    state.promptTokens, state.completionTokens, state.promptCacheHitTokens, state.elapsed());
            legacyPipeline.finish(session, conclusionContext, finishRaw, answer,
                    legacyPipeline.snapshot(prepared), false, true, traces, null, emitter);
            return;
        }

        // 出口硬闸（工单 03）：检索是结论卡的地基，不能只看入口术语白名单。
        // 这里用**本轮最终判定**（可能来自补判恢复）而非 mustRetrieve 做判据。
        boolean zeroRetrieval = state.retrievals == 0;

        // 硬闸①：只要最终判定是 RECOMMEND，本轮检索次数为 0 就一律拦截——不论 mustRetrieve 真假。
        if (answer.verdict() == RagAnswer.Verdict.RECOMMEND && zeroRetrieval) {
            log.warn("[guard] 推荐结论未经知识库检索（retrievals=0），拦截：已向用户输出={}", state.deltaSent);
            guardZeroRetrievalConclusion(userId, session, content, parts, prepared, toolContext,
                    answer, finishRaw, traces, state, emitter, "推荐结论未经知识库检索", true);
            return;
        }

        // 硬闸②：追问满上限（forceConclusion）且本轮未检索时，即使模型返回 ASK，也不能直接
        // 走零检索兜底——saveConclusion 在无证据时会回落「第一个启用科室」，那正是要收口的缺口。
        if (prepared.forceConclusion() && zeroRetrieval) {
            log.warn("[guard] 强制结论轮未检索（retrievals=0，verdict={}），先强制检索", answer.verdict());
            guardZeroRetrievalConclusion(userId, session, content, parts, prepared, toolContext,
                    answer, finishRaw, traces, state, emitter, "强制结论前未检索", false);
            return;
        }

        // 保留的安全下限：mustRetrieve 且最终判定为 INFO（非 ASK）却一次检索都没调。
        // RECOMMEND 已被硬闸①接管，这里只兜资料回答/其他非追问判定；
        // 已向患者下发正文时绝不弹 error 红框，降级普通助手消息 + done。
        if (mustRetrieve && zeroRetrieval && answer.verdict() != RagAnswer.Verdict.ASK) {
            log.warn("[mustRetrieve] 医疗/症状类问题未调用 rag_search 且最终判定={}（违规）", answer.verdict());
            if (!state.deltaSent) {
                fallbackToLegacy("必须检索却未检索", userId, session, content, parts, state, emitter, true);
                return;
            }
            finishAsPlainMessage(sessionId, answer, state, emitter, true,
                    "[mustRetrieve] 医疗/症状类问题未检索但正文已展示，已降级为普通助手消息（不发 error）");
            return;
        }

        sendMeta(emitter, sessionId, state, false, true);
        String memoryText = promptBuilder.memoryBlock(prepared.request(), evidence.memoryHits());
        RagContext conclusionContext = evidence.toContext(content, memoryText,
                prepared.request().memoryThreshold());
        log.info("agent 循环结束：往返 {}｜工具 {}｜检索 {}｜证据 {} 条{}｜token {}/{}（缓存命中 {}）｜总耗时 {} ms｜判定={}",
                state.llmCalls, state.toolCalls, state.retrievals, evidence.entries().size(),
                evidence.isTruncated() ? "（已截断）" : "", state.promptTokens, state.completionTokens,
                state.promptCacheHitTokens, state.elapsed(), answer.verdict());
        legacyPipeline.finish(session, conclusionContext, finishRaw, answer,
                legacyPipeline.snapshot(prepared), prepared.forceConclusion(), true, traces,
                evidence.isTruncated() ? evidence.alertChunks() : null, emitter);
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
        if (reply == null || reply.isBlank()) {
            failAndFinish("本轮未能生成可用的导诊结果，请稍后重试；您也可以重新描述一次症状。",
                    sessionId, state, emitter, parseOk);
            return;
        }
        sendMeta(emitter, sessionId, state, false, parseOk);
        turnSupport.saveMessage(sessionId, MessageRole.AI, reply);
        send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
        log.warn("{}：{} 字", reason, reply.length());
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

    /** 本轮 meta：所有出口都走它，保证恰好一次 */
    private void sendMeta(SseEmitter emitter, String sessionId, TurnState state,
                          boolean fallback, boolean parseOk) {
        if (state.metaSent) {
            return;
        }
        state.metaSent = true;
        send(emitter, SseEvents.META, new SseEvents.MetaEvent(sessionId, state.llmCalls, state.toolCalls,
                state.retrievals, state.promptTokens, state.completionTokens, state.promptCacheHitTokens,
                state.elapsed(), fallback, parseOk));
    }

    /** 一次流式模型调用：正文短缓冲；终态工具模式下同步从工具参数首字段 reply 实时流式推送 delta */
    private ModelCallOutcome callModel(List<ChatMsg> messages, boolean allowTools, boolean terminalToolMode,
                                       SseEmitter emitter, String sessionId, TurnState state) {
        StreamGate gate = new StreamGate(AnswerParser.MARKER);
        ShortBuffer buffer = new ShortBuffer(delta -> {
            String visible = gate.accept(delta);
            emitVisible(emitter, sessionId, visible, state);
        });
        JsonStringFieldStreamer replyStreamer = terminalToolMode
                ? new JsonStringFieldStreamer("reply", text -> emitVisible(emitter, sessionId, text, state))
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
                ? chatModel.chatTurnStream(messages, requestTools, toolChoice, buffer::accept)
                : chatModel.chatTurnStream(messages, requestTools, toolChoice, buffer::accept,
                        (toolName, argChunk) -> {
                            if (TerminalTools.isTerminal(toolName)) {
                                replyStreamer.accept(argChunk);
                            }
                        });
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
        ObjectNode root = objectMapper.createObjectNode();
        root.put("ok", true);
        root.put("alreadyBooked", true);
        root.put("message", "本次会话已完成代挂，请勿重复挂号，直接向患者确认结果并收尾。");
        root.put("recordId", booking.recordId());
        root.put("deptId", booking.deptId());
        root.put("deptName", booking.deptName());
        if (booking.location() == null) {
            root.putNull("location");
        } else {
            root.put("location", booking.location());
        }
        root.put("registerSource", booking.registerSource());
        root.put("modifiable", booking.modifiable());
        root.put("isTop1", booking.isTop1());
        ArrayNode alerts = root.putArray("alerts");
        booking.alerts().forEach(alerts::add);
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
    private boolean injectWrapUp(List<ChatMsg> messages, boolean alreadyInjected, boolean terminalToolMode) {
        if (alreadyInjected) {
            return true;
        }
        messages.add(ChatMsg.system(terminalToolMode ? TERMINAL_WRAP_UP_NUDGE : WRAP_UP_NUDGE));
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

    /** 本轮循环状态：预算计数、是否已向用户输出、meta 是否已发、已提交的写副作用锁 */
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
        private Integer promptCacheHitTokens;
        private boolean deltaSent;
        private boolean metaSent;
        private CommittedBooking committedBooking;

        private TurnState(long start, LongSupplier clock) {
            this.start = start;
            this.clock = clock;
        }

        private long elapsed() {
            return Math.max(0, clock.getAsLong() - start);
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
