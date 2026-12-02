package com.guide.chat.service;

import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.support.ChatHistory;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.support.PromptBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * agent 上下文组装的公开行为：模型最终收到的消息列表 = system + 本会话全量回放 + 当前用户消息。
 * 只通过 {@link AgentContextBuilder#baseMessages} 观察，不触碰内部查询细节。
 */
class AgentContextBuilderTest {

    private static final String SESSION_ID = "s1";
    private static final String CURRENT = "m-current";

    private ChatMessageMapper messageMapper;
    private ChatToolTraceMapper traceMapper;
    private AgentContextBuilder builder;

    @BeforeEach
    void setUp() {
        messageMapper = mock(ChatMessageMapper.class);
        traceMapper = mock(ChatToolTraceMapper.class);

        PromptProperties prompts = new PromptProperties();
        prompts.getDiagnosis().setSystemTemplate(
                "SYS[{knowledge}][{profile}][{memory}][{parts}][{depts}][{marker}][{extra}][{tool_rules}]");
        prompts.getDiagnosis().setAgentSystemTemplate("AGENT_SYS[{marker}][{tool_rules}]");
        prompts.getDiagnosis().setAgentContextTemplate(
                "CTX[{depts}]{profile}{memory}{parts}{must_retrieve}{extra}");
        prompts.getAgent().setToolRules("TOOL_RULES");
        builder = new AgentContextBuilder(new PromptBuilder(prompts), prompts, messageMapper, traceMapper);
    }

    @Test
    @DisplayName("消息列表 = 静态 system + 全量历史 + 动态背景 + 当前用户；当前原文只出现一次")
    void baseMessagesRebuildsSystemHistoryContextAndCurrentUser() {
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg("m1", MessageRole.USER, "旧问题"),
                msg("m2", MessageRole.AI, "旧回答"),
                msg(CURRENT, MessageRole.USER, "当前问题")));
        when(traceMapper.selectList(any())).thenReturn(List.of(
                trace("t1", "m1", 1, "call-1", "rag_search", "{\"query\":\"旧问题\"}", "旧证据")));

        List<ChatMsg> out = builder.baseMessages(SESSION_ID, request("当前问题"), CURRENT);

        assertThat(out.get(0).role()).isEqualTo("system");
        // 静态 system 只有工具规则，不含科室/偏好等按请求变化的值
        assertThat(out.get(0).content()).contains("AGENT_SYS").contains("TOOL_RULES")
                .doesNotContain("心血管内科").doesNotContain("回答简短");
        assertThat(out).extracting(ChatMsg::role).containsExactly(
                "system", "user", "assistant", "tool", "assistant", "system", "user");
        assertThat(out.get(1).content()).isEqualTo("旧问题");
        assertThat(out.get(2).toolCalls()).extracting(call -> call.id()).containsExactly("call-1");
        assertThat(out.get(3).content()).isEqualTo("旧证据");
        assertThat(out.get(4).content()).isEqualTo("旧回答");
        // 动态背景在历史之后、当前用户之前
        assertThat(out.get(5).role()).isEqualTo("system");
        assertThat(out.get(5).content()).contains("心血管内科").contains("回答简短");
        assertThat(out.get(6).content()).isEqualTo("当前问题");
        assertThat(out).filteredOn(m -> "当前问题".equals(m.content())).hasSize(1);
    }

    @Test
    @DisplayName("mustRetrieve 提示落在动态背景里，静态 system 不含它；背景仍在当前用户之前")
    void mustRetrieveHintGoesToDynamicContext() {
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg("m1", MessageRole.USER, "旧问题"),
                msg("m2", MessageRole.AI, "旧回答"),
                msg(CURRENT, MessageRole.USER, "当前问题")));
        when(traceMapper.selectList(any())).thenReturn(List.of());

        List<ChatMsg> out = builder.baseMessages(SESSION_ID, request("当前问题"), CURRENT, true);

        assertThat(out.get(0).content()).doesNotContain("必须调用 rag_search");
        assertThat(out.get(out.size() - 1).content()).isEqualTo("当前问题");
        assertThat(out.get(out.size() - 2).role()).isEqualTo("system");
        assertThat(out.get(out.size() - 2).content()).contains("必须调用 rag_search");
    }

    @Test
    @DisplayName("agent 路径不回退到旧链路 8 条窗口：超过 8 条的历史全部进入模型消息")
    void agentPathDoesNotApplyLegacyHistoryWindow() {
        List<ChatMessage> messages = new ArrayList<>();
        for (int turn = 1; turn <= 12; turn++) {
            messages.add(msg("u" + turn, MessageRole.USER, "问题" + turn));
            messages.add(msg("a" + turn, MessageRole.AI, "回答" + turn));
        }
        messages.add(msg(CURRENT, MessageRole.USER, "当前问题"));
        when(messageMapper.selectList(any())).thenReturn(messages);
        when(traceMapper.selectList(any())).thenReturn(List.of());

        List<ChatMsg> out = builder.baseMessages(SESSION_ID, request("当前问题"), CURRENT);

        for (int turn = 1; turn <= 12; turn++) {
            String question = "问题" + turn;
            assertThat(out).anyMatch(m -> question.equals(m.content()));
        }
    }

    @Test
    @DisplayName("旧链路历史窗口保持不变：HISTORY_LIMIT=8，只读最近 8 条并排除当前用户消息")
    void legacyHistoryWindowStaysAtEight() {
        List<ChatMessage> rows = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            rows.add(msg("u" + i, MessageRole.USER, "内容" + i));
            rows.add(msg("a" + i, MessageRole.AI, "回复" + i));
        }
        rows.add(msg(CURRENT, MessageRole.USER, "当前问题"));
        when(messageMapper.selectList(any())).thenReturn(rows);

        List<com.guide.rag.dto.RagTurn> history = ChatHistory.load(messageMapper, SESSION_ID);

        assertThat(history).hasSize(ChatHistory.HISTORY_LIMIT);
        // 21 条里排除最后一条当前用户消息，再取最近 8 条：内容6 .. 回复9
        assertThat(history.get(0).content()).isEqualTo("内容6");
        assertThat(history.get(0).role()).isEqualTo("user");
        assertThat(history.get(7).content()).isEqualTo("回复9");
        assertThat(history.get(7).role()).isEqualTo("assistant");
        verify(messageMapper).selectList(any());
    }

    // —— 夹具 ——

    private static RagRequest request(String query) {
        return new RagRequest(query, List.of(),
                List.of(new DeptOption("d1", "心血管内科", "胸闷心悸")), false,
                20, 5, null, List.of(), List.of("回答简短"), null);
    }

    private static ChatMessage msg(String id, MessageRole role, String content) {
        ChatMessage message = new ChatMessage();
        message.setId(id);
        message.setRole(role);
        message.setContent(content);
        return message;
    }

    private static ChatToolTrace trace(String id, String messageId, int seq, String callId,
                                       String name, String arguments, String result) {
        ChatToolTrace trace = new ChatToolTrace();
        trace.setId(id);
        trace.setSessionId(SESSION_ID);
        trace.setMessageId(messageId);
        trace.setSeq(seq);
        trace.setToolCallId(callId);
        trace.setToolName(name);
        trace.setArguments(arguments);
        trace.setResult(result);
        trace.setStatus(ToolTraceStatus.OK);
        return trace;
    }
}
