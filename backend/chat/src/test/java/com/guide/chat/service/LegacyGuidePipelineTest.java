package com.guide.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.auth.support.HealthProfileAssembler;
import com.guide.chat.dto.ChatDTO;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.support.RecommendableDepts;
import com.guide.common.port.MemoryRecallPort;
import com.guide.memory.service.MemoryInjectionService;
import com.guide.rag.RagService;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.support.AnswerParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.guide.common.exception.BizException;
import org.mockito.ArgumentCaptor;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
 * 旧链路入口（{@link LegacyGuidePipeline#run}）的行为缝：
 * 检索 → 流式生成 → 解析 → verdict 分流，整段原样复用，供 agent 降级路径调用。
 *
 * <p>断言全部落在**外部可观察行为**：SSE 事件序列与载荷、消息/会话落库、是否产生结论。
 * 不触碰私有方法——这段代码以后会被 agent 降级直接调用，它的公开契约就是这些副作用。
 */
class LegacyGuidePipelineTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String RAW_ASK = "胸闷大概持续多久了？有没有向左肩放射？\n"
            + AnswerParser.MARKER + "\n{\"verdict\":\"ASK\"}";

    private static final String RAW_INFO = "根据知识片段，P1 事故必须记录根因、影响用户数、恢复时间与补偿方案。\n"
            + AnswerParser.MARKER + "\n{\"verdict\":\"INFO\"}";

    private static final String RAW_UNKNOWN = "P1事故必须记录：根因、影响用户数、恢复时间和补偿方案。";

    private static final String RAW_RECOMMEND = "结合您的糖尿病史，优先排查心血管来源。\n"
            + AnswerParser.MARKER + "\n{\"verdict\":\"RECOMMEND\",\"dept\":\"心血管内科\",\"confidence\":0.82,"
            + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.82}],\"note\":\"结合既往史\",\"cites\":[1]}";

    private ChatMessageMapper messageMapper;
    private ChatSessionMapper sessionMapper;
    private GuideService guideService;
    private RagService ragService;
    private SysConfigService sysConfigService;
    private HealthProfileService healthProfileService;
    private MemoryInjectionService memoryInjectionService;
    private RecommendableDepts recommendableDepts;
    private LegacyGuidePipeline pipeline;

    @BeforeEach
    void setUp() {
        messageMapper = mock(ChatMessageMapper.class);
        sessionMapper = mock(ChatSessionMapper.class);
        guideService = mock(GuideService.class);
        ragService = mock(RagService.class);
        sysConfigService = mock(SysConfigService.class);
        healthProfileService = mock(HealthProfileService.class);
        memoryInjectionService = mock(MemoryInjectionService.class);
        recommendableDepts = mock(RecommendableDepts.class);

        when(sysConfigService.getInt(anyString(), anyInt())).thenReturn(3);
        when(sysConfigService.getDouble(anyString(), anyDouble())).thenReturn(0.7);
        when(recommendableDepts.snapshot()).thenReturn(new RecommendableDepts.Snapshot(List.of(), 0));
        when(healthProfileService.assembleForChat(anyString()))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("", false), null));
        when(memoryInjectionService.forTurn(anyString(), anyString()))
                .thenReturn(new MemoryInjectionService.Injection(List.of(), null));
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(ragService.retrieve(any())).thenAnswer(invocation -> new RagContext("q", "q", List.of(), 0, 0));

        GuideTurnSupport turnSupport = new GuideTurnSupport(sessionMapper, messageMapper, new ObjectMapper());
        pipeline = new LegacyGuidePipeline(messageMapper, guideService, ragService,
                new AnswerParser(new ObjectMapper()), healthProfileService, memoryInjectionService,
                recommendableDepts, sysConfigService, turnSupport);
    }

    @Test
    void blockedQuestionAndNewMessageCannotFollowBooking() {
        GuideTurnSupport support = new GuideTurnSupport(sessionMapper, messageMapper, new ObjectMapper());
        ChatSession session = session(1);
        when(sessionMapper.lockOngoingRound(session.getId())).thenReturn(null);
        assertThrows(BizException.class, () -> support.saveQuestion(session, "追问", true, 3));
        assertThrows(BizException.class, () -> support.saveQuestion(session, "模板", false, 3));
        assertThrows(BizException.class, () -> support.saveMessage(session.getId(), MessageRole.USER, "补充"));
        verify(messageMapper, never()).insert(any(ChatMessage.class));
        verify(sessionMapper, never()).incrementAskRound(any());
        support.saveMessage(session.getId(), MessageRole.AI, "挂号完成");
        verify(messageMapper).insert(any(ChatMessage.class));
    }

    @Test
    @DisplayName("两轮都按 2/3 发起，后一轮获得锁时已到上限，不能再写第 4 次追问")
    void competingQuestionCannotExceedBudget() {
        GuideTurnSupport support = new GuideTurnSupport(sessionMapper, messageMapper, new ObjectMapper());
        ChatSession session = session(2);
        when(sessionMapper.lockOngoingRound(session.getId())).thenReturn(3);

        BizException e = assertThrows(BizException.class,
                () -> support.saveQuestion(session, "迟到的追问", true, 3));
        assertEquals(3003, e.getCode());
        verify(messageMapper, never()).insert(any(ChatMessage.class));
        verify(sessionMapper, never()).incrementAskRound(any());
    }

    @Test
    void questionUsesCurrentRoundInsteadOfOldSnapshot() {
        GuideTurnSupport support = new GuideTurnSupport(sessionMapper, messageMapper, new ObjectMapper());
        ChatSession session = session(0);
        when(sessionMapper.lockOngoingRound(session.getId())).thenReturn(2);
        support.saveQuestion(session, "补充", true, 3);
        assertEquals(3, session.getAskRound());
        verify(sessionMapper).incrementAskRound(session.getId());
    }

    @Test
    @DisplayName("ASK：流式下发正文、落 question、追问轮次 +1，事件序列 delta → question → done")
    void askVerdictStreamsQuestionAndAdvancesRound() {
        modelReturns(RAW_ASK);
        ChatSession session = session(0);
        CapturingEmitter emitter = new CapturingEmitter();

        pipeline.run("u1", session, "胸口闷", List.of(), emitter);

        assertEquals(List.of("delta", "question", "done"), emitter.eventNames());

        // 正文按 delta 流出，结论标记与 JSON 被闸门截留
        String visible = emitter.textOf("delta");
        assertTrue(visible.contains("胸闷大概持续多久了"), "自然语言进气泡：" + visible);
        assertFalse(visible.contains(AnswerParser.MARKER), "结论标记不得进入气泡");

        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(saved.capture());
        assertEquals(MessageRole.QUESTION, saved.getValue().getRole());
        assertEquals("胸闷大概持续多久了？有没有向左肩放射？", saved.getValue().getContent());

        verify(sessionMapper).incrementAskRound(session.getId());
        assertEquals(1, session.getAskRound(), "ASK 必须推进追问轮次");
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("INFO：落 info、不推进轮次、不出结论，事件 info → done")
    void infoVerdictPersistsInfoWithoutTouchingRound() {
        modelReturns(RAW_INFO);
        CapturingEmitter emitter = new CapturingEmitter();

        pipeline.run("u1", session(0), "P1事故要记录什么", List.of(), emitter);

        assertEquals(List.of("delta", "info", "done"), emitter.eventNames());
        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(saved.capture());
        assertEquals(MessageRole.INFO, saved.getValue().getRole());
        verify(sessionMapper, never()).incrementAskRound(any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("UNKNOWN：按普通回答落 ai、不动轮次、不出结论，事件 done")
    void unknownVerdictFallsBackToPlainAnswer() {
        modelReturns(RAW_UNKNOWN);
        CapturingEmitter emitter = new CapturingEmitter();

        pipeline.run("u1", session(0), "P1事故要记录什么", List.of(), emitter);

        assertEquals(List.of("delta", "done"), emitter.eventNames());
        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(saved.capture());
        assertEquals(MessageRole.AI, saved.getValue().getRole());
        verify(sessionMapper, never()).incrementAskRound(any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("RECOMMEND：结论落库、正文以 delta 流出、事件 result → done（done.hasResult=true）")
    void recommendVerdictSavesConclusionAndEmitsResult() {
        modelReturns(RAW_RECOMMEND);
        when(guideService.saveConclusion(any(), any(), any(), any(), any())).thenReturn(conclusion());
        ChatSession session = session(0);
        CapturingEmitter emitter = new CapturingEmitter();

        pipeline.run("u1", session, "胸口闷", List.of(), emitter);

        assertEquals(List.of("delta", "result", "done"), emitter.eventNames());
        assertTrue(emitter.textOf("delta").contains("优先排查心血管来源"));
        assertFalse(emitter.textOf("delta").contains(AnswerParser.MARKER), "结论 JSON 不进入气泡");
        assertTrue(emitter.payloadOf("done").path("hasResult").asBoolean(), "结论轮 done 必须带 hasResult=true");

        verify(guideService).saveConclusion(any(), any(), any(), any(), any());
        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(saved.capture());
        assertEquals(MessageRole.AI, saved.getValue().getRole());
    }

    @Test
    @DisplayName("强制结论：追问预算用尽且未出过结论时，UNKNOWN 也走结论兜底")
    void forcedConclusionBypassesVerdictBranch() {
        modelReturns(RAW_UNKNOWN);
        when(guideService.saveConclusion(any(), any(), any(), any(), any())).thenReturn(conclusion());
        ChatSession session = session(3);
        CapturingEmitter emitter = new CapturingEmitter();

        pipeline.run("u1", session, "继续说", List.of(), emitter);

        verify(guideService).saveConclusion(any(), any(), any(), any(), any());
        assertTrue(emitter.eventNames().contains("result"));
    }

    @Test
    @DisplayName("检索入参原样装配：档案、偏好、背景召回端口、部位、候选科室、topK/topN")
    void ragRequestAssemblyIsPreserved() {
        HealthProfileAssembler.Profile structure = new HealthProfileAssembler.Profile(
                "male", null, "45-59",
                List.of("2型糖尿病"), null,
                List.of(), null,
                List.of(), null,
                List.of(), null);
        when(healthProfileService.assembleForChat("u1"))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("男、45-59岁、糖尿病史", false), structure));
        MemoryRecallPort port = (query, vector) -> List.of();
        when(memoryInjectionService.forTurn("u1", "s1234567890"))
                .thenReturn(new MemoryInjectionService.Injection(List.of("讲慢一点"), port));
        modelReturns(RAW_ASK);

        pipeline.run("u1", session(0), "左腹部疼，两天了", List.of("左腹部"), new CapturingEmitter());

        ArgumentCaptor<RagRequest> captor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(captor.capture());
        RagRequest request = captor.getValue();
        assertEquals("左腹部疼，两天了", request.query());
        assertEquals("男、45-59岁、糖尿病史", request.profileText());
        assertEquals(List.of("左腹部"), request.parts());
        assertEquals(List.of("讲慢一点"), request.preferences());
        assertSame(port, request.memoryRecallPort(), "背景召回端口必须原样交给 rag");
        assertEquals(3, request.topK());
        assertEquals(3, request.topN());
        assertFalse(request.forceConclusion());
        assertTrue(request.includeParentContexts());
    }

    @Test
    @DisplayName("旧链路关闭 legacyParentContextEnabled 时向 RagService 传入 includeParentContexts=false")
    void runDisablesParentContextsWhenLegacySwitchIsOff() {
        modelReturns(RAW_INFO);
        pipeline.setLegacyParentContextEnabled(false);

        pipeline.run("u1", session(0), "指南怎么写", List.of(), new CapturingEmitter());

        ArgumentCaptor<RagRequest> captor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(captor.capture());
        assertFalse(captor.getValue().includeParentContexts());
    }

    /** 模型原始输出灌进本轮：streamAnswer 把它推给 onDelta 并原样返回 */
    @SuppressWarnings("unchecked")
    private void modelReturns(String raw) {
        when(ragService.streamAnswer(any(), any(), any())).thenAnswer(invocation -> {
            invocation.getArgument(2, Consumer.class).accept(raw);
            return raw;
        });
    }

    private ChatSession session(int askRound) {
        ChatSession session = new ChatSession();
        session.setId("s1234567890");
        session.setUserId("u1");
        session.setStatus(SessionStatus.ONGOING);
        session.setAskRound(askRound);
        session.setHasResult(0);
        return session;
    }

    private GuideService.Conclusion conclusion() {
        return new GuideService.Conclusion(new GuideRecord(), new ChatDTO.ResultVO("s1234567890", "r1", "d1",
                "心血管内科", 0.4, List.of(), "信息不足，按检索片段兜底", List.of(), true, null, List.of()));
    }

    /**
     * 捕获 SSE 帧：用公开的 {@link SseEmitter.SseEventBuilder#build()} 还原
     * {@code event:name\\ndata:{json}\\n\\n}，从而按事件名断言顺序与载荷。
     */
    private static final class CapturingEmitter extends SseEmitter {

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

        String textOf(String event) {
            StringBuilder text = new StringBuilder();
            for (JsonNode payload : payloadsOf(event)) {
                text.append(payload.path("text").asText());
            }
            return text.toString();
        }

        JsonNode payloadOf(String event) {
            List<JsonNode> payloads = payloadsOf(event);
            assertFalse(payloads.isEmpty(), "未收到事件：" + event);
            return payloads.get(payloads.size() - 1);
        }

        private List<JsonNode> payloadsOf(String event) {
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
