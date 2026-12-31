package com.guide.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.auth.support.HealthProfileAssembler;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.dto.ChatDTO;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.mapper.ChatTokenUsageMapper;
import com.guide.chat.support.RecommendableDepts;
import com.guide.common.event.TurnCompletedEvent;
import com.guide.common.port.MemoryRecallPort;
import com.guide.kb.entity.Dept;
import com.guide.memory.service.MemoryInjectionService;
import com.guide.kb.service.DeptService;
import com.guide.rag.RagService;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.support.AnswerParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单轮分流单测（链路 A 第 ⑤ 步）：模型声明的 verdict 决定这一轮怎么发出去。
 *
 * <p>为什么要有这组用例：2026-09-30 前判据是「没有结论 JSON ⟹ 追问」，于是"答了资料却给不出科室"
 * 被伪装成追问——患者看到一段回答被贴上「追问」标签，追问轮次还白涨一次。三条路各自的副作用
 * （落哪种 role、动不动 ask_round、产不产生结论）就是本测试的断言对象。
 *
 * <p>断言落在**落库副作用**而不是 SSE 事件名：{@code stream()} 内部自建 SseEmitter（无注入点），
 * 而 role 与事件一一对应（INFO 分支才写 role=info），落库能等价证明走到了哪条路。
 */
class ChatServiceTest {

    /** 追问：信息不足，模型显式声明 ASK */
    private static final String RAW_ASK = "胸闷大概持续多久了？有没有向左肩放射？\n"
            + AnswerParser.MARKER + "\n{\"verdict\":\"ASK\"}";

    /** 资料回答：患者问的是知识库内容，模型显式声明 INFO */
    private static final String RAW_INFO = "根据知识片段，P1 事故必须记录根因、影响用户数、恢复时间与补偿方案。\n"
            + AnswerParser.MARKER + "\n{\"verdict\":\"INFO\"}";

    /** 未声明：模型既没给分隔符也没给 JSON——这正是历史上被误判成追问的那种输出 */
    private static final String RAW_UNKNOWN = "P1事故必须记录：根因、影响用户数、恢复时间和补偿方案。";

