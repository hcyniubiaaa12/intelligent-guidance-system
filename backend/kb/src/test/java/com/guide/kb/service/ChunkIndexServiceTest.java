package com.guide.kb.service;

import com.guide.common.util.EsChunkUtil;
import com.guide.common.util.PgVectorUtil;
import com.guide.kb.dto.ChunkInput;
import com.guide.kb.mapper.KbChunkMapper;
import com.guide.llm.client.EmbeddingModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * chunk 入库单测。
 */
class ChunkIndexServiceTest {

    private final KbChunkMapper chunkMapper = mock(KbChunkMapper.class);
    private final EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
    private final PgVectorUtil pgVectorUtil = mock(PgVectorUtil.class);
    private final EsChunkUtil esChunkUtil = mock(EsChunkUtil.class);

    private final ChunkIndexService service = new ChunkIndexService(
            chunkMapper, embeddingModel, pgVectorUtil, esChunkUtil);

    @Test
    @DisplayName("写入 KbChunk 时透传 parentId（老切片/标题片保持 null）")
    void persistsParentIdOnKbChunk() {
        when(embeddingModel.embedBatch(anyList())).thenReturn(List.of(new float[]{0.1f}, new float[]{0.2f}));

        service.indexChunks("doc-1", "dept-1", List.of(
                new ChunkInput("小节", "小节", 1, null, null),
                new ChunkInput("小节", "正文", 2, null, "p-100")));

        ArgumentCaptor<com.guide.kb.entity.KbChunk> saved = ArgumentCaptor.forClass(com.guide.kb.entity.KbChunk.class);
        verify(chunkMapper, org.mockito.Mockito.times(2)).insert(saved.capture());
        assertThat(saved.getAllValues().get(0).getParentId()).isNull();
        assertThat(saved.getAllValues().get(1).getParentId()).isEqualTo("p-100");
    }
}
