package com.guide.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.chat.support.RecommendableDepts;
import com.guide.chat.tool.RecentVisitsTool;
import com.guide.chat.tool.ToolRegistry;
import com.guide.common.config.PromptProperties;
import com.guide.kb.entity.Dept;
import com.guide.kb.service.DeptService;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ChatTurnResult;
import com.guide.llm.client.ToolCall;
import com.guide.rag.dto.RagAnswer;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.support.AnswerParser;
import com.guide.rag.support.PromptBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * current_visits 在 agent 循环中的落库契约：轨迹由既有循环写入，状态为 ok、
 * 结果是工具返回的完整 JSON；模型第二轮能看到带科室名的结果。
 *
 * <p>独立成类而不是改工单 03 的 {@code AgentLoopServiceTest}——工单 04 并行修改循环，
 * 这里只验证本工具与循环的接缝。
 */
class RecentVisitsLoopTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION_ID = "s-recent";
    private static final String USER_MESSAGE_ID = "m-user-recent";

    private GuideRecordMapper recordMapper;
    private DeptService deptService;
    private ChatToolTraceMapper traceMapper;

    @BeforeEach
    void setUp() {
        recordMapper = mock(GuideRecordMapper.class);
        deptService = mock(DeptService.class);
        traceMapper = mock(ChatToolTraceMapper.class);
    }

    @Test
    @DisplayName("循环执行 recent_visits：轨迹 status=ok、结果为完整 JSON，第二轮模型消息含科室名")
    @SuppressWarnings("unchecked")
    void loopWritesOkTraceAndReplaysToolResult() {
        GuideRecord record = new GuideRecord();
        record.setRecDeptId("d-cardio");
        record.setActualDeptId("d-cardio");
        record.setTop1Hit(1);
        record.setCreatedAt(LocalDateTime.of(2026, 11, 28, 9, 12));
        when(recordMapper.findRecentVisits("u1", 1)).thenReturn(List.of(record));
        Dept dept = new Dept();
        dept.setId("d-cardio");
        dept.setName("心血管内科");
        when(deptService.getById("d-cardio")).thenReturn(dept);

        RecentVisitsTool tool = new RecentVisitsTool(recordMapper, deptService, JSON);
        ChatModel model = mock(ChatModel.class, org.mockito.Answers.CALLS_REAL_METHODS);
        when(model.chatTurnStream(any(), any(), any(), any())).thenReturn(
                new ChatTurnResult(null,
                        List.of(new ToolCall("call-1", "recent_visits", "{\"limit\":1}")),
                        "tool_calls", null),
                new ChatTurnResult("结合你上次的就诊记录……\n" + AnswerParser.MARKER
                        + "\n{\"verdict\":\"INFO\"}", List.of(), "stop", null));

        AgentLoopService loop = loop(model, tool);
        loop.run("u1", session(), "我上次挂的什么科", List.of(), USER_MESSAGE_ID, new SseEmitter());

        ArgumentCaptor<ChatToolTrace> traceCaptor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper).insert(traceCaptor.capture());
        ChatToolTrace trace = traceCaptor.getValue();
        assertEquals(ToolTraceStatus.OK, trace.getStatus());
        assertEquals("recent_visits", trace.getToolName());
        assertEquals("call-1", trace.getToolCallId());
        assertEquals(1, trace.getSeq());
        assertEquals(USER_MESSAGE_ID, trace.getMessageId());
        assertEquals(SESSION_ID, trace.getSessionId());
        assertThat(trace.getArguments()).contains("\"limit\":1");
        assertThat(trace.getResult()).contains("心血管内科").contains("\"followedRecommendation\":true");
        assertThat(trace.getErrorMsg()).isNull();

        ArgumentCaptor<List<ChatMsg>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(model, times(2)).chatTurnStream(messagesCaptor.capture(), any(), any(), any());
        List<ChatMsg> secondCall = messagesCaptor.getAllValues().get(1);
        String toolMessage = secondCall.stream().filter(m -> "tool".equals(m.role()))
                .map(ChatMsg::content).findFirst().orElse("");
        assertTrue(toolMessage.contains("心血管内科"));
        assertTrue(toolMessage.contains("2026-11-28 09:12"));
    }

    private AgentLoopService loop(ChatModel model, RecentVisitsTool tool) {
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("marker");
        AgentContextBuilder contextBuilder = mock(AgentContextBuilder.class);
        when(contextBuilder.baseMessages(any(), any(), any())).thenReturn(List.of());
        PromptBuilder promptBuilder = mock(PromptBuilder.class);
        when(promptBuilder.memoryBlock(any(), any())).thenReturn("");
        AnswerParser answerParser = mock(AnswerParser.class);
        when(answerParser.parse(anyString())).thenReturn(new RagAnswer(RagAnswer.Verdict.INFO,
                "结合记录回答", List.of(), "复诊参考", List.of(), null, false));
        LegacyGuidePipeline legacyPipeline = mock(LegacyGuidePipeline.class);
        RagRequest request = new RagRequest("我上次挂的什么科", List.of(), List.of(), false,
                10, 5, "", List.of(), List.of(), (query, vector) -> List.of(), 0.7, 500, 5, 3);
        when(legacyPipeline.prepare(anyString(), any(), anyString(), any())).thenReturn(
                new LegacyGuidePipeline.Prepared(request, null, null,
                        new RecommendableDepts.Snapshot(List.of(), 0), 0, 3, false));
        GuideTurnSupport turnSupport = mock(GuideTurnSupport.class);
        ToolTraceService traceService = new ToolTraceService(traceMapper, new ObjectMapper());
        PromptProperties prompts = new PromptProperties();
        prompts.getAgent().setRepairInstruction(
                "上一段回复已完整展示，不要重复或改写；只输出一个含 verdict 的 JSON 对象。");
        return new AgentLoopService(props, prompts, model, new ToolRegistry(List.of(tool)), traceService,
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
}