    /** 出结论：模型声明 RECOMMEND（档案行回传路径需要走到 saveConclusion） */
    private static final String RAW_RECOMMEND = "结合您的糖尿病史，优先排查心血管来源。\n"
            + AnswerParser.MARKER + "\n{\"verdict\":\"RECOMMEND\",\"dept\":\"心血管内科\",\"confidence\":0.82,"
            + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.82}],\"note\":\"结合既往史\",\"cites\":[1]}";

    private static final String TEMPLATE = "请补充一下部位、感觉和持续时间。";
    private static final String TEMPLATE_REPEAT = "我还是没听到症状相关的信息，可以这样说：胸口闷三天了。";

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private GuideService guideService;
    private SensitiveGuard sensitiveGuard;
    private RagService ragService;
    private SufficiencyRule sufficiencyRule;
    private SysConfigService sysConfigService;
    private HealthProfileService healthProfileService;
    private DeptService deptService;
    private RecommendableDepts recommendableDepts;
    private MemoryInjectionService memoryInjectionService;
    private ApplicationEventPublisher eventPublisher;
    private AgentLoopService agentLoopService;
    private AgentProperties agentProperties;
    private ChatService chatService;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        guideService = mock(GuideService.class);
        ragService = mock(RagService.class);
        sensitiveGuard = mock(SensitiveGuard.class);
        sufficiencyRule = mock(SufficiencyRule.class);
        deptService = mock(DeptService.class);
        recommendableDepts = mock(RecommendableDepts.class);
        sysConfigService = mock(SysConfigService.class);
        healthProfileService = mock(HealthProfileService.class);
        memoryInjectionService = mock(MemoryInjectionService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        agentLoopService = mock(AgentLoopService.class);
        // 本类的大部分用例钉的是旧链路：agent 关闭时必须与今天完全一致。
        // agent 开启的分流由 AgentLoopServiceTest 与本类末尾的开关用例覆盖。
        agentProperties = new AgentProperties();
        agentProperties.setEnabled(false);
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);

        // 新会话：insert 时补 id（真实环境由 MyBatis-Plus 生成；turnTag 要读它，null 会 NPE）
        when(sessionMapper.insert(any(ChatSession.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, ChatSession.class).setId("s1234567890");
            return 1;
        });
        when(sensitiveGuard.check(anyString(), any(), anyString())).thenReturn(SensitiveGuard.GuardResult.pass());
        when(sufficiencyRule.templateQuestion()).thenReturn(TEMPLATE);
        when(sufficiencyRule.templateQuestionRepeat()).thenReturn(TEMPLATE_REPEAT);
        when(sysConfigService.getInt(anyString(), anyInt())).thenReturn(3);
        // 默认无启用科室 / 无可推荐科室：候选清单为空（与收敛前 listEnabled() 返回空一致）
        when(deptService.listEnabled()).thenReturn(List.of());
        when(recommendableDepts.snapshot()).thenReturn(new RecommendableDepts.Snapshot(List.of(), 0));
        // 默认无档案：两段空串、结构化档案 null ⇒ 不拼 prompt 段、不加推荐卡行、快照节点写空（与本单据前的链路一致）
        when(healthProfileService.assembleForChat(anyString()))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("", false), null));
        when(ragService.retrieve(any())).thenAnswer(invocation -> new RagContext("q", "q", List.of(), 0, 0));
        // 默认：自动记忆开启但无偏好、端口为空实现（07 的占位）
        when(memoryInjectionService.forTurn(anyString(), any()))
                .thenReturn(new MemoryInjectionService.Injection(List.of(), null));
        // 线程池 mock 成同步执行：编排在调用线程里跑完，断言不必等
        doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        // 规则门槛之后的检索-生成-解析已抽到旧链路入口；用同一批 mock 装配，行为断言不变
        GuideTurnSupport turnSupport = new GuideTurnSupport(sessionMapper, messageMapper, new ObjectMapper());
        LegacyGuidePipeline legacyGuidePipeline = new LegacyGuidePipeline(messageMapper, guideService,
                ragService, new AnswerParser(new ObjectMapper()), healthProfileService,
                memoryInjectionService, recommendableDepts, sysConfigService, turnSupport);
        chatService = new ChatService(sessionMapper, messageMapper, guideService, sensitiveGuard,
                sufficiencyRule, deptService, sysConfigService, executor, eventPublisher,
                legacyGuidePipeline, agentLoopService, agentProperties, turnSupport,
                new ActiveTurnRegistry(), null, new ChatTokenRecorder(mock(ChatTokenUsageMapper.class)));
    }

    @Test
    @DisplayName("旧链路并发续聊只接收一轮，忙碌请求不插消息、不触发记忆，结束后可再次发送")
    void legacyTurnRejectsOverlapAndReleasesSessionAfterwards() {
        String id = "s1234567890";
        when(sessionMapper.selectById(id)).thenReturn(ongoingSession(2));
        when(sessionMapper.lockOngoingRound(id)).thenReturn(2);
        when(ragService.streamAnswer(any(), any(), any())).thenAnswer(invocation -> {
            chatService.stream("u1", req("重复发送", id));
            invocation.getArgument(2, Consumer.class).accept(RAW_ASK);
            return RAW_ASK;
        }).thenReturn(RAW_INFO);

        chatService.stream("u1", req("胸口闷了两天", id));

        assertEquals(MessageRole.QUESTION, lastMessage().getRole());
        verify(sessionMapper).incrementAskRound(id);
        verify(eventPublisher).publishEvent(any(TurnCompletedEvent.class));
        chatService.stream("u1", req("再问一下流程", id));
        verify(ragService, times(2)).streamAnswer(any(), any(), any());
        verify(eventPublisher, times(2)).publishEvent(any(TurnCompletedEvent.class));
    }

    @Test
    @DisplayName("声明 ASK：落 question 消息、追问轮次 +1、不出结论")
    void askVerdictAdvancesRound() {
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("胸口闷"));

        assertEquals(MessageRole.QUESTION, lastMessage().getRole());
        verify(sessionMapper).incrementAskRound("s1234567890");
        verify(sessionMapper, never()).updateById(any(ChatSession.class));
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("声明 INFO：落 info 消息、**不动追问轮次**、不出结论")
    void infoVerdictKeepsRound() {
        modelReturns(RAW_INFO);

        chatService.stream("u1", req("P1事故要记录什么"));

        ChatMessage saved = lastMessage();
        assertEquals(MessageRole.INFO, saved.getRole());
        assertTrue(saved.getContent().contains("P1 事故必须记录"), "资料回答的正文要完整落库");
        verify(sessionMapper, never()).incrementAskRound(any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("未声明 verdict：落 ai 消息、不动轮次、不出结论——不再冒充追问")
    void undeclaredFallsBackToPlainAnswer() {
        modelReturns(RAW_UNKNOWN);

        chatService.stream("u1", req("P1事故要记录什么"));

        assertEquals(MessageRole.AI, lastMessage().getRole());
        verify(sessionMapper, never()).incrementAskRound(any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("每条分支都先落用户消息：role=user 在最前，本轮消息在其后")
    void userMessageAlwaysSavedFirst() {
        modelReturns(RAW_INFO);

        chatService.stream("u1", req("P1事故要记录什么"));

        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(2)).insert(captor.capture());
        assertEquals(MessageRole.USER, captor.getAllValues().get(0).getRole());
        assertEquals("P1事故要记录什么", captor.getAllValues().get(0).getContent());
        assertEquals("s1234567890", captor.getAllValues().get(0).getSessionId());
    }

    @Test
    @DisplayName("禁止词跨警告线：患者发言 → 固定引导 → 独立系统提示，不进导诊")
    void blockedWarningFollowsReply() {
        when(sensitiveGuard.check(anyString(), any(), anyString()))
                .thenReturn(SensitiveGuard.GuardResult.blocked("禁止词", "请描述症状。", "请注意用语。"));

        chatService.stream("u1", req("禁止词"));

        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(3)).insert(saved.capture());
        assertEquals(List.of(MessageRole.USER, MessageRole.AI, MessageRole.NOTICE),
                saved.getAllValues().stream().map(ChatMessage::getRole).toList());
        assertEquals("请注意用语。", saved.getValue().getContent());
        verify(ragService, never()).retrieve(any());
    }

    @Test
    @DisplayName("观察词跨警告线：提示跟在患者发言后，后续追问仍独立落库")
    void watchWarningPrecedesQuestion() {
        when(sensitiveGuard.check(anyString(), any(), anyString()))
                .thenReturn(SensitiveGuard.GuardResult.watched("观察词", "请注意用语。"));
        when(sufficiencyRule.noSignal("观察词")).thenReturn(true);

        chatService.stream("u1", req("观察词"));

        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(3)).insert(saved.capture());
        assertEquals(List.of(MessageRole.USER, MessageRole.NOTICE, MessageRole.QUESTION),
                saved.getAllValues().stream().map(ChatMessage::getRole).toList());
    }

    @Test
    @DisplayName("本轮刚触发禁言：保留患者这条发言，不再生成助手回复，也不进导诊")
    void freshMuteSavesUserWithoutAssistantReply() {
        sendMuted(true);

        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(1)).insert(saved.capture());
        assertEquals(MessageRole.USER, saved.getValue().getRole());
        assertEquals("骂人的话", saved.getValue().getContent());
        verify(ragService, never()).retrieve(any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("已在禁言期的重试：不重复落库无回复的孤儿消息")
    void alreadyMutedRetryDoesNotPersist() {
        sendMuted(false);

        verify(messageMapper, never()).insert(any(ChatMessage.class));
        verify(ragService, never()).retrieve(any());
    }

    @Test
    @DisplayName("发言限制查询：与入口校验共用截止时间，返回剩余秒数与说明")
    void restrictionReportsActiveMute() {
        LocalDateTime until = LocalDateTime.now().plusMinutes(5);
        when(sensitiveGuard.currentMute("u1")).thenReturn(Optional.of(
                new SensitiveGuard.MuteState(until, 300, "因多次发送不当内容，暂时无法发言。")));

        ChatDTO.RestrictionVO active = chatService.restriction("u1");
        assertTrue(active.muted());
        assertEquals(300, active.remainingSeconds());
        assertEquals("因多次发送不当内容，暂时无法发言。", active.message());
        assertEquals(until.toString(), active.muteUntil());

        when(sensitiveGuard.currentMute("u2")).thenReturn(Optional.empty());
        ChatDTO.RestrictionVO none = chatService.restriction("u2");
        assertFalse(none.muted());
        assertEquals(0, none.remainingSeconds());
        assertNull(none.message());
    }

    private void sendMuted(boolean justMuted) {
        LocalDateTime until = LocalDateTime.now().plusMinutes(5);
        when(sensitiveGuard.check(anyString(), any(), anyString())).thenReturn(
                SensitiveGuard.GuardResult.muted(
                        new SensitiveGuard.MuteState(until, 300, "因多次发送不当内容，暂时无法发言。"),
                        justMuted));
        chatService.stream("u1", req("骂人的话"));
    }

    @Test
    @DisplayName("追问预算用尽：即便模型没声明 RECOMMEND，也照旧走结论兜底（会话必须能闭环）")
    void forceConclusionStillConcludesWhenModelDoesNotComply() {
        // 已达追问上限的会话（可续聊：ongoing + 未出结论）
        ChatSession ongoing = ongoingSession(3);
        when(sessionMapper.selectById("s1234567890")).thenReturn(ongoing);
        when(guideService.saveConclusion(any(), any(), any(), any(), any())).thenReturn(conclusion());
        modelReturns(RAW_UNKNOWN);

        chatService.stream("u1", req("胸口闷", "s1234567890"));

        // 关键：UNKNOWN 在这一轮**不能**降级成普通回答，否则 ask_round 已满、又永远不出 result，会话闭不了环
        verify(guideService).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("连发无效输入不吃追问预算：连发 5 次「你好」永不触发结论（2026-09-30 的回归）")
    void invalidInputNeverConsumesBudget() {
        // 复现路径：无效输入 → 规则门槛的通用模板追问。它若扣预算，连发 5 次就会扣光，
        // 让路护栏放行 → forceConclusion 强制出结论 → 患者从未描述症状，模型只能编。
        when(sufficiencyRule.noSignal("你好")).thenReturn(true);
        when(sessionMapper.selectById("s1234567890")).thenReturn(ongoingSession(0));
        // 第一档尚未发过（0）→ 第二档起（1）：切档看的是"本会话有没有回过模板追问"
        when(messageMapper.selectCount(any())).thenReturn(0L, 1L);

        chatService.stream("u1", req("你好"));
        for (int i = 0; i < 4; i++) {
            chatService.stream("u1", req("你好", "s1234567890"));
        }

        // 轮次一次都不许动（动了就会走到 forceConclusion）
        verify(sessionMapper, never()).incrementAskRound(any());
        // 更硬的断言：5 轮下来一个结论都不许产生
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        verify(ragService, never()).retrieve(any());

        List<String> questions = questions();
        assertEquals(5, questions.size());
        assertEquals(TEMPLATE, questions.get(0), "第一次用第一档话术");
        assertTrue(questions.subList(1, 5).stream().allMatch(TEMPLATE_REPEAT::equals),
                "之后换成第二档，不再复读同一句");
    }

    @Test
    @DisplayName("首条主诉过于笼统仍吃预算：它是真的在追问信息（护栏为它而留）")
    void vagueFirstInputConsumesBudget() {
        when(sufficiencyRule.tooVague("我不舒服")).thenReturn(true);
        when(sessionMapper.selectById("s1234567890")).thenReturn(ongoingSession(0));

        chatService.stream("u1", req("我不舒服", "s1234567890"));

        verify(sessionMapper).incrementAskRound("s1234567890");
        verify(sessionMapper, never()).updateById(any(ChatSession.class));
        assertEquals(TEMPLATE, questions().get(0));
    }

    @Test
    @DisplayName("填了档案也不能让「我不舒服」直接出结论：规则硬门槛仍跑在检索/模型之前（安全阀）")
    void healthProfileCannotBypassRuleGate() {
        when(sufficiencyRule.tooVague("我不舒服")).thenReturn(true);
        when(sessionMapper.selectById("s1234567890")).thenReturn(ongoingSession(0));
        // 患者确实填了档案
        when(healthProfileService.assembleForChat("u1"))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("糖尿病史", false), null));

        chatService.stream("u1", req("我不舒服", "s1234567890"));

        // 门槛在档案之前：不检索、不出结论、只给模板追问
        verify(ragService, never()).retrieve(any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
        assertEquals(TEMPLATE, questions().get(0));
    }

    @Test
    @DisplayName("档案进模型上下文 + 结论载荷：待注入文本既进 RagRequest，也随结论回传推荐卡与证据快照")
    void profileTextFlowsIntoRagAndConclusion() {
        HealthProfileAssembler.Profile structure = new HealthProfileAssembler.Profile(
                "male", null, "45-59",
                List.of("2型糖尿病"), null,
                List.of(), null,
                List.of(), null,
                List.of(), null);
        when(healthProfileService.assembleForChat("u1"))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("男、45-59岁、糖尿病史", false), structure));
        when(guideService.saveConclusion(any(), any(), any(), any(), any())).thenReturn(conclusion());
        modelReturns(RAW_RECOMMEND);

        chatService.stream("u1", req("胸口闷"));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertEquals("男、45-59岁、糖尿病史", ragCaptor.getValue().profileText());

        // 结论回传的是「档案快照输入」：待注入文本 + 结构化档案一起进 saveConclusion，
        // 由 GuideService 落进证据快照 profile 节点。档案已退出检索，快照不再有检索用串
        ArgumentCaptor<GuideService.ProfileSnapshot> snapshot =
                ArgumentCaptor.forClass(GuideService.ProfileSnapshot.class);
        verify(guideService).saveConclusion(any(), any(), any(), any(), snapshot.capture());
        assertEquals("男、45-59岁、糖尿病史", snapshot.getValue().profileText(), "推荐卡档案行来自后端读到的档案");
        assertEquals(structure, snapshot.getValue().structure(), "结构化档案一并进快照");
    }

    @Test
    @DisplayName("无档案：RagRequest 的档案字段为空（回归——链路与今天一致）")
    void emptyProfileYieldsNullProfileText() {
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("胸口闷"));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertNull(ragCaptor.getValue().profileText());
    }

    @Test
    @DisplayName("自动记忆开启：偏好与召回端口原样进 RagRequest（每次对话都读当前生效记忆）")
    void memoryPreferencesAndPortReachRag() {
        MemoryRecallPort port = (query, vector) -> List.of();
        when(memoryInjectionService.forTurn("u1", "s1234567890"))
                .thenReturn(new MemoryInjectionService.Injection(List.of("讲慢一点", "先说结论"), port));
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("胸口闷"));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertEquals(List.of("讲慢一点", "先说结论"), ragCaptor.getValue().preferences());
        assertSame(port, ragCaptor.getValue().memoryRecallPort(), "端口原样交给 rag（由它用已算好的向量回调）");
    }

    @Test
    @DisplayName("关闭自动记忆：偏好为空、端口为 null，档案仍进 RagRequest（关记忆不关档案）")
    void disabledMemoryStillPassesProfile() {
        when(memoryInjectionService.forTurn(anyString(), any()))
                .thenReturn(new MemoryInjectionService.Injection(List.of(), null));
        when(healthProfileService.assembleForChat("u1"))
                .thenReturn(new HealthProfileService.ChatProfile(
                        new HealthProfileAssembler.Assembly("男、45-59岁、2型糖尿病", false), null));
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("胸口闷"));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertEquals("男、45-59岁、2型糖尿病", ragCaptor.getValue().profileText());
        assertTrue(ragCaptor.getValue().preferences().isEmpty());
        assertNull(ragCaptor.getValue().memoryRecallPort());
    }

    @Test
    @DisplayName("在归档会话里续聊：自动取回主区（它不该还待在收纳区）")
    void resumingArchivedSessionUnarchives() {
        // 只点开回放不会触发（那条路不发消息）；真正的续聊才会把它带回主区
        ChatSession archived = ongoingSession(0);
        archived.setArchived(1);
        when(sessionMapper.selectById("s1234567890")).thenReturn(archived);
        modelReturns(RAW_INFO);

        chatService.stream("u1", req("P1事故要记录什么", "s1234567890"));

        verify(sessionMapper).setArchived("s1234567890", "u1", 0);
        verify(sessionMapper, never()).updateById(any(ChatSession.class));
        assertEquals(0, archived.getArchived(), "续聊必须把归档标记清掉");
    }

    @Test
    @DisplayName("候选科室清单只含可推荐科室（有切片）：零切片科室不进候选、被剔除")
    void candidateDeptsOnlyRecommendable() {
        Dept cardio = dept("d-cardio", "心血管内科", "诊治心脏与血管疾病。");
        // 启用 2 个、可推荐 1 个：老年医学科零切片被剔除
        when(recommendableDepts.snapshot()).thenReturn(new RecommendableDepts.Snapshot(List.of(cardio), 2));
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("胸口闷"));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        List<DeptOption> options = ragCaptor.getValue().deptOptions();
        assertEquals(1, options.size(), "候选清单只应有可推荐科室");
        assertEquals("心血管内科", options.get(0).name());
        assertEquals("诊治心脏与血管疾病。", options.get(0).intro(), "候选清单带科室简介");
        assertTrue(options.stream().noneMatch(option -> "老年医学科".equals(option.name())),
                "零切片科室不得进入候选清单");
    }

    @Test
    @DisplayName("挂号科室范围（listDepts）仍返回全部启用科室：零切片科室不进候选，但可挂号")
    void listDeptsStillReturnsAllEnabled() {
        when(deptService.listEnabled()).thenReturn(List.of(
                dept("d-cardio", "心血管内科", "诊治心脏与血管疾病。"),
                dept("d-geriatric", "老年医学科", "老年多病共存的综合评估与连续性管理。")));

        List<ChatDTO.DeptVO> depts = chatService.listDepts();

        assertEquals(2, depts.size(), "挂号范围是全部启用科室，不因无切片被收敛");
        assertTrue(depts.stream().anyMatch(vo -> "老年医学科".equals(vo.name())),
                "零切片科室患者照样能挂号");
    }

    @Test
    @DisplayName("带部位声明：声明被注入模型上下文，让模型知道位置已确认（这才是省下追问的原因）")
    void declaredPartsReachModelContext() {
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("左腹部疼，两天了", null, List.of("左腹部")));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertEquals(List.of("左腹部"), ragCaptor.getValue().parts());
        assertEquals("左腹部疼，两天了", ragCaptor.getValue().query(),
                "检索仍只用患者那句话：声明不进检索，位置词已经在句子里");
    }

    @Test
    @DisplayName("无部位声明：链路行为与今天完全一致（回归，声明为空即 prompt 里那一节不出现）")
    void withoutPartsBehavesExactlyAsBefore() {
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("胸口闷", null, List.of()));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertTrue(ragCaptor.getValue().parts().isEmpty());
    }

    @Test
    @DisplayName("部位声明不参与检索：它只是范围信息，不额外开召回通道")
    void partsDoNotEnterRetrieval() {
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("左腹部疼", null, List.of("左腹部")));

        // 召回条数仍按 sys_config 的单路 topK 算，没有因声明多出任何一路
        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertEquals(3, ragCaptor.getValue().topK());
        assertEquals(3, ragCaptor.getValue().topN());
        assertEquals("左腹部疼", ragCaptor.getValue().query(), "检索仍只用患者那句话");
    }

    @Test
    @DisplayName("追问轮再带声明：后端丢弃（位置上下文里已有，重复注入会让模型误以为患者在强调）")
    void partsDroppedOnFollowUpTurn() {
        ChatSession asked = ongoingSession(1);   // 已追问过 ⇒ 不是首轮
        when(sessionMapper.selectById("s1234567890")).thenReturn(asked);
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("两天了，一阵一阵", "s1234567890", List.of("左腹部")));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertTrue(ragCaptor.getValue().parts().isEmpty(), "非首轮一律不带声明");
    }

    @Test
    @DisplayName("已出结论的进行中会话再带声明：**同会话续聊**，声明丢弃（出结论不再是边界，工单 05）")
    void partsDroppedAfterConclusionInSameSession() {
        // continuable() = ongoing（不再看 has_result）⇒ 续聊；askRound 出卡时已归零，
        // 但 isFirstTurn 的 has_result!=1 那一半仍在 ⇒ 判成非首轮 ⇒ 声明丢弃。
        // 这就是"两处咬合"：若有人删掉 has_result!=1，这一轮会被误判成首轮、声明被重新采纳。
        ChatSession done = ongoingSession(0);
        done.setHasResult(1);
        when(sessionMapper.selectById("s1234567890")).thenReturn(done);
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("又疼了", "s1234567890", List.of("胸部")));

        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertTrue(ragCaptor.getValue().parts().isEmpty(),
                "出结论后是同会话续聊：位置信息上下文里已有，声明不再采纳");
        // 会话没有被重建：更新的是同一个 id（新建过的话 turnTag 会拿新 id）
        verify(sessionMapper, never()).insert(any(ChatSession.class));
    }

    @Test
    @DisplayName("挂号（closed）后的下一句：开新会话并**保留**声明——这才是唯一的会话边界")
    void closedSessionStartsNewOneAndKeepsParts() {
        ChatSession closed = ongoingSession(2);
        closed.setStatus(SessionStatus.CLOSED);
        closed.setHasResult(1);
        when(sessionMapper.selectById("s1234567890")).thenReturn(closed);
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("又疼了", "s1234567890", List.of("胸部")));

        verify(sessionMapper).insert(any(ChatSession.class));
        ArgumentCaptor<RagRequest> ragCaptor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(ragCaptor.capture());
        assertEquals(List.of("胸部"), ragCaptor.getValue().parts(),
                "挂号后才翻页：新主诉要重新声明位置");
    }

    @Test
    @DisplayName("已出结论的会话预算即使已满也不再强制收口：不再兜底弹第二张卡（工单 05 ②）")
    void noForcedConclusionAfterResult() {
        // 出卡时 ask_round 已归零，这里刻意把它顶回上限，模拟"归零前就已用满"的历史状态——
        // 只要 has_result=1，forceConclusion 就必须为 false，否则补充信息会被逼出一张兜底卡，
        // 而只有最后一张卡能挂号（Chat.vue: can-register="i === lastCardIndex"），
        // 低置信度的兜底卡会把患者原本要挂的那张卡的入口挡掉。
        ChatSession done = ongoingSession(3);
        done.setHasResult(1);
        when(sessionMapper.selectById("s1234567890")).thenReturn(done);
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("那我该注意什么", "s1234567890"));

        assertFalse(questions().isEmpty(), "模型 ASK ⇒ 正常追问");
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("未出结论且预算用尽：仍强制收口（工单 05 ② 的互补面：!hasResult 只在出卡后才让路）")
    void forcedConclusionStillAppliesBeforeResult() {
        ChatSession ongoing = ongoingSession(3);
        when(sessionMapper.selectById("s1234567890")).thenReturn(ongoing);
        when(guideService.saveConclusion(any(), any(), any(), any(), any())).thenReturn(conclusion());
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("继续说", "s1234567890"));

        verify(guideService).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("带声明也过不了规则门槛：声明不产生结论权，「我不舒服」仍被拦（安全阀）")
    void declaredPartsCannotBypassRuleGate() {
        when(sufficiencyRule.tooVague("我不舒服")).thenReturn(true);

        chatService.stream("u1", req("我不舒服", null, List.of("左腹部")));

        verify(ragService, never()).retrieve(any());
        verify(guideService, never()).saveConclusion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("带声明时首轮**不进**模板追问：部位词已在句子里，信息充足性门槛放行（工单缝二的正向一侧）")
    void declaredPartsLetFirstTurnSkipTemplateQuestion() {
        // 反向那条（declaredPartsCannotBypassRuleGate）钉的是"声明救不了过于笼统的输入"；
        // 这条钉"声明不拖累正常主诉"。两句合起来才是缝二要的完整语义。
        when(sufficiencyRule.tooVague(anyString())).thenReturn(false);
        modelReturns(RAW_ASK);

        chatService.stream("u1", req("左腹部疼，两天了", null, List.of("左腹部")));

        // 门槛放行的标志是模型被调了。落库的 question 有两个来源（门槛的模板追问 /
        // 模型自己的 ASK），这里要排除的是**前者**——那句模板话术正是开口问"哪个部位"。
        verify(ragService).retrieve(any());
        assertFalse(questions().contains(TEMPLATE), "带声明的正常主诉不应收到模板追问");
        assertFalse(questions().contains(TEMPLATE_REPEAT), "也不应是第二档模板话术");
    }

    @Test
    @DisplayName("每轮结束发布 TurnCompletedEvent：userId 与 sessionId 都带对（记忆抽取的唯一触发点）")
    void publishesTurnCompletedEvent() {
        modelReturns(RAW_INFO);

        chatService.stream("u1", req("P1事故要记录什么"));

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(captor.capture());
        TurnCompletedEvent event = (TurnCompletedEvent) captor.getValue();
        assertEquals("u1", event.userId());
        assertEquals("s1234567890", event.sessionId());
    }

    @Test
    @DisplayName("事件发布失败不影响本轮：SSE 与落库照常完成（旁路信号绝不能反噬主流程）")
    void eventPublishFailureDoesNotBreakTurn() {
        doThrow(new IllegalStateException("listener boom"))
                .when(eventPublisher).publishEvent(any(Object.class));
        modelReturns(RAW_INFO);

        chatService.stream("u1", req("P1事故要记录什么"));

        // 走到 INFO 分支的落库就是「本轮正常完成」的等价证明
        assertEquals(MessageRole.INFO, lastMessage().getRole());
    }

    @Test
    @DisplayName("agent.enabled=false：完全走旧链路，AgentLoopService 不被调用（与今天一致）")
    void agentDisabledUsesLegacyPipeline() {
        modelReturns(RAW_INFO);

        chatService.stream("u1", req("P1事故要记录什么"));

        verify(agentLoopService, never()).runReserved(any(), any(), anyString(), any(), any(), anyBoolean(), any());
        verify(ragService).streamAnswer(any(), any(), any());
        assertEquals(MessageRole.INFO, lastMessage().getRole());
    }

    @Test
    @DisplayName("agent.enabled=true：轮次编排把本轮交给 AgentLoopService（不再直接走旧链路的生成入口）")
    void agentEnabledDelegatesToAgentLoop() {
        agentProperties.setEnabled(true);

        chatService.stream("u1", req("胸口闷三天，活动后加重"));

        verify(agentLoopService).runReserved(argThat(turn -> "u1".equals(turn.userId())), any(),
                eq("胸口闷三天，活动后加重"), any(), any(),
                eq(false), any());
        verify(ragService, never()).streamAnswer(any(), any(), any());
    }

    @Test
    @DisplayName("部位声明非空：mustRetrieve 为 true（工单 03 入口补强）")
    void agentReceivesMustRetrieveWhenPartsDeclared() {
        agentProperties.setEnabled(true);

        chatService.stream("u1", req("腰疼好几天了", null, List.of("腰部")));

        verify(agentLoopService).runReserved(argThat(turn -> "u1".equals(turn.userId())), any(),
                eq("腰疼好几天了"), eq(List.of("腰部")), any(),
                eq(true), any());
    }

    @Test
    @DisplayName("非首轮的部位声明被丢弃，不触发 mustRetrieve（位置上下文里已有）")
    void droppedPartsDoNotTriggerMustRetrieve() {
        agentProperties.setEnabled(true);
        ChatSession asked = ongoingSession(1);
        when(sessionMapper.selectById("s1234567890")).thenReturn(asked);

        chatService.stream("u1", req("两天了，一阵一阵", "s1234567890", List.of("腰部")));

        verify(agentLoopService).runReserved(argThat(turn -> "u1".equals(turn.userId())), any(),
                eq("两天了，一阵一阵"), eq(List.of()), any(),
                eq(false), any());
    }

    @Test
    @DisplayName("新会话首轮发送「帮我挂号」不被 ruleGate 拦截：不消耗 askRound，直接放行给 Agent 告知尚无结论卡")
    void firstTurnShortBookingIntentBypassesRuleGate() {
        com.guide.common.config.PromptProperties prompts = new com.guide.common.config.PromptProperties();
        prompts.getChat().setTemplateQuestion(TEMPLATE);
        prompts.getChat().setTemplateQuestionRepeat(TEMPLATE_REPEAT);
        SufficiencyRule realRule = new SufficiencyRule(prompts);
        SensitiveGuard sensitiveGuard = mock(SensitiveGuard.class);
        when(sensitiveGuard.check(anyString(), any(), anyString())).thenReturn(SensitiveGuard.GuardResult.pass());
        ThreadPoolTaskExecutor syncExecutor = mock(ThreadPoolTaskExecutor.class);
        doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(syncExecutor).execute(any(Runnable.class));

        agentProperties.setEnabled(true);

        GuideTurnSupport turnSupport = new GuideTurnSupport(sessionMapper, messageMapper, new ObjectMapper());
        LegacyGuidePipeline legacyGuidePipeline = new LegacyGuidePipeline(messageMapper, guideService,
                ragService, new AnswerParser(new ObjectMapper()), healthProfileService,
                memoryInjectionService, recommendableDepts, sysConfigService, turnSupport);
        ChatService serviceWithRealRule = new ChatService(sessionMapper, messageMapper, guideService,
                sensitiveGuard, realRule, deptService, sysConfigService, syncExecutor,
                eventPublisher, legacyGuidePipeline, agentLoopService, agentProperties, turnSupport,
                new ActiveTurnRegistry(), null, new ChatTokenRecorder(mock(ChatTokenUsageMapper.class)));

        serviceWithRealRule.stream("u1", req("帮我挂号"));

        verify(agentLoopService).runReserved(argThat(turn -> "u1".equals(turn.userId())), any(),
                eq("帮我挂号"), eq(List.of()), any(), eq(false), any());
        verify(sessionMapper, never()).incrementAskRound(any());
        ArgumentCaptor<ChatMessage> saved = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(1)).insert(saved.capture());
        assertEquals(MessageRole.USER, saved.getValue().getRole());
    }

    /** 模型原始输出灌进本轮：streamAnswer 把它推给 onDelta 并原样返回 */
    @SuppressWarnings("unchecked")
    private void modelReturns(String raw) {
        when(ragService.streamAnswer(any(), any(), any())).thenAnswer(invocation -> {
            invocation.getArgument(2, Consumer.class).accept(raw);
            return raw;
        });
    }

    /** 本轮的第二条消息（第一条永远是用户消息） */
    private ChatMessage lastMessage() {
        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(2)).insert(captor.capture());
        return captor.getAllValues().get(1);
    }

    /** 落库的追问消息内容（按顺序）——用来断言两档话术的切换 */
    private List<String> questions() {
        ArgumentCaptor<ChatMessage> captor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, atLeastOnce()).insert(captor.capture());
        return captor.getAllValues().stream()
                .filter(message -> message.getRole() == MessageRole.QUESTION)
                .map(ChatMessage::getContent)
                .toList();
    }

    /** 可续聊的会话（ongoing + 未出结论） */
    private ChatSession ongoingSession(int askRound) {
        ChatSession session = new ChatSession();
        session.setId("s1234567890");
        session.setUserId("u1");
        session.setStatus(SessionStatus.ONGOING);
        session.setAskRound(askRound);
        session.setHasResult(0);
        return session;
    }

    /** 结论兜底的返回值（saveConclusion 是 mock，这里只保证 payload 非空，避免 NPE 掩盖断言） */
    private GuideService.Conclusion conclusion() {
        return new GuideService.Conclusion(new GuideRecord(), new ChatDTO.ResultVO("s1234567890", "r1", "d1",
                "心血管内科", 0.4, List.of(), "信息不足，按检索片段兜底", List.of(), true, null, List.of()));
    }

    /** 启用科室夹具（切片数不属于 Dept，由 RecommendableDepts 收敛时判定） */
    private Dept dept(String id, String name, String intro) {
        Dept dept = new Dept();
        dept.setId(id);
        dept.setName(name);
        dept.setIntro(intro);
        dept.setEnabled(1);
        return dept;
    }

    private ChatDTO.MessageReq req(String content) {
        return req(content, null);
    }

    private ChatDTO.MessageReq req(String content, String sessionId) {
        return req(content, sessionId, List.of());
    }

    private ChatDTO.MessageReq req(String content, String sessionId, List<String> parts) {
        ChatDTO.MessageReq request = new ChatDTO.MessageReq();
        request.setContent(content);
        request.setSessionId(sessionId);
        request.setParts(parts);
        return request;
    }
}
