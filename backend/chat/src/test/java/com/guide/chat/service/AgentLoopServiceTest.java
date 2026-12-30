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
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.support.EvidenceBudget;
import com.guide.chat.support.RecommendableDepts;
import com.guide.chat.tool.AgentTool;
import com.guide.chat.tool.AgentToolContext;
import com.guide.chat.tool.RagSearchResult;
import com.guide.chat.tool.ToolExecution;
import com.guide.chat.tool.ToolRegistry;
import com.guide.common.api.ErrorCode;
import com.guide.common.config.PromptProperties;
import com.guide.common.exception.BizException;
import com.guide.common.model.ChunkHit;
import com.guide.kb.entity.Dept;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ChatTurnResult;
import com.guide.llm.client.ToolCall;
import com.guide.llm.client.ToolDefinition;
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

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
 * 缝一：agent 单轮工具循环的公开行为。
 *
 * <p>全部断言落在外部可观察行为：模型收到/返回的消息序列、工具轨迹落库、SSE 事件与载荷、
 * 是否产生结论。模型是可编排的桩（{@link FakeChatModel}），工具是可编排的桩，
 * 不发起真实网络或模型调用。
 */
class AgentLoopServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION_ID = "s-agent-1";
    private static final String USER_MESSAGE_ID = "m-user-1";

    private static final String RAW_RECOMMEND = "结合证据，建议挂心血管内科。\n"
            + AnswerParser.MARKER + "\n"
            + "{\"verdict\":\"RECOMMEND\",\"dept\":\"心血管内科\",\"confidence\":0.82,"
            + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.82}],"
            + "\"note\":\"活动后胸闷\",\"cites\":[1]}";

    private static final String RAW_ASK = "请补充一下持续多久、有没有向左肩放射。\n"
            + AnswerParser.MARKER + "\n{\"verdict\":\"ASK\"}";

    private static final String RAW_INFO = "根据片段，胸闷需要记录诱因。\n"
            + AnswerParser.MARKER + "\n{\"verdict\":\"INFO\"}";

    /** 后台 JSON Mode 补判只返回的结论 JSON（没有自然语言、没有分隔符） */
    private static final String REPAIR_JSON_RECOMMEND = "{\"verdict\":\"RECOMMEND\",\"dept\":\"心血管内科\","
            + "\"confidence\":0.82,\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.82}],"
            + "\"note\":\"活动后胸闷\",\"cites\":[1]}";

    /** 只含结论 JSON、没有任何自然语言：用户看不到 delta，可用于验证"降级只在用户未看到内容时" */
    private static final String RAW_RECOMMEND_JSON_ONLY = AnswerParser.MARKER + "\n"
            + "{\"verdict\":\"RECOMMEND\",\"dept\":\"心血管内科\",\"confidence\":0.82,"
            + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.82}],"
            + "\"note\":\"活动后胸闷\",\"cites\":[1]}";

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private ChatToolTraceMapper traceMapper;
    private GuideService guideService;
    private RagService ragService;
    private HealthProfileService healthProfileService;
    private MemoryInjectionService memoryInjectionService;
    private RecommendableDepts recommendableDepts;
    private SysConfigService sysConfigService;
    private AgentProperties props;
    private AtomicLong now;
    private LongSupplier clock;
    private final AtomicInteger messageIdSeq = new AtomicInteger();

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

        when(messageMapper.insert(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage message = invocation.getArgument(0);
            if (message.getId() == null) {
                message.setId("m-" + messageIdSeq.incrementAndGet());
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
        when(guideService.saveConclusion(any(), any(), any(), any(), any())).thenReturn(conclusion());
        when(guideService.saveConclusion(any(), any(), any(), any(), any(), any())).thenReturn(conclusion());
        when(guideService.saveConclusion(any(), any(), any(), any(), any(), any(), any())).thenReturn(conclusion());

        props = new AgentProperties();
        // 本测试类覆盖 marker 模式（传统分隔符 + 补判/降级全矩阵）；默认 tool 模式由 TerminalToolLoopTest 专门覆盖
        props.setTerminalMode("marker");
        now = new AtomicLong(1_000L);
        clock = now::get;
    }

    // —— 基本闭环 ——

    @Test
    @DisplayName("模型未调工具直接出推荐：出口硬闸强制补一次检索后再出卡，不产出零检索推荐卡")
    void directRecommendWithoutToolCallIsForcedThroughRag() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        // 模型自己没检索，出口硬闸必须替它补一次真实检索
        tool.results.add(ToolExecution.okRag("{}",
                rag("胸口闷三天", hit("c1", "胸痛鉴别", "活动后胸闷、休息可缓解，需排查心脏来源。"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷三天", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(1, model.calls.size(), "没有工具调用时只应有一次模型往返");
        assertEquals(1, tool.executeCount, "零检索推荐必须被出口硬闸强制补检一次");
        assertThat(model.calls.get(0).tools()).isNotEmpty();
        assertThat(model.calls.get(0).systemContent()).contains("TOOL_RULES");
        assertThat(emitter.eventNames()).containsSubsequence("status", "meta", "result", "done");
        assertThat(emitter.eventNames()).doesNotContain("tool_call", "tool_result", "error");

        JsonNode meta = emitter.payloadOf("meta");
        assertEquals(1, meta.path("llmCalls").asInt());
        assertEquals(0, meta.path("toolCalls").asInt());
        assertEquals(1, meta.path("retrievals").asInt(), "强制补检要如实计入 meta");
        assertTrue(meta.path("parseOk").asBoolean());
        assertFalse(meta.path("fallback").asBoolean());

        // 强制补检不写工具轨迹（它不是模型发起的工具调用），证据快照 agent_trace 仍为空
        verify(traceMapper, never()).insert(any(ChatToolTrace.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<GuideService.AgentTraceNode>> traceCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<RagContext> contextCaptor = ArgumentCaptor.forClass(RagContext.class);
        verify(guideService).saveConclusion(any(), any(), contextCaptor.capture(), any(), any(),
                traceCaptor.capture());
        assertTrue(traceCaptor.getValue().isEmpty());
        assertThat(contextCaptor.getValue().chunks()).isNotEmpty();
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("推荐结论零检索且强制补检零命中：绝不产出零检索推荐卡，降级为普通助手消息 + done")
    void recommendWithoutRetrievalAndNoEvidenceDegradesToPlainMessage() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸口闷三天")));  // 零命中
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(tool)).run("u1", session, "胸口闷三天", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(1, tool.executeCount);
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        assertThat(emitter.eventNames()).doesNotContain("result", "error");
        assertEquals(1, emitter.payloadOf("meta").path("retrievals").asInt());
        assertFalse(emitter.payloadOf("meta").path("fallback").asBoolean());
        // 患者已经看到的正文落成普通 AI 消息，不出卡、不占追问轮次
        assertThat(messagesOf(MessageRole.AI)).hasSize(1);
        assertEquals(0, session.getAskRound());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("零检索推荐经强制补检只命中其他科室：不出无依据推荐卡，降级普通 AI 消息 + done")
    void forcedRetrievalWithoutGroundedDeptDoesNotEmitCard() {
        when(recommendableDepts.snapshot()).thenReturn(new RecommendableDepts.Snapshot(
                List.of(dept("d-cardio", "心血管内科"), dept("d-gastro", "消化内科")), 2));
        FakeChatModel model = new FakeChatModel();
        // 模型在没有检索的情况下直接猜「心血管内科」
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        // 强制检索只命中消化内科的片段：猜的科室没有被检索证据支撑
        tool.results.add(ToolExecution.okRag("{}", rag("胸口闷三天",
                hit("c1", "胃炎鉴别", "上腹不适伴反酸需排查消化系统来源。", "d-gastro"))));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(tool)).run("u1", session, "胸口闷三天", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(1, tool.executeCount);
        assertThat(emitter.eventNames()).doesNotContain("result", "error");
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        assertEquals(1, emitter.payloadOf("meta").path("retrievals").asInt());
        assertEquals(0, session.getAskRound());
        assertThat(messagesOf(MessageRole.AI)).hasSize(1);
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("先 rag_search 再回答：工具轨迹按序落库、tool 消息带注号、SSE 暴露工具与元信息")
    void ragSearchThenAnswer() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("call-1", "rag_search", "{\"query\":\"活动后胸闷\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{\"raw\":\"full\"}", rag("活动后胸闷",
                hit("c1", "胸痛鉴别", "活动后胸闷、休息可缓解，需排查心脏来源。"),
                hit("c2", "心内科就诊", "胸痛伴气短应尽快就诊心内科。"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷三天", List.of(), USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size());
        assertThat(emitter.eventNames()).containsSubsequence(
                "status", "tool_call", "tool_result", "meta", "result", "done");
        JsonNode toolCall = emitter.payloadOf("tool_call");
        assertEquals("call-1", toolCall.path("callId").asText());
        assertEquals("rag_search", toolCall.path("tool").asText());
        List<String> stages = emitter.payloadsOf("status").stream()
                .map(node -> node.path("stage").asText()).toList();
        assertThat(stages).contains("analyzing", "tool", "answering");
        assertThat(emitter.payloadsOf("status").stream()
                .filter(node -> "tool".equals(node.path("stage").asText()))
                .allMatch(node -> "rag_search".equals(node.path("tool").asText()))).isTrue();

        // 第二次模型调用应能看到 assistant.tool_calls 与 tool 结果，且结果已按注号编号
        String secondCallMessages = model.calls.get(1).allContents();
        assertThat(secondCallMessages).contains("注1").contains("注2");

        ArgumentCaptor<ChatToolTrace> traceCaptor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper).insert(traceCaptor.capture());
        ChatToolTrace trace = traceCaptor.getValue();
        assertEquals(1, trace.getSeq());
        assertEquals("rag_search", trace.getToolName());
        assertEquals("call-1", trace.getToolCallId());
        assertEquals(USER_MESSAGE_ID, trace.getMessageId());
        assertEquals(SESSION_ID, trace.getSessionId());
        assertEquals(ToolTraceStatus.OK, trace.getStatus());
        assertThat(trace.getArguments()).contains("活动后胸闷");

        JsonNode meta = emitter.payloadOf("meta");
        assertEquals(2, meta.path("llmCalls").asInt());
        assertEquals(1, meta.path("toolCalls").asInt());
        assertEquals(1, meta.path("retrievals").asInt());
        assertTrue(meta.path("parseOk").asBoolean());
    }

    @Test
    @DisplayName("meta 汇总 token 与缓存命中：多轮 usage 累加，缺失不编造")
    void metaSumsUsage() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(new ChatTurnResult(null,
                List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}")),
                "tool_calls", new com.guide.llm.client.Usage(100, 20, 120, 80)));
        model.responses.add(new ChatTurnResult(RAW_RECOMMEND, List.of(), "stop",
                new com.guide.llm.client.Usage(50, 10, 60, 40)));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        JsonNode meta = emitter.payloadOf("meta");
        assertEquals(150, meta.path("promptTokens").asInt());
        assertEquals(30, meta.path("completionTokens").asInt());
        assertEquals(120, meta.path("promptCacheHitTokens").asInt());
        assertTrue(meta.path("latencyMs").asLong() >= 0);
    }

    @Test
    @DisplayName("追问分支：落 question、追问轮次 +1、不出结论，meta 先于 question/done")
    void askBranch() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(RAW_ASK, List.of()));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertThat(emitter.eventNames()).containsSubsequence("meta", "question", "done");
        assertEquals(1, session.getAskRound());
        verify(sessionMapper).incrementAskRound(session.getId());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());
        assertThat(messagesOf(MessageRole.QUESTION)).hasSize(1);
        assertTrue(emitter.payloadOf("meta").path("parseOk").asBoolean());
    }

    // —— 协议漏写：后台 JSON Mode 静默补判 + 极端降级（工单 02）——

    @Test
    @DisplayName("漏写协议但有正文：后台补判 ASK，原正文落 question、轮次 +1、补判 token 计入 meta，且不补发 delta")
    void protocolOmissionRepairedAsAsk() {
        String body = "请补充一下症状持续多久了，有没有向其他部位放射。";
        FakeChatModel model = new FakeChatModel();
        model.responses.add(new ChatTurnResult(body, List.of(), "stop",
                new com.guide.llm.client.Usage(100, 20, 120)));
        model.jsonResponses.add(new ChatTurnResult("{\"verdict\":\"ASK\"}", List.of(), "stop",
                new com.guide.llm.client.Usage(30, 5, 35)));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "我腰部疼痛持续很久了", List.of(),
                USER_MESSAGE_ID, emitter);

        assertThat(model.calls).hasSize(1);
        assertThat(model.jsonCalls).hasSize(1);
        assertThat(emitter.eventNames()).doesNotContain("error");
        assertThat(emitter.eventNames()).containsSubsequence("meta", "question", "done");
        assertEquals(1, session.getAskRound());
        List<ChatMessage> questions = messagesOf(MessageRole.QUESTION);
        assertThat(questions).hasSize(1);
        assertThat(questions.get(0).getContent()).isEqualTo(body);

        JsonNode meta = emitter.payloadOf("meta");
        assertTrue(meta.path("parseOk").asBoolean());
        assertEquals(130, meta.path("promptTokens").asInt());
        assertEquals(25, meta.path("completionTokens").asInt());

        // 补判不再向用户下发任何新的 delta：气泡内容仍只有原正文
        String deltas = emitter.payloadsOf("delta").stream()
                .map(node -> node.path("text").asText()).reduce("", String::concat);
        assertThat(deltas).isEqualTo(body).doesNotContain("verdict").doesNotContain(AnswerParser.MARKER);

        // 补判消息带原上下文 + 已生成正文 + 只要 JSON 的简短指令
        List<ChatMsg> repairMessages = model.jsonCalls.get(0);
        assertThat(repairMessages).anyMatch(message ->
                "assistant".equals(message.role()) && body.equals(message.content()));
        assertThat(repairMessages.get(repairMessages.size() - 1).content()).contains("verdict");
    }

    @Test
    @DisplayName("结论分隔符后 JSON 非法：同样后台补判恢复，气泡只保留分隔符前的可见正文")
    void protocolOmissionWithInvalidJsonAfterMarkerIsRepaired() {
        String body = "请补充一下疼痛是刺痛还是胀痛。";
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(body + "\n" + AnswerParser.MARKER + "\n{这不是合法 JSON", List.of()));
        model.jsonResponses.add(new ChatTurnResult("{\"verdict\":\"ASK\"}", List.of(), "stop", null));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "我腰部疼痛持续很久了", List.of(),
                USER_MESSAGE_ID, emitter);

        assertThat(emitter.eventNames()).doesNotContain("error");
        assertThat(emitter.eventNames()).containsSubsequence("meta", "question", "done");
        List<ChatMessage> questions = messagesOf(MessageRole.QUESTION);
        assertThat(questions).hasSize(1);
        assertThat(questions.get(0).getContent()).isEqualTo(body);
        String deltas = emitter.payloadsOf("delta").stream()
                .map(node -> node.path("text").asText()).reduce("", String::concat);
        assertThat(deltas).isEqualTo(body).doesNotContain(AnswerParser.MARKER);
    }

    @Test
    @DisplayName("漏写协议但有正文：后台补判 INFO，落 info、不占追问轮次、不出结论卡")
    void protocolOmissionRepairedAsInfo() {
        String body = "根据知识片段，胸闷需要记录诱因。";
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(body, List.of()));
        model.jsonResponses.add(new ChatTurnResult("{\"verdict\":\"INFO\"}", List.of(), "stop", null));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertThat(emitter.eventNames()).doesNotContain("error", "result", "question");
        assertThat(emitter.eventNames()).containsSubsequence("meta", "info", "done");
        assertThat(emitter.payloadOf("info").path("content").asText()).isEqualTo(body);
        assertEquals(0, session.getAskRound());
        assertThat(messagesOf(MessageRole.INFO)).hasSize(1);
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("漏写协议补判 RECOMMEND 且零检索：出口硬闸同样接管，先强制补检再出卡")
    void protocolOmissionRepairedAsRecommend() {
        String body = "结合知识片段，建议挂心血管内科。";
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(body, List.of()));
        model.jsonResponses.add(new ChatTurnResult(REPAIR_JSON_RECOMMEND, List.of(), "stop",
                new com.guide.llm.client.Usage(12, 4, 16)));
        StubRagTool tool = stubRagTool();
        // 补判恢复的 verdict 同样受出口硬闸约束：零检索推荐必须补一次真实检索
        tool.results.add(ToolExecution.okRag("{}", rag("胸口闷三天", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(tool)).run("u1", session, "胸口闷三天", List.of(),
                USER_MESSAGE_ID, emitter);

        assertThat(emitter.eventNames()).doesNotContain("error");
        assertThat(emitter.eventNames()).containsSubsequence("meta", "result", "done");
        assertEquals(1, tool.executeCount, "补判恢复的零检索推荐也要强制补检");
        assertEquals(1, emitter.payloadOf("meta").path("retrievals").asInt());
        assertTrue(emitter.payloadOf("meta").path("parseOk").asBoolean());
        assertThat(messagesOf(MessageRole.AI)).hasSize(1);
        ArgumentCaptor<String> rawCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<RagContext> contextCaptor = ArgumentCaptor.forClass(RagContext.class);
        verify(guideService).saveConclusion(any(), any(), contextCaptor.capture(), rawCaptor.capture(),
                any(), any());
        assertThat(contextCaptor.getValue().chunks()).isNotEmpty();
        assertThat(rawCaptor.getValue())
                .contains(body)
                .contains(AnswerParser.MARKER)
                .contains("\"verdict\":\"RECOMMEND\"");
        assertEquals(0, session.getAskRound());
    }

    @Test
    @DisplayName("后台补判调用失败：降级普通助手消息 + done，不发 error、不占追问轮次、不出结论卡")
    void repairFailureDegradesToPlainAssistantWithoutError() {
        String body = "我理解您的腰部疼痛持续很久了，想再确认一下疼痛的性质和诱因。";
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(body, List.of()));
        model.jsonResponses.add(new BizException(ErrorCode.LLM_CALL_FAILED, "补判超时"));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "我腰部疼痛持续很久了", List.of(),
                USER_MESSAGE_ID, emitter);

        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        assertThat(emitter.eventNames()).doesNotContain("error", "question", "info", "result");
        assertThat(countEvents(emitter, "meta")).isEqualTo(1);
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        assertFalse(emitter.payloadOf("meta").path("parseOk").asBoolean());
        assertEquals(0, session.getAskRound());
        List<ChatMessage> aiMessages = messagesOf(MessageRole.AI);
        assertThat(aiMessages).hasSize(1);
        assertThat(aiMessages.get(0).getContent()).isEqualTo(body);
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());
        verify(ragService, never()).retrieve(any());
        assertEquals(1, model.calls.size(), "补判失败不再重试流式调用");
    }

    @Test
    @DisplayName("后台补判结果仍不可解析：同样降级普通助手消息 + done，不发 error")
    void repairUnparseableDegradesToPlainAssistant() {
        String body = "您这种情况还需要补充一些信息才能判断。";
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(body, List.of()));
        model.jsonResponses.add(new ChatTurnResult("这不是一个合法的 JSON", List.of(), "stop", null));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(stubRagTool())).run("u1", session(), "我不舒服", List.of(),
                USER_MESSAGE_ID, emitter);

        assertThat(emitter.eventNames()).doesNotContain("error", "question", "info", "result");
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        assertFalse(emitter.payloadOf("meta").path("parseOk").asBoolean());
        assertThat(messagesOf(MessageRole.AI)).hasSize(1);
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("硬超时后漏写协议：不再发起后台补判，直接降级普通 AI 消息 + done")
    void hardTimedOutSkipsRepairAndDegradesToPlainAssistant() {
        String body = "您这种胸闷还需要补充持续时间与诱因，才能进一步判断。";
        FakeChatModel model = new FakeChatModel();
        // 终答在硬超时之后才回来：正文照常交付，但不能再为补判另起一次阻塞调用
        model.beforeRespond = () -> now.addAndGet(30_000L);
        model.responses.add(result(body, List.of()));
        model.jsonResponses.add(new ChatTurnResult("{\"verdict\":\"INFO\"}", List.of(), "stop", null));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertThat(model.jsonCalls).isEmpty();
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        assertThat(emitter.eventNames()).doesNotContain("error", "result", "info", "question");
        assertFalse(emitter.payloadOf("meta").path("parseOk").asBoolean());
        assertEquals(0, session.getAskRound());
        assertThat(messagesOf(MessageRole.AI)).hasSize(1);
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());
    }

    // —— 安全下限：mustRetrieve 与"降级只在用户未看到内容时" ——

    @Test
    @DisplayName("必须检索却未检索且用户未看到内容：降级旧链路强制检索，meta 只一次且 fallback=true")
    void mustRetrieveViolationFallsBackToLegacyWhenNothingWasShown() {
        FakeChatModel model = new FakeChatModel();
        // 只有结论 JSON、没有自然语言 ⇒ 用户尚未看到任何 delta，允许降级
        model.responses.add(result(RAW_RECOMMEND_JSON_ONLY, List.of()));
        stubLegacyAnswer(RAW_RECOMMEND);
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(stubRagTool())).run("u1", session(), "胸口闷三天", List.of(),
                USER_MESSAGE_ID, true, emitter);

        assertThat(countEvents(emitter, "meta")).isEqualTo(1);
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        assertThat(emitter.eventNames()).containsSubsequence("meta", "result", "done");
        JsonNode meta = emitter.payloadOf("meta");
        assertTrue(meta.path("fallback").asBoolean(), "降级必须写进 meta");
        assertTrue(meta.path("parseOk").asBoolean(), "降级前 agent 自身解析成功");
        // 强制检索：旧链路真正跑了 retrieve + streamAnswer
        verify(ragService).retrieve(any());
        verify(ragService).streamAnswer(any(), any(), any());
    }

    @Test
    @DisplayName("必须检索却未检索但用户已看到正文（资料回答）：降级普通 AI 消息 + done，不再 error")
    void mustRetrieveInfoViolationAfterVisibleOutputDegradesToPlainMessage() {
        FakeChatModel model = new FakeChatModel();
        // 用 INFO 验证保留的安全下限：RECOMMEND 已由出口硬闸无条件接管（见上面的强制补检用例）
        model.responses.add(result(RAW_INFO, List.of()));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "胸口闷三天", List.of(),
                USER_MESSAGE_ID, true, emitter);

        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        assertThat(emitter.eventNames()).doesNotContain("error", "result", "info", "question");
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        assertFalse(emitter.payloadOf("meta").path("fallback").asBoolean());
        assertEquals(0, session.getAskRound());
        assertThat(messagesOf(MessageRole.AI)).hasSize(1);
        verify(ragService, never()).retrieve(any());
        verify(ragService, never()).streamAnswer(any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("必须检索却未检索、后台补判为 INFO 且正文已展示：同样降级普通 AI 消息，不弹 error")
    void mustRetrieveInfoAfterRepairDegradesToPlainMessage() {
        String body = "根据知识片段，胸闷需要记录诱因与持续时间。";
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(body, List.of()));
        model.jsonResponses.add(new ChatTurnResult("{\"verdict\":\"INFO\"}", List.of(), "stop", null));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "胸口闷三天", List.of(),
                USER_MESSAGE_ID, true, emitter);

        assertThat(model.jsonCalls).hasSize(1);
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        assertThat(emitter.eventNames()).doesNotContain("error", "result", "info", "question");
        assertTrue(emitter.payloadOf("meta").path("parseOk").asBoolean(), "补判成功：结构化尾巴恢复");
        assertEquals(0, session.getAskRound());
        List<ChatMessage> aiMessages = messagesOf(MessageRole.AI);
        assertThat(aiMessages).hasSize(1);
        assertThat(aiMessages.get(0).getContent()).isEqualTo(body);
        verify(ragService, never()).retrieve(any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("追问满上限但零检索且模型返回 ASK：先强制检索，再基于真实片段出结论卡（不出零检索兜底卡）")
    void forceConclusionWithoutRetrievalForcesRagBeforeCard() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(RAW_ASK, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}",
                rag("腰部疼痛", hit("c1", "腰痛分诊", "腰痛伴下肢放射痛需排查腰椎间盘突出。"))));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();
        session.setAskRound(3);  // 追问预算已满 ⇒ prepared.forceConclusion()=true

        loop(model, List.of(tool)).run("u1", session, "腰部疼痛持续很久了", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(1, tool.executeCount, "强制结论轮零检索必须先补一次检索");
        assertThat(emitter.eventNames()).doesNotContain("error", "question");
        assertThat(emitter.eventNames()).containsSubsequence("meta", "result", "done");
        assertEquals(1, emitter.payloadOf("meta").path("retrievals").asInt());

        ArgumentCaptor<RagContext> contextCaptor = ArgumentCaptor.forClass(RagContext.class);
        verify(guideService).saveConclusion(any(), any(), contextCaptor.capture(), any(), any(), any());
        assertThat(contextCaptor.getValue().chunks()).isNotEmpty();
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("追问满上限、零检索且强制补检零命中：不出零检索兜底结论卡")
    void forceConclusionWithoutRetrievalAndNoEvidenceDoesNotEmitCard() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(RAW_ASK, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("腰部疼痛")));  // 零命中
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();
        session.setAskRound(3);

        loop(model, List.of(tool)).run("u1", session, "腰部疼痛持续很久了", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(1, tool.executeCount);
        assertThat(emitter.eventNames()).doesNotContain("result", "question", "error");
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "done");
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("必须检索但最终判定为追问：不按违规处理（规则/模型都可终止为追问）")
    void mustRetrieveAllowsAskVerdict() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(RAW_ASK, List.of()));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatSession session = session();

        loop(model, List.of(stubRagTool())).run("u1", session, "胸口闷", List.of(),
                USER_MESSAGE_ID, true, emitter);

        assertThat(emitter.eventNames()).containsSubsequence("meta", "question", "done");
        assertFalse(emitter.payloadOf("meta").path("fallback").asBoolean());
        assertEquals(1, session.getAskRound());
        verify(ragService, never()).retrieve(any());
    }

    // —— 空输出（§9.1） ——

    @Test
    @DisplayName("空内容且无工具调用：追加『请调用工具或直接回答』重试一次，第二次正常回答")
    void emptyOutputRetriesOnceThenAnswers() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result("", List.of()));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸口闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size(), "空输出必须重试一次");
        assertThat(model.calls.get(1).allContents()).contains("请调用工具或直接回答");
        assertThat(emitter.eventNames()).containsSubsequence("meta", "result", "done");
        assertFalse(emitter.payloadOf("meta").path("fallback").asBoolean());
    }

    @Test
    @DisplayName("重试后仍空内容：用户未看到任何内容时降级旧链路，meta 只一次且 fallback=true")
    void emptyOutputTwiceFallsBackToLegacy() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result("", List.of()));
        model.responses.add(result(null, List.of()));
        stubLegacyAnswer(RAW_RECOMMEND);
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(stubRagTool())).run("u1", session(), "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size(), "只重试一次，不再继续空转");
        assertThat(countEvents(emitter, "meta")).isEqualTo(1);
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        // 事件顺序：meta 在旧链路终态事件之前，done 只由旧链路发一次
        assertThat(emitter.eventNames()).containsSubsequence("meta", "result", "done");
        assertThat(emitter.payloadOf("meta").path("fallback").asBoolean()).isTrue();
        verify(ragService).retrieve(any());
        verify(ragService).streamAnswer(any(), any(), any());
    }

    // —— 重复调用（§9.1） ——

    @Test
    @DisplayName("重复相同工具 + 相同参数：不重复执行，返回上次结果并提示『已调用过』")
    void duplicateToolCallReusesPreviousResult() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(null, List.of(new ToolCall("c2", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertEquals(1, tool.executeCount, "相同工具与参数不得重复执行");
        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper, times(2)).insert(captor.capture());
        List<ChatToolTrace> traces = captor.getAllValues();
        assertEquals(ToolTraceStatus.OK, traces.get(0).getStatus());
        assertEquals(ToolTraceStatus.OK, traces.get(1).getStatus());
        assertEquals(2, traces.get(1).getSeq());
        assertThat(traces.get(1).getResult()).contains("已调用过");

        // 第三次模型调用才看到 c2 的 tool 消息（第二次调用返回 c2，循环处理后才进入下一次调用）
        ChatMsg duplicateTool = model.calls.get(2).messages().stream()
                .filter(message -> "tool".equals(message.role()) && "c2".equals(message.toolCallId()))
                .findFirst().orElseThrow();
        assertThat(duplicateTool.content()).contains("已调用过").contains("注1");
        assertThat(emitter.eventNames()).contains("result", "done");
        assertEquals(2, emitter.payloadOf("meta").path("toolCalls").asInt());
    }

    @Test
    @DisplayName("连续三次相同调用：强制收尾，下一次模型调用不带工具，仍能出答案")
    void threeConsecutiveIdenticalCallsForceWrapUp() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(null, List.of(new ToolCall("c2", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(null, List.of(new ToolCall("c3", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertEquals(1, tool.executeCount);
        assertEquals(4, model.calls.size());
        assertThat(model.calls.get(3).tools()).isEmpty();
        assertThat(model.calls.get(3).allContents()).contains("预算已用尽");
        assertThat(emitter.eventNames()).contains("result", "done");
    }

    // —— 模型调用失败（§9 矩阵） ——

    @Test
    @DisplayName("模型已下发正文后调用失败：不重试、不重复生成，error + done")
    void llmFailureAfterVisibleDeltaDoesNotRetry() {
        FakeChatModel model = new FakeChatModel();
        // 正文超过短缓冲 80 字：断开前已经真正下发给用户
        model.responses.add(new FailureAfterDelta("这是已经下发给用户的半句".repeat(10),
                new BizException(ErrorCode.LLM_CALL_FAILED, "上游断流")));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(stubRagTool())).run("u1", session(), "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(1, model.calls.size(), "用户已看到正文后不得重试，避免半句 + 重新生成");
        assertThat(emitter.eventNames()).containsSubsequence("delta", "meta", "error", "done");
        assertThat(emitter.eventNames()).doesNotContain("result");
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        assertFalse(emitter.payloadOf("meta").path("fallback").asBoolean());
        verify(ragService, never()).retrieve(any());
    }

    @Test
    @DisplayName("模型调用失败且未输出、未执行工具：重试 1 次后成功（失败往返计入预算）")
    void llmFailureRetriesOnceThenAnswers() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(new BizException(ErrorCode.LLM_CALL_FAILED, "上游超时"));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸口闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size());
        assertThat(emitter.eventNames()).containsSubsequence("meta", "result", "done");
        assertFalse(emitter.payloadOf("meta").path("fallback").asBoolean());
        assertEquals(2, emitter.payloadOf("meta").path("llmCalls").asInt());
    }

    @Test
    @DisplayName("模型调用失败但本轮已执行工具：不重试、不重复生成，error + done")
    void llmFailureAfterToolExecutionDoesNotRetry() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(new BizException(ErrorCode.LLM_CALL_FAILED, "上游断流"));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size(), "已执行工具后不得重试（避免工具副作用与重复生成）");
        assertThat(emitter.eventNames()).containsSubsequence("meta", "error", "done");
        assertThat(emitter.eventNames()).doesNotContain("result");
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        assertFalse(emitter.payloadOf("meta").path("fallback").asBoolean());
    }

    @Test
    @DisplayName("模型调用重试仍失败：用户未看到内容且未执行工具时降级旧链路")
    void llmFailureTwiceFallsBackToLegacy() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(new BizException(ErrorCode.LLM_CALL_FAILED, "上游超时"));
        model.responses.add(new BizException(ErrorCode.LLM_CALL_FAILED, "上游仍超时"));
        stubLegacyAnswer(RAW_RECOMMEND);
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(stubRagTool())).run("u1", session(), "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size(), "最多重试一次");
        assertThat(countEvents(emitter, "meta")).isEqualTo(1);
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        assertThat(emitter.eventNames()).containsSubsequence("meta", "result", "done");
        assertThat(emitter.payloadOf("meta").path("fallback").asBoolean()).isTrue();
        verify(ragService).retrieve(any());
        verify(ragService).streamAnswer(any(), any(), any());
    }

    @Test
    @DisplayName("客户端断开（SSE_DISCONNECT）：不重试、不降级，直接上抛")
    void clientDisconnectRethrowsImmediately() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(new BizException(ErrorCode.SSE_DISCONNECT, "连接已断开"));
        RecordingEmitter emitter = new RecordingEmitter();

        assertThrows(BizException.class, () ->
                loop(model, List.of(stubRagTool())).run("u1", session(), "胸口闷", List.of(),
                        USER_MESSAGE_ID, emitter));

        assertEquals(1, model.calls.size(), "断开不重试");
        verify(ragService, never()).retrieve(any());
        verify(ragService, never()).streamAnswer(any(), any(), any());
    }

    @Test
    @DisplayName("INTERNAL_ERROR（非断开，如请求体序列化失败）：按失败矩阵走重试→降级，不误判为断开")
    void internalErrorGoesThroughRetryFallbackMatrix() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(new BizException(ErrorCode.INTERNAL_ERROR, "请求体序列化失败"));
        model.responses.add(new BizException(ErrorCode.INTERNAL_ERROR, "请求体序列化失败"));
        stubLegacyAnswer(RAW_RECOMMEND);
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(stubRagTool())).run("u1", session(), "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size(), "INTERNAL_ERROR 不是断开：重试 1 次");
        assertThat(countEvents(emitter, "meta")).isEqualTo(1);
        assertThat(emitter.eventNames()).containsSubsequence("meta", "result", "done");
        assertThat(emitter.payloadOf("meta").path("fallback").asBoolean()).isTrue();
        verify(ragService).retrieve(any());
        verify(ragService).streamAnswer(any(), any(), any());
    }

    // —— 预算 ——

    @Test
    @DisplayName("工具次数预算：用尽后下一次调用不带工具，仍能出答案")
    void toolBudgetExhaustionStillAnswers() {
        props.setMaxToolCalls(1);
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size());
        assertThat(model.calls.get(1).tools()).isEmpty();
        assertThat(emitter.eventNames()).contains("result", "done");
        assertEquals(1, emitter.payloadOf("meta").path("toolCalls").asInt());
    }

    @Test
    @DisplayName("检索次数预算：同一响应里的第二个 rag_search 被预算拒绝（status=budget），仍能出答案")
    void retrievalBudgetRefusesSecondSearch() {
        props.setMaxRetrievals(1);
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(
                new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"),
                new ToolCall("c2", "rag_search", "{\"query\":\"心慌\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper, times(2)).insert(captor.capture());
        List<ChatToolTrace> traces = captor.getAllValues();
        assertEquals(ToolTraceStatus.OK, traces.get(0).getStatus());
        assertEquals(ToolTraceStatus.BUDGET, traces.get(1).getStatus());
        assertEquals(2, traces.get(1).getSeq());
        assertThat(emitter.eventNames()).contains("result", "done");
        assertEquals(1, emitter.payloadOf("meta").path("retrievals").asInt());
    }

    @Test
    @DisplayName("模型往返预算：最后一轮不带工具，仍能收敛到终答")
    void llmRoundBudgetStillAnswers() {
        props.setMaxLlmRounds(2);
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size());
        assertThat(model.calls.get(1).tools()).isEmpty();
        assertThat(emitter.eventNames()).contains("result", "done");
    }

    @Test
    @DisplayName("往返预算耗尽仍无有效回答：收尾轮去工具后仍空 → 用户未看到内容则降级旧链路")
    void budgetExhaustionWithoutAnswerFallsBack() {
        props.setMaxLlmRounds(2);
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result("", List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        stubLegacyAnswer(RAW_RECOMMEND);
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertEquals(2, model.calls.size());
        assertThat(model.calls.get(1).tools()).isEmpty();
        assertThat(model.calls.get(1).allContents()).contains("预算已用尽");
        assertThat(emitter.payloadOf("meta").path("fallback").asBoolean()).isTrue();
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        verify(ragService).retrieve(any());
    }

    @Test
    @DisplayName("软超时：到达后注入收尾提示，下一次调用不带工具并出答案")
    void softTimeoutWrapsUp() {
        FakeChatModel model = new FakeChatModel();
        AtomicInteger round = new AtomicInteger();
        // 只在第一次模型调用时推进到软超时，第二次保持不越过硬超时
        model.beforeRespond = () -> {
            if (round.getAndIncrement() == 0) {
                now.addAndGet(20_000L);
            }
        };
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertThat(model.calls.get(1).tools()).isEmpty();
        assertThat(model.calls.get(1).allContents()).contains("预算已用尽");
        assertThat(emitter.eventNames()).contains("result", "done");
    }

    @Test
    @DisplayName("硬超时：不再抛异常；用户未看到内容也不降级（硬超时后禁止重跑），meta + error + done")
    void hardTimeoutStops() {
        // 第一次取时钟是 run 开始的 start，第二次取时钟（进入循环）已到硬超时
        AtomicInteger tick = new AtomicInteger();
        clock = () -> tick.getAndIncrement() == 0 ? 0L : 30_000L;
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(stubRagTool())).run("u1", session(), "胸口闷", List.of(),
                USER_MESSAGE_ID, emitter);

        assertThat(model.calls).isEmpty();
        verify(traceMapper, never()).insert(any(ChatToolTrace.class));
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        assertThat(emitter.eventNames()).containsSubsequence("meta", "error", "done");
        assertThat(countEvents(emitter, "done")).isEqualTo(1);
        assertFalse(emitter.payloadOf("meta").path("fallback").asBoolean());
        verify(ragService, never()).retrieve(any());
    }

    @Test
    @DisplayName("当前轮证据 7k：超限尾部截断并追加固定提示；轨迹仍保存完整结果")
    void evidenceBudgetTailTruncation() {
        props.setEvidenceTokenBudget(20);
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        String longContent = "活动后胸闷休息可缓解但反复发作需要尽快排查心脏来源以及伴随症状";
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷",
                hit("c1", "长标题一", longContent + longContent),
                hit("c2", "长标题二", longContent + longContent))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        String secondCall = model.calls.get(1).allContents();
        assertThat(secondCall).contains(EvidenceBudget.TRUNCATION_MARKER);
        assertThat(secondCall).contains("\"truncated\":true");
        // 截断后工具被关闭，下一轮不带工具，仍能出答案
        assertThat(model.calls.get(1).tools()).isEmpty();
        assertThat(emitter.eventNames()).contains("result", "done");

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper).insert(captor.capture());
        // 轨迹不受 5k 截断：完整正文仍在，且 truncated=false
        assertThat(captor.getValue().getResult()).contains(longContent + longContent);
        assertThat(captor.getValue().getResult()).contains("\"truncated\":false");
        assertThat(captor.getValue().getResult()).doesNotContain(EvidenceBudget.TRUNCATION_MARKER);
    }

    @Test
    @DisplayName("Agent 工具循环透传父块背景分区，且父块触及 8k 上限不阻断同轮后续 rag_search")
    void agentLoopRendersParentContextBucketWithoutBlockingChildSearch() {
        props.setParentContextTokenBudget(12);
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(null, List.of(new ToolCall("c2", "rag_search", "{\"query\":\"心悸\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));

        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", new RagSearchResult(
                "胸闷",
                List.of(hit("ch1", "胸闷", "胸闷子块正文")),
                List.of(),
                List.of(new RagSearchResult.ParentContextItem("p1", "doc1", "胸闷节",
                        "这是一个很长很长的父块背景正文会超过十二个令牌", 0.02)),
                null)));
        tool.results.add(ToolExecution.okRag("{}", rag("心悸", hit("ch2", "心悸", "心悸子块正文"))));

        RecordingEmitter emitter = new RecordingEmitter();
        loop(model, List.of(tool)).run("u1", session(), "胸口闷心悸", List.of(), USER_MESSAGE_ID, emitter);

        String secondCallPrompt = model.calls.get(1).allContents();
        assertThat(secondCallPrompt)
                .contains("\"backgroundContexts\"")
                .contains("\"backgroundNote\"")
                .contains("\"backgroundTruncated\":true")
                .contains("\"truncated\":false");
        // 父块截断未关闭工具，第二次 rag_search 仍携带工具并正常纳入 注2
        assertThat(model.calls.get(1).tools()).isNotEmpty();
        assertThat(model.calls.get(2).allContents()).contains("注2");
        assertThat(emitter.eventNames()).contains("result", "done");
    }

    // —— 工具失败与证据编号 ——

    @Test
    @DisplayName("未知工具：写 status=error 轨迹，把错误结果回给模型，模型继续回答")
    void unknownToolReturnsErrorAndModelContinues() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "recent_visits", "{}"))));
        model.responses.add(result(RAW_INFO, List.of()));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(stubRagTool())).run("u1", session(), "我上次挂的什么科", List.of(),
                USER_MESSAGE_ID, emitter);

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper).insert(captor.capture());
        assertEquals(ToolTraceStatus.ERROR, captor.getValue().getStatus());
        assertThat(captor.getValue().getErrorMsg()).contains("未知工具");
        assertThat(model.calls.get(1).allContents()).contains("未知工具").contains("rag_search");

        JsonNode toolResult = emitter.payloadOf("tool_result");
        assertFalse(toolResult.path("ok").asBoolean());
        assertThat(emitter.eventNames()).contains("info", "done");
    }

    @Test
    @DisplayName("参数非法：错误结果回给模型，模型继续；不是静默丢弃")
    void invalidArgsReturnsError() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"\"}"))));
        model.responses.add(result(RAW_INFO, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.error("参数非法：query 不能为空"));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper).insert(captor.capture());
        assertEquals(ToolTraceStatus.ERROR, captor.getValue().getStatus());
        assertThat(model.calls.get(1).allContents()).contains("参数非法");
        assertThat(emitter.eventNames()).contains("info", "done");
    }

    @Test
    @DisplayName("跨调用按 chunkId 去重，注号连续：c1/c2 → 注1/注2，重复 c2 跳过，c3 → 注3")
    void evidenceDedupeAndCitationNumbering() {
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(
                new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"),
                new ToolCall("c2", "rag_search", "{\"query\":\"心慌\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        StubRagTool tool = stubRagTool();
        tool.results.add(ToolExecution.okRag("{}", rag("胸闷",
                hit("c1", "标题一", "正文一"), hit("c2", "标题二", "正文二"))));
        tool.results.add(ToolExecution.okRag("{}", rag("心慌",
                hit("c2", "标题二", "正文二（重复）"), hit("c3", "标题三", "正文三"))));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(tool)).run("u1", session(), "胸口闷还心慌", List.of(), USER_MESSAGE_ID, emitter);

        List<ChatMsg> secondCall = model.calls.get(1).messages();
        List<ChatMsg> toolMessages = secondCall.stream().filter(m -> "tool".equals(m.role())).toList();
        assertEquals(2, toolMessages.size());
        assertThat(toolMessages.get(0).content()).contains("注1").contains("注2");
        assertThat(toolMessages.get(1).content()).contains("注3");
        assertThat(toolMessages.get(1).content()).doesNotContain("注4");
        assertThat(emitter.eventNames()).contains("result", "done");
    }

    @Test
    @DisplayName("agent.parent-context-enabled=false 时向 rag_search 上下文透传 includeParentContexts=false")
    void agentParentContextToggleControlsToolRequest() {
        props.setParentContextEnabled(false);
        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null, List.of(new ToolCall("c1", "rag_search", "{\"query\":\"胸闷\"}"))));
        model.responses.add(result(RAW_INFO, List.of()));
        final boolean[] observed = { true };
        AgentTool capturingTool = new AgentTool() {
            @Override
            public String name() {
                return "rag_search";
            }

            @Override
            public ToolDefinition definition() {
                return stubRagTool().definition();
            }

            @Override
            public ToolExecution execute(AgentToolContext context, String argumentsJson) {
                observed[0] = context.ragRequest().includeParentContexts();
                return ToolExecution.okRag("{}", rag("胸闷", hit("c1", "标题", "正文")));
            }
        };
        RecordingEmitter emitter = new RecordingEmitter();

        loop(model, List.of(capturingTool)).run("u1", session(), "胸口闷", List.of(), USER_MESSAGE_ID, emitter);

        assertFalse(observed[0]);
    }

    // —— 夹具 ——

    private AgentLoopService loop(FakeChatModel model, List<AgentTool> tools) {
        PromptProperties prompts = new PromptProperties();
        prompts.getDiagnosis().setSystemTemplate(
                "SYS[{knowledge}][{profile}][{memory}][{parts}][{depts}][{marker}][{extra}][{tool_rules}]");
        prompts.getDiagnosis().setAgentSystemTemplate("AGENT_SYS[{marker}][{tool_rules}]");
        prompts.getDiagnosis().setAgentContextTemplate(
                "CTX[{depts}]{profile}{memory}{parts}{must_retrieve}{extra}");
        prompts.getAgent().setToolRules("TOOL_RULES");
        prompts.getAgent().setRepairInstruction(
                "上一段回复已完整展示，不要重复或改写；只输出一个含 verdict 的 JSON 对象。");

        PromptBuilder promptBuilder = new PromptBuilder(prompts);
        AgentContextBuilder contextBuilder = new AgentContextBuilder(
                promptBuilder, prompts, messageMapper, traceMapper);
        GuideTurnSupport turnSupport = new GuideTurnSupport(sessionMapper, messageMapper, JSON);
        AnswerParser answerParser = new AnswerParser(JSON);
        ToolTraceService traceService = new ToolTraceService(traceMapper, new ObjectMapper());
        LegacyGuidePipeline legacyPipeline = new LegacyGuidePipeline(messageMapper, guideService, ragService,
                answerParser, healthProfileService, memoryInjectionService, recommendableDepts,
                sysConfigService, turnSupport);
        return new AgentLoopService(props, prompts, model, new ToolRegistry(tools), traceService,
                contextBuilder, promptBuilder, answerParser, legacyPipeline, turnSupport, JSON, clock);
    }

    private ChatSession session() {
        ChatSession session = new ChatSession();
        session.setId(SESSION_ID);
        session.setUserId("u1");
        session.setStatus(SessionStatus.ONGOING);
        session.setAskRound(0);
        session.setHasResult(0);
        return session;
    }

    private GuideService.Conclusion conclusion() {
        return new GuideService.Conclusion(new GuideRecord(), new ChatDTO.ResultVO(SESSION_ID, "r1",
                "d-cardio", "心血管内科", 0.82, List.of(), "活动后胸闷", List.of(), false, null, List.of()));
    }

    private List<ChatMessage> messagesOf(MessageRole role) {
        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, org.mockito.Mockito.atLeastOnce()).insert(captor.capture());
        return captor.getAllValues().stream().filter(m -> m.getRole() == role).toList();
    }

    private long countEvents(RecordingEmitter emitter, String name) {
        return emitter.eventNames().stream().filter(name::equals).count();
    }

    /** 降级旧链路时：检索与流式生成都可编排，返回给定原始输出 */
    @SuppressWarnings("unchecked")
    private void stubLegacyAnswer(String raw) {
        when(ragService.retrieve(any())).thenReturn(new RagContext("q", "q", List.of(), 0, 0));
        when(ragService.streamAnswer(any(), any(), any())).thenAnswer(invocation -> {
            invocation.getArgument(2, Consumer.class).accept(raw);
            return raw;
        });
    }

    private static ChatTurnResult result(String content, List<ToolCall> calls) {
        return new ChatTurnResult(content, calls, calls.isEmpty() ? "stop" : "tool_calls", null);
    }

    private static RagSearchResult rag(String query, RagSearchResult.RagHit... hits) {
        // raw 也带上片段：出口硬闸的强制检索直接复用 raw（与真实 RagSearchTool 同构），
        // 否则「补检成功但 raw 为空」会被误判成零命中。
        List<ChunkHit> chunks = new ArrayList<>();
        for (RagSearchResult.RagHit hit : hits) {
            chunks.add(new ChunkHit(hit.chunkId(), hit.deptId(), hit.title(), hit.content(), hit.score()));
        }
        return new RagSearchResult(query, List.of(hits), List.of(),
                new RagContext(query, query, chunks, 0, 0));
    }

    private static RagSearchResult.RagHit hit(String chunkId, String title, String content) {
        return hit(chunkId, title, content, "d-cardio");
    }

    private static RagSearchResult.RagHit hit(String chunkId, String title, String content, String deptId) {
        return new RagSearchResult.RagHit(chunkId, deptId, title, 0.82, content);
    }

    private static Dept dept(String id, String name) {
        Dept dept = new Dept();
        dept.setId(id);
        dept.setName(name);
        dept.setEnabled(1);
        return dept;
    }

    private static StubRagTool stubRagTool() {
        return new StubRagTool();
    }

    /** 可编排的 rag_search 桩：返回预置结果，记录参数 */
    private static final class StubRagTool implements AgentTool {
        private final Deque<ToolExecution> results = new ArrayDeque<>();
        private String lastArguments;
        private int executeCount;

        @Override
        public String name() {
            return "rag_search";
        }

        @Override
        public ToolDefinition definition() {
            return ToolDefinition.function("rag_search", "检索知识库", java.util.Map.of(
                    "type", "object",
                    "properties", java.util.Map.of("query", java.util.Map.of("type", "string")),
                    "required", List.of("query")));
        }

        @Override
        public ToolExecution execute(AgentToolContext context, String argumentsJson) {
            lastArguments = argumentsJson;
            executeCount++;
            if (results.isEmpty()) {
                return ToolExecution.error("测试桩未预置结果");
            }
            return results.removeFirst();
        }
    }

    /** 模拟流式过程中已下发部分正文后断开 */
    private record FailureAfterDelta(String content, RuntimeException failure) {
    }

    /** 可编排的模型桩：按顺序返回响应（或抛出预置异常），并记录每次调用的消息/工具/选择 */
    private static final class FakeChatModel implements ChatModel {
        private final Deque<Object> responses = new ArrayDeque<>();
        private final Deque<Object> jsonResponses = new ArrayDeque<>();
        private final List<Call> calls = new ArrayList<>();
        private final List<List<ChatMsg>> jsonCalls = new ArrayList<>();
        private Runnable beforeRespond = () -> {
        };

        @Override
        public String chat(List<ChatMsg> messages) {
            throw new UnsupportedOperationException("测试桩只支持 chatTurnStream");
        }

        @Override
        public String chatStream(List<ChatMsg> messages, Consumer<String> onDelta) {
            throw new UnsupportedOperationException("测试桩只支持 chatTurnStream");
        }

        @Override
        public ChatTurnResult chatTurn(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice) {
            throw new UnsupportedOperationException("测试桩只支持 chatTurnStream");
        }

        @Override
        public ChatTurnResult chatJson(List<ChatMsg> messages) {
            jsonCalls.add(List.copyOf(messages));
            if (jsonResponses.isEmpty()) {
                throw new BizException(ErrorCode.LLM_CALL_FAILED, "测试桩未预置 JSON Mode 响应");
            }
            Object outcome = jsonResponses.removeFirst();
            if (outcome instanceof RuntimeException failure) {
                throw failure;
            }
            return (ChatTurnResult) outcome;
        }

        @Override
        public ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools,
                                             String toolChoice, Consumer<String> onDelta) {
            calls.add(new Call(List.copyOf(messages), List.copyOf(tools), toolChoice));
            beforeRespond.run();
            if (responses.isEmpty()) {
                throw new IllegalStateException("测试桩响应已用尽");
            }
            Object outcome = responses.removeFirst();
            if (outcome instanceof RuntimeException failure) {
                throw failure;
            }
            if (outcome instanceof FailureAfterDelta failure) {
                if (failure.content() != null && !failure.content().isEmpty()) {
                    onDelta.accept(failure.content());
                }
                throw failure.failure();
            }
            ChatTurnResult result = (ChatTurnResult) outcome;
            if (result.content() != null && !result.content().isEmpty()) {
                onDelta.accept(result.content());
            }
            return result;
        }
    }

    private record Call(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice) {
        String systemContent() {
            return messages.stream().filter(m -> "system".equals(m.role()))
                    .map(ChatMsg::content).findFirst().orElse("");
        }

        String allContents() {
            StringBuilder sb = new StringBuilder();
            for (ChatMsg message : messages) {
                sb.append(message.content() == null ? "" : message.content()).append('\n');
                if (message.toolCalls() != null) {
                    for (ToolCall call : message.toolCalls()) {
                        sb.append(call.name()).append(' ').append(call.arguments()).append('\n');
                    }
                }
            }
            return sb.toString();
        }
    }

    /** 捕获 SSE 帧（事件名 + JSON 载荷） */
    private static final class RecordingEmitter extends SseEmitter {
        private final List<String> frames = new ArrayList<>();

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            StringBuilder frame = new StringBuilder();
            for (ResponseBodyEmitter.DataWithMediaType part : builder.build()) {
                frame.append(part.getData());
            }
            frames.add(frame.toString());
        }

        List<String> eventNames() {
            List<String> names = new ArrayList<>();
            for (String frame : frames) {
                int start = frame.indexOf("event:");
                if (start < 0) {
                    continue;
                }
                int end = frame.indexOf('\n', start);
                names.add(frame.substring(start + "event:".length(), end));
            }
            return names;
        }

        JsonNode payloadOf(String event) {
            List<JsonNode> payloads = payloadsOf(event);
            assertFalse(payloads.isEmpty(), "未收到事件：" + event);
            return payloads.get(payloads.size() - 1);
        }

        List<JsonNode> payloadsOf(String event) {
            List<JsonNode> payloads = new ArrayList<>();
            for (String frame : frames) {
                if (!frame.startsWith("event:" + event + "\n")) {
                    continue;
                }
                String json = frame.substring(frame.indexOf("data:") + "data:".length()).trim();
                try {
                    payloads.add(JSON.readTree(json));
                } catch (IOException e) {
                    throw new IllegalStateException("SSE 载荷不是合法 JSON：" + json, e);
                }
            }
            return payloads;
        }
    }
}
