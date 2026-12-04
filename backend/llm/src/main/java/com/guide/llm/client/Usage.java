package com.guide.llm.client;

/**
 * 单次模型调用的 token 用量。
 * 任一字段可能为 {@code null}：服务端未返回该字段时按缺失降级，不抛异常。
 *
 * @param promptTokens         本轮输入 token 数
 * @param completionTokens     本轮输出 token 数
 * @param totalTokens          本轮总 token 数
 * @param promptCacheHitTokens 前缀缓存命中 token 数（DeepSeek {@code prompt_cache_hit_tokens}
 *                             或 OpenAI 兼容 {@code prompt_tokens_details.cached_tokens}；缺失为 null）
 */
public record Usage(Integer promptTokens, Integer completionTokens, Integer totalTokens,
                    Integer promptCacheHitTokens) {

    /** 兼容不关心缓存命中的既有构造 */
    public Usage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {
        this(promptTokens, completionTokens, totalTokens, null);
    }
}
