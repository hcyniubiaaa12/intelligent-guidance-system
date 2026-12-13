package com.guide.common.util;

import co.elastic.clients.elasticsearch._types.mapping.TypeMapping;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * chunk 索引 mapping 契约（{@link EsChunkUtil#chunkIndexMapping()}）。
 */
class EsChunkUtilMappingTest {

    @Test
    @DisplayName("chunk_id/dept_id/chunk_type 是 keyword，title/content 是 ik text，不再含 medical_terms")
    void mappingHasExpectedFieldsWithoutMedicalTerms() {
        TypeMapping mapping = EsChunkUtil.chunkIndexMapping();
        assertTrue(mapping.properties().get("chunk_id").isKeyword());
        assertTrue(mapping.properties().get("dept_id").isKeyword());
        assertTrue(mapping.properties().get("chunk_type").isKeyword());
        assertEquals("ik_max_word", mapping.properties().get("title").text().analyzer());
        assertEquals("ik_smart", mapping.properties().get("title").text().searchAnalyzer());
        assertEquals("ik_max_word", mapping.properties().get("content").text().analyzer());
        assertEquals("ik_smart", mapping.properties().get("content").text().searchAnalyzer());
        assertFalse(mapping.properties().containsKey("medical_terms"));
    }
}
