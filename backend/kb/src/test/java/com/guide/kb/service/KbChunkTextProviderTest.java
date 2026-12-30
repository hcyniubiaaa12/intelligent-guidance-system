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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class KbChunkTextProviderTest {

    private final KbChunkMapper chunkMapper = mock(KbChunkMapper.class);
    private final KbParentBlockMapper parentBlockMapper = mock(KbParentBlockMapper.class);
    private final KbChunkTextProvider provider = new KbChunkTextProvider(chunkMapper, parentBlockMapper);

    @Test
    @DisplayName("历史证据按切片 ID 回填正文与 parentId")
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
    void onlineRetrievalCannotFallBackToUnfilteredHistory() {
        assertThat(provider.loadRetrievableTexts(List.of())).isEmpty();
        verifyNoInteractions(chunkMapper);

        KbChunk pending = new KbChunk();
        pending.setId("pending");
        pending.setContent("未完整入库的文档");
        KbChunk live = new KbChunk();
        live.setId("live");
        live.setContent("可检索正文");
        live.setParentId("p1");
        List<String> ids = List.of("pending", "live");
        when(chunkMapper.selectBatchIds(ids)).thenReturn(List.of(pending, live));
        when(chunkMapper.selectList(any())).thenReturn(List.of(live));

        assertThat(provider.loadRetrievableTexts(ids))
                .containsExactlyEntriesOf(Map.of("live", new ChunkTextProvider.ChunkText(null, "可检索正文", "p1")));
        assertThat(provider.loadTexts(ids)).containsOnlyKeys("pending", "live");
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
        when(parentBlockMapper.selectList(any())).thenReturn(List.of(parent));

        Map<String, ChunkTextProvider.ParentBlockText> result = provider.loadParentTexts(List.of("p1"));

        assertThat(result).containsEntry("p1", new ChunkTextProvider.ParentBlockText(
                "p1", "doc1", "三、胸痛跨科室鉴别决策表", "完整表格聚合正文", 3));
    }
}
