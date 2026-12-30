package com.guide.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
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
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.CheckpointStage;
import com.guide.chat.enums.CheckpointStatus;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.RegisterSource;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.mapper.ChatCheckpointMapper;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.chat.support.RecommendableDepts;
import com.guide.chat.tool.AgentTool;
import com.guide.chat.tool.AgentToolContext;
import com.guide.chat.tool.RagSearchResult;
import com.guide.chat.tool.RagSearchTool;
import com.guide.chat.tool.RecentVisitsTool;
import com.guide.chat.tool.RegisterDeptTool;
import com.guide.chat.tool.TerminalTools;
import com.guide.chat.tool.ToolExecution;
import com.guide.chat.tool.ToolRegistry;
import com.guide.common.config.PromptProperties;
import com.guide.common.exception.TurnPausedException;
import com.guide.common.model.ChunkHit;
import com.guide.common.util.CancelToken;
import com.guide.kb.entity.Dept;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ChatTurnResult;
import com.guide.llm.client.ToolCall;
import com.guide.llm.client.ToolDefinition;
import com.guide.llm.client.Usage;
import com.guide.memory.service.MemoryInjectionService;
import com.guide.rag.RagService;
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
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 缝一：Agent 断点暂停与恢复（{@link AgentLoopService} + {@link ActiveTurnRegistry} + {@link CheckpointService}）。
 */
class AgentCheckpointLoopTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String USER_ID = "u1";
    private static final String SESSION_ID = "s-cp-1";
    private static final String USER_MSG_ID = "m-user-cp-1";

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private ChatToolTraceMapper traceMapper;
    private GuideRecordMapper guideRecordMapper;
    private ChatCheckpointMapper checkpointMapper;
    private DeptServiceAdapterStub deps;
    private ActiveTurnRegistry activeTurnRegistry;
    private CheckpointService checkpointService;
    private final Map<String, ChatCheckpoint> checkpointStore = new LinkedHashMap<>();
    private final List<ChatToolTrace> traceStore = new ArrayList<>();
    private final List<ChatMessage> messageStore = new ArrayList<>();
    private AtomicLong now;
    private LongSupplier clock;
    private final AtomicInteger idSeq = new AtomicInteger();

    @BeforeEach
    void setUp() {
        now = new AtomicLong(1_000L);
        clock = now::get;
        checkpointStore.clear();
        traceStore.clear();
        messageStore.clear();
        idSeq.set(0);

        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        traceMapper = mock(ChatToolTraceMapper.class);
        guideRecordMapper = mock(GuideRecordMapper.class);
        checkpointMapper = mock(ChatCheckpointMapper.class);
        deps = new DeptServiceAdapterStub();
        activeTurnRegistry = new ActiveTurnRegistry();
        checkpointService = new CheckpointService(checkpointMapper, JSON);

        ChatMessage originUser = new ChatMessage();
        originUser.setId(USER_MSG_ID);
        originUser.setSessionId(SESSION_ID);
        originUser.setRole(MessageRole.USER);
        originUser.setContent("胸口闷三天");
        messageStore.add(originUser);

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

        when(traceMapper.insert(any(ChatToolTrace.class))).thenAnswer(inv -> {
            ChatToolTrace t = inv.getArgument(0);
            if (t.getId() == null) {
                t.setId("tr-" + idSeq.incrementAndGet());
            }
            traceStore.add(t);
            return 1;
        });
        when(traceMapper.selectList(any())).thenAnswer(inv -> List.copyOf(traceStore));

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
    }

    @Test
    @DisplayName("思考等待期暂停（before_llm）：落库 PAUSED + 下发 paused 事件，恢复后正常完成检索与推荐卡")
    void pauseBeforeLlmAndResumeToRecommendation() {
        PauseFakeModel model = new PauseFakeModel();
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            assertTrue(activeTurnRegistry.pause(USER_ID, SESSION_ID));
            token.throwIfCancelled();
            throw new AssertionError("应该已抛出 TurnPausedException");
        });
        model.plans.add((msgs, tools, delta, argDelta, token) -> new ChatTurnResult(
                null, List.of(new ToolCall("tc-rag-1", RagSearchTool.NAME, "{\"query\":\"胸闷\"}")),
                "tool_calls", new Usage(100, 20, 120, 80)));
        String recArgs = "{\"reply\":\"建议前往心血管内科进一步检查（注1）。\","
                + "\"dept\":\"心血管内科\",\"confidence\":0.88,"
                + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.88}],"
                + "\"note\":\"胸闷排查\",\"cites\":[1]}";
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            if (argDelta != null) {
                argDelta.accept(TerminalTools.SUBMIT_RECOMMENDATION, recArgs);
            }
            return new ChatTurnResult(null, List.of(new ToolCall(
                    "tc-end", TerminalTools.SUBMIT_RECOMMENDATION, recArgs)),
                    "tool_calls", new Usage(150, 40, 190, 120));
        });

        StubRagTool ragTool = new StubRagTool();
        ragTool.results.add(ToolExecution.okRag("{}",
                rag("胸闷", hit("c1", "胸闷排查", "活动后胸闷常见于心血管疾病。", "d-cardio"))));
        AgentLoopService service = buildService(model, List.of(ragTool), new AgentProperties());

        RecordingEmitter emitter1 = new RecordingEmitter();
        ChatSession session = ongoingSession();
        AgentLoopService.TurnOutcome outcome1 = service.runTurn(
                USER_ID, session, "胸口闷三天", List.of(), USER_MSG_ID, true, emitter1);

        assertEquals(AgentLoopService.TurnOutcome.PAUSED, outcome1);
        assertThat(emitter1.eventNames()).containsExactly("status", "paused");
        assertThat(emitter1.eventNames()).doesNotContain("error", "done", "result");
        JsonNode pausedPayload = emitter1.payloadOf("paused");
        assertEquals("before_llm", pausedPayload.path("stage").asText());
        assertEquals("", pausedPayload.path("partialReply").asText());
        assertTrue(pausedPayload.path("resumable").asBoolean());

        ChatCheckpoint cp = checkpointService.findLatestPaused(SESSION_ID);
        assertThat(cp).isNotNull();
        assertEquals(CheckpointStage.BEFORE_LLM, cp.getStage());
        assertTrue(checkpointService.tryClaimForResume(cp.getId(), SESSION_ID));

        RecordingEmitter emitter2 = new RecordingEmitter();
        AgentLoopService.TurnOutcome outcome2 = service.resume(USER_ID, session, cp, emitter2);

        assertEquals(AgentLoopService.TurnOutcome.COMPLETED, outcome2);
        assertThat(emitter2.eventNames()).containsSubsequence("status", "tool_call", "tool_result", "delta", "meta", "result", "done");
        assertEquals(CheckpointStatus.COMPLETED, cp.getStatus());
        assertEquals(1, ragTool.executeCount);
    }

    @Test
    @DisplayName("工具执行期暂停（tool_running）：停掉同批后续工具，恢复后严格配对 tool_call_id 且保留 EvidenceBudget 注号")
    void pauseMidToolBatchAndResumePairsToolCallsAndPreservesEvidenceBudget() {
        PauseFakeModel model = new PauseFakeModel();
        model.plans.add((msgs, tools, delta, argDelta, token) -> new ChatTurnResult(
                null,
                List.of(
                        new ToolCall("tc-1", RagSearchTool.NAME, "{\"query\":\"胸闷\"}"),
                        new ToolCall("tc-2", RecentVisitsTool.NAME, "{}")),
                "tool_calls", new Usage(100, 20, 120)));
        // 恢复后补完 tc-2，再调一次 rag_search 验证注号从 注2 接着排（c1 已是 注1）
        model.plans.add((msgs, tools, delta, argDelta, token) -> new ChatTurnResult(
                null,
                List.of(new ToolCall("tc-3", RagSearchTool.NAME, "{\"query\":\"冠心病\"}")),
                "tool_calls", new Usage(120, 20, 140)));
        String recArgs = "{\"reply\":\"结合既往记录与资料，建议挂心血管内科（注1、注2）。\","
                + "\"dept\":\"心血管内科\",\"confidence\":0.91,"
                + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.91}],"
                + "\"note\":\"证据充分\",\"cites\":[1,2]}";
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            if (argDelta != null) {
                argDelta.accept(TerminalTools.SUBMIT_RECOMMENDATION, recArgs);
            }
            return new ChatTurnResult(null, List.of(new ToolCall(
                    "tc-end", TerminalTools.SUBMIT_RECOMMENDATION, recArgs)),
                    "tool_calls", new Usage(160, 40, 200));
        });

        StubRagTool ragTool = new StubRagTool();
        ragTool.results.add(ToolExecution.okRag("{}",
                rag("胸闷", hit("c1", "胸闷鉴别", "胸闷常见病因之一为冠心病。", "d-cardio"))));
        ragTool.results.add(ToolExecution.okRag("{}",
                rag("冠心病", hit("c2", "冠心病指引", "典型表现为活动后压榨感，建议心内科。", "d-cardio"))));
        ragTool.onExecute = count -> {
            if (count == 1) {
                // 在首个工具执行期间收到暂停信号
                activeTurnRegistry.pause(USER_ID, SESSION_ID);
            }
        };
        StubVisitsTool visitsTool = new StubVisitsTool();
        AgentLoopService service = buildService(model, List.of(ragTool, visitsTool), new AgentProperties());

        RecordingEmitter emitter1 = new RecordingEmitter();
        ChatSession session = ongoingSession();
        AgentLoopService.TurnOutcome out1 = service.runTurn(
                USER_ID, session, "胸口闷三天", List.of(), USER_MSG_ID, true, emitter1);

        assertEquals(AgentLoopService.TurnOutcome.PAUSED, out1);
        assertEquals(1, ragTool.executeCount);
        assertEquals(0, visitsTool.executeCount, "暂停后同批尚未执行的后续工具不得再执行");

        ChatCheckpoint cp = checkpointService.findLatestPaused(SESSION_ID);
        assertEquals(CheckpointStage.TOOL_RUNNING, cp.getStage());
        assertThat(checkpointService.readToolCalls(cp.getPendingToolCallsJson()))
                .extracting(ToolCall::id).containsExactly("tc-2");
        assertTrue(checkpointService.tryClaimForResume(cp.getId(), SESSION_ID));

        RecordingEmitter emitter2 = new RecordingEmitter();
        AgentLoopService.TurnOutcome out2 = service.resume(USER_ID, session, cp, emitter2);

        assertEquals(AgentLoopService.TurnOutcome.COMPLETED, out2);
        assertEquals(1, visitsTool.executeCount, "恢复后必须先补齐同批剩余的 tc-2");
        assertEquals(2, ragTool.executeCount);

        // 验证第 2 次模型调用（恢复后的首调）中 tool_calls 与 tool 消息严格成对
        List<ChatMsg> resumedFirstCall = model.seenMessages.get(1);
        List<ChatMsg> assistantToolMsgs = resumedFirstCall.stream()
                .filter(m -> "assistant".equals(m.role()) && !m.toolCalls().isEmpty()).toList();
        List<ChatMsg> toolMsgs = resumedFirstCall.stream()
                .filter(m -> "tool".equals(m.role())).toList();
        assertEquals(1, assistantToolMsgs.size());
        assertThat(assistantToolMsgs.get(0).toolCalls()).extracting(ToolCall::id).containsExactly("tc-1", "tc-2");
        assertThat(toolMsgs).extracting(ChatMsg::toolCallId).containsExactly("tc-1", "tc-2");
        assertThat(toolMsgs.get(0).content()).contains("注1");

        // 第 3 次模型调用看到的新检索应当延续 注2，不与 注1 冲突
        List<ChatMsg> afterSecondRag = model.seenMessages.get(2);
        ChatMsg secondRagMsg = afterSecondRag.stream()
                .filter(m -> "tool".equals(m.role()) && "tc-3".equals(m.toolCallId()))
                .findFirst().orElseThrow();
        assertThat(secondRagMsg.content()).contains("注2");

        // 结论快照里包含暂停前 + 恢复后的全部 3 条工具轨迹和 2 条完整证据
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<GuideService.AgentTraceNode>> traceCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<RagContext> contextCaptor = ArgumentCaptor.forClass(RagContext.class);
        verify(deps.guideService).saveConclusion(any(), any(), contextCaptor.capture(), any(), any(),
                traceCaptor.capture());
        assertThat(traceCaptor.getValue()).hasSize(3);
        assertThat(contextCaptor.getValue().chunks()).extracting(ChunkHit::chunkId)
                .containsExactly("c1", "c2");
    }

    @Test
    @DisplayName("流式输出期暂停（streaming_output）：保留已发半段文本，恢复后重叠裁剪并完整合并结论落库")
    void pauseDuringStreamingOutputAndResumeTrimsOverlapAndMergesFullConclusion() {
        PauseFakeModel model = new PauseFakeModel();
        // Turn 1: 先检索一次，再流式输出终态推荐到一半触发暂停
        model.plans.add((msgs, tools, delta, argDelta, token) -> new ChatTurnResult(
                null, List.of(new ToolCall("tc-rag", RagSearchTool.NAME, "{\"query\":\"胸闷\"}")),
                "tool_calls", new Usage(80, 15, 95)));
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            if (argDelta != null) {
                argDelta.accept(TerminalTools.SUBMIT_RECOMMENDATION, "{\"reply\":\"结合您的胸闷");
            }
            activeTurnRegistry.pause(USER_ID, SESSION_ID);
            token.throwIfCancelled();
            throw new AssertionError("应该已抛出 TurnPausedException");
        });
        // Turn 2 (resume): 续写重叠了「胸闷」二字，测试裁剪并合入最终卡
        String fullArgs = "{\"reply\":\"胸闷症状，建议前往心血管内科就诊（注1）。\","
                + "\"dept\":\"心血管内科\",\"confidence\":0.89,"
                + "\"top3\":[{\"dept\":\"心血管内科\",\"confidence\":0.89}],"
                + "\"note\":\"及时排查\",\"cites\":[1]}";
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            if (argDelta != null) {
                argDelta.accept(TerminalTools.SUBMIT_RECOMMENDATION, fullArgs);
            }
            return new ChatTurnResult(null, List.of(new ToolCall(
                    "tc-end", TerminalTools.SUBMIT_RECOMMENDATION, fullArgs)),
                    "tool_calls", new Usage(140, 35, 175));
        });

        StubRagTool ragTool = new StubRagTool();
        ragTool.results.add(ToolExecution.okRag("{}",
                rag("胸闷", hit("c1", "胸闷鉴别", "胸闷常见于心血管疾病。", "d-cardio"))));
        AgentLoopService service = buildService(model, List.of(ragTool), new AgentProperties());

        RecordingEmitter emitter1 = new RecordingEmitter();
        ChatSession session = ongoingSession();
        AgentLoopService.TurnOutcome out1 = service.runTurn(
                USER_ID, session, "胸口闷三天", List.of(), USER_MSG_ID, true, emitter1);

        assertEquals(AgentLoopService.TurnOutcome.PAUSED, out1);
        assertEquals("结合您的胸闷", String.join("", emitter1.deltas()));
        assertThat(emitter1.eventNames()).doesNotContain("result", "error");
        verify(deps.guideService, never()).saveConclusion(any(), any(), any(), any(), any(), any());

        ChatCheckpoint cp = checkpointService.findLatestPaused(SESSION_ID);
        assertEquals(CheckpointStage.STREAMING_OUTPUT, cp.getStage());
        assertEquals("结合您的胸闷", cp.getPartialReply());
        assertTrue(checkpointService.tryClaimForResume(cp.getId(), SESSION_ID));

        RecordingEmitter emitter2 = new RecordingEmitter();
        AgentLoopService.TurnOutcome out2 = service.resume(USER_ID, session, cp, emitter2);

        assertEquals(AgentLoopService.TurnOutcome.COMPLETED, out2);
        // 续写 delta 不应重复「胸闷」
        assertEquals("症状，建议前往心血管内科就诊（注1）。", String.join("", emitter2.deltas()));
        assertThat(emitter2.eventNames()).contains("meta", "result", "done");

        // 模型看到续写指令且静态 system 不受影响
        List<ChatMsg> resumedMsgs = model.seenMessages.get(2);
        assertEquals(model.seenMessages.get(0).get(0).content(), resumedMsgs.get(0).content());
        assertThat(resumedMsgs.get(resumedMsgs.size() - 1).content()).contains("结合您的胸闷");

        // 落库与结论卡保存的是合并后的完整回复
        ArgumentCaptor<com.guide.rag.dto.RagAnswer> answerCaptor =
                ArgumentCaptor.forClass(com.guide.rag.dto.RagAnswer.class);
        verify(deps.guideService).saveConclusion(any(), answerCaptor.capture(), any(), any(), any(), any());
        assertEquals("结合您的胸闷症状，建议前往心血管内科就诊（注1）。", answerCaptor.getValue().reply());
    }

    @Test
    @DisplayName("首轮部位声明与暂停墙钟保护：暂停 60s 再继续不触发 30s 硬超时且仍携带部位声明")
    void partsDeclarationAndActiveWallClockSurviveLongPause() {
        PauseFakeModel model = new PauseFakeModel();
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            now.addAndGet(2_000L);
            activeTurnRegistry.pause(USER_ID, SESSION_ID);
            token.throwIfCancelled();
            throw new AssertionError();
        });
        String askArgs = "{\"reply\":\"请问这种刺痛持续几天了？\"}";
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            now.addAndGet(3_000L);
            if (argDelta != null) {
                argDelta.accept(TerminalTools.ASK_FOLLOWUP, askArgs);
            }
            return new ChatTurnResult(null, List.of(new ToolCall(
                    "tc-ask", TerminalTools.ASK_FOLLOWUP, askArgs)),
                    "tool_calls", new Usage(90, 20, 110));
        });

        AgentProperties props = new AgentProperties();
        props.setTimeSoftMs(20_000L);
        props.setTimeHardMs(30_000L);
        AgentLoopService service = buildService(model, List.of(new StubRagTool()), props);

        ChatSession session = ongoingSession();
        RecordingEmitter emitter1 = new RecordingEmitter();
        AgentLoopService.TurnOutcome out1 = service.runTurn(
                USER_ID, session, "这里有点闷", List.of("左胸部"), USER_MSG_ID, true, emitter1);
        assertEquals(AgentLoopService.TurnOutcome.PAUSED, out1);

        // 患者停了 60 秒才继续（远超 30s 硬超时）
        now.addAndGet(60_000L);
        ChatCheckpoint cp = checkpointService.findLatestPaused(SESSION_ID);
        assertTrue(checkpointService.tryClaimForResume(cp.getId(), SESSION_ID));

        RecordingEmitter emitter2 = new RecordingEmitter();
        AgentLoopService.TurnOutcome out2 = service.resume(USER_ID, session, cp, emitter2);

        assertEquals(AgentLoopService.TurnOutcome.COMPLETED, out2);
        assertThat(emitter2.eventNames()).contains("question", "done").doesNotContain("error");
        // 动态上下文依然带有首轮部位声明
        assertThat(model.seenMessages.get(1).stream().map(ChatMsg::content).filter(s -> s != null))
                .anyMatch(s -> s.contains("左胸部"));
        // MetaEvent 只统计活跃耗时（2s + 3s = 5s），不包含 60s 暂停等待
        assertEquals(5_000L, emitter2.payloadOf("meta").path("latencyMs").asLong());
    }

    @Test
    @DisplayName("未执行的 register_dept 遇到暂停拦截不写库；已提交代挂后暂停则走确定性收尾绝不暂停")
    void unexecutedRegisterDeptIsBlockedOnPauseAndCommittedRegisterDeptRefusesPause() throws Exception {
        // 准备可代挂的最新结论卡
        GuideRecord latestCard = new GuideRecord();
        latestCard.setId("rec-card-1");
        latestCard.setSessionId(SESSION_ID);
        latestCard.setRecDeptId("d-cardio");
        latestCard.setLowConfidence(0);
        latestCard.setRecTop3("[{\"dept\":\"心血管内科\",\"confidence\":0.9}]");
        latestCard.setEvidence("{\"alerts\":[{\"level\":\"hard\",\"text\":\"患者对阿司匹林过敏\"}]}");
        when(guideRecordMapper.findLatestBySessionId(SESSION_ID)).thenReturn(latestCard);
        when(sessionMapper.lockForAgentRegister(SESSION_ID, USER_ID)).thenAnswer(inv -> ongoingSession());
        when(sessionMapper.tryCloseOngoing(SESSION_ID)).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister(anyString(), anyString(), anyInt(), anyInt(), anyString()))
                .thenReturn(1);

        GuideService realGuide = new GuideService(guideRecordMapper, sessionMapper, deps.deptService,
                deps.recommendableDepts, deps.sysConfigService, JSON);
        RegisterDeptTool registerTool = new RegisterDeptTool(realGuide, JSON);

        // 场景 A：同批先跑 rag_search（期间暂停）再排 register_dept → register_dept 绝不能执行
        PauseFakeModel modelA = new PauseFakeModel();
        modelA.plans.add((msgs, tools, delta, argDelta, token) -> new ChatTurnResult(
                null,
                List.of(
                        new ToolCall("tc-rag", RagSearchTool.NAME, "{\"query\":\"挂号\"}"),
                        new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                "tool_calls", new Usage(80, 10, 90)));
        StubRagTool ragA = new StubRagTool();
        ragA.results.add(ToolExecution.okRag("{}", rag("挂号")));
        ragA.onExecute = c -> activeTurnRegistry.pause(USER_ID, SESSION_ID);

        AgentLoopService serviceA = buildService(modelA, List.of(ragA, registerTool), new AgentProperties(), realGuide);
        RecordingEmitter emitterA = new RecordingEmitter();
        AgentLoopService.TurnOutcome outA = serviceA.runTurn(
                USER_ID, ongoingSession(), "帮我挂号", List.of(), USER_MSG_ID, false, emitterA);

        assertEquals(AgentLoopService.TurnOutcome.PAUSED, outA);
        verify(guideRecordMapper, never()).tryConfirmRegister(anyString(), anyString(), anyInt(), anyInt(), anyString());

        // 场景 B：register_dept 已经提交，随后终答模型流式调用收到暂停信号 → 拒绝暂停、交付确定性挂号收尾
        checkpointStore.clear();
        PauseFakeModel modelB = new PauseFakeModel();
        modelB.plans.add((msgs, tools, delta, argDelta, token) -> new ChatTurnResult(
                null, List.of(new ToolCall("tc-reg", RegisterDeptTool.NAME, "{}")),
                "tool_calls", new Usage(80, 10, 90)));
        modelB.plans.add((msgs, tools, delta, argDelta, token) -> {
            activeTurnRegistry.pause(USER_ID, SESSION_ID);
            token.throwIfCancelled();
            throw new AssertionError();
        });

        AgentLoopService serviceB = buildService(modelB, List.of(registerTool), new AgentProperties(), realGuide);
        RecordingEmitter emitterB = new RecordingEmitter();
        AgentLoopService.TurnOutcome outB = serviceB.runTurn(
                USER_ID, ongoingSession(), "帮我挂号", List.of(), USER_MSG_ID, false, emitterB);

        assertEquals(AgentLoopService.TurnOutcome.COMPLETED, outB);
        assertThat(emitterB.eventNames()).doesNotContain("paused", "error");
        assertThat(emitterB.eventNames()).contains("tool_result", "delta", "meta", "done");
        assertThat(String.join("", emitterB.deltas())).contains("心血管内科").contains("阿司匹林过敏");
        assertThat(checkpointService.findLatestPaused(SESSION_ID)).isNull();
    }

    @Test
    @DisplayName("连续多次暂停与恢复：第二次暂停原地更新同一个断点，最终恢复完成")
    void doublePauseAndResume() {
        PauseFakeModel model = new PauseFakeModel();
        // 段 1：思考期暂停
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            activeTurnRegistry.pause(USER_ID, SESSION_ID);
            token.throwIfCancelled();
            throw new AssertionError();
        });
        // 段 2：先检索，再流式输出一半暂停
        model.plans.add((msgs, tools, delta, argDelta, token) -> new ChatTurnResult(
                null, List.of(new ToolCall("tc-1", RagSearchTool.NAME, "{\"query\":\"头痛\"}")),
                "tool_calls", new Usage(50, 10, 60)));
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            if (argDelta != null) {
                argDelta.accept(TerminalTools.ANSWER_INFO, "{\"reply\":\"头痛建议先监测");
            }
            activeTurnRegistry.pause(USER_ID, SESSION_ID);
            token.throwIfCancelled();
            throw new AssertionError();
        });
        // 段 3：完成续写
        String infoArgs = "{\"reply\":\"血压，如持续加重请及时就医。\"}";
        model.plans.add((msgs, tools, delta, argDelta, token) -> {
            if (argDelta != null) {
                argDelta.accept(TerminalTools.ANSWER_INFO, infoArgs);
            }
            return new ChatTurnResult(null, List.of(new ToolCall("tc-end", TerminalTools.ANSWER_INFO, infoArgs)),
                    "tool_calls", new Usage(80, 20, 100));
        });

        StubRagTool rag = new StubRagTool();
        rag.results.add(ToolExecution.okRag("{}", rag("头痛", hit("c1", "头痛护理", "先监测血压。", "d-cardio"))));
        AgentLoopService service = buildService(model, List.of(rag), new AgentProperties());
        ChatSession session = ongoingSession();

        // 第 1 次暂停
        assertEquals(AgentLoopService.TurnOutcome.PAUSED,
                service.runTurn(USER_ID, session, "头疼怎么缓解", List.of(), USER_MSG_ID, false, new RecordingEmitter()));
        ChatCheckpoint cp1 = checkpointService.findLatestPaused(SESSION_ID);
        String cpId = cp1.getId();
        assertTrue(checkpointService.tryClaimForResume(cpId, SESSION_ID));

        // 第 2 次暂停
        assertEquals(AgentLoopService.TurnOutcome.PAUSED,
                service.resume(USER_ID, session, cp1, new RecordingEmitter()));
        ChatCheckpoint cp2 = checkpointService.findLatestPaused(SESSION_ID);
        assertEquals(cpId, cp2.getId(), "续跑中途再次暂停应原地更新同一断点");
        assertEquals(CheckpointStage.STREAMING_OUTPUT, cp2.getStage());
        assertEquals("头痛建议先监测", cp2.getPartialReply());
        assertTrue(checkpointService.tryClaimForResume(cpId, SESSION_ID));

        // 第 3 次完成
        RecordingEmitter emitter3 = new RecordingEmitter();
        assertEquals(AgentLoopService.TurnOutcome.COMPLETED, service.resume(USER_ID, session, cp2, emitter3));
        assertEquals(CheckpointStatus.COMPLETED, cp2.getStatus());
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper).insert(msgCaptor.capture());
        assertEquals("头痛建议先监测血压，如持续加重请及时就医。", msgCaptor.getValue().getContent());
        assertEquals(MessageRole.INFO, msgCaptor.getValue().getRole());
    }

    // —— 夹具与桩 ——

    private AgentLoopService buildService(ChatModel model, List<AgentTool> tools, AgentProperties props) {
        return buildService(model, tools, props, deps.guideService);
    }

    private AgentLoopService buildService(ChatModel model, List<AgentTool> tools, AgentProperties props,
                                          GuideService guideService) {
        PromptProperties prompts = new PromptProperties();
        prompts.getDiagnosis().setSystemTemplate("SYS[{knowledge}][{profile}][{memory}][{parts}][{depts}][{marker}][{extra}][{tool_rules}]");
        prompts.getDiagnosis().setAgentSystemTemplate("AGENT_SYS[{marker}][{tool_rules}]");
        prompts.getDiagnosis().setAgentContextTemplate("CTX[{depts}]{profile}{memory}{parts}{must_retrieve}{extra}");
        prompts.getDiagnosis().setAgentToolSystemTemplate("AGENT_SYS[{marker}][{tool_rules}]");
        prompts.getDiagnosis().setAgentToolContextTemplate("CTX[{depts}]{profile}{memory}{parts}{must_retrieve}{extra}");
        prompts.getAgent().setToolRules("TOOL_RULES");
        prompts.getAgent().setTerminalToolRules("TOOL_RULES");
        prompts.getAgent().setRepairInstruction("补判JSON");

        PromptBuilder promptBuilder = new PromptBuilder(prompts);
        AgentContextBuilder contextBuilder = new AgentContextBuilder(
                promptBuilder, prompts, messageMapper, traceMapper, guideRecordMapper, JSON);
        GuideTurnSupport turnSupport = new GuideTurnSupport(sessionMapper, messageMapper, JSON);
        AnswerParser answerParser = new AnswerParser(JSON);
        ToolTraceService traceService = new ToolTraceService(traceMapper, JSON);
        LegacyGuidePipeline legacyPipeline = new LegacyGuidePipeline(messageMapper, guideService,
                deps.ragService, answerParser, deps.healthProfileService, deps.memoryInjectionService,
                deps.recommendableDepts, deps.sysConfigService, turnSupport);
        return new AgentLoopService(props, prompts, model, new ToolRegistry(tools), traceService,
                contextBuilder, promptBuilder, answerParser, legacyPipeline, turnSupport, JSON,
                activeTurnRegistry, checkpointService, clock);
    }

    private ChatSession ongoingSession() {
        ChatSession s = new ChatSession();
        s.setId(SESSION_ID);
        s.setUserId(USER_ID);
        s.setStatus(SessionStatus.ONGOING);
        s.setAskRound(0);
        s.setHasResult(0);
        return s;
    }

    private static RagSearchResult rag(String query, RagSearchResult.RagHit... hits) {
        return new RagSearchResult(query, List.of(hits), List.of(), null);
    }

    private static RagSearchResult.RagHit hit(String chunkId, String title, String content, String deptId) {
        return new RagSearchResult.RagHit(chunkId, deptId, title, 0.9, content);
    }

    private class DeptServiceAdapterStub {
        final GuideService guideService = mock(GuideService.class);
        final RagService ragService = mock(RagService.class);
        final HealthProfileService healthProfileService = mock(HealthProfileService.class);
        final MemoryInjectionService memoryInjectionService = mock(MemoryInjectionService.class);
        final RecommendableDepts recommendableDepts = mock(RecommendableDepts.class);
        final SysConfigService sysConfigService = mock(SysConfigService.class);
        final com.guide.kb.service.DeptService deptService = mock(com.guide.kb.service.DeptService.class);

        DeptServiceAdapterStub() {
            when(sysConfigService.getInt(anyString(), anyInt())).thenReturn(3);
            when(sysConfigService.getDouble(anyString(), anyDouble())).thenReturn(0.7);
            Dept cardio = new Dept();
            cardio.setId("d-cardio");
            cardio.setName("心血管内科");
            cardio.setLocation("门诊楼 2 层");
            cardio.setEnabled(1);
            when(deptService.getById("d-cardio")).thenReturn(cardio);
            when(recommendableDepts.snapshot()).thenReturn(new RecommendableDepts.Snapshot(List.of(cardio), 1));
            when(recommendableDepts.list()).thenReturn(List.of(cardio));
            when(healthProfileService.assembleForChat(anyString())).thenReturn(
                    new HealthProfileService.ChatProfile(new HealthProfileAssembler.Assembly("", false), null));
            when(memoryInjectionService.forTurn(anyString(), anyString())).thenReturn(
                    new MemoryInjectionService.Injection(List.of(), null));
            GuideRecord rec = new GuideRecord();
            rec.setId("rec-1");
            when(guideService.saveConclusion(any(), any(), any(), any(), any(), any())).thenReturn(
                    new GuideService.Conclusion(rec, new ChatDTO.ResultVO(
                            SESSION_ID, "rec-1", "d-cardio", "心血管内科", 0.88, List.of(), "说明", List.of(), false, null, List.of())));
        }
    }

    @FunctionalInterface
    interface ModelPlan {
        ChatTurnResult run(List<ChatMsg> messages, List<ToolDefinition> tools,
                           Consumer<String> onDelta, BiConsumer<String, String> onToolArgDelta,
                           CancelToken cancelToken);
    }

    private static final class PauseFakeModel implements ChatModel {
        final Deque<ModelPlan> plans = new ArrayDeque<>();
        final List<List<ChatMsg>> seenMessages = new ArrayList<>();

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
            seenMessages.add(List.copyOf(messages));
            CancelToken token = cancelToken == null ? CancelToken.NONE : cancelToken;
            token.throwIfCancelled();
            return plans.removeFirst().run(messages, tools, onDelta, onToolArgDelta, token);
        }

        @Override
        public ChatTurnResult chatJson(List<ChatMsg> messages) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class StubRagTool implements AgentTool {
        final Deque<ToolExecution> results = new ArrayDeque<>();
        Consumer<Integer> onExecute;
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
            if (onExecute != null) {
                onExecute.accept(executeCount);
            }
            return results.removeFirst();
        }
    }

    private static final class StubVisitsTool implements AgentTool {
        int executeCount = 0;

        @Override
        public String name() {
            return RecentVisitsTool.NAME;
        }

        @Override
        public ToolDefinition definition() {
            return ToolDefinition.function(RecentVisitsTool.NAME, "查询近期就诊", Map.of("type", "object"));
        }

        @Override
        public ToolExecution execute(AgentToolContext context, String argumentsJson) {
            executeCount++;
            return ToolExecution.ok("{\"visits\":[]}");
        }
    }

    private static final class RecordingEmitter extends SseEmitter {
        final List<String> names = new ArrayList<>();
        final List<String> deltaTexts = new ArrayList<>();
        final Map<String, JsonNode> payloads = new LinkedHashMap<>();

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
            if (dataStart >= 0) {
                String json = raw.substring(dataStart + "data:".length()).trim();
                try {
                    JsonNode node = JSON.readTree(json);
                    payloads.put(eventName, node);
                    if ("delta".equals(eventName)) {
                        deltaTexts.add(node.path("text").asText(""));
                    }
                } catch (Exception e) {
                    throw new IllegalStateException("SSE 解析失败：" + json, e);
                }
            }
        }

        List<String> eventNames() {
            return names;
        }

        List<String> deltas() {
            return deltaTexts;
        }

        JsonNode payloadOf(String eventName) {
            return payloads.get(eventName);
        }
    }
}
