package com.guide.common.util;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.elasticsearch.core.bulk.OperationType;
import com.guide.common.config.ElasticsearchProperties;
import com.guide.common.exception.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EsChunkUtilBulkTest {

    private final ElasticsearchClient client = mock(ElasticsearchClient.class);
    private final EsChunkUtil es;

    EsChunkUtilBulkTest() {
        ElasticsearchProperties properties = new ElasticsearchProperties();
        properties.setChunkIndex("chunks");
        es = new EsChunkUtil(client, properties);
    }

    @Test
    void partialIndexFailureRejectsWholeBatchWithoutExposingDocumentOrServerDetails() throws IOException {
        when(client.bulk(any(BulkRequest.class))).thenReturn(response(true,
                item(OperationType.Index, "c1", 201, "created"),
                rejected(OperationType.Index, "c2", 429, "es_rejected_execution_exception")));

        assertThatThrownBy(() -> es.indexChunks(List.of(doc("c1"), doc("c2"))))
                .isInstanceOf(BizException.class)
                .hasMessage("全文索引写入失败，请稍后重新处理");
    }

    @Test
    void partialDeleteFailureCanBeRetriedWhenAnEarlierItemIsAlreadyGone() throws IOException {
        when(client.bulk(any(BulkRequest.class))).thenReturn(
                response(true, item(OperationType.Delete, "c1", 200, "deleted"),
                        rejected(OperationType.Delete, "c2", 403, "cluster_block_exception")),
                response(false, item(OperationType.Delete, "c1", 404, "not_found"),
                        item(OperationType.Delete, "c2", 200, "deleted")));

        List<String> ids = List.of("c1", "c2");
        assertThatThrownBy(() -> es.deleteChunks(ids))
                .isInstanceOf(BizException.class)
                .hasMessage("全文索引清理失败，请稍后重试");
        es.deleteChunks(ids);
    }

    @ParameterizedTest
    @MethodSource("failedDeletes")
    void missingIndexOrUnconfirmedDeletionStopsCleanup(BulkResponse response) throws IOException {
        when(client.bulk(any(BulkRequest.class))).thenReturn(response);
        assertThatThrownBy(() -> es.deleteChunks(List.of("c1")))
                .isInstanceOf(BizException.class).hasMessage("全文索引清理失败，请稍后重试");
    }

    static List<BulkResponse> failedDeletes() {
        return List.of(
                response(true, rejected(OperationType.Delete, "c1", 404, "index_not_found_exception")),
                response(false, item(OperationType.Delete, "c1", 404, null)),
                response(false, item(OperationType.Delete, "c1", 403, "not_found")),
                response(false, item(OperationType.Delete, "c1", 200, "noop")));
    }

    @ParameterizedTest
    @MethodSource("failedWrites")
    void indexNeedsOneMatchingSuccessfulReceiptPerItem(BulkResponse response) throws IOException {
        when(client.bulk(any(BulkRequest.class))).thenReturn(response);
        assertThatThrownBy(() -> es.indexChunks(List.of(doc("c1"))))
                .isInstanceOf(BizException.class).hasMessage("全文索引写入失败，请稍后重新处理");
    }

    static List<BulkResponse> failedWrites() {
        return List.of(
                response(false),
                response(false, item(OperationType.Index, "other", 201, "created")),
                response(false, item(OperationType.Delete, "c1", 200, "deleted")),
                response(false, rejected(OperationType.Index, "c1", 400, "mapper_parsing_exception")),
                response(false, item(OperationType.Index, "c1", 404, "not_found")),
                response(false, item(OperationType.Index, "c1", 200, "noop")),
                response(true, item(OperationType.Index, "c1", 201, "created")));
    }

    @Test
    void lostResponseOnlyPermitsCompensationOfTheRequestedIds() throws IOException {
        when(client.bulk(any(BulkRequest.class))).thenThrow(new IOException("节点地址和原始正文"));
        assertThatThrownBy(() -> es.indexChunks(List.of(doc("c1"), doc("c2"))))
                .isInstanceOfSatisfying(EsChunkUtil.IndexWriteException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(5010);
                    assertThat(e.possibleWrites()).containsExactly("c1", "c2");
                })
                .hasMessage("全文索引写入失败，请稍后重新处理");
        assertThatThrownBy(() -> es.deleteChunks(List.of("c1")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo(5011))
                .hasMessage("全文索引清理失败，请稍后重试");
    }

    @Test
    void emptyBatchSkipsEsAndCommittedWritesReturnNormally() throws IOException {
        es.indexChunks(List.of());
        es.deleteChunks(List.of());
        verifyNoInteractions(client);

        when(client.bulk(any(BulkRequest.class))).thenReturn(response(false,
                item(OperationType.Index, "c1", 201, "created"),
                item(OperationType.Index, "c2", 200, "updated")));
        es.indexChunks(List.of(doc("c1"), doc("c2")));
    }

    private static EsChunkUtil.ChunkDoc doc(String id) {
        return new EsChunkUtil.ChunkDoc(id, "dept", "标题", "正文", "body");
    }

    private static BulkResponse response(boolean errors, BulkResponseItem... items) {
        return BulkResponse.of(b -> b.took(1).errors(errors).items(List.of(items)));
    }

    private static BulkResponseItem item(OperationType op, String id, int status, String result) {
        return BulkResponseItem.of(b -> b.operationType(op).index("chunks").id(id).status(status).result(result));
    }

    private static BulkResponseItem rejected(OperationType op, String id, int status, String type) {
        return BulkResponseItem.of(b -> b.operationType(op).index("chunks").id(id).status(status)
                .error(e -> e.type(type).reason("节点地址和原始正文")));
    }
}
