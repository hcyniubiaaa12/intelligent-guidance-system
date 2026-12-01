package com.guide.llm.client;

import java.util.List;
import java.util.function.Consumer;

/**
 * 对话模型接口（LLM 适配层唯一出口之一）：DeepSeek。
 * 业务代码只依赖本接口，不直连第三方 API。
 */
public interface ChatModel {

    /** 一次性返回完整回复（查询改写、合成 chunk 文本生成等离线/短任务用） */
    String chat(List<ChatMsg> messages);

    /**
     * 流式对话：逐段回调增量文本，返回拼接后的完整文本。
     * 用于链路 A 的 SSE delta 逐字渲染。
     *
     * @param onDelta 增量回调（在调用线程上同步触发）
     */
    String chatStream(List<ChatMsg> messages, Consumer<String> onDelta);

    /**
     * 一次性工具轮：携带工具定义与工具选择，返回正文、工具调用、结束原因与用量。
     * 用于 agent 循环的决策 / 收尾调用。
     *
     * @param toolChoice 可为 null（不发送 tool_choice）；常见取值 "auto" / "none" / "required"
     */
    ChatTurnResult chatTurn(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice);

    /**
     * 流式工具轮：正文增量照常回调；{@code delta.tool_calls} 分片按 index 聚合，
     * 流结束后连同结束原因与用量一起返回。
     */
    ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                  Consumer<String> onDelta);
}
