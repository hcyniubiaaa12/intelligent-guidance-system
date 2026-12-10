package com.guide.llm.client;

import com.guide.common.util.CancelToken;

import java.util.List;
import java.util.function.BiConsumer;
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
     * 非流式工具轮调用，预留给探针与非流式收尾；生产 agent 循环只用 {@link #chatTurnStream}。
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

    /**
     * 流式工具轮（带工具参数增量回调）：除正文增量外，每收到一段 {@code delta.tool_calls[].function.arguments}
     * 分片时同步回调 {@code onToolArgDelta.accept(toolName, argFragment)}，供终态 Function Calling
     * 模式从首个字段 {@code reply} 实时向前端推送流式正文。
     *
     * <p>默认实现委托给 4 参方法，保持所有既有调用方与测试桩向后兼容。
     */
    default ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                          Consumer<String> onDelta,
                                          BiConsumer<String, String> onToolArgDelta) {
        return chatTurnStream(messages, tools, toolChoice, onDelta);
    }

    /**
     * 流式工具轮（支持主动取消令牌）：患者暂停时通过 {@link CancelToken} 立即掐断阻塞读取并抛出
     * {@link com.guide.common.exception.TurnPausedException}，不触发故障重试与降级。
     *
     * <p>默认委托给 5 参方法，保持所有既有测试桩向后兼容。
     */
    default ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                          Consumer<String> onDelta,
                                          BiConsumer<String, String> onToolArgDelta,
                                          CancelToken cancelToken) {
        return chatTurnStream(messages, tools, toolChoice, onDelta, onToolArgDelta);
    }

    /**
     * 非流式 JSON Mode 调用（结构化补判专用）：请求体显式携带
     * {@code response_format = {"type":"json_object"}}，**不携带任何工具定义**；
     * 复用非流式超时与用量解析。
     *
     * <p>只返回模型输出的原始 JSON 文本（在 {@link ChatTurnResult#content()} 里），
     * 本层不解释 JSON——判定与校验属于上层（rag 的解析器 / chat 的恢复路径）。
     */
    ChatTurnResult chatJson(List<ChatMsg> messages);
}
