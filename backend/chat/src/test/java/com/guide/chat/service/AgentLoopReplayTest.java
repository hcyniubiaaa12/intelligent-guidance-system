package com.guide.chat.service;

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
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ChatTurnResult;
import com.guide.llm.client.ToolCall;
import com.guide.llm.client.ToolDefinition;
import com.guide.memory.service.MemoryInjectionService;
import com.guide.rag.RagService;
import com.guide.rag.dto.RagContext;
import com.guide.rag.support.AnswerParser;
import com.guide.rag.support.PromptBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 全量回放与当前轮 7k 预算/注号的边界（工单 04，缝一）：
 * 历史工具结果原样进入模型消息，但**不**计入当前轮证据预算、**不**参与注号。
 */
class AgentLoopReplayTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION_ID = "s-replay";
    private static final String CURRENT = "m-current";

    private static final String RAW_RECOMMEND = "建议挂心血管内科。\n"
            + AnswerParser.MARKER + "\n"
            + "{\"verdict\":\"RECOMMEND\",\"dept\":\"心血管内科\",\"confidence\":0.8,"
            + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.8}],"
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

        when(sysConfigService.getInt(anyString(), anyInt())).thenReturn(3);
        when(sysConfigService.getDouble(anyString(), anyDouble())).thenReturn(0.7);
        when(recommendableDepts.snapshot()).thenReturn(new RecommendableDepts.Snapshot(List.of(), 0));
        when(healthProfileService.assembleForChat(anyString()))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("", false), null));
        when(memoryInjectionService.forTurn(anyString(), anyString()))
                .thenReturn(new MemoryInjectionService.Injection(List.of(), null));
        when(guideService.saveConclusion(any(), any(), any(), any(), any(), any()))
                .thenReturn(new GuideService.Conclusion(new GuideRecord(),
                        new ChatDTO.ResultVO(SESSION_ID, "r1", "d1", "心血管内科", 0.8,
                                List.of(), "活动后胸闷", List.of(), false, null, List.of())));
    }

    @Test
    @DisplayName("历史工具结果逐字回放，不计入当前轮 7k、不参与注号；当前轮证据从 注1 起编")
    void historicalEvidenceIsReplayedButNotBudgetedOrCited() {
        String historicalResult = "{\"results\":[{\"content\":\"" + "历史证据".repeat(600) + "\"}]}";
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg("m1", MessageRole.USER, "上次我胸闷"),
                msg("m2", MessageRole.AI, "上次回答"),
                msg(CURRENT, MessageRole.USER, "现在胸口闷")));
        when(traceMapper.selectList(any())).thenReturn(List.of(
                trace("t1", "m1", 1, "hist-1", historicalResult)));

        AgentProperties props = new AgentProperties();
        // 预算只够装下当前轮这一条小证据；历史大结果若被计入会立刻触发截断
        props.setEvidenceTokenBudget(40);

        FakeChatModel model = new FakeChatModel();
        model.responses.add(result(null,
                List.of(new ToolCall("call-cur", "rag_search", "{\"query\":\"胸口闷\"}"))));
        model.responses.add(result(RAW_RECOMMEND, List.of()));
        RecordingEmitter emitter = new RecordingEmitter();

        loop(props, model, List.of(stubRagTool())).run("u1", session(), "现在胸口闷", List.of(),
                CURRENT, emitter);

        // 历史轨迹在第一次模型调用时已按「用户 → tool_calls → tool 结果 → 回复」回放
        List<ChatMsg> firstCall = model.calls.get(0).messages();
        assertThat(firstCall.get(1).content()).isEqualTo("上次我胸闷");
        assertThat(firstCall.get(2).toolCalls().get(0).id()).isEqualTo("hist-1");
        assertThat(firstCall.get(3).role()).isEqualTo("tool");
        assertThat(firstCall.get(3).content()).isEqualTo(historicalResult);
        assertThat(firstCall.get(4).content()).isEqualTo("上次回答");
        // 动态背景在历史之后、当前用户之前
        assertThat(firstCall.get(5).role()).isEqualTo("system");
        assertThat(firstCall.get(5).content()).startsWith("CTX[");
        assertThat(firstCall.get(6).content()).isEqualTo("现在胸口闷");
        assertThat(firstCall).filteredOn(m -> "现在胸口闷".equals(m.content())).hasSize(1);

        // 当前轮工具结果：注1、未截断；历史大结果仍在且不带注号
        List<ChatMsg> secondCall = model.calls.get(1).messages();
        String currentTool = secondCall.stream()
                .filter(m -> "tool".equals(m.role()) && "call-cur".equals(m.toolCallId()))
                .map(ChatMsg::content).findFirst().orElseThrow();
        assertThat(currentTool).contains("注1（相关度").contains("\"no\":1");
        assertThat(currentTool).doesNotContain(EvidenceBudget.TRUNCATION_MARKER);
        assertThat(currentTool).doesNotContain("\"truncated\":true");

        List<ChatMsg> historicalTools = secondCall.stream()
                .filter(m -> "tool".equals(m.role()) && "hist-1".equals(m.toolCallId())).toList();
        assertEquals(1, historicalTools.size());
        assertThat(historicalTools.get(0).content()).isEqualTo(historicalResult);
        assertThat(historicalTools.get(0).content())
                .doesNotContain(EvidenceBudget.TRUNCATION_MARKER).doesNotContain("注1");

        // 整段上下文里只有一个注1（当前轮那条），历史结果没有参与编号
        long citations = secondCall.stream()
                .filter(m -> m.content() != null && m.content().contains("注1"))
                .count();
        assertEquals(1, citations);
        assertThat(emitter.eventNames()).contains("result", "done");
    }

    // —— 夹具 ——

    private AgentLoopService loop(AgentProperties props, FakeChatModel model, List<AgentTool> tools) {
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
                contextBuilder, promptBuilder, answerParser, legacyPipeline, turnSupport, JSON,
                System::currentTimeMillis);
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

    private static ChatMessage msg(String id, MessageRole role, String content) {
        ChatMessage message = new ChatMessage();
        message.setId(id);
        message.setRole(role);
        message.setContent(content);
        return message;
    }

    private static ChatToolTrace trace(String id, String messageId, int seq, String callId, String result) {
        ChatToolTrace trace = new ChatToolTrace();
        trace.setId(id);
        trace.setSessionId(SESSION_ID);
        trace.setMessageId(messageId);
        trace.setSeq(seq);
        trace.setToolCallId(callId);
        trace.setToolName("rag_search");
        trace.setArguments("{\"query\":\"上次胸闷\"}");
        trace.setResult(result);
        trace.setStatus(ToolTraceStatus.OK);
        return trace;
    }

    private static ChatTurnResult result(String content, List<ToolCall> calls) {
        return new ChatTurnResult(content, calls, calls.isEmpty() ? "stop" : "tool_calls", null);
    }

    private static AgentTool stubRagTool() {
        return new AgentTool() {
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
                RagContext rag = new RagContext("胸口闷", "胸口闷", List.of(), 0, 0);
                RagSearchResult result = new RagSearchResult("胸口闷", List.of(
                        new RagSearchResult.RagHit("c1", "d1", "胸闷", 0.82, "当前小证据")),
                        List.of(), rag);
                return ToolExecution.okRag("{}", result);
            }
        };
    }

    private static final class FakeChatModel implements ChatModel {
        private final Deque<ChatTurnResult> responses = new ArrayDeque<>();
        private final List<Call> calls = new ArrayList<>();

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
        public ChatTurnResult chatJson(List<ChatMsg> messages) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools,
                                             String toolChoice, Consumer<String> onDelta) {
            calls.add(new Call(List.copyOf(messages)));
            ChatTurnResult result = responses.removeFirst();
            if (result.content() != null && !result.content().isEmpty()) {
                onDelta.accept(result.content());
            }
            return result;
        }
    }

    private record Call(List<ChatMsg> messages) {
    }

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
    }
}
