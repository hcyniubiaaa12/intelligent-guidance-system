package com.guide.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.auth.support.HealthProfileAssembler;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.RegisterSource;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.event.RegisterSuccessEvent;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.chat.support.RecommendableDepts;
import com.guide.chat.tool.AgentTool;
import com.guide.chat.tool.RegisterDeptTool;
import com.guide.chat.tool.TerminalTools;
import com.guide.chat.tool.ToolRegistry;
import com.guide.common.config.PromptProperties;
import com.guide.kb.entity.Dept;
import com.guide.kb.service.DeptService;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ChatTurnResult;
import com.guide.llm.client.ToolCall;
import com.guide.llm.client.ToolDefinition;
import com.guide.llm.client.Usage;
import com.guide.memory.service.MemoryInjectionService;
import com.guide.rag.RagService;
import com.guide.rag.support.AnswerParser;
import com.guide.rag.support.PromptBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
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
 * {@code register_dept} 在 {@link AgentLoopService} 接缝上的端到端行为测试：
 * 串联真实 {@link ToolRegistry}、{@link RegisterDeptTool} 与 {@link GuideService}，仅打桩模型与持久层。
 */
class RegisterDeptLoopTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String USER_ID = "u1";
    private static final String SESSION_ID = "s-reg-1";
    private static final String USER_MSG_ID = "m-user-reg";

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private ChatToolTraceMapper traceMapper;
    private GuideRecordMapper guideRecordMapper;
    private DeptService deptService;
    private RecommendableDepts recommendableDepts;
    private SysConfigService sysConfigService;
    private HealthProfileService healthProfileService;
    private MemoryInjectionService memoryInjectionService;
    private RagService ragService;
    private ApplicationEventPublisher eventPublisher;
    private GuideService guideService;
    private RegisterDeptTool registerDeptTool;
    private final AtomicInteger seq = new AtomicInteger();
    private AtomicLong now;
    private LongSupplier clock;

    @BeforeEach
    void setUp() {
        now = new AtomicLong(1_000L);
        clock = now::get;
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        traceMapper = mock(ChatToolTraceMapper.class);
        guideRecordMapper = mock(GuideRecordMapper.class);
        deptService = mock(DeptService.class);
        recommendableDepts = mock(RecommendableDepts.class);
        sysConfigService = mock(SysConfigService.class);
        healthProfileService = mock(HealthProfileService.class);
        memoryInjectionService = mock(MemoryInjectionService.class);
        ragService = mock(RagService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);

        when(messageMapper.insert(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            if (m.getId() == null) {
                m.setId("m-" + seq.incrementAndGet());
            }
            return 1;
        });
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(traceMapper.selectList(any())).thenReturn(List.of());
        when(sysConfigService.getInt(anyString(), anyInt())).thenReturn(3);
        when(sysConfigService.getDouble(anyString(), anyDouble())).thenReturn(0.5);
        when(recommendableDepts.snapshot()).thenReturn(
                new RecommendableDepts.Snapshot(List.of(dept("d-cardio", "心血管内科", "门诊楼 2 层", 1)), 1));
        when(healthProfileService.assembleForChat(anyString()))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("", false), null));
        when(memoryInjectionService.forTurn(anyString(), anyString()))
                .thenReturn(new MemoryInjectionService.Injection(List.of(), null));

        guideService = new GuideService(guideRecordMapper, sessionMapper, deptService,
                recommendableDepts, sysConfigService, JSON, eventPublisher);
        registerDeptTool = new RegisterDeptTool(guideService, JSON);
    }

    @Test
    @DisplayName("工具定义常驻注册且仅暴露可选 dept_name，不暴露 recordId/deptId/userId")
    @SuppressWarnings("unchecked")
    void registerDeptSchemaExposesOnlyOptionalDeptName() {
        ToolDefinition def = registerDeptTool.definition();

        assertThat(def.name()).isEqualTo("register_dept");
        assertThat(def.parameters()).containsEntry("type", "object");
        assertThat(def.parameters()).doesNotContainKey("required");
        Map<String, Object> properties = (Map<String, Object>) def.parameters().get("properties");
        assertThat(properties).containsOnlyKeys("dept_name");
        Map<String, Object> deptName = (Map<String, Object>) properties.get("dept_name");
        assertThat(deptName).containsEntry("type", "string");
    }

    @Test
    @DisplayName("tool 模式默认代挂 Top1：落库 agent/1/1 + 发事件 + tool_result 下发代挂卡载荷 + answer_info 收尾不重出结论卡")
    void toolModeDefaultTop1BookingEmitsPayloadAndWrapsUpWithAnswerInfo() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-1", 0, null);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-1", "d-cardio", 1, 1, "agent")).thenReturn(1);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", new Usage(100, 15, 115, 64)),
                List.of()));
        String infoArgs = "{\"reply\":\"已为您挂号心血管内科（门诊楼 2 层）。本次为代挂，如后续需要可在挂号页自行修改 1 次科室。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", new Usage(180, 40, 220, 128)),
                List.of(infoArgs)));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, false, emitter);

        assertThat(model.seenTools.get(0)).extracting(ToolDefinition::name)
                .contains(RegisterDeptTool.NAME, TerminalTools.ANSWER_INFO);
        verify(sessionMapper).tryCloseOngoing(SESSION_ID);
        verify(guideRecordMapper).tryConfirmRegister("r-1", "d-cardio", 1, 1, RegisterSource.AGENT.getCode());
        verify(eventPublisher).publishEvent(new RegisterSuccessEvent("r-1", USER_ID, "d-cardio"));

        ArgumentCaptor<ChatToolTrace> traceCaptor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper).insert(traceCaptor.capture());
        assertThat(traceCaptor.getValue().getToolName()).isEqualTo(RegisterDeptTool.NAME);
        assertThat(traceCaptor.getValue().getStatus()).isEqualTo(ToolTraceStatus.OK);

        assertThat(emitter.toolResultEvents).hasSize(1);
        JsonNode event = emitter.toolResultEvents.get(0);
        assertThat(event.path("ok").asBoolean()).isTrue();
        assertThat(event.path("tool").asText()).isEqualTo(RegisterDeptTool.NAME);
        JsonNode payload = event.path("payload");
        assertThat(payload.path("recordId").asText()).isEqualTo("r-1");
        assertThat(payload.path("deptId").asText()).isEqualTo("d-cardio");
        assertThat(payload.path("deptName").asText()).isEqualTo("心血管内科");
        assertThat(payload.path("location").asText()).isEqualTo("门诊楼 2 层");
        assertThat(payload.path("registerSource").asText()).isEqualTo("agent");
        assertThat(payload.path("modifiable").asBoolean()).isTrue();
        assertThat(payload.path("isTop1").asBoolean()).isTrue();
        assertThat(payload.path("alerts").isArray()).isTrue();
        assertThat(payload.path("alerts")).isEmpty();

        assertThat(emitter.eventNames).containsSubsequence("status", "tool_call", "tool_result", "delta", "meta", "done");
        assertThat(emitter.eventNames).doesNotContain("info", "result", "error");
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertThat(msgCaptor.getValue().getRole()).isEqualTo(MessageRole.AI);
        assertThat(msgCaptor.getValue().getContent()).contains("已为您挂号心血管内科");
    }

    @Test
    @DisplayName("marker 模式指定备选 Top2/Top3 且忽略模型虚构的 recordId/deptId：top1_hit=0/top3_hit=1/isTop1=false")
    void markerModeSpecifiedTop2IgnoresFabricatedIds() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-real", 0, null);
        Dept resp = dept("d-resp", "呼吸内科", "门诊楼 3 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-resp")).thenReturn(resp);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-real", "d-resp", 0, 1, "agent")).thenReturn(1);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME,
                                "{\"dept_name\":\"呼吸内科\",\"recordId\":\"fake-rec\",\"deptId\":\"fake-dept\"}")),
                        "tool_calls", new Usage(100, 20, 120, 0)),
                List.of()));
        model.turns.add(new TurnPlan(
                new ChatTurnResult("已为您挂号备选科室呼吸内科（门诊楼 3 层）。\n"
                        + AnswerParser.MARKER + "\n{\"verdict\":\"INFO\"}",
                        List.of(), "stop", new Usage(150, 30, 180, 64)),
                List.of()));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("marker");
        loop(model, props).run(USER_ID, session, "帮我挂备选的呼吸内科", List.of(), USER_MSG_ID, false, emitter);

        verify(guideRecordMapper).tryConfirmRegister("r-real", "d-resp", 0, 1, "agent");
        JsonNode payload = emitter.toolResultEvents.get(0).path("payload");
        assertThat(payload.path("recordId").asText()).isEqualTo("r-real");
        assertThat(payload.path("deptId").asText()).isEqualTo("d-resp");
        assertThat(payload.path("deptName").asText()).isEqualTo("呼吸内科");
        assertThat(payload.path("isTop1").asBoolean()).isFalse();
        assertThat(emitter.eventNames).containsSubsequence("tool_call", "tool_result", "delta", "meta", "done");
        assertThat(emitter.eventNames).doesNotContain("info", "result", "error");
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertThat(msgCaptor.getValue().getRole()).isEqualTo(MessageRole.AI);
        assertThat(msgCaptor.getValue().getContent()).contains("呼吸内科");
    }

    @Test
    @DisplayName("正常置信度 + 健康档案硬警报：允许代挂，工具消息与 SSE payload 均透出硬警报原文")
    void normalConfidenceWithHardAlertsBooksAndPropagatesHardAlerts() {
        ChatSession session = session();
        String evidence = "{\"alerts\":["
                + "{\"level\":\"hard\",\"text\":\"与您的过敏史「青霉素类」相关：就诊时请务必告知医生\",\"anchor\":\"cite:1\",\"source\":\"rule\"},"
                + "{\"level\":\"advisory\",\"text\":\"与您提到的「高血压」相关\",\"anchor\":\"memory:m1\",\"source\":\"memory\"}"
                + "]}";
        GuideRecord latest = latestRecord("r-alert", 0, evidence);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-alert", "d-cardio", 1, 1, "agent")).thenReturn(1);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", null),
                List.of()));
        String infoArgs = "{\"reply\":\"已为您挂号心血管内科。特别提醒：与您的过敏史「青霉素类」相关：就诊时请务必告知医生。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", null),
                List.of(infoArgs)));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, false, emitter);

        // 第二轮给模型的 tool 消息里包含硬警报原文、不含 advisory 记忆提醒
        String toolMessage = model.seenMessages.get(1).stream()
                .filter(m -> "tool".equals(m.role()))
                .map(ChatMsg::content)
                .findFirst().orElse("");
        assertThat(toolMessage).contains("青霉素类").doesNotContain("高血压");

        // SSE tool_result 载荷里透出硬警报数组
        JsonNode alerts = emitter.toolResultEvents.get(0).path("payload").path("alerts");
        assertThat(alerts.isArray()).isTrue();
        assertThat(alerts).hasSize(1);
        assertThat(alerts.get(0).asText()).contains("青霉素类");
    }

    @Test
    @DisplayName("硬拒绝场景（无卡 / 低置信度 / Top3 之外 / 科室停用）：不写库、轨迹记 ERROR、tool_result ok=false 且无 payload、结构化错误回模型")
    void hardRejectionsReturnStructuredErrorWithoutWritingDb() {
        assertHardRejection("NO_CONCLUSION_CARD", "{}", null, null, null);
        assertHardRejection("LOW_CONFIDENCE", "{}", latestRecord("r-low", 1, null), null, null);
        assertHardRejection("OUT_OF_TOP3", "{\"dept_name\":\"骨科\"}", latestRecord("r-ok", 0, null), null,
                List.of("心血管内科", "呼吸内科", "消化内科"));
        assertHardRejection("DEPT_DISABLED", "{}", latestRecord("r-ok", 0, null),
                dept("d-cardio", "心血管内科", "门诊楼 2 层", 0), null);
    }

    private void assertHardRejection(String expectedCode, String args, GuideRecord latest, Dept dept,
                                     List<String> expectedTop3) {
        ChatSessionMapper localSessionMapper = mock(ChatSessionMapper.class);
        GuideRecordMapper localRecordMapper = mock(GuideRecordMapper.class);
        DeptService localDeptService = mock(DeptService.class);
        ChatToolTraceMapper localTraceMapper = mock(ChatToolTraceMapper.class);
        ApplicationEventPublisher localPublisher = mock(ApplicationEventPublisher.class);

        ChatSession session = session();
        when(localSessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(localRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        if (dept != null) {
            when(localDeptService.getById(dept.getId())).thenReturn(dept);
        }

        GuideService localGuideService = new GuideService(localRecordMapper, localSessionMapper, localDeptService,
                recommendableDepts, sysConfigService, JSON, localPublisher);
        RegisterDeptTool localTool = new RegisterDeptTool(localGuideService, JSON);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-rej", RegisterDeptTool.NAME, args)),
                        "tool_calls", null),
                List.of()));
        String infoArgs = "{\"reply\":\"暂无法为您代挂，请点击结论卡自行选择科室。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", null),
                List.of(infoArgs)));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loopWith(model, props, localSessionMapper, localTraceMapper, localGuideService, localTool)
                .run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, false, emitter);

        verify(localSessionMapper, never()).tryCloseOngoing(anyString());
        verify(localRecordMapper, never()).tryConfirmRegister(
                anyString(), anyString(), anyInt(), anyInt(), anyString());
        verify(localPublisher, never()).publishEvent(any());

        ArgumentCaptor<ChatToolTrace> traceCaptor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(localTraceMapper).insert(traceCaptor.capture());
        assertThat(traceCaptor.getValue().getStatus()).isEqualTo(ToolTraceStatus.ERROR);

        JsonNode toolResult = emitter.toolResultEvents.get(0);
        assertThat(toolResult.path("ok").asBoolean()).isFalse();
        assertThat(toolResult.path("payload").isMissingNode() || toolResult.path("payload").isNull()).isTrue();

        String toolMsg = model.seenMessages.get(1).stream()
                .filter(m -> "tool".equals(m.role()))
                .map(ChatMsg::content)
                .findFirst().orElse("");
        JsonNode toolJson = read(toolMsg);
        assertThat(toolJson.path("ok").asBoolean()).isFalse();
        assertThat(toolJson.path("errorCode").asText()).isEqualTo(expectedCode);
        if (expectedTop3 != null) {
            List<String> actualTop3 = new ArrayList<>();
            toolJson.path("top3").forEach(n -> actualTop3.add(n.asText()));
            assertThat(actualTop3).containsExactlyElementsOf(expectedTop3);
        }
    }

    @Test
    @DisplayName("防线4-执行前硬超时余量预检：剩余 < 2000ms 时拒绝写库，直接短路下发超时提示，不降级旧链路不发 error")
    void rejectsWriteToolAndShortCircuitsWhenRemainingHardTimeoutBelowThreshold() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-1", 0, null);
        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", new Usage(100, 15, 115, 0)),
                List.of(),
                () -> now.addAndGet(28_500L),
                null));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        assertThat(props.getWriteToolMinRemainingMs()).isEqualTo(2_000L);

        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, true, emitter);

        verify(sessionMapper, never()).tryCloseOngoing(anyString());
        verify(guideRecordMapper, never()).tryConfirmRegister(
                anyString(), anyString(), anyInt(), anyInt(), anyString());
        verify(eventPublisher, never()).publishEvent(any());
        verify(ragService, never()).retrieve(any());
        assertThat(model.seenTools).hasSize(1);

        ArgumentCaptor<ChatToolTrace> traceCaptor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(traceMapper).insert(traceCaptor.capture());
        assertThat(traceCaptor.getValue().getToolName()).isEqualTo(RegisterDeptTool.NAME);
        assertThat(traceCaptor.getValue().getStatus()).isEqualTo(ToolTraceStatus.BUDGET);

        assertThat(emitter.toolResultEvents).hasSize(1);
        assertThat(emitter.toolResultEvents.get(0).path("ok").asBoolean()).isFalse();
        assertThat(emitter.toolResultEvents.get(0).path("payload").isMissingNode()
                || emitter.toolResultEvents.get(0).path("payload").isNull()).isTrue();

        String expectedCopy = "本次响应超时，暂未为您完成挂号。您可以直接点击上方结论卡的『去挂号』自行确认科室，或重新发送『帮我挂号』再试一次。";
        assertThat(emitter.deltaText.toString()).isEqualTo(expectedCopy);
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertThat(msgCaptor.getValue().getRole()).isEqualTo(MessageRole.AI);
        assertThat(msgCaptor.getValue().getContent()).isEqualTo(expectedCopy);

        assertThat(emitter.metaEvents).hasSize(1);
        assertThat(emitter.metaEvents.get(0).path("fallback").asBoolean()).isFalse();
        assertThat(emitter.doneEvents).hasSize(1);
        assertThat(emitter.doneEvents.get(0).path("hasResult").asBoolean()).isFalse();
        assertThat(emitter.eventNames).doesNotContain("error", "result");
    }

    @Test
    @DisplayName("防线2+3-同轮连调 register_dept（含不同参数）：仅写库一次，第二次返回幂等结果不重复写库，下一轮撤下 register_dept")
    void sameTurnDuplicateRegisterDeptReturnsIdempotentResultAndStripsWriteToolNextRound() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-dup", 0, null);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-dup", "d-cardio", 1, 1, "agent")).thenReturn(1);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(
                                new ToolCall("tc-reg-1", RegisterDeptTool.NAME, "{}"),
                                new ToolCall("tc-reg-2", RegisterDeptTool.NAME, "{\"dept_name\":\"呼吸内科\"}")),
                        "tool_calls", new Usage(100, 20, 120, 0)),
                List.of()));
        String infoArgs = "{\"reply\":\"已为您挂号心血管内科（门诊楼 2 层）。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", new Usage(160, 30, 190, 0)),
                List.of(infoArgs)));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, false, emitter);

        verify(sessionMapper, times(1)).tryCloseOngoing(SESSION_ID);
        verify(guideRecordMapper, times(1)).tryConfirmRegister("r-dup", "d-cardio", 1, 1, "agent");
        verify(eventPublisher, times(1)).publishEvent(new RegisterSuccessEvent("r-dup", USER_ID, "d-cardio"));

        // 两次 tool_result 中，仅首次携带代挂成功卡 payload，第二次幂等回包不重复发卡
        assertThat(emitter.toolResultEvents).hasSize(2);
        assertThat(emitter.toolResultEvents.get(0).path("ok").asBoolean()).isTrue();
        assertThat(emitter.toolResultEvents.get(0).path("payload").path("deptName").asText()).isEqualTo("心血管内科");
        assertThat(emitter.toolResultEvents.get(1).path("ok").asBoolean()).isTrue();
        assertThat(emitter.toolResultEvents.get(1).path("payload").isMissingNode()
                || emitter.toolResultEvents.get(1).path("payload").isNull()).isTrue();

        // 第二条给模型的 tool 消息为幂等成功结构（alreadyBooked=true），且下一轮 LLM 请求已撤下 register_dept 但保留终态工具
        List<String> toolMessages = model.seenMessages.get(1).stream()
                .filter(m -> "tool".equals(m.role()))
                .map(ChatMsg::content)
                .toList();
        assertThat(toolMessages).hasSize(2);
        JsonNode secondToolJson = read(toolMessages.get(1));
        assertThat(secondToolJson.path("ok").asBoolean()).isTrue();
        assertThat(secondToolJson.path("alreadyBooked").asBoolean()).isTrue();
        assertThat(secondToolJson.path("deptName").asText()).isEqualTo("心血管内科");

        assertThat(model.seenTools.get(1)).extracting(ToolDefinition::name)
                .doesNotContain(RegisterDeptTool.NAME)
                .contains(TerminalTools.ANSWER_INFO);
    }

    @Test
    @DisplayName("防线3-marker 模式代挂提交后：下一轮撤下 register_dept，无剩余工具时 toolChoice 置 null")
    void markerModeStripsRegisterDeptAndClearsToolChoiceAfterCommit() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-m1", 0, null);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-m1", "d-cardio", 1, 1, "agent")).thenReturn(1);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", null),
                List.of()));
        model.turns.add(new TurnPlan(
                new ChatTurnResult("已为您挂号心血管内科。\n" + AnswerParser.MARKER + "\n{\"verdict\":\"INFO\"}",
                        List.of(), "stop", null),
                List.of()));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("marker");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, false, emitter);

        assertThat(model.seenTools.get(0)).extracting(ToolDefinition::name).containsExactly(RegisterDeptTool.NAME);
        assertThat(model.seenTools.get(1)).isEmpty();
        assertThat(model.seenToolChoices.get(1)).isNull();
    }

    @Test
    @DisplayName("防线2-并发输给手动挂号（MANUAL）：不覆盖挂号，向模型回传 ALREADY_REGISTERED_MANUALLY 与已挂科室名/位置")
    void concurrentRaceLostToManualBookingReturnsAlreadyRegisteredManually() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-race", 0, null);
        GuideRecord manualBooked = latestRecord("r-race", 0, null);
        manualBooked.setActualDeptId("d-resp");
        manualBooked.setRegisterSource(RegisterSource.MANUAL);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);
        Dept resp = dept("d-resp", "呼吸内科", "门诊楼 3 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(deptService.getById("d-resp")).thenReturn(resp);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(0);
        when(guideRecordMapper.findBookedBySessionId(SESSION_ID)).thenReturn(manualBooked);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", null),
                List.of()));
        String infoArgs = "{\"reply\":\"您已手动挂号呼吸内科（门诊楼 3 层），系统未覆盖您的选择。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", null),
                List.of(infoArgs)));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, false, emitter);

        verify(guideRecordMapper, never()).tryConfirmRegister(
                anyString(), anyString(), anyInt(), anyInt(), anyString());
        assertThat(emitter.toolResultEvents).hasSize(1);
        assertThat(emitter.toolResultEvents.get(0).path("ok").asBoolean()).isFalse();
        assertThat(emitter.toolResultEvents.get(0).path("payload").isMissingNode()
                || emitter.toolResultEvents.get(0).path("payload").isNull()).isTrue();

        String toolMsg = model.seenMessages.get(1).stream()
                .filter(m -> "tool".equals(m.role()))
                .map(ChatMsg::content)
                .findFirst().orElse("");
        JsonNode toolJson = read(toolMsg);
        assertThat(toolJson.path("ok").asBoolean()).isFalse();
        assertThat(toolJson.path("errorCode").asText()).isEqualTo("ALREADY_REGISTERED_MANUALLY");
        assertThat(toolJson.path("deptName").asText()).isEqualTo("呼吸内科");
        assertThat(toolJson.path("location").asText()).isEqualTo("门诊楼 3 层");
    }

    @Test
    @DisplayName("防线3-代挂提交后模型抛异常：禁止重试、禁止降级旧链路、不发 error，下发确定性收尾文案（含科室/位置/改科提示/硬警报原文）")
    void afterCommitLlmExceptionDeliversDeterministicWrapUpWithoutRetryOrFallback() {
        ChatSession session = session();
        String evidence = "{\"alerts\":["
                + "{\"level\":\"hard\",\"text\":\"与您的过敏史「青霉素类」相关：就诊时请务必告知医生\",\"anchor\":\"cite:1\",\"source\":\"rule\"},"
                + "{\"level\":\"advisory\",\"text\":\"与您提到的「高血压」相关\",\"anchor\":\"memory:m1\",\"source\":\"memory\"}"
                + "]}";
        GuideRecord latest = latestRecord("r-ex", 0, evidence);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-ex", "d-cardio", 1, 1, "agent")).thenReturn(1);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", new Usage(100, 15, 115, 0)),
                List.of()));
        model.turns.add(new TurnPlan(null, List.of(), null, new RuntimeException("DeepSeek 502")));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, true, emitter);

        assertThat(model.seenTools).hasSize(2);
        assertThat(model.seenTools.get(1)).extracting(ToolDefinition::name).doesNotContain(RegisterDeptTool.NAME);
        assertThat(model.chatJsonCalls).isZero();
        verify(ragService, never()).retrieve(any());

        String delivered = emitter.deltaText.toString();
        assertThat(delivered)
                .contains("心血管内科")
                .contains("门诊楼 2 层")
                .contains("可在『修改科室』中自行修改 1 次科室")
                .contains("与您的过敏史「青霉素类」相关：就诊时请务必告知医生")
                .doesNotContain("高血压");

        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertThat(msgCaptor.getValue().getRole()).isEqualTo(MessageRole.AI);
        assertThat(msgCaptor.getValue().getContent()).isEqualTo(delivered);

        assertThat(emitter.metaEvents).hasSize(1);
        assertThat(emitter.metaEvents.get(0).path("fallback").asBoolean()).isFalse();
        assertThat(emitter.doneEvents).hasSize(1);
        assertThat(emitter.doneEvents.get(0).path("hasResult").asBoolean()).isFalse();
        assertThat(emitter.eventNames).doesNotContain("error", "result");
    }

    @Test
    @DisplayName("防线3-代挂提交后触发硬超时：不重试、不降级、不发 error，直接下发确定性收尾文案")
    void afterCommitHardTimeoutDeliversDeterministicWrapUp() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-to", 0, null);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-to", "d-cardio", 1, 1, "agent")).thenAnswer(inv -> {
            // 落库耗时使本轮越过 30s 硬超时
            now.addAndGet(30_500L);
            return 1;
        });

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", null),
                List.of()));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, true, emitter);

        assertThat(model.seenTools).hasSize(1);
        verify(ragService, never()).retrieve(any());
        assertThat(emitter.deltaText.toString())
                .contains("心血管内科")
                .contains("门诊楼 2 层")
                .contains("可在『修改科室』中自行修改 1 次科室");
        assertThat(emitter.metaEvents).hasSize(1);
        assertThat(emitter.metaEvents.get(0).path("fallback").asBoolean()).isFalse();
        assertThat(emitter.doneEvents).hasSize(1);
        assertThat(emitter.doneEvents.get(0).path("hasResult").asBoolean()).isFalse();
        assertThat(emitter.eventNames).doesNotContain("error", "result");
    }

    @Test
    @DisplayName("防线3-代挂提交后模型返回空内容或不可解析终态工具参数：禁止重试与补判，直接下发确定性收尾文案")
    void afterCommitBlankOrUnparseableOutputDeliversDeterministicWrapUpWithoutRetry() {
        // 场景 A：提交后模型返回空白文本
        {
            ChatSession session = session();
            GuideRecord latest = latestRecord("r-blank", 0, null);
            Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);
            when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
            when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
            when(deptService.getById("d-cardio")).thenReturn(cardio);
            when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
            when(guideRecordMapper.tryConfirmRegister("r-blank", "d-cardio", 1, 1, "agent")).thenReturn(1);

            FakeModel model = new FakeModel();
            model.turns.add(new TurnPlan(
                    new ChatTurnResult(null,
                            List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                            "tool_calls", null),
                    List.of()));
            model.turns.add(new TurnPlan(new ChatTurnResult("   ", List.of(), "stop", null), List.of()));

            RecordingEmitter emitter = new RecordingEmitter();
            AgentProperties props = new AgentProperties();
            props.setTerminalMode("tool");
            loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, true, emitter);

            assertThat(model.seenTools).hasSize(2);
            assertThat(model.chatJsonCalls).isZero();
            assertThat(emitter.deltaText.toString()).contains("心血管内科").contains("修改 1 次");
            assertThat(emitter.metaEvents).hasSize(1);
            assertThat(emitter.metaEvents.get(0).path("fallback").asBoolean()).isFalse();
            assertThat(emitter.eventNames).doesNotContain("error", "result");
        }

        // 场景 B：提交后模型返回畸形终态工具参数（不可解析）
        {
            ChatSession session = session();
            GuideRecord latest = latestRecord("r-badjson", 0, null);
            Dept cardio = dept("d-cardio", "心血管内科", null, 1);
            when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
            when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
            when(deptService.getById("d-cardio")).thenReturn(cardio);
            when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
            when(guideRecordMapper.tryConfirmRegister("r-badjson", "d-cardio", 1, 1, "agent")).thenReturn(1);

            FakeModel model = new FakeModel();
            model.turns.add(new TurnPlan(
                    new ChatTurnResult(null,
                            List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                            "tool_calls", null),
                    List.of()));
            model.turns.add(new TurnPlan(
                    new ChatTurnResult(null,
                            List.of(new ToolCall("tc-bad", TerminalTools.ANSWER_INFO, "{\"broken\":")),
                            "tool_calls", null),
                    List.of()));

            RecordingEmitter emitter = new RecordingEmitter();
            AgentProperties props = new AgentProperties();
            props.setTerminalMode("tool");
            loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, true, emitter);

            assertThat(model.seenTools).hasSize(2);
            assertThat(model.chatJsonCalls).isZero();
            verify(ragService, never()).retrieve(any());
            assertThat(emitter.deltaText.toString())
                    .contains("心血管内科")
                    .doesNotContain("（）")
                    .contains("修改 1 次");
            assertThat(emitter.metaEvents).hasSize(1);
            assertThat(emitter.metaEvents.get(0).path("fallback").asBoolean()).isFalse();
            assertThat(emitter.doneEvents).hasSize(1);
            assertThat(emitter.doneEvents.get(0).path("hasResult").asBoolean()).isFalse();
            assertThat(emitter.eventNames).doesNotContain("error", "result");
        }
    }

    @Test
    @DisplayName("防线3-代挂提交后豁免 mustRetrieve=true 零检索出口硬闸，不降级旧链路")
    void afterCommitMustRetrieveZeroRetrievalIsExemptedFromExitGateAndLegacyFallback() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-mr", 0, null);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-mr", "d-cardio", 1, 1, "agent")).thenReturn(1);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", null),
                List.of()));
        String infoArgs = "{\"reply\":\"已为您挂号心血管内科（门诊楼 2 层），如需调整可自主修改 1 次。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", null),
                List.of())); // 刻意不发 onToolArgDelta（deltaSent=false），验证仍不触发 mustRetrieve 降级旧链路

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号，我胸闷", List.of("胸口"), USER_MSG_ID, true, emitter);

        verify(ragService, never()).retrieve(any());
        assertThat(emitter.metaEvents).hasSize(1);
        assertThat(emitter.metaEvents.get(0).path("fallback").asBoolean()).isFalse();
        assertThat(emitter.doneEvents).hasSize(1);
        assertThat(emitter.doneEvents.get(0).path("hasResult").asBoolean()).isFalse();
        assertThat(emitter.deltaText.toString()).contains("已为您挂号心血管内科");
        assertThat(emitter.eventNames).containsSubsequence("tool_result", "delta", "meta", "done");
        assertThat(emitter.eventNames).doesNotContain("info", "error", "result");
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertThat(msgCaptor.getValue().getRole()).isEqualTo(MessageRole.AI);
    }

    @Test
    @DisplayName("防线3-代挂提交后模型误返回 RECOMMEND：豁免零检索硬闸且不在已关闭会话上再建第二条 GuideRecord")
    void afterCommitErroneousRecommendDoesNotCreateSecondGuideRecordOrTriggerFallback() {
        ChatSession session = session();
        session.setHasResult(0);
        session.setAskRound(3); // 同时触发 forceConclusion=true，验证硬闸②同样被豁免
        GuideRecord latest = latestRecord("r-rec", 0, null);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-rec", "d-cardio", 1, 1, "agent")).thenReturn(1);

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", null),
                List.of()));
        String recArgs = "{\"reply\":\"已为您挂号心血管内科（门诊楼 2 层）。\",\"dept\":\"心血管内科\","
                + "\"confidence\":0.85,\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.85}],\"note\":\"已挂号\",\"cites\":[]}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-rec", TerminalTools.SUBMIT_RECOMMENDATION, recArgs)),
                        "tool_calls", null),
                List.of(recArgs)));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, true, emitter);

        verify(ragService, never()).retrieve(any());
        verify(guideRecordMapper, never()).insert(any(GuideRecord.class));
        assertThat(emitter.deltaText.toString()).contains("已为您挂号心血管内科");
        assertThat(emitter.metaEvents).hasSize(1);
        assertThat(emitter.metaEvents.get(0).path("fallback").asBoolean()).isFalse();
        assertThat(emitter.doneEvents).hasSize(1);
        assertThat(emitter.doneEvents.get(0).path("hasResult").asBoolean()).isFalse();
        assertThat(emitter.eventNames).doesNotContain("result", "error");
    }

    @Test
    @DisplayName("防线4-轨迹写失败隔离：chat_tool_trace 插入抛异常不回滚已提交挂号，不影响 tool_result 载荷与终答交付")
    void traceInsertFailureDoesNotRollbackBookingOrAbortDelivery() {
        ChatSession session = session();
        GuideRecord latest = latestRecord("r-trace-fail", 0, null);
        Dept cardio = dept("d-cardio", "心血管内科", "门诊楼 2 层", 1);

        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-trace-fail", "d-cardio", 1, 1, "agent")).thenReturn(1);
        when(traceMapper.insert(any(ChatToolTrace.class))).thenThrow(new RuntimeException("trace table locked"));

        FakeModel model = new FakeModel();
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                        "tool_calls", null),
                List.of()));
        String infoArgs = "{\"reply\":\"已为您挂号心血管内科（门诊楼 2 层）。\"}";
        model.turns.add(new TurnPlan(
                new ChatTurnResult(null,
                        List.of(new ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                        "tool_calls", null),
                List.of(infoArgs)));

        RecordingEmitter emitter = new RecordingEmitter();
        AgentProperties props = new AgentProperties();
        props.setTerminalMode("tool");
        loop(model, props).run(USER_ID, session, "帮我挂号", List.of(), USER_MSG_ID, false, emitter);

        verify(sessionMapper).tryCloseOngoing(SESSION_ID);
        verify(guideRecordMapper).tryConfirmRegister("r-trace-fail", "d-cardio", 1, 1, "agent");
        verify(eventPublisher).publishEvent(new RegisterSuccessEvent("r-trace-fail", USER_ID, "d-cardio"));
        verify(traceMapper).insert(any(ChatToolTrace.class));

        assertThat(emitter.toolResultEvents).hasSize(1);
        assertThat(emitter.toolResultEvents.get(0).path("ok").asBoolean()).isTrue();
        assertThat(emitter.toolResultEvents.get(0).path("payload").path("deptName").asText()).isEqualTo("心血管内科");
        assertThat(emitter.metaEvents).hasSize(1);
        assertThat(emitter.metaEvents.get(0).path("fallback").asBoolean()).isFalse();
        assertThat(emitter.doneEvents).hasSize(1);
        assertThat(emitter.doneEvents.get(0).path("hasResult").asBoolean()).isFalse();
        assertThat(emitter.eventNames).containsSubsequence("tool_result", "delta", "meta", "done");
        assertThat(emitter.eventNames).doesNotContain("info", "error", "result");
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertThat(msgCaptor.getValue().getRole()).isEqualTo(MessageRole.AI);
    }

    // —— 夹具 ——

    private AgentLoopService loop(ChatModel model, AgentProperties props) {
        return loopWith(model, props, sessionMapper, traceMapper, guideService, registerDeptTool);
    }

    private AgentLoopService loopWith(ChatModel model, AgentProperties props,
                                      ChatSessionMapper sMapper, ChatToolTraceMapper tMapper,
                                      GuideService gService, AgentTool... tools) {
        PromptProperties prompts = new PromptProperties();
        prompts.getDiagnosis().setSystemTemplate("S{knowledge}{profile}{memory}{parts}{depts}{marker}{extra}{tool_rules}");
        prompts.getDiagnosis().setAgentSystemTemplate("AS{marker}{tool_rules}");
        prompts.getDiagnosis().setAgentContextTemplate("AC{depts}{profile}{memory}{parts}{latest_card}{must_retrieve}{extra}");
        prompts.getDiagnosis().setAgentToolSystemTemplate("ATS\n{tool_rules}");
        prompts.getDiagnosis().setAgentToolContextTemplate("ATC\n{depts}{profile}{memory}{parts}{latest_card}{must_retrieve}{extra}");
        prompts.getAgent().setToolRules("MARKER_RULES");
        prompts.getAgent().setTerminalToolRules("TERMINAL_RULES");
        prompts.getAgent().setRepairInstruction("只输出含 verdict 的 JSON 对象");

        PromptBuilder promptBuilder = new PromptBuilder(prompts);
        AnswerParser answerParser = new AnswerParser(JSON);
        GuideTurnSupport turnSupport = new GuideTurnSupport(sMapper, messageMapper, JSON);
        LegacyGuidePipeline legacy = new LegacyGuidePipeline(messageMapper, gService, ragService, answerParser,
                healthProfileService, memoryInjectionService, recommendableDepts, sysConfigService, turnSupport);
        ToolRegistry registry = new ToolRegistry(List.of(tools));
        ToolTraceService traceService = new ToolTraceService(tMapper, JSON);
        AgentContextBuilder contextBuilder = new AgentContextBuilder(promptBuilder, prompts, messageMapper, tMapper);
        return new AgentLoopService(props, prompts, model, registry, traceService, contextBuilder,
                promptBuilder, answerParser, legacy, turnSupport, JSON, clock);
    }

    private ChatSession session() {
        ChatSession s = new ChatSession();
        s.setId(SESSION_ID);
        s.setUserId(USER_ID);
        s.setStatus(SessionStatus.ONGOING);
        s.setAskRound(0);
        s.setHasResult(1);
        return s;
    }

    private GuideRecord latestRecord(String id, int lowConfidence, String evidence) {
        GuideRecord record = new GuideRecord();
        record.setId(id);
        record.setSessionId(SESSION_ID);
        record.setRecDeptId("d-cardio");
        record.setLowConfidence(lowConfidence);
        record.setRecTop3("["
                + "{\"deptId\":\"d-cardio\",\"dept\":\"心血管内科\",\"confidence\":0.82},"
                + "{\"deptId\":\"d-resp\",\"dept\":\"呼吸内科\",\"confidence\":0.11},"
                + "{\"deptId\":\"d-gi\",\"dept\":\"消化内科\",\"confidence\":0.05}"
                + "]");
        record.setEvidence(evidence);
        return record;
    }

    private Dept dept(String id, String name, String location, int enabled) {
        Dept d = new Dept();
        d.setId(id);
        d.setName(name);
        d.setLocation(location);
        d.setEnabled(enabled);
        return d;
    }

    private static JsonNode read(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("不是合法 JSON：" + json, e);
        }
    }

    private record TurnPlan(ChatTurnResult result, List<String> terminalArgChunks,
                            Runnable beforeRespond, RuntimeException failure) {
        TurnPlan(ChatTurnResult result, List<String> terminalArgChunks) {
            this(result, terminalArgChunks, null, null);
        }
    }

    private static final class FakeModel implements ChatModel {
        final Deque<TurnPlan> turns = new ArrayDeque<>();
        final List<List<ToolDefinition>> seenTools = new ArrayList<>();
        final List<String> seenToolChoices = new ArrayList<>();
        final List<List<ChatMsg>> seenMessages = new ArrayList<>();
        int chatJsonCalls;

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
            seenMessages.add(List.copyOf(messages));
            seenTools.add(List.copyOf(tools));
            seenToolChoices.add(toolChoice);
            TurnPlan plan = turns.removeFirst();
            if (plan.beforeRespond() != null) {
                plan.beforeRespond().run();
            }
            if (plan.failure() != null) {
                throw plan.failure();
            }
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
            chatJsonCalls++;
            throw new UnsupportedOperationException("chatJson should not be invoked in this test");
        }
    }

    private static final class RecordingEmitter extends SseEmitter {
        final List<String> eventNames = new ArrayList<>();
        final List<JsonNode> toolResultEvents = new ArrayList<>();
        final List<JsonNode> metaEvents = new ArrayList<>();
        final List<JsonNode> doneEvents = new ArrayList<>();
        final List<JsonNode> errorEvents = new ArrayList<>();
        final StringBuilder deltaText = new StringBuilder();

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
            eventNames.add(eventName);
            int dataStart = raw.indexOf("data:");
            if (dataStart >= 0) {
                String json = raw.substring(dataStart + "data:".length()).trim();
                JsonNode node = read(json);
                switch (eventName) {
                    case "tool_result" -> toolResultEvents.add(node);
                    case "meta" -> metaEvents.add(node);
                    case "done" -> doneEvents.add(node);
                    case "error" -> errorEvents.add(node);
                    case "delta" -> deltaText.append(node.path("text").asText(""));
                    default -> {
                    }
                }
            }
        }
    }
}
