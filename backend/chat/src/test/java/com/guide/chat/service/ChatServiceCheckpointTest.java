package com.guide.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.auth.support.HealthProfileAssembler;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.dto.ChatDTO;
import com.guide.chat.entity.ChatCheckpoint;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.CheckpointStage;
import com.guide.chat.enums.CheckpointStatus;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.mapper.ChatCheckpointMapper;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.mapper.ChatTokenUsageMapper;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.chat.support.RecommendableDepts;
import com.guide.chat.tool.TerminalTools;
import com.guide.chat.tool.ToolRegistry;
import com.guide.common.config.PromptProperties;
import com.guide.common.event.TurnCompletedEvent;
import com.guide.common.util.CancelToken;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 缝一：{@link ChatService} 暂停、续跑分流、规则门槛绕过、事件控制、CAS 防双恢复与越权保护。
 */
class ChatServiceCheckpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String USER_ID = "u1";
    private static final String SESSION_ID = "s-chat-cp-1";

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private ChatToolTraceMapper traceMapper;
    private ChatCheckpointMapper checkpointMapper;
    private ApplicationEventPublisher eventPublisher;
    private SufficiencyRule realRule;
    private ActiveTurnRegistry activeTurnRegistry;
    private CheckpointService checkpointService;
    private AgentLoopService agentLoopService;
    private ChatService chatService;
    private ScriptedModel scriptedModel;

    private final Map<String, ChatCheckpoint> checkpointStore = new LinkedHashMap<>();
    private final List<ChatMessage> messageStore = new ArrayList<>();
    private final AtomicInteger idSeq = new AtomicInteger();

    @BeforeEach
    void setUp() {
        checkpointStore.clear();
        messageStore.clear();
        idSeq.set(0);

        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        traceMapper = mock(ChatToolTraceMapper.class);
        checkpointMapper = mock(ChatCheckpointMapper.class);
        GuideRecordMapper guideRecordMapper = mock(GuideRecordMapper.class);
        GuideService guideService = mock(GuideService.class);
        SensitiveGuard sensitiveGuard = mock(SensitiveGuard.class);
        DeptService deptService = mock(DeptService.class);
        RecommendableDepts recommendableDepts = mock(RecommendableDepts.class);
        SysConfigService sysConfigService = mock(SysConfigService.class);
        HealthProfileService healthProfileService = mock(HealthProfileService.class);
        MemoryInjectionService memoryInjectionService = mock(MemoryInjectionService.class);
        RagService ragService = mock(RagService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);

        PromptProperties prompts = new PromptProperties();
        prompts.getChat().setTemplateQuestion("请补充具体症状和持续时间。");
        prompts.getChat().setTemplateQuestionRepeat("可以这样说：胸闷三天了。");
        prompts.getDiagnosis().setSystemTemplate("SYS[{knowledge}][{profile}][{memory}][{parts}][{depts}][{marker}][{extra}][{tool_rules}]");
        prompts.getDiagnosis().setAgentSystemTemplate("AGENT_SYS[{marker}][{tool_rules}]");
        prompts.getDiagnosis().setAgentContextTemplate("CTX[{depts}]{profile}{memory}{parts}{must_retrieve}{extra}");
        prompts.getDiagnosis().setAgentToolSystemTemplate("AGENT_SYS[{marker}][{tool_rules}]");
        prompts.getDiagnosis().setAgentToolContextTemplate("CTX[{depts}]{profile}{memory}{parts}{must_retrieve}{extra}");
        prompts.getAgent().setToolRules("TOOL_RULES");
        prompts.getAgent().setTerminalToolRules("TOOL_RULES");
        prompts.getAgent().setRepairInstruction("补判JSON");

        realRule = new SufficiencyRule(prompts);
        activeTurnRegistry = new ActiveTurnRegistry();
        checkpointService = new CheckpointService(checkpointMapper, JSON);
        scriptedModel = new ScriptedModel();

        ChatSession session = new ChatSession();
        session.setId(SESSION_ID);
        session.setUserId(USER_ID);
        session.setStatus(SessionStatus.ONGOING);
        session.setAskRound(0);
        session.setHasResult(0);
        when(sessionMapper.selectById(SESSION_ID)).thenReturn(session);
        when(sessionMapper.insert(any(ChatSession.class))).thenAnswer(inv -> {
            ChatSession s = inv.getArgument(0);
            s.setId(SESSION_ID);
            return 1;
        });

        when(messageMapper.insert(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            if (m.getId() == null) {
                m.setId("m-" + idSeq.incrementAndGet());
            }
            messageStore.add(m);
            return 1;
        });
        when(messageMapper.selectById(any())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return messageStore.stream().filter(m -> id.equals(m.getId())).findFirst().orElse(null);
        });
        when(messageMapper.selectList(any())).thenAnswer(inv -> List.copyOf(messageStore));
        when(traceMapper.selectList(any())).thenReturn(List.of());

        when(checkpointMapper.insert(any(ChatCheckpoint.class))).thenAnswer(inv -> {
            ChatCheckpoint cp = inv.getArgument(0);
            if (cp.getId() == null) {
                cp.setId("cp-" + idSeq.incrementAndGet());
            }
            checkpointStore.put(cp.getId(), cp);
            return 1;
        });
        when(checkpointMapper.pauseResuming(any(ChatCheckpoint.class))).thenAnswer(inv -> {
            ChatCheckpoint cp = inv.getArgument(0);
            checkpointStore.put(cp.getId(), cp);
            return 1;
        });
        when(checkpointMapper.selectById(any())).thenAnswer(inv -> checkpointStore.get(inv.getArgument(0)));
        when(checkpointMapper.selectOne(any())).thenAnswer(inv -> checkpointStore.values().stream()
                .filter(cp -> cp.getStatus() == CheckpointStatus.PAUSED)
                .max(Comparator.comparing(ChatCheckpoint::getId))
                .orElse(null));
        when(checkpointMapper.tryTransitionStatus(anyString(), anyString(), anyString(), anyString()))
                .thenAnswer(inv -> {
                    String id = inv.getArgument(0);
                    String sid = inv.getArgument(1);
                    String from = inv.getArgument(2);
                    String to = inv.getArgument(3);
                    ChatCheckpoint cp = checkpointStore.get(id);
                    if (cp == null || !sid.equals(cp.getSessionId())
                            || cp.getStatus() == null || !from.equals(cp.getStatus().getCode())) {
                        return 0;
                    }
                    for (CheckpointStatus st : CheckpointStatus.values()) {
                        if (st.getCode().equals(to)) {
                            cp.setStatus(st);
                            return 1;
                        }
                    }
                    return 0;
                });
        when(checkpointMapper.discardActiveBySession(anyString())).thenAnswer(inv -> {
            String sid = inv.getArgument(0);
            int count = 0;
            for (ChatCheckpoint cp : checkpointStore.values()) {
                if (sid.equals(cp.getSessionId())
                        && (cp.getStatus() == CheckpointStatus.PAUSED || cp.getStatus() == CheckpointStatus.RESUMING)) {
                    cp.setStatus(CheckpointStatus.DISCARDED);
                    count++;
                }
            }
            return count;
        });

        when(sensitiveGuard.check(anyString(), any(), anyString())).thenReturn(SensitiveGuard.GuardResult.pass());
        when(sysConfigService.getInt(anyString(), anyInt())).thenReturn(3);
        when(sysConfigService.getDouble(anyString(), anyDouble())).thenReturn(0.7);
        when(recommendableDepts.snapshot()).thenReturn(new RecommendableDepts.Snapshot(List.of(), 0));
        when(healthProfileService.assembleForChat(anyString())).thenReturn(
                new HealthProfileService.ChatProfile(new HealthProfileAssembler.Assembly("", false), null));
        when(memoryInjectionService.forTurn(anyString(), anyString())).thenReturn(
                new MemoryInjectionService.Injection(List.of(), null));

        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        doAnswer(inv -> {
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        GuideTurnSupport turnSupport = new GuideTurnSupport(sessionMapper, messageMapper, JSON);
        PromptBuilder promptBuilder = new PromptBuilder(prompts);
        AnswerParser answerParser = new AnswerParser(JSON);
        LegacyGuidePipeline legacyPipeline = new LegacyGuidePipeline(messageMapper, guideService,
                ragService, answerParser, healthProfileService, memoryInjectionService,
                recommendableDepts, sysConfigService, turnSupport);
        AgentContextBuilder contextBuilder = new AgentContextBuilder(
                promptBuilder, prompts, messageMapper, traceMapper, guideRecordMapper, JSON);
        ToolTraceService traceService = new ToolTraceService(traceMapper, JSON);
        AgentProperties props = new AgentProperties();

        agentLoopService = new AgentLoopService(props, prompts, scriptedModel, new ToolRegistry(List.of()),
                traceService, contextBuilder, promptBuilder, answerParser, legacyPipeline, turnSupport, JSON,
                activeTurnRegistry, checkpointService, System::currentTimeMillis);
        chatService = new ChatService(sessionMapper, messageMapper, guideService, sensitiveGuard,
                realRule, deptService, sysConfigService, executor, eventPublisher,
                legacyPipeline, agentLoopService, props, turnSupport, activeTurnRegistry, checkpointService,
                new ChatTokenRecorder(mock(ChatTokenUsageMapper.class)));
    }

    @Test
    @DisplayName("Agent 正在回答时拒绝另一页的新消息与模板追问，不留孤立发言，原轮仍可暂停")
    void busyTurnRejectsInputBeforeMessageInsertAndRuleGate() {
        ChatSession archived = sessionMapper.selectById(SESSION_ID);
        archived.setArchived(1);
        ActiveTurnRegistry.ActiveTurn active = activeTurnRegistry.register(SESSION_ID, USER_ID);
        try {
            chatService.stream(USER_ID, req("另一个窗口补充头痛已经两天了", SESSION_ID));
            chatService.stream(USER_ID, req("嗯", SESSION_ID));

            assertThat(messageStore).isEmpty();
            verify(sessionMapper, never()).setArchived(SESSION_ID, USER_ID, 0);
            assertEquals(1, archived.getArchived());
            assertEquals(0, scriptedModel.callCount);
            verify(eventPublisher, never()).publishEvent(any());
            assertTrue(chatService.pause(USER_ID, SESSION_ID));
            assertTrue(active.cancelToken().isCancelled());
        } finally {
            activeTurnRegistry.unregister(SESSION_ID, active.turnId());
        }
    }

    @Test
    @DisplayName("暂停后输入「继续」：绕过规则硬门槛、不插入重复 USER 消息，且仅在真正完成后发布 TurnCompletedEvent")
    void inputContinueBypassesRuleGateDoesNotDuplicateUserMsgAndDefersTurnEvent() {
        // 第 1 轮：运行中途暂停
        scriptedModel.handlers.add((msgs, token) -> {
            assertTrue(chatService.pause(USER_ID, SESSION_ID));
            token.throwIfCancelled();
            throw new AssertionError();
        });
        // 第 2 轮：续跑并完成追问
        String askArgs = "{\"reply\":\"请问头晕是从什么时候开始的？\"}";
        scriptedModel.handlers.add((msgs, token) -> new ChatTurnResult(
                null, List.of(new com.guide.llm.client.ToolCall("tc-ask", TerminalTools.ASK_FOLLOWUP, askArgs)),
                "tool_calls", new Usage(50, 15, 65)));

        chatService.stream(USER_ID, req("这几天一直觉得头晕恶心，站起来加重", SESSION_ID));

        // 暂停轮：只落了 1 条原始 USER 消息，未发布 TurnCompletedEvent
        assertEquals(1, messageStore.size());
        verify(eventPublisher, never()).publishEvent(any());
        ChatCheckpoint paused = checkpointService.findLatestPaused(SESSION_ID);
        assertThat(paused).isNotNull();

        // 输入「继续」恢复（首轮 askRound=0 时若不绕过会被 SufficiencyRule 判成无效短输入！）
        chatService.stream(USER_ID, req("继续", SESSION_ID));

        // 仍然只有 1 条 USER 消息（没有多出「继续」气泡），加 1 条 QUESTION 消息
        long userCount = messageStore.stream().filter(m -> m.getRole() == MessageRole.USER).count();
        long questionCount = messageStore.stream().filter(m -> m.getRole() == MessageRole.QUESTION).count();
        assertEquals(1, userCount);
        assertEquals(1, questionCount);
        assertEquals(CheckpointStatus.COMPLETED, paused.getStatus());
        verify(eventPublisher, times(1)).publishEvent(any(TurnCompletedEvent.class));
    }

    @Test
    @DisplayName("显式携带 resumeCheckpointId 且 content 为空：允许纯按钮续跑，CAS 抢占防并发双恢复")
    void explicitResumeCheckpointIdWorksAndBlocksConcurrentReplay() {
        ChatMessage userMsg = new ChatMessage();
        userMsg.setId("m-orig");
        userMsg.setSessionId(SESSION_ID);
        userMsg.setRole(MessageRole.USER);
        userMsg.setContent("胸口发紧两天");
        messageStore.add(userMsg);

        ChatCheckpoint cp = new ChatCheckpoint();
        cp.setId("cp-100");
        cp.setSessionId(SESSION_ID);
        cp.setUserId(USER_ID);
        cp.setUserMessageId("m-orig");
        cp.setStatus(CheckpointStatus.PAUSED);
        cp.setStage(CheckpointStage.BEFORE_LLM);
        cp.setTerminalToolMode(1);
        cp.setMustRetrieve(0);
        checkpointStore.put(cp.getId(), cp);

        String infoArgs = "{\"reply\":\"建议注意休息并监测血压变化。\"}";
        scriptedModel.handlers.add((msgs, token) -> new ChatTurnResult(
                null, List.of(new com.guide.llm.client.ToolCall("tc-info", TerminalTools.ANSWER_INFO, infoArgs)),
                "tool_calls", new Usage(40, 10, 50)));

        ChatDTO.MessageReq resumeReq = new ChatDTO.MessageReq();
        resumeReq.setSessionId(SESSION_ID);
        resumeReq.setResumeCheckpointId("cp-100");
        assertTrue(resumeReq.isContentOrResumePresent());

        chatService.stream(USER_ID, resumeReq);
        assertEquals(CheckpointStatus.COMPLETED, cp.getStatus());
        assertEquals(1, scriptedModel.callCount);

        // 并发或重复拿同一个已非 PAUSED 的断点再请求，不会二次调用模型
        chatService.stream(USER_ID, resumeReq);
        assertEquals(1, scriptedModel.callCount);
    }

    @Test
    @DisplayName("暂停后输入新症状：废弃旧断点、把非空半段回复记入历史并正常开启新一轮")
    void newSymptomAfterPauseDiscardsOldCheckpointAndSavesPartialReply() {
        ChatMessage userMsg = new ChatMessage();
        userMsg.setId("m-orig");
        userMsg.setSessionId(SESSION_ID);
        userMsg.setRole(MessageRole.USER);
        userMsg.setContent("我胸口闷");
        messageStore.add(userMsg);

        ChatCheckpoint cp = new ChatCheckpoint();
        cp.setId("cp-200");
        cp.setSessionId(SESSION_ID);
        cp.setUserId(USER_ID);
        cp.setUserMessageId("m-orig");
        cp.setStatus(CheckpointStatus.PAUSED);
        cp.setStage(CheckpointStage.STREAMING_OUTPUT);
        cp.setPartialReply("您描述的胸闷症状");
        cp.setTerminalToolMode(1);
        checkpointStore.put(cp.getId(), cp);

        String askArgs = "{\"reply\":\"结合您新补充的发热情况，请问最高体温多少？\"}";
        scriptedModel.handlers.add((msgs, token) -> new ChatTurnResult(
                null, List.of(new com.guide.llm.client.ToolCall("tc-ask", TerminalTools.ASK_FOLLOWUP, askArgs)),
                "tool_calls", new Usage(60, 15, 75)));

        chatService.stream(USER_ID, req("对了，我还发烧38.5度", SESSION_ID));

        assertEquals(CheckpointStatus.DISCARDED, cp.getStatus());
        assertThat(messageStore).anySatisfy(m -> {
            assertEquals(MessageRole.AI, m.getRole());
            assertThat(m.getContent()).contains("您描述的胸闷症状").contains("已暂停");
        });
        assertThat(messageStore).anySatisfy(m -> {
            assertEquals(MessageRole.USER, m.getRole());
            assertEquals("对了，我还发烧38.5度", m.getContent());
        });
        assertEquals(1, scriptedModel.callCount);
    }

    @Test
    @DisplayName("越权保护：非本人调用 pause 拒绝并返回 false，不中断他人轮次")
    void pauseRejectsOtherUser() {
        ActiveTurnRegistry.ActiveTurn active = activeTurnRegistry.register(SESSION_ID, USER_ID);
        try {
            assertFalse(chatService.pause("other-user", SESSION_ID));
            assertFalse(active.cancelToken().isCancelled());
            assertTrue(chatService.pause(USER_ID, SESSION_ID));
            assertTrue(active.cancelToken().isCancelled());
        } finally {
            activeTurnRegistry.unregister(SESSION_ID, active.turnId());
        }
    }

    @Test
    @DisplayName("已关闭会话残留断点不允许显式恢复：不新建空会话也不发布 TurnCompletedEvent")
    void explicitResumeOnClosedSessionDoesNotCreateOrphanSessionOrPublishEvent() {
        ChatSession closedSession = new ChatSession();
        closedSession.setId("s-closed-1");
        closedSession.setUserId(USER_ID);
        closedSession.setStatus(SessionStatus.CLOSED);
        when(sessionMapper.selectById("s-closed-1")).thenReturn(closedSession);

        ChatCheckpoint staleCp = new ChatCheckpoint();
        staleCp.setId("cp-closed");
        staleCp.setSessionId("s-closed-1");
        staleCp.setUserId(USER_ID);
        staleCp.setUserMessageId("m-orig");
        staleCp.setStatus(CheckpointStatus.PAUSED);
        staleCp.setStage(CheckpointStage.BEFORE_LLM);
        checkpointStore.put("cp-closed", staleCp);

        ChatDTO.MessageReq req = new ChatDTO.MessageReq();
        req.setSessionId("s-closed-1");
        req.setResumeCheckpointId("cp-closed");

        chatService.stream(USER_ID, req);

        verify(sessionMapper, never()).insert(any(ChatSession.class));
        verify(eventPublisher, never()).publishEvent(any());
        assertEquals(0, scriptedModel.callCount);
    }

    @Test
    @DisplayName("忙碌时不领取断点，恢复中异常则退回 paused 并释放会话")
    void resumeFailureReleasesResumingCheckpointBackToPaused() {
        ChatMessage userMsg = new ChatMessage();
        userMsg.setId("m-orig");
        userMsg.setSessionId(SESSION_ID);
        userMsg.setRole(MessageRole.USER);
        userMsg.setContent("持续头痛两天");
        messageStore.add(userMsg);

        ChatCheckpoint cp = new ChatCheckpoint();
        cp.setId("cp-busy");
        cp.setSessionId(SESSION_ID);
        cp.setUserId(USER_ID);
        cp.setUserMessageId("m-orig");
        cp.setStatus(CheckpointStatus.PAUSED);
        cp.setStage(CheckpointStage.BEFORE_LLM);
        cp.setTerminalToolMode(1);
        checkpointStore.put(cp.getId(), cp);

        ActiveTurnRegistry.ActiveTurn busyTurn = activeTurnRegistry.register(SESSION_ID, USER_ID);
        try {
            chatService.stream(USER_ID, req("继续", SESSION_ID));
            assertEquals(CheckpointStatus.PAUSED, cp.getStatus());
            verify(checkpointMapper, never()).tryTransitionStatus(anyString(), anyString(), anyString(), anyString());
        } finally {
            activeTurnRegistry.unregister(SESSION_ID, busyTurn.turnId());
        }

        when(messageMapper.selectById("m-orig")).thenAnswer(invocation -> {
            assertEquals(CheckpointStatus.RESUMING, cp.getStatus());
            assertFalse(chatService.pause(USER_ID, SESSION_ID));
            throw new IllegalStateException("模拟恢复上下文失败");
        });
        chatService.stream(USER_ID, req("继续", SESSION_ID));

        verify(checkpointMapper).tryTransitionStatus("cp-busy", SESSION_ID, "resuming", "paused");
        assertEquals(CheckpointStatus.PAUSED, cp.getStatus());
        assertFalse(chatService.pause(USER_ID, SESSION_ID));
        assertEquals(1, messageStore.size());
    }

    private ChatDTO.MessageReq req(String content, String sessionId) {
        ChatDTO.MessageReq req = new ChatDTO.MessageReq();
        req.setContent(content);
        req.setSessionId(sessionId);
        return req;
    }

    @FunctionalInterface
    interface ModelHandler {
        ChatTurnResult handle(List<ChatMsg> messages, CancelToken token);
    }

    private static final class ScriptedModel implements ChatModel {
        final Deque<ModelHandler> handlers = new ArrayDeque<>();
        int callCount = 0;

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
            return chatTurnStream(messages, tools, toolChoice, onDelta, null, CancelToken.NONE);
        }

        @Override
        public ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                             Consumer<String> onDelta, BiConsumer<String, String> onToolArgDelta,
                                             CancelToken cancelToken) {
            callCount++;
            CancelToken token = cancelToken == null ? CancelToken.NONE : cancelToken;
            token.throwIfCancelled();
            return handlers.removeFirst().handle(messages, token);
        }

        @Override
        public ChatTurnResult chatJson(List<ChatMsg> messages) {
            throw new UnsupportedOperationException();
        }
    }
}
