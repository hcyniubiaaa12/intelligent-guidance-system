package com.guide.kb.service;

import com.guide.common.util.EsChunkUtil;
import com.guide.common.util.PgVectorUtil;
import com.guide.kb.dto.ChunkInput;
import com.guide.kb.entity.KbChunk;
import com.guide.kb.mapper.KbChunkMapper;
import com.guide.llm.client.EmbeddingModel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * chunk 入库服务：kb 是**唯一**写向量库与 ES chunk 索引的入口（上传流水线 + 种子语料）。
 *
 * <p>写入边界：MySQL 事实 + pgvector 向量（含正文副本）+ ES 全文，**同一方法内顺序写入，
 * 不是同一事务**——MySQL 在事务里，pgvector 走独立连接、ES 走 HTTP，两者都吃不到事务。
 * 本批失败时 MySQL 事务回滚，按本批新生成的 ID 回删可能已经写入的 ES 副本和已写向量。
 * 删文档时的补偿顺序则是 先删 ES → 再删向量 → 再删元数据（见 {@link #deleteChunk}）。
 *
 * <p>写进 pgvector 的 title / content 是 MySQL 切片的**副本，只作人工排查用**——检索不读它们。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChunkIndexService {

    private final KbChunkMapper chunkMapper;
    private final EmbeddingModel embeddingModel;
    private final PgVectorUtil pgVectorUtil;
    private final EsChunkUtil esChunkUtil;

    /**
     * 批量入库：向量化一次批调（摊薄成本），再逐条写 MySQL + pgvector + ES。
     *
     * @param docId  所属文档 id
     * @param deptId 所属科室 id（向量召回过滤与推荐校验用）
     */
    @Transactional(rollbackFor = Exception.class)
    public List<KbChunk> indexChunks(String docId, String deptId, List<ChunkInput> inputs) {
        return indexChunks(docId, deptId, inputs, () -> {});
    }

    /** 先完成耗时的向量化，随后在本批事务内确认任务仍有效，锁定到三处写完。 */
    @Transactional(rollbackFor = Exception.class)
    public List<KbChunk> indexChunks(String docId, String deptId, List<ChunkInput> inputs, Runnable lockForWrite) {
        if (inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        List<String> texts = inputs.stream().map(this::embeddingText).toList();
        List<float[]> vectors = embeddingModel.embedBatch(texts);
        if (vectors.size() != inputs.size()) {
            throw new IllegalStateException("向量条数与切片数不一致：" + vectors.size() + "/" + inputs.size());
        }

        lockForWrite.run();
        List<KbChunk> saved = new ArrayList<>(inputs.size());
        List<EsChunkUtil.ChunkDoc> docs = new ArrayList<>(inputs.size());
        List<String> writtenVectorIds = new ArrayList<>(inputs.size());
        try {
            for (int i = 0; i < inputs.size(); i++) {
                ChunkInput input = inputs.get(i);
                KbChunk chunk = new KbChunk();
                chunk.setDocId(docId);
                chunk.setParentId(input.parentId());
                chunk.setTitle(input.title());
                chunk.setContent(input.content());
                chunk.setSeq(input.seq());
                chunk.setChunkType(input.type());
                chunkMapper.insert(chunk);

                pgVectorUtil.upsertChunkVector(new PgVectorUtil.ChunkVector(
                        chunk.getId(), deptId, docId, input.title(), input.content(), input.type(), vectors.get(i)));
                writtenVectorIds.add(chunk.getId());

                docs.add(new EsChunkUtil.ChunkDoc(chunk.getId(), deptId, input.title(), input.content(),
                        input.type().getCode()));
                saved.add(chunk);
            }
            esChunkUtil.indexChunks(docs);
        } catch (RuntimeException e) {
            if (e instanceof EsChunkUtil.IndexWriteException failed) {
                compensateIndexedChunks(failed.possibleWrites());
            }
            compensateWrittenVectors(writtenVectorIds);
            throw e;
        }
        log.info("chunk 入库完成：docId={} deptId={} 条数={}", docId, deptId, saved.size());
        return saved;
    }

    /** 仅清理本批新 ID。清理出错时继续补偿向量，并让原始写入异常触发 MySQL 回滚。 */
    private void compensateIndexedChunks(List<String> ids) {
        if (ids.isEmpty()) {
            return;
        }
        try {
            esChunkUtil.deleteChunks(ids);
        } catch (RuntimeException e) {
            log.error("写时补偿失败，ES 副本待核对：chunkIds={}", ids, e);
        }
    }

    private void compensateWrittenVectors(List<String> writtenVectorIds) {
        if (writtenVectorIds.isEmpty()) {
            return;
        }
        try {
            int removed = pgVectorUtil.deleteChunkVectors(writtenVectorIds);
            log.warn("chunk 入库失败，已回删本次写入的向量：{} 条", removed);
        } catch (RuntimeException e) {
            log.error("写时补偿失败，向量残留待人工清理：chunkIds={}", writtenVectorIds, e);
        }
    }

    /** 删除补偿：先删 ES → 再删向量 → 再删元数据（顺序保证一致性收敛） */
    @Transactional(rollbackFor = Exception.class)
    public void deleteChunk(String chunkId) {
        esChunkUtil.deleteChunk(chunkId);
        pgVectorUtil.deleteChunkVector(chunkId);
        chunkMapper.deleteById(chunkId);
    }

    /**
     * 向量化文本：标题 + 正文（标题也在语义里，提升召回质量）。
     *
     * <p>**标题片不重复拼**（2026-09-30）：标题片的 content 就是标题本身，再拼一遍会得到
     * 「标题。标题」，白占 token 还稀释了语义。
     */
    private String embeddingText(ChunkInput input) {
        String title = input.title() == null ? "" : input.title();
        String content = input.content() == null ? "" : input.content();
        if (title.isEmpty() || content.startsWith(title)) {
            return content;
        }
        return title + "。" + content;
    }
}
