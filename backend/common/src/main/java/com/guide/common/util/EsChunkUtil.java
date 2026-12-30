package com.guide.common.util;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkOperation;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.elasticsearch.core.bulk.OperationType;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch._types.mapping.TypeMapping;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.guide.common.api.ErrorCode;
import com.guide.common.config.ElasticsearchProperties;
import com.guide.common.exception.BizException;
import com.guide.common.model.ChunkHit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * ES chunk 索引读写工具（BM25 全文检索）。
 * 写入方：kb（唯一写入口，与 pgvector 双写）；读取方：rag（BM25 关键词召回）。
 * 中文分词用 analysis-ik（索引 ik_max_word / 检索 ik_smart）。
 * 召回失败退化为空列表，由 rag 融合兜底。入库和清理失败则必须通知调用方。
 */
@Slf4j
@Component
public class EsChunkUtil {

    private final ElasticsearchClient client;
    private final ElasticsearchProperties properties;

    public EsChunkUtil(ElasticsearchClient client, ElasticsearchProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    /**
     * 建索引（不存在时），含中文分词 mapping；已存在时不改任何字段类型，只补缺失的 chunk_type。
     */
    public void ensureIndex() {
        String index = properties.getChunkIndex();
        try {
            boolean exists = client.indices().exists(e -> e.index(index)).value();
            if (exists) {
                client.indices().putMapping(p -> p.index(index)
                        .properties("chunk_type", property -> property.keyword(k -> k)));
                log.info("ES 索引已补充 chunk_type mapping：{}", index);
                return;
            }
            client.indices().create(c -> c.index(index).mappings(chunkIndexMapping()));
            log.info("ES 索引已创建：{}", index);
        } catch (IOException | RuntimeException e) {
            log.warn("ES 索引创建失败（{}）：{}", index, e.getMessage());
        }
    }

    /**
     * chunk 索引的完整 mapping（建索引时使用；测试也读它钉住字段类型）。
     */
    static TypeMapping chunkIndexMapping() {
        return TypeMapping.of(m -> m
                .properties("chunk_id", p -> p.keyword(k -> k))
                .properties("dept_id", p -> p.keyword(k -> k))
                .properties("title", p -> p.text(t -> t.analyzer("ik_max_word").searchAnalyzer("ik_smart")))
                .properties("content", p -> p.text(t -> t.analyzer("ik_max_word").searchAnalyzer("ik_smart")))
                .properties("chunk_type", p -> p.keyword(k -> k)));
    }

    /** 批量写入或覆盖切片。只有全新切片才可以按异常中的 ID 做写入补偿。 */
    public void indexChunks(List<ChunkDoc> docs) {
        if (docs.isEmpty()) {
            return;
        }
        String index = properties.getChunkIndex();
        BulkRequest.Builder builder = new BulkRequest.Builder();
        for (ChunkDoc doc : docs) {
            builder.operations(op -> op.index(idx -> idx.index(index).id(doc.chunkId()).document(doc)));
        }
        executeBulk(builder.build(), ErrorCode.CHUNK_INDEX_WRITE_FAILED);
    }

    /** HTTP 成功只代表收到批次响应。ES 按请求顺序返回逐项回执，缺项也不能算成功。 */
    private void executeBulk(BulkRequest request, ErrorCode failure) {
        BulkResponse response;
        try {
            response = client.bulk(request);
        } catch (IOException | RuntimeException e) {
            log.warn("ES 批量操作异常，index={} code={} 异常类型={}",
                    properties.getChunkIndex(), failure.getCode(), e.getClass().getSimpleName());
            throw bulkFailure(failure, request, null);
        }
        List<BulkOperation> operations = request.operations();
        if (response.items().size() != operations.size()) {
            log.warn("ES 批量操作回执数不符，index={} code={} 请求数={} 回执数={}",
                    properties.getChunkIndex(), failure.getCode(), operations.size(), response.items().size());
            throw bulkFailure(failure, request, response);
        }
        for (int i = 0; i < operations.size(); i++) {
            BulkResponseItem item = response.items().get(i);
            if (!confirmed(operations.get(i), item)) {
                log.warn("ES 批量操作未确认，index={} code={} 序号={} status={} errorType={}",
                        properties.getChunkIndex(), failure.getCode(), i, item.status(),
                        item.error() == null ? null : item.error().type());
                throw bulkFailure(failure, request, response);
            }
        }
        if (response.errors()) {
            log.warn("ES 批量操作汇总报错，index={} code={}", properties.getChunkIndex(), failure.getCode());
            throw bulkFailure(failure, request, response);
        }
    }

    private static boolean confirmed(BulkOperation operation, BulkResponseItem item) {
        if (item.error() != null) {
            return false;
        }
        if (operation.isDelete()) {
            // 重试时同批中已删的切片会返回 404。索引不存在等 404 带 error，不能放行。
            return item.operationType() == OperationType.Delete && operation.delete().id().equals(item.id())
                    && ((item.status() == 200 && "deleted".equals(item.result()))
                    || (item.status() == 404 && "not_found".equals(item.result())));
        }
        return item.operationType() == OperationType.Index && operation.index().id().equals(item.id())
                && ((item.status() == 201 && "created".equals(item.result()))
                || (item.status() == 200 && "updated".equals(item.result())));
    }

    /** 回执丢失时写入结果未知。只从本次请求取 ID，跳过能明确确认被拒绝的写入。 */
    private static BizException bulkFailure(ErrorCode failure, BulkRequest request, BulkResponse response) {
        if (failure != ErrorCode.CHUNK_INDEX_WRITE_FAILED) {
            return new BizException(failure);
        }
        List<String> possibleWrites = new ArrayList<>();
        for (int i = 0; i < request.operations().size(); i++) {
            String id = request.operations().get(i).index().id();
            if (response != null && i < response.items().size()) {
                BulkResponseItem item = response.items().get(i);
                if (item.operationType() == OperationType.Index && id.equals(item.id()) && item.error() != null) {
                    continue;
                }
            }
            possibleWrites.add(id);
        }
        return new IndexWriteException(possibleWrites);
    }

    /** 已写入或结果未知的切片 ID 仅供入库层补偿，不进入任务失败文案。 */
    public static final class IndexWriteException extends BizException {
        private final List<String> possibleWrites;

        private IndexWriteException(List<String> possibleWrites) {
            super(ErrorCode.CHUNK_INDEX_WRITE_FAILED);
            this.possibleWrites = List.copyOf(possibleWrites);
        }

        public List<String> possibleWrites() {
            return possibleWrites;
        }
    }

    /** 删除 chunk（删除补偿顺序：先删 ES → 再删向量 → 再删元数据） */
    public void deleteChunk(String chunkId) {
        try {
            client.delete(d -> d.index(properties.getChunkIndex()).id(chunkId));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("ES 删除失败：" + e.getMessage(), e);
        }
    }

    /** 删除文档和重新处理共用。任一项清理失败都要中止，保留向量、元数据和原件以供重试。 */
    public void deleteChunks(List<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        String index = properties.getChunkIndex();
        BulkRequest.Builder builder = new BulkRequest.Builder();
        for (String chunkId : chunkIds) {
            builder.operations(op -> op.delete(d -> d.index(index).id(chunkId)));
        }
        executeBulk(builder.build(), ErrorCode.CHUNK_INDEX_DELETE_FAILED);
    }

    /**
     * 关键词通道的查询形状（包内可见的纯函数，单测钉住召回范围）：
     * <pre>
     * bool:
     *   must:    multi_match(query, fields: ["title^2", "content"])
     *   mustNot: chunk_type = "title"      // 既有 ChunkRetrievalFilter，原样保留
     * </pre>
     *
     * <p>空查询返回 {@code match_none}：不构造一个空词项的 bool（那样会命中全库或报错），
     * 调用方拿到的是"这一路没有候选"。
     */
    static Query keywordQuery(String query) {
        if (query == null || query.isBlank()) {
            return Query.of(qb -> qb.matchNone(mn -> mn));
        }
        return Query.of(qb -> qb.bool(b -> b
                .must(m -> m.multiMatch(mm -> mm.query(query).fields("title^2", "content")))
                // 标题片不进召回（ChunkRetrievalFilter）：正文等于标题本身、语义已由正文片的
                // title 列携带，且会在 BM25 上挤占 Top-K（2026-10-03 实测 46% 的 Top1 是标题片）
                .mustNot(mn -> mn.term(t -> t.field("chunk_type")
                        .value(ChunkRetrievalFilter.excludedCode())))));
    }

    /**
     * BM25 关键词召回。ES 不可用/索引不存在时返回空列表（rag 侧退化为单路召回）。
     */
    public List<ChunkHit> searchChunks(String query, int topK) {
        try {
            var response = client.search(s -> s
                            .index(properties.getChunkIndex())
                            .size(topK)
                            .query(keywordQuery(query)),
                    ChunkDoc.class);
            List<ChunkHit> hits = new ArrayList<>();
            for (Hit<ChunkDoc> hit : response.hits().hits()) {
                ChunkDoc doc = hit.source();
                if (doc == null) {
                    continue;
                }
                hits.add(new ChunkHit(doc.chunkId(), doc.deptId(), doc.title(), doc.content(),
                        hit.score() == null ? 0d : hit.score()));
            }
            return hits;
        } catch (IOException | RuntimeException e) {
            log.warn("ES 召回失败，本次退化为单路召回：{}", e.getMessage());
            return List.of();
        }
    }

    /** ES chunk 文档（字段名与索引 mapping 对齐） */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChunkDoc(
            @JsonProperty("chunk_id") String chunkId,
            @JsonProperty("dept_id") String deptId,
            @JsonProperty("title") String title,
            @JsonProperty("content") String content,
            @JsonProperty("chunk_type") String chunkType) {
    }
}
