package com.guide.llm.client;

/**
 * 单次模型调用的 token 用量。
 * 任一字段可能为 {@code null}：服务端未返回该字段时按缺失降级，不抛异常。
 */
public record Usage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {
}
