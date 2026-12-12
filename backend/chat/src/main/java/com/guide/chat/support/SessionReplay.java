package com.guide.chat.support;

import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.MessageRole;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.ToolCall;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全量上下文回放：把本会话已落库的文本消息与历史工具轨迹重建成模型消息列表。
 *
 * <p><b>顺序</b>：每轮固定为「用户消息 → 该轮历史工具轨迹（按 {@code seq}）→ 该轮回复」。
 * 工具轨迹用 {@code message_id} 挂到触发它的用户消息上；同一轮内按 {@code seq} 升序。
 *
 * <p><b>工具协议成对</b>：每条轨迹重建为一条 assistant {@code tool_calls} 消息 + 一条 {@code tool}
 * 结果消息，二者共用同一个 call id。绝不允许出现孤立的 {@code tool_calls} 或 {@code tool} 消息。
 * 轨迹的 {@code tool_call_id} 为空时用轨迹 id（再退化为 messageId+seq）合成**稳定** id，
 * 同一次重建里配对一致，重建之间也不漂移；**不静默丢弃**任何轨迹。
 *
 * <p><b>原样回放</b>：历史工具结果逐字来自 {@code chat_tool_trace.result}——不截断、不摘要、
 * 不压缩、不做窗口裁剪（旧链路的 {@link ChatHistory#HISTORY_LIMIT} 不作用于本类）。
 * 当前用户消息与当前轮工具消息由调用方负责（本类按 {@code currentUserMessageId} 排除），
 * 避免回放与循环自身追加的内容重复。
 *
 * <p>输入约定：{@code messages} 已按 {@code created_at, id} 升序。本类不读库、不感知用户，
 * 只做纯重建，便于单测与复用。
 */
public final class SessionReplay {

    private static final String SYNTHETIC_PREFIX = "trace-";

    private SessionReplay() {
    }

    /**
     * 重建历史消息（不含当前用户消息与当前轮工具轨迹）。
     *
     * @param messages             本会话全部消息，按时间升序
     * @param traces               本会话全部工具轨迹（顺序不限，逐轮按 seq 重排）
     * @param currentUserMessageId 当前轮用户消息 id；其消息与轨迹被排除（由循环自身追加）
     */
    public static List<ChatMsg> rebuild(List<ChatMessage> messages, List<ChatToolTrace> traces,
                                        String currentUserMessageId) {
        List<ChatMessage> rows = messages == null ? List.of() : messages;
        String excludedId = resolveExcludedId(rows, currentUserMessageId);

        Map<String, List<ChatToolTrace>> byMessageId = new LinkedHashMap<>();
        List<ChatToolTrace> unmatched = new ArrayList<>();
        for (ChatToolTrace trace : traces == null ? List.<ChatToolTrace>of() : traces) {
            if (trace == null) {
                continue;
            }
            if (excludedId != null && excludedId.equals(trace.getMessageId())) {
                // 当前轮工具消息由循环在运行中追加，回放不得重复
                continue;
            }
            String messageId = trace.getMessageId();
            if (messageId == null || messageId.isBlank()) {
                unmatched.add(trace);
            } else {
                byMessageId.computeIfAbsent(messageId, key -> new ArrayList<>()).add(trace);
            }
        }
        byMessageId.values().forEach(SessionReplay::sortBySeq);

        List<ChatMsg> out = new ArrayList<>();
        for (ChatMessage row : rows) {
            if (row == null) {
                continue;
            }
            if (excludedId != null && excludedId.equals(row.getId())) {
                continue;
            }
            if (row.getRole() == MessageRole.USER) {
                out.add(ChatMsg.user(text(row.getContent())));
                List<ChatToolTrace> turnTraces = byMessageId.remove(row.getId());
                if (turnTraces != null) {
                    appendTraces(out, turnTraces);
                }
            } else {
                // ai / question / info / notice 都是系统发出的文本，回放为 assistant
                out.add(ChatMsg.assistant(text(row.getContent())));
            }
        }

        // 挂不到任何用户消息上的轨迹：不丢弃，按时间顺序补在历史末尾（之后才是当前用户消息）
        List<ChatToolTrace> leftovers = new ArrayList<>(unmatched);
        byMessageId.values().forEach(leftovers::addAll);
        sortByTime(leftovers);
        appendTraces(out, leftovers);
        return out;
    }

    private static void appendTraces(List<ChatMsg> out, List<ChatToolTrace> traces) {
        for (ChatToolTrace trace : traces) {
            if (trace == null) {
                continue;
            }
            String callId = resolveCallId(trace);
            out.add(ChatMsg.assistantToolCalls(List.of(
                    new ToolCall(callId, text(trace.getToolName()), arguments(trace.getArguments())))));
            out.add(ChatMsg.tool(callId, text(trace.getResult())));
        }
    }

    /**
     * call id 优先级：模型原始 id → 轨迹 id → messageId+seq。
     * 后两者都是落库后稳定的值，保证 assistant 与 tool 两次重建始终配对。
     */
    private static String resolveCallId(ChatToolTrace trace) {
        String original = trace.getToolCallId();
        if (original != null && !original.isBlank()) {
            return original;
        }
        String traceId = trace.getId();
        if (traceId != null && !traceId.isBlank()) {
            return SYNTHETIC_PREFIX + traceId;
        }
        String messageId = trace.getMessageId() == null || trace.getMessageId().isBlank()
                ? "orphan" : trace.getMessageId();
        return SYNTHETIC_PREFIX + messageId + "-" + (trace.getSeq() == null ? 0 : trace.getSeq());
    }

    private static String resolveExcludedId(List<ChatMessage> rows, String currentUserMessageId) {
        if (currentUserMessageId != null) {
            return currentUserMessageId;
        }
        // 未显式给出时按「当前轮用户消息是本会话最后一条」兜底，避免把当前原文回放两遍
        for (int i = rows.size() - 1; i >= 0; i--) {
            ChatMessage row = rows.get(i);
            if (row != null && row.getRole() == MessageRole.USER) {
                return row.getId();
            }
        }
        return null;
    }

    private static void sortBySeq(List<ChatToolTrace> traces) {
        traces.sort(Comparator
                .comparingInt((ChatToolTrace trace) -> trace.getSeq() == null ? Integer.MAX_VALUE : trace.getSeq())
                .thenComparing(ChatToolTrace::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(ChatToolTrace::getId, Comparator.nullsLast(Comparator.naturalOrder())));
    }

    private static void sortByTime(List<ChatToolTrace> traces) {
        traces.sort(Comparator
                .comparing(ChatToolTrace::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(ChatToolTrace::getId, Comparator.nullsLast(Comparator.naturalOrder())));
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String arguments(String value) {
        return value == null || value.isBlank() ? "{}" : value;
    }
}
