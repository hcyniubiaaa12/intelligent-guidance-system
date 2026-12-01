package com.guide.llm.client;

/**
 * 模型发起的一次工具调用。
 *
 * @param id        调用 id，tool 角色消息用它回填结果
 * @param name      工具名
 * @param arguments 参数 JSON 字符串（原样保留，由工具执行方解析与校验）
 */
public record ToolCall(String id, String name, String arguments) {
}
