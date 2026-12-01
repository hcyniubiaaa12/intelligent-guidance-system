package com.guide.chat.support;

import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ToolCall;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 全量回放的消息重建（工单 04）：只断言模型实际收到的消息序列，
 * 不关心内部集合/遍历实现。输入约定为按时间升序的会话消息与轨迹。
 */
class SessionReplayTest {

    private static final String CURRENT = "m-current";

    @Test
    @DisplayName("单轮：用户消息 → 该轮 assistant.tool_calls + tool 结果 → 该轮回复，成对且顺序不变")
    void rebuildsTurnOrderWithPairedToolCallAndResult() {
        List<ChatMessage> messages = List.of(
                msg("m1", MessageRole.USER, "胸口闷三天"),
                msg("m2", MessageRole.AI, "建议挂心血管内科。"));
        List<ChatToolTrace> traces = List.of(
                trace("t1", "m1", 1, "call-1", "rag_search", "{\"query\":\"胸闷\"}",
                        "{\"results\":[{\"content\":\"完整证据\"}]}", ToolTraceStatus.OK));

        List<ChatMsg> out = SessionReplay.rebuild(messages, traces, CURRENT);

        assertThat(out).extracting(ChatMsg::role)
                .containsExactly("user", "assistant", "tool", "assistant");
        assertThat(out.get(0).content()).isEqualTo("胸口闷三天");

        ChatMsg calls = out.get(1);
        assertThat(calls.content()).isNull();
        assertThat(calls.toolCalls()).hasSize(1);
        assertThat(calls.toolCalls().get(0).id()).isEqualTo("call-1");
        assertThat(calls.toolCalls().get(0).name()).isEqualTo("rag_search");
        assertThat(calls.toolCalls().get(0).arguments()).isEqualTo("{\"query\":\"胸闷\"}");

        ChatMsg result = out.get(2);
        assertThat(result.toolCallId()).isEqualTo("call-1");
        assertThat(result.content()).isEqualTo("{\"results\":[{\"content\":\"完整证据\"}]}");

        assertThat(out.get(3).content()).isEqualTo("建议挂心血管内科。");
    }

    @Test
    @DisplayName("多轮：每个用户消息后先回放该轮轨迹（按 seq），再回放该轮回复，跨轮不串队")
    void rebuildsMultipleTurnsGroupedByTriggeringUserMessage() {
        List<ChatMessage> messages = List.of(
                msg("m1", MessageRole.USER, "第一问"),
                msg("m2", MessageRole.AI, "第一答"),
                msg("m3", MessageRole.USER, "第二问"),
                msg("m4", MessageRole.QUESTION, "请补充持续多久？"),
                msg("m5", MessageRole.USER, "第三问"),
                msg("m6", MessageRole.INFO, "资料回答"));
        List<ChatToolTrace> traces = List.of(
                trace("t2", "m1", 2, "call-2", "rag_search", "{}", "结果二", ToolTraceStatus.OK),
                trace("t1", "m1", 1, "call-1", "rag_search", "{}", "结果一", ToolTraceStatus.OK),
                trace("t3", "m3", 1, "call-3", "recent_visits", "{}", "结果三", ToolTraceStatus.OK));

        List<ChatMsg> out = SessionReplay.rebuild(messages, traces, CURRENT);

        assertThat(out).extracting(ChatMsg::role).containsExactly(
                "user", "assistant", "tool", "assistant", "tool", "assistant",
                "user", "assistant", "tool", "assistant",
                "user", "assistant");
        assertThat(out).extracting(ChatMsg::content).containsExactly(
                "第一问", null, "结果一", null, "结果二", "第一答",
                "第二问", null, "结果三", "请补充持续多久？",
                "第三问", "资料回答");
        assertThat(out.get(1).toolCalls().get(0).id()).isEqualTo("call-1");
        assertThat(out.get(3).toolCalls().get(0).id()).isEqualTo("call-2");
        assertThat(out.get(7).toolCalls().get(0).id()).isEqualTo("call-3");
        // 每个 tool 消息都紧跟携带相同 call id 的 assistant.tool_calls
        for (int i = 0; i < out.size(); i++) {
            if ("tool".equals(out.get(i).role())) {
                assertThat(out.get(i - 1).toolCalls()).hasSize(1);
                assertThat(out.get(i - 1).toolCalls().get(0).id()).isEqualTo(out.get(i).toolCallId());
            }
        }
    }

