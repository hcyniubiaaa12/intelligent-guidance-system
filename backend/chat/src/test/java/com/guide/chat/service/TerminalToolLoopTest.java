package com.guide.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.auth.support.HealthProfileAssembler;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.dto.ChatDTO;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.support.RecommendableDepts;
import com.guide.chat.tool.AgentTool;
import com.guide.chat.tool.AgentToolContext;
import com.guide.chat.tool.RagSearchResult;
import com.guide.chat.tool.RagSearchTool;
import com.guide.chat.tool.TerminalTools;
import com.guide.chat.tool.ToolExecution;
import com.guide.chat.tool.ToolRegistry;
import com.guide.common.config.PromptProperties;
import com.guide.common.model.ChunkHit;
import com.guide.kb.entity.Dept;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ChatTurnResult;
import com.guide.llm.client.ToolCall;
import com.guide.llm.client.ToolDefinition;
import com.guide.llm.client.Usage;
import com.guide.memory.service.MemoryInjectionService;
import com.guide.rag.RagService;
import com.guide.rag.dto.RagAnswer;
import com.guide.rag.dto.RagContext;
import com.guide.rag.support.AnswerParser;
import com.guide.rag.support.PromptBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 终态 Function Calling 模式（{@code agent.terminal-mode=tool}，工单 D8）行为测试。
 * 验证三分终态工具、首字段 reply 实时流式推送、轨迹隔离、收尾保留终态工具、以及未调终态工具时的补判降级兜底。
 */
class TerminalToolLoopTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION_ID = "s-term-1";
    private static final String USER_MSG_ID = "m-user-1";

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private ChatToolTraceMapper traceMapper;
    private GuideService guideService;
    private RagService ragService;
    private HealthProfileService healthProfileService;
    private MemoryInjectionService memoryInjectionService;
    private RecommendableDepts recommendableDepts;
    private SysConfigService sysConfigService;
    private final AtomicInteger seq = new AtomicInteger();

    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        traceMapper = mock(ChatToolTraceMapper.class);
        guideService = mock(GuideService.class);
        ragService = mock(RagService.class);
        healthProfileService = mock(HealthProfileService.class);
        memoryInjectionService = mock(MemoryInjectionService.class);
        recommendableDepts = mock(RecommendableDepts.class);
        sysConfigService = mock(SysConfigService.class);

        when(messageMapper.insert(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            if (m.getId() == null) {
                m.setId("m-" + seq.incrementAndGet());
            }
            return 1;
        });
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(sysConfigService.getInt(anyString(), anyInt())).thenReturn(3);
        when(sysConfigService.getDouble(anyString(), anyDouble())).thenReturn(0.7);
        when(recommendableDepts.snapshot()).thenReturn(
                new RecommendableDepts.Snapshot(List.of(dept("d-cardio", "心血管内科")), 1));
        when(healthProfileService.assembleForChat(anyString()))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("", false), null));
        when(memoryInjectionService.forTurn(anyString(), anyString()))
                .thenReturn(new MemoryInjectionService.Injection(List.of(), null));
        when(guideService.saveConclusion(any(), any(), any(), any(), any(), any())).thenReturn(conclusion());
    }

    @Test
    @DisplayName("ask_followup：首字段 reply 流式推 delta、落 QUESTION 递增追问轮次、不写工具轨迹")
    void askFollowupStreamsReplyAndIncrementsAskRound() {
        StreamingFakeModel model = new StreamingFakeModel();
        String args = "{\"reply\":\"请问疼痛持续几天了？有没有向腿部放射？\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null, List.of(new ToolCall("tc-1", TerminalTools.ASK_FOLLOWUP, args)),
                        "tool_calls", new Usage(120, 30, 150, 96)),
                List.of("{\"reply\":\"请问疼痛持续几天了？", "有没有向腿部放射？\"}")));

        StubRagTool ragTool = stubRagTool();
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(ragTool), new AgentProperties()).run("u1", session, "我腰疼", List.of(),
                USER_MSG_ID, true, emitter);

        assertEquals(0, ragTool.executeCount, "信息不足直接追问不应调用 rag_search");
        assertThat(model.seenTools.get(0)).extracting(ToolDefinition::name)
                .containsExactly(RagSearchTool.NAME, TerminalTools.ASK_FOLLOWUP,
                        TerminalTools.ANSWER_INFO, TerminalTools.SUBMIT_RECOMMENDATION);
        assertThat(emitter.deltas()).containsExactly("请问疼痛持续几天了？", "有没有向腿部放射？");
        assertThat(emitter.eventNames()).containsSubsequence("status", "delta", "meta", "question", "done");
        assertThat(emitter.eventNames()).doesNotContain("error", "result");
        verify(traceMapper, never()).insert(any(ChatToolTrace.class));
        assertEquals(1, session.getAskRound());
    }

    @Test
    @DisplayName("rag_search + submit_recommendation：实时流式吐字、落导诊结论卡、只记录 rag_search 轨迹")
    void ragSearchThenSubmitRecommendationProducesResultAndCleanTrace() {
        StreamingFakeModel model = new StreamingFakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-rag", RagSearchTool.NAME, "{\"query\":\"活动后胸闷\"}")),
                        "tool_calls", new Usage(100, 20, 120, 64)),
                List.of()));
        String recArgs = "{\"reply\":\"结合导诊资料（注1），建议优先挂心血管内科。\",\"dept\":\"心血管内科\","
                + "\"confidence\":0.86,\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.86}],"
                + "\"note\":\"活动后胸闷休息缓解\",\"cites\":[1]}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-rec", TerminalTools.SUBMIT_RECOMMENDATION, recArgs)),
                        "tool_calls", new Usage(180, 50, 230, 128)),
                List.of("{\"reply\":\"结合导诊资料（注1），", "建议优先挂心血管内科。\",\"dept\":\"心血管内科\"}")));

        StubRagTool ragTool = stubRagTool();
        ragTool.results.add(ToolExecution.okRag("{}",
                new RagSearchResult("活动后胸闷",
                        List.of(new RagSearchResult.RagHit("c1", "d-cardio", "胸闷导诊",
                                0.92, "活动后胸闷首诊心血管内科。")),
                        List.of(), null)));

        RecordingEmitter emitter = new RecordingEmitter();
        loop(model, List.of(ragTool), new AgentProperties()).run("u1", session(), "爬楼胸闷三天", List.of("胸口"),
                USER_MSG_ID, true, emitter);

        assertEquals(1, ragTool.executeCount);
        assertThat(emitter.deltas()).containsExactly("结合导诊资料（注1），", "建议优先挂心血管内科。");
        assertThat(emitter.eventNames()).containsSubsequence("status", "tool_call", "tool_result", "delta",
                "meta", "result", "done");
        assertThat(emitter.eventNames()).doesNotContain("error");

        // 只记录业务工具 rag_search，终态工具 submit_recommendation 不进工具轨迹表
        verify(traceMapper, times(1)).insert(any(ChatToolTrace.class));
        ArgumentCaptor<RagAnswer> answerCaptor = ArgumentCaptor.forClass(RagAnswer.class);
        verify(guideService).saveConclusion(any(), answerCaptor.capture(), any(), any(), any(), any());
        assertEquals(RagAnswer.Verdict.RECOMMEND, answerCaptor.getValue().verdict());
        assertEquals("心血管内科", answerCaptor.getValue().top3().get(0).dept());
        assertEquals(0.86, answerCaptor.getValue().confidence());
        assertThat(answerCaptor.getValue().cites()).containsExactly(1);
    }

    @Test
    @DisplayName("预算耗尽进入收尾轮：移除 rag_search 但保留三个终态工具，仍以结构化终态收尾")
    void wrapUpStripsReadToolsButKeepsTerminalTools() {
        AgentProperties props = new AgentProperties();
        props.setMaxRetrievals(1);
        StreamingFakeModel model = new StreamingFakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-rag", RagSearchTool.NAME, "{\"query\":\"胃镜空腹\"}")),
                        "tool_calls", new Usage(100, 10, 110, 0)),
                List.of()));
        String infoArgs = "{\"reply\":\"胃镜检查前需禁食 8 小时、禁水 4 小时。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", new Usage(160, 25, 185, 96)),
                List.of(infoArgs)));

        StubRagTool ragTool = stubRagTool();
        ragTool.results.add(ToolExecution.okRag("{}",
                new RagSearchResult("胃镜空腹",
                        List.of(new RagSearchResult.RagHit("c1", "d-cardio", "胃镜准备", 0.9, "禁食8小时禁水4小时")),
                        List.of(), null)));

        RecordingEmitter emitter = new RecordingEmitter();
        loop(model, List.of(ragTool), props).run("u1", session(), "做胃镜要空腹吗", List.of(),
                USER_MSG_ID, false, emitter);

        assertEquals(2, model.seenTools.size());
        assertThat(model.seenTools.get(1)).extracting(ToolDefinition::name)
                .containsExactly(TerminalTools.ASK_FOLLOWUP, TerminalTools.ANSWER_INFO,
                        TerminalTools.SUBMIT_RECOMMENDATION)
                .doesNotContain(RagSearchTool.NAME);
        assertThat(emitter.eventNames()).containsSubsequence("meta", "info", "done");
        assertThat(emitter.eventNames()).doesNotContain("error");
    }

    @Test
    @DisplayName("模型偶发未调终态工具直接吐纯文本：无缝回落后台 JSON Mode 补判，绝不弹 error")
    void plainTextFallbackTriggersJsonModeRepairWithoutError() {
        StreamingFakeModel model = new StreamingFakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult("请问您的胸闷大概持续多久了？", List.of(), "stop", new Usage(100, 15, 115, 64)),
                List.of()));
        model.jsonReplies.add(new ChatTurnResult("{\"verdict\":\"ASK\"}", List.of(), "stop",
                new Usage(120, 8, 128, 96)));

        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();
        loop(model, List.of(stubRagTool()), new AgentProperties()).run("u1", session, "胸口有点闷", List.of(),
                USER_MSG_ID, true, emitter);

        assertEquals(1, model.jsonCallCount);
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "question", "done");
        assertThat(emitter.eventNames()).doesNotContain("error");
        assertEquals(1, session.getAskRound());
    }

    @Test
    @DisplayName("终态 submit_recommendation 未经检索：出口硬闸仍拦截并补检，绝不出零检索卡")
    void submitRecommendationWithoutRagStillCaughtByExitHardGate() {
        StreamingFakeModel model = new StreamingFakeModel();
        String recArgs = "{\"reply\":\"建议挂心血管内科。\",\"dept\":\"心血管内科\",\"confidence\":0.8,"
                + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.8}],\"note\":\"胸闷\",\"cites\":[]}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-rec", TerminalTools.SUBMIT_RECOMMENDATION, recArgs)),
                        "tool_calls", new Usage(100, 30, 130, 0)),
                List.of(recArgs)));

        StubRagTool ragTool = stubRagTool();
        // 硬闸强制补检零命中 → 降级普通 AI 消息，不出零检索推荐卡
        ragTool.results.add(ToolExecution.okRag("{}", new RagSearchResult("胸闷", List.of(), List.of(), null)));

        RecordingEmitter emitter = new RecordingEmitter();
        loop(model, List.of(ragTool), new AgentProperties()).run("u1", session(), "胸闷", List.of(),
                USER_MSG_ID, true, emitter);

        assertEquals(1, ragTool.executeCount, "出口硬闸必须拦截零检索 submit_recommendation");
        assertThat(emitter.eventNames()).doesNotContain("result", "error");
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertEquals(MessageRole.AI, msgCaptor.getValue().getRole());
    }

    @Test
    @DisplayName("recent_visits 命中既往记录：SSE tool_result 透出轻量 visits 载荷，供前端渲染速览卡")
    void recentVisitsEmitsStructuredPayloadInToolResultEvent() {
        StreamingFakeModel model = new StreamingFakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-v", com.guide.chat.tool.RecentVisitsTool.NAME, "{\"limit\":2}")),
                        "tool_calls", new Usage(100, 15, 115, 64)),
                List.of()));
        String infoArgs = "{\"reply\":\"您最近一次于 2026-11-28 在心血管内科挂号。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", new Usage(160, 25, 185, 96)),
                List.of(infoArgs)));

        AgentTool visitsTool = new AgentTool() {
            @Override
            public String name() {
                return com.guide.chat.tool.RecentVisitsTool.NAME;
            }

            @Override
            public ToolDefinition definition() {
                return ToolDefinition.function(name(), "查既往记录", Map.of("type", "object"));
            }

            @Override
            public ToolExecution execute(AgentToolContext context, String argumentsJson) {
                return ToolExecution.ok("{\"count\":1,\"visits\":[{\"sessionId\":\"s-prev\","
                        + "\"time\":\"2026-11-28 09:12\",\"recommendedDept\":\"心血管内科\","
                        + "\"actualDept\":\"心血管内科\",\"followedRecommendation\":true}]}");
            }
        };

        RecordingEmitter emitter = new RecordingEmitter();
        loop(model, List.of(visitsTool), new AgentProperties()).run("u1", session(), "我之前挂过什么科", List.of(),
                USER_MSG_ID, false, emitter);

        assertThat(emitter.toolResultPayloads).hasSize(1);
        JsonNode visits = emitter.toolResultPayloads.get(0).path("payload").path("visits");
        assertTrue(visits.isArray());
        assertEquals(1, visits.size());
        assertEquals("s-prev", visits.get(0).path("sessionId").asText());
        assertEquals("心血管内科", visits.get(0).path("actualDept").asText());
    }

    // —— 夹具 ——

    private AgentLoopService loop(ChatModel model, List<AgentTool> tools, AgentProperties props) {
        PromptProperties prompts = new PromptProperties();
        prompts.getDiagnosis().setSystemTemplate("S{knowledge}{profile}{memory}{parts}{depts}{marker}{extra}{tool_rules}");
        prompts.getDiagnosis().setAgentSystemTemplate("AS{marker}{tool_rules}");
        prompts.getDiagnosis().setAgentContextTemplate("AC{depts}{profile}{memory}{parts}{must_retrieve}{extra}");
        prompts.getDiagnosis().setAgentToolSystemTemplate("ATS\n{tool_rules}");
        prompts.getDiagnosis().setAgentToolContextTemplate("ATC\n{depts}{profile}{memory}{parts}{must_retrieve}{extra}");
        prompts.getAgent().setToolRules("MARKER_RULES");
        prompts.getAgent().setTerminalToolRules("TERMINAL_RULES");
        prompts.getAgent().setRepairInstruction("只输出含 verdict 的 JSON 对象");

        PromptBuilder promptBuilder = new PromptBuilder(prompts);
        AnswerParser answerParser = new AnswerParser(JSON);
        GuideTurnSupport turnSupport = new GuideTurnSupport(sessionMapper, messageMapper, JSON);
        LegacyGuidePipeline legacy = new LegacyGuidePipeline(messageMapper, guideService, ragService, answerParser,
                healthProfileService, memoryInjectionService, recommendableDepts, sysConfigService, turnSupport);
        ToolRegistry registry = new ToolRegistry(tools);
        ToolTraceService traceService = new ToolTraceService(traceMapper, JSON);
        AgentContextBuilder contextBuilder = new AgentContextBuilder(promptBuilder, prompts, messageMapper, traceMapper);
        return new AgentLoopService(props, prompts, model, registry, traceService, contextBuilder,
                promptBuilder, answerParser, legacy, turnSupport, JSON, System::currentTimeMillis);
    }

    private static ChatSession session() {
        ChatSession s = new ChatSession();
        s.setId(SESSION_ID);
        s.setUserId("u1");
        s.setStatus(SessionStatus.ONGOING);
        s.setAskRound(0);
        s.setHasResult(0);
        return s;
    }

    private static Dept dept(String id, String name) {
        Dept d = new Dept();
        d.setId(id);
        d.setName(name);
        return d;
    }

    private static GuideService.Conclusion conclusion() {
        com.guide.chat.entity.GuideRecord rec = new com.guide.chat.entity.GuideRecord();
        rec.setId("rec-1");
        return new GuideService.Conclusion(rec, new ChatDTO.ResultVO(
                SESSION_ID, "rec-1", "d-cardio", "心血管内科", 0.86, List.of(), "说明", List.of(), false, null, List.of()));
    }

    private static StubRagTool stubRagTool() {
        return new StubRagTool();
    }

    private record TurnPlan(ChatTurnResult result, List<String> terminalArgChunks) {
    }

    private static final class StreamingFakeModel implements ChatModel {
        final Deque<TurnPlan> turns = new ArrayDeque<>();
        final Deque<ChatTurnResult> jsonReplies = new ArrayDeque<>();
        final List<List<ToolDefinition>> seenTools = new ArrayList<>();
        int jsonCallCount = 0;

        @Override
        public String chat(List<ChatMsg> messages) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String chatStream(List<ChatMsg> messages, Consumer<String> onDelta) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChatTurnResult chatTurn(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                             Consumer<String> onDelta) {
            return chatTurnStream(messages, tools, toolChoice, onDelta, null);
        }

        @Override
        public ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                             Consumer<String> onDelta,
                                             BiConsumer<String, String> onToolArgDelta) {
            seenTools.add(List.copyOf(tools));
            TurnPlan plan = turns.removeFirst();
            if (onToolArgDelta != null && !plan.terminalArgChunks().isEmpty() && plan.result().hasToolCalls()) {
                String toolName = plan.result().toolCalls().get(0).name();
                for (String chunk : plan.terminalArgChunks()) {
                    onToolArgDelta.accept(toolName, chunk);
                }
            }
            return plan.result();
        }

        @Override
        public ChatTurnResult chatJson(List<ChatMsg> messages) {
            jsonCallCount++;
            return jsonReplies.removeFirst();
        }
    }

    private static final class StubRagTool implements AgentTool {
        final Deque<ToolExecution> results = new ArrayDeque<>();
        int executeCount = 0;

        @Override
        public String name() {
            return RagSearchTool.NAME;
        }

        @Override
        public ToolDefinition definition() {
            return ToolDefinition.function(RagSearchTool.NAME, "检索导诊知识",
                    Map.of("type", "object", "properties", Map.of("query", Map.of("type", "string"))));
        }

        @Override
        public ToolExecution execute(AgentToolContext context, String argumentsJson) {
            executeCount++;
            return results.removeFirst();
        }
    }

    private static final class RecordingEmitter extends SseEmitter {
        final List<String> names = new ArrayList<>();
        final List<String> deltaTexts = new ArrayList<>();
        final List<JsonNode> toolResultPayloads = new ArrayList<>();

        @Override
        public void send(SseEventBuilder builder) {
            StringBuilder frame = new StringBuilder();
            for (ResponseBodyEmitter.DataWithMediaType part : builder.build()) {
                frame.append(part.getData());
            }
            String raw = frame.toString();
            int evStart = raw.indexOf("event:");
            if (evStart < 0) {
                return;
            }
            int evEnd = raw.indexOf('\n', evStart);
            String eventName = raw.substring(evStart + "event:".length(), evEnd).trim();
            names.add(eventName);
            int dataStart = raw.indexOf("data:");
            if (dataStart >= 0 && ("delta".equals(eventName) || "tool_result".equals(eventName))) {
                String json = raw.substring(dataStart + "data:".length()).trim();
                try {
                    JsonNode node = JSON.readTree(json);
                    if ("delta".equals(eventName)) {
                        deltaTexts.add(node.path("text").asText(""));
                    } else {
                        toolResultPayloads.add(node);
                    }
                } catch (Exception e) {
                    throw new IllegalStateException("SSE 载荷解析失败：" + json, e);
                }
            }
        }

        List<String> eventNames() {
            return names;
        }

        List<String> deltas() {
            return deltaTexts;
        }
    }
}
