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
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * agent 单轮工具循环（本工单只做单轮；历史工具回放归工单 04）。
 *
 * <p>循环由模型驱动：带工具定义流式调用模型 → 有 tool_calls 就执行并写轨迹 → 把结果按
 * 当前轮证据预算渲染成 tool 消息 → 继续；无 tool_calls 的那一次调用就是最终回答。
 * 所有终止路径（预算耗尽、工具失败、时间超限、解析失败）都必须收敛到一条明确出口，
 * 不允许无限循环。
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
        String sessionId = session.getId();
        LegacyGuidePipeline.Prepared prepared = legacyPipeline.prepare(userId, session, content, parts);
        legacyPipeline.logPrepared(prepared);

        List<ChatMsg> messages = new ArrayList<>(
                contextBuilder.baseMessages(sessionId, prepared.request(), userMessageId));
        AgentToolContext toolContext = new AgentToolContext(userId, sessionId, prepared.request());
        EvidenceBudget evidence = new EvidenceBudget(properties.getEvidenceTokenBudget());
        List<GuideService.AgentTraceNode> traces = new ArrayList<>();

        int llmCalls = 0;
        int toolCalls = 0;
        int retrievals = 0;
        int seq = 0;
        Integer promptTokens = null;
        Integer completionTokens = null;
        long start = clock.getAsLong();
        boolean toolsAllowed = true;
        boolean wrapUpInjected = false;

        send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "analyzing", null));
        log.info("agent 循环开始：预算 工具≤{} 检索≤{} 往返≤{}｜证据 {} token｜软 {} ms 硬 {} ms",
                properties.getMaxToolCalls(), properties.getMaxRetrievals(), properties.getMaxLlmRounds(),
                properties.getEvidenceTokenBudget(), properties.getTimeSoftMs(), properties.getTimeHardMs());

        ChatTurnResult finalResult;
        while (true) {
            long elapsed = clock.getAsLong() - start;
            if (elapsed >= properties.getTimeHardMs()) {
                throw new BizException(ErrorCode.LLM_CALL_FAILED,
                        "本轮处理超时（硬预算 " + properties.getTimeHardMs() + " ms）");
            }
            if (elapsed >= properties.getTimeSoftMs() && toolsAllowed) {
                toolsAllowed = false;
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected);
                log.warn("agent 软超时（{} ms），下一次调用不再带工具并收尾", elapsed);
            }
            if (llmCalls >= properties.getMaxLlmRounds()) {
                throw new BizException(ErrorCode.LLM_CALL_FAILED, "模型往返预算用尽");
            }
            // 最后一次模型往返不再带工具：无论模型想做什么，都必须给终答
            boolean allowTools = toolsAllowed && llmCalls < properties.getMaxLlmRounds() - 1;
            if (!allowTools) {
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected);
            }
            if (llmCalls > 0) {
                send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "answering", null));
            }

            finalResult = callModel(messages, allowTools, emitter, sessionId);
            llmCalls++;
            if (finalResult.usage() != null) {
                promptTokens = add(promptTokens, finalResult.usage().promptTokens());
                completionTokens = add(completionTokens, finalResult.usage().completionTokens());
            }
            if (clock.getAsLong() - start >= properties.getTimeHardMs()) {
                throw new BizException(ErrorCode.LLM_CALL_FAILED,
                        "本轮处理超时（硬预算 " + properties.getTimeHardMs() + " ms）");
            }
            if (!finalResult.hasToolCalls()) {
                break;
            }
            if (!allowTools) {
                // 已进入收尾轮仍请求工具：不能再执行，也拿不到终答
                throw new BizException(ErrorCode.LLM_CALL_FAILED, "模型在收尾轮仍请求工具");
            }

            messages.add(ChatMsg.assistantToolCalls(finalResult.toolCalls()));
            for (ToolCall call : finalResult.toolCalls()) {
                boolean isRag = RagSearchTool.NAME.equals(call.name());
                // 证据预算已截断后不再执行任何工具：同一响应里的后续调用一律记 budget 轨迹并回错误结果
                boolean canExecute = !evidence.isTruncated()
                        && toolCalls < properties.getMaxToolCalls()
                        && (!isRag || retrievals < properties.getMaxRetrievals());
                if (!canExecute) {
                    // 预算拒绝也要回填 tool 消息（否则消息序列不合法），并写一条 budget 轨迹
                    seq++;
                    String budgetJson = errorJson("预算已用尽，工具未执行：" + call.name());
                    ChatToolTrace trace = traceService.record(sessionId, userMessageId, seq, call.id(),
                            call.name(), call.arguments(), budgetJson, ToolTraceStatus.BUDGET,
                            "预算已用尽，工具未执行", 0);
                    traces.add(traceNode(seq, call.name(), ToolTraceStatus.BUDGET, 0, trace));
                    messages.add(ChatMsg.tool(call.id(), budgetJson));
                    send(emitter, SseEvents.TOOL_RESULT,
                            new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(), false, 0));
                    toolsAllowed = false;
                    log.info("[tool={}] 预算拒绝：工具 {} 次｜检索 {} 次", call.name(), toolCalls, retrievals);
                    continue;
                }

                send(emitter, SseEvents.STATUS, new SseEvents.StatusEvent(sessionId, "tool", call.name()));
                send(emitter, SseEvents.TOOL_CALL,
                        new SseEvents.ToolCallEvent(sessionId, call.id(), call.name()));
                TimedToolExecution execution = execute(toolContext, call);
                long latency = execution.latencyMs();
                toolCalls++;
                if (isRag) {
                    retrievals++;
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

                seq++;
                ToolTraceStatus status = execution.result().ok() ? ToolTraceStatus.OK : ToolTraceStatus.ERROR;
                ChatToolTrace trace = traceService.record(sessionId, userMessageId, seq, call.id(),
                        call.name(), call.arguments(), fullResultJson, status,
                        execution.result().ok() ? null : execution.result().errorMessage(), latency);
                traces.add(traceNode(seq, call.name(), status, latency, trace));
                messages.add(ChatMsg.tool(call.id(), toolMessageJson));
                send(emitter, SseEvents.TOOL_RESULT,
                        new SseEvents.ToolResultEvent(sessionId, call.id(), call.name(),
                                execution.result().ok(), latency));
                log.info("[tool={}] 完成：ok={}｜耗时 {} ms｜已纳入证据 {} 条｜截断={}｜本工具调用 {} / 检索 {}",
                        call.name(), execution.result().ok(), latency, evidence.entries().size(),
                        truncated, toolCalls, retrievals);

                if (!execution.result().ok()) {
                    log.warn("[tool={}] 错误结果已回给模型：{}", call.name(), execution.result().errorMessage());
                }
                if (truncated) {
                    toolsAllowed = false;
                }
            }

            long elapsedAfter = clock.getAsLong() - start;
            if (toolCalls >= properties.getMaxToolCalls()
                    || retrievals >= properties.getMaxRetrievals()
                    || evidence.isTruncated()
                    || elapsedAfter >= properties.getTimeSoftMs()) {
                toolsAllowed = false;
                wrapUpInjected = injectWrapUp(messages, wrapUpInjected);
            }
        }

        String finalContent = finalResult.content() == null ? "" : finalResult.content();
        long latencyMs = Math.max(0, clock.getAsLong() - start);
        RagAnswer answer = answerParser.parse(finalContent);
        boolean parseOk = answer.verdict() != RagAnswer.Verdict.UNKNOWN;
        send(emitter, SseEvents.META, new SseEvents.MetaEvent(sessionId, llmCalls, toolCalls, retrievals,
                promptTokens, completionTokens, latencyMs, false, parseOk));
        if (!parseOk) {
            // 工单要求：解析失败不重试、不出结论卡；已流出的正文照常展示，随后 error + done。
            log.warn("agent 最终输出未按协议返回结论 JSON（不重试、不出结论卡）：{}",
                    ChatText.abbreviate(finalContent, 120));
            send(emitter, SseEvents.ERROR,
                    new SseEvents.ErrorEvent(sessionId, "模型未按协议返回结果，请重新描述症状或稍后再试。"));
            send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(sessionId, false));
            return;
        }

        String memoryText = promptBuilder.memoryBlock(prepared.request(), evidence.memoryHits());
        RagContext conclusionContext = evidence.toContext(content, memoryText,
                prepared.request().memoryThreshold());
        log.info("agent 循环结束：往返 {}｜工具 {}｜检索 {}｜证据 {} 条{}｜总耗时 {} ms｜判定={}",
                llmCalls, toolCalls, retrievals, evidence.entries().size(),
                evidence.isTruncated() ? "（已截断）" : "", latencyMs, answer.verdict());
        legacyPipeline.finish(session, conclusionContext, finalContent, answer,
                legacyPipeline.snapshot(prepared), prepared.forceConclusion(), true, traces, emitter);
    }

    /** 一次流式模型调用：正文短缓冲；出现 tool_calls 则丢弃未下发的缓冲 */
    private ChatTurnResult callModel(List<ChatMsg> messages, boolean allowTools,
                                     SseEmitter emitter, String sessionId) {
        StreamGate gate = new StreamGate(AnswerParser.MARKER);
        ShortBuffer buffer = new ShortBuffer(delta -> {
            String visible = gate.accept(delta);
            if (!visible.isEmpty()) {
                turnSupport.emitText(emitter, sessionId, visible);
            }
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
            if (!tail.isEmpty()) {
                turnSupport.emitText(emitter, sessionId, tail);
            }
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
        messages.add(ChatMsg.system("预算已用尽，请基于现有证据作答，不要再调用工具。"));
        return true;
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
