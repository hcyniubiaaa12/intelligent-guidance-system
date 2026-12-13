package com.guide.common.util;

import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 关键词通道的查询形状（{@link EsChunkUtil#keywordQuery}）。
 */
class EsChunkUtilKeywordQueryTest {

    @Test
    @DisplayName("must 只做 title^2 + content 的 multi_match，且不含多余 should 子句")
    void mustOnlyMatchesTitleAndContent() {
        Query query = EsChunkUtil.keywordQuery("胸闷");

        assertTrue(query.isBool());
        List<Query> must = query.bool().must();
        assertEquals(1, must.size());
        Query clause = must.get(0);
        assertTrue(clause.isMultiMatch());
        assertEquals("胸闷", clause.multiMatch().query());
        assertEquals(List.of("title^2", "content"), clause.multiMatch().fields());
        assertTrue(query.bool().should().isEmpty());
    }

    @Test
    @DisplayName("mustNot 仍排除标题片（既有 ChunkRetrievalFilter，不回退）")
    void mustNotStillExcludesTitleChunks() {
        Query query = EsChunkUtil.keywordQuery("胸闷");

        List<Query> mustNot = query.bool().mustNot();
        assertEquals(1, mustNot.size());
        Query clause = mustNot.get(0);
        assertTrue(clause.isTerm());
        assertEquals("chunk_type", clause.term().field());
        assertEquals(ChunkRetrievalFilter.excludedCode(), clause.term().value().stringValue());
    }

    @Test
    @DisplayName("空查询不抛，构造出的查询不可能命中任何切片")
    void blankQueryIsMatchNone() {
        assertTrue(EsChunkUtil.keywordQuery("").isMatchNone());
        assertTrue(EsChunkUtil.keywordQuery("   ").isMatchNone());
        assertTrue(EsChunkUtil.keywordQuery(null).isMatchNone());
    }
}
