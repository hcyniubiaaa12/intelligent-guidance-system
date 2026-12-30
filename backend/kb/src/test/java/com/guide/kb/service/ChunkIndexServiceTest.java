package com.guide.kb.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.elasticsearch.core.bulk.OperationType;
import com.guide.common.config.ElasticsearchProperties;
import com.guide.common.exception.BizException;
import com.guide.common.util.EsChunkUtil;
import com.guide.common.util.PgVectorUtil;
import com.guide.kb.dto.ChunkInput;
import com.guide.kb.entity.KbChunk;
import com.guide.kb.mapper.KbChunkMapper;
import com.guide.llm.client.EmbeddingModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
    void partialWriteCleansOnlyAcceptedIdsAndStillCleansVectorsIfEsCleanupFails() throws IOException {
        ElasticsearchClient client = mock(ElasticsearchClient.class);
        ElasticsearchProperties properties = new ElasticsearchProperties();
        properties.setChunkIndex("chunks");
        ChunkIndexService ingest = new ChunkIndexService(chunkMapper, embeddingModel, pgVectorUtil,
                new EsChunkUtil(client, properties));
        when(embeddingModel.embedBatch(anyList())).thenReturn(List.of(new float[]{0.1f}, new float[]{0.2f}));
        when(chunkMapper.insert(any(KbChunk.class))).thenAnswer(call -> {
            KbChunk chunk = call.getArgument(0);
            chunk.setId("c" + chunk.getSeq());
            return 1;
        });
        when(client.bulk(any(BulkRequest.class))).thenReturn(BulkResponse.of(b -> b.took(1).errors(true).items(
                BulkResponseItem.of(i -> i.operationType(OperationType.Index).index("chunks").id("c1")
                        .status(400).error(e -> e.type("mapper_parsing_exception"))),
                BulkResponseItem.of(i -> i.operationType(OperationType.Index).index("chunks").id("c2")
                        .status(201).result("created"))))).thenThrow(new IOException("连接已断开"));

        assertThatThrownBy(() -> ingest.indexChunks("doc-1", "dept-1",
                List.of(new ChunkInput("甲", "正文一", 1), new ChunkInput("乙", "正文二", 2))))
                .isInstanceOf(BizException.class).hasMessage("全文索引写入失败，请稍后重新处理");

        verify(pgVectorUtil).deleteChunkVectors(List.of("c1", "c2"));
        ArgumentCaptor<BulkRequest> requests = ArgumentCaptor.forClass(BulkRequest.class);
        verify(client, times(2)).bulk(requests.capture());
        assertThat(requests.getValue().operations()).extracting(op -> op.delete().id()).containsExactly("c2");
    }

    @Test
    void timeoutDuringEmbeddingStopsAllWrites() {
        when(embeddingModel.embedBatch(anyList())).thenReturn(List.of(new float[]{0.1f}));
        assertThatThrownBy(() -> service.indexChunks("doc-1", "dept-1",
                List.of(new ChunkInput("小节", "正文", 1, null, null)),
                () -> { throw new IllegalStateException("旧任务已终止"); }))
                .hasMessage("旧任务已终止");
        verify(embeddingModel).embedBatch(anyList());
        verifyNoInteractions(chunkMapper, pgVectorUtil, esChunkUtil);
    }

    @Test
    @DisplayName("写入 KbChunk 时透传 parentId（老切片/标题片保持 null）")
    void persistsParentIdOnKbChunk() {
        when(embeddingModel.embedBatch(anyList())).thenReturn(List.of(new float[]{0.1f}, new float[]{0.2f}));

        service.indexChunks("doc-1", "dept-1", List.of(
                new ChunkInput("小节", "小节", 1, null, null),
                new ChunkInput("小节", "正文", 2, null, "p-100")));

        ArgumentCaptor<KbChunk> saved = ArgumentCaptor.forClass(KbChunk.class);
        verify(chunkMapper, times(2)).insert(saved.capture());
        assertThat(saved.getAllValues().get(0).getParentId()).isNull();
        assertThat(saved.getAllValues().get(1).getParentId()).isEqualTo("p-100");
    }
}
