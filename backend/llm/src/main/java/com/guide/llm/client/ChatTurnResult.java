package com.guide.llm.client;

import java.util.List;

/**
 * 单次模型调用（一轮）的结果：正文、工具调用、结束原因与用量。
 *
 * <p>工具调用轮可能没有正文（{@code content = null}）；纯文本轮没有工具调用（空列表）。
 * 用量缺失时为 {@code null}，调用方据此降级，不视为失败。
 */
public record ChatTurnResult(String content, List<ToolCall> toolCalls, String finishReason, Usage usage) {

    public ChatTurnResult {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