    @Test
    @DisplayName("tool_call_id 为空：合成稳定 id，assistant/tool 两次重建都一致且成对")
    void synthesizesStableCallIdWhenToolCallIdMissing() {
        List<ChatMessage> messages = List.of(msg("m1", MessageRole.USER, "胸口闷"));
        List<ChatToolTrace> traces = List.of(
                trace("trace-77", "m1", 1, null, "rag_search", "{}", "结果", ToolTraceStatus.OK));

        List<ChatMsg> first = SessionReplay.rebuild(messages, traces, CURRENT);
        List<ChatMsg> second = SessionReplay.rebuild(messages, traces, CURRENT);

        String id = first.get(1).toolCalls().get(0).id();
        assertThat(id).isNotBlank();
        assertThat(first.get(2).toolCallId()).isEqualTo(id);
        assertThat(second.get(1).toolCalls().get(0).id()).isEqualTo(id);
        assertThat(second.get(2).toolCallId()).isEqualTo(id);
    }

    @Test
    @DisplayName("挂不到用户消息与 messageId 为空的轨迹不丢弃：补在历史末尾并保持成对")
    void orphanTracesAreReplayedNotDropped() {
        List<ChatMessage> messages = List.of(msg("m1", MessageRole.USER, "第一问"));
        List<ChatToolTrace> traces = List.of(
                trace("t1", null, 1, "call-null", "recent_visits", "{}", "孤儿结果一", ToolTraceStatus.OK),
                trace("t2", "m-deleted", 1, "call-gone", "rag_search", "{}", "孤儿结果二", ToolTraceStatus.OK));

        List<ChatMsg> out = SessionReplay.rebuild(messages, traces, CURRENT);

        assertThat(out).extracting(ChatMsg::role)
                .containsExactly("user", "assistant", "tool", "assistant", "tool");
        assertThat(out.get(2).content()).isEqualTo("孤儿结果一");
        assertThat(out.get(4).content()).isEqualTo("孤儿结果二");
    }

    @Test
    @DisplayName("全量回放：历史超过旧链路 8 条窗口也不裁剪，结果逐字保留；当前用户消息与其轨迹被排除")
    void replaysEntireSessionWithoutWindowAndExcludesCurrentTurn() {
        String bigResult = "完整证据".repeat(2_000);
        List<ChatMessage> messages = new ArrayList<>();
        List<ChatToolTrace> traces = new ArrayList<>();
        for (int turn = 1; turn <= 12; turn++) {
            messages.add(msg("u" + turn, MessageRole.USER, "问题" + turn));
            messages.add(msg("a" + turn, MessageRole.AI, "回答" + turn));
        }
        traces.add(trace("tu1", "u1", 1, "call-u1", "rag_search", "{}", bigResult, ToolTraceStatus.OK));
        // 当前轮：消息与轨迹都不应出现在历史里（循环自己负责追加）
        messages.add(msg(CURRENT, MessageRole.USER, "当前问题"));
        traces.add(trace("tcur", CURRENT, 1, "call-cur", "rag_search", "{}", "当前轮结果",
                ToolTraceStatus.OK));

        List<ChatMsg> out = SessionReplay.rebuild(messages, traces, CURRENT);

        // 12 轮文本全在（旧窗口只保留最近 8 条）
        for (int turn = 1; turn <= 12; turn++) {
            String question = "问题" + turn;
            String answer = "回答" + turn;
            assertThat(out).anyMatch(m -> question.equals(m.content()));
            assertThat(out).anyMatch(m -> answer.equals(m.content()));
        }
        // 历史大结果逐字保留，不截断
        assertThat(out).anyMatch(m -> "tool".equals(m.role()) && bigResult.equals(m.content()));
        // 当前轮不重复
        assertThat(out).noneMatch(m -> "当前问题".equals(m.content()));
        assertThat(out).noneMatch(m -> "当前轮结果".equals(m.content()));
        assertThat(out).noneMatch(m -> m.toolCalls().stream().anyMatch(c -> "call-cur".equals(c.id())));
    }

    // —— 夹具 ——

    private static ChatMessage msg(String id, MessageRole role, String content) {
        ChatMessage message = new ChatMessage();
        message.setId(id);
        message.setRole(role);
        message.setContent(content);
        return message;
    }

    static ChatToolTrace trace(String id, String messageId, int seq, String callId, String name,
                               String arguments, String result, ToolTraceStatus status) {
        ChatToolTrace trace = new ChatToolTrace();
        trace.setId(id);
        trace.setSessionId("s1");
        trace.setMessageId(messageId);
        trace.setSeq(seq);
        trace.setToolCallId(callId);
        trace.setToolName(name);
        trace.setArguments(arguments);
        trace.setResult(result);
        trace.setStatus(status);
        trace.setCreatedAt(LocalDateTime.now());
        return trace;
    }
}
