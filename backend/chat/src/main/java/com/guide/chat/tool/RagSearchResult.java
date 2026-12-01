package com.guide.chat.tool;

import com.guide.rag.dto.RagContext;

import java.util.List;

/**
 * rag_search 的结构化结果（原样保留到工具轨迹；给模型的版本由循环按 7k 预算重排）。
 *
 * @param query  工具实际使用的查询（模型给的独立症状描述）
 * @param hits   本次检索命中的片段（最多 5 条）
 * @param memory 随本次检索召回的稳定背景
 * @param raw    原始 RagContext（rewrittenQuery / memoryThreshold 等取证字段）
 */
public record RagSearchResult(String query, List<RagHit> hits, List<MemoryItem> memory, RagContext raw) {

    public RagSearchResult {
        hits = hits == null ? List.of() : List.copyOf(hits);
        memory = memory == null ? List.of() : List.copyOf(memory);
    }

    /** 一条知识片段；deptId 只供最终证据上下文兜底科室用，不写进给模型的 JSON。 */
    public record RagHit(String chunkId, String deptId, String title, double score, String content) {
    }

    /** 一条稳定背景（只含 background_*；偏好已在 system prompt 中）。 */
    public record MemoryItem(String id, String type, String key, String value, double score) {
    }
}
