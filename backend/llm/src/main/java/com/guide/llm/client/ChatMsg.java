package com.guide.llm.client;

import java.util.List;

/**
 * 对话消息。
 *
 * <ul>
 *   <li>{@code system} / {@code user} / {@code assistant}：普通文本消息</li>
 *   <li>assistant 可携带 {@link ToolCall} 列表（此时 {@code content} 允许为 null）</li>
 *   <li>{@code tool} 角色用 {@code toolCallId} 回填对应调用的结果</li>
 * </ul>
 *
 * <p>正文可空是工具调用轮的常态，序列化与解析都不得因此空指针。
 */
public record ChatMsg(String role, String content, String toolCallId, List<ToolCall> toolCalls) {

    public ChatMsg {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /** 兼容原有的二元构造（普通文本消息） */
    public ChatMsg(String role, String content) {
        this(role, content, null, List.of());
    }

    public static ChatMsg system(String content) {
        return new ChatMsg("system", content);
    }

    public static ChatMsg user(String content) {
        return new ChatMsg("user", content);
    }

    public static ChatMsg assistant(String content) {
        return new ChatMsg("assistant", content);
    }

    /** assistant 发起工具调用的消息（正文通常为空） */
    public static ChatMsg assistantToolCalls(List<ToolCall> toolCalls) {
        return new ChatMsg("assistant", null, null, toolCalls);
    }

    /** 工具执行结果回填消息 */
    public static ChatMsg tool(String toolCallId, String content) {
        return new ChatMsg("tool", content, toolCallId, List.of());
    }
}
