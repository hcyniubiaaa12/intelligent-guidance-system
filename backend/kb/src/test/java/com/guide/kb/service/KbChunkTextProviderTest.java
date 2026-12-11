package com.guide.kb.service;

import com.guide.kb.entity.KbChunk;
import com.guide.kb.entity.KbParentBlock;
import com.guide.kb.mapper.KbChunkMapper;
import com.guide.kb.mapper.KbParentBlockMapper;
import com.guide.rag.spi.ChunkTextProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class KbChunkTextProviderTest {

    private final KbChunkMapper chunkMapper = mock(KbChunkMapper.class);
    private final KbParentBlockMapper parentBlockMapper = mock(KbParentBlockMapper.class);
    private final KbChunkTextProvider provider = new KbChunkTextProvider(chunkMapper, parentBlockMapper);

    @Test
    @DisplayName("loadTexts 批量回填子块正文与 parentId")
    void loadTextsIncludesParentId() {
        KbChunk c1 = new KbChunk();
        c1.setId("c1");
        c1.setTitle("胸痛");
        c1.setContent("正文1");
        c1.setParentId("p1");

        KbChunk c2 = new KbChunk();
        c2.setId("c2");
        c2.setTitle("老切片");
        c2.setContent("正文2");
        c2.setParentId(null);

        when(chunkMapper.selectBatchIds(List.of("c1", "c2"))).thenReturn(List.of(c1, c2));

        Map<String, ChunkTextProvider.ChunkText> texts = provider.loadTexts(List.of("c1", "c2"));

        assertThat(texts.get("c1")).isEqualTo(new ChunkTextProvider.ChunkText("胸痛", "正文1", "p1"));
        assertThat(texts.get("c2")).isEqualTo(new ChunkTextProvider.ChunkText("老切片", "正文2", null));
    }

    @Test
    @DisplayName("loadParentTexts 批量回填父块正文与 childCount，空集合不查库")
    void loadParentTextsReturnsParentBlocksAndSkipsEmpty() {
        assertThat(provider.loadParentTexts(List.of())).isEmpty();
        verifyNoInteractions(parentBlockMapper);

        KbParentBlock parent = new KbParentBlock();
        parent.setId("p1");
        parent.setDocId("doc1");
        parent.setTitle("三、胸痛跨科室鉴别决策表");
        parent.setContent("完整表格聚合正文");
        parent.setChildCount(3);
        when(parentBlockMapper.selectBatchIds(List.of("p1"))).thenReturn(List.of(parent));

        Map<String, ChunkTextProvider.ParentBlockText> result = provider.loadParentTexts(List.of("p1"));

        assertThat(result).containsEntry("p1", new ChunkTextProvider.ParentBlockText(
                "p1", "doc1", "三、胸痛跨科室鉴别决策表", "完整表格聚合正文", 3));
    }
}
