package com.guide.chat.tool;

import com.guide.llm.client.ToolDefinition;

/**
 * agent 可调用的只读工具（chat 侧实现；llm 只认 {@link ToolDefinition} 纯数据）。
 *
 * <p>参数非法 / 执行异常应返回 {@link ToolExecution#error(String)}，由循环写成
 * {@code status=error} 的轨迹并把错误结果回给模型——**不得静默丢弃**。
 */
public interface AgentTool {

    /** 工具名（模型调用时回传，必须与 {@link ToolDefinition#name()} 一致） */
    String name();

    /** 给模型看的工具定义 */
    ToolDefinition definition();

    /**
     * 执行工具。
     *
     * @param context       本轮上下文
     * @param argumentsJson 模型给的参数 JSON（可能是坏 JSON，实现必须兜住）
     */
    ToolExecution execute(AgentToolContext context, String argumentsJson);
}
