package com.guide.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.util.EsChunkUtil;
import com.guide.common.util.MinioUtil;
import com.guide.common.util.PgVectorUtil;
import com.guide.kb.entity.KbChunk;
import com.guide.kb.entity.KbDoc;
import com.guide.kb.entity.KbParentBlock;
import com.guide.kb.enums.DocFailType;
import com.guide.kb.enums.DocStatus;
import com.guide.kb.mapper.KbChunkMapper;
import com.guide.kb.mapper.KbDocMapper;
import com.guide.kb.mapper.KbParentBlockMapper;
import com.guide.kb.parse.DocFormat;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识文档服务（链路 B）：文档的**当前态**在这里（`kb_doc`，一个文档一行）；
 * 每一次运行在任务表（`ingest_task`，见 async 模块）。列表展示读前者，重试与排查读后者。
 *
 * <p>删除走**删除补偿**：先删 ES → 再删向量 → 再删元数据 → 再删 MinIO 文件。
 * 顺序不是仪式——反过来的话，删到一半失败就会留下「元数据没了、ES 还留着」，
 * 检索会命中已删内容而回填丢弃，表现为莫名其妙地少召回。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbDocService {

    /** 内建标记串：种子语料与历史内置容器都不是 MinIO 里的文件，不能去 MinIO 删 */
    private static final String SEED_PREFIX = "seed://";
    private static final String FEEDBACK_PREFIX = "feedback://";

    private final KbDocMapper kbDocMapper;
    private final KbChunkMapper kbChunkMapper;
    private final KbParentBlockMapper kbParentBlockMapper;
    private final DeptService deptService;
    private final EsChunkUtil esChunkUtil;
    private final PgVectorUtil pgVectorUtil;
    private final MinioUtil minioUtil;

    /**
     * 建文档：**先落 MinIO，再落库**。
     *
     * <p>对象键是 {@code kb/{docId}/{原始文件名}}——带上原文件名是为了两件事：
     * 分流按扩展名做（名字改错就走错解析器，代价是一条留痕可重试的失败记录），
     * 以及排查时一眼看得出这是哪份件。
     *
     * @param originalName 原始文件名（含扩展名）
     */
    public KbDoc create(String deptId, String title, String originalName,
                        InputStream content, long size, String contentType) {
        if (deptService.getById(deptId) == null) {
            throw new BizException(ErrorCode.DEPT_NOT_FOUND);
        }
        DocFormat format = DocFormat.fromFileName(originalName);
        if (format == null) {
            throw new BizException(ErrorCode.UPLOAD_FORMAT_UNSUPPORTED.getCode(), DocFormat.unsupportedMessage());
        }
        String docId = IdWorker.getIdStr();
        String objectKey = "kb/" + docId + "/" + DocFormat.baseName(originalName);
        minioUtil.upload(objectKey, content, size, contentType);

        KbDoc doc = new KbDoc();
        doc.setId(docId);
        doc.setDeptId(deptId);
        doc.setTitle(title == null || title.isBlank() ? DocFormat.baseName(originalName) : title.strip());
        doc.setFileUrl(objectKey);
        doc.setStatus(DocStatus.PARSING);
        kbDocMapper.insert(doc);
        log.info("文档已建：docId={} deptId={} title={} 格式={}", docId, deptId, doc.getTitle(), format.getExtension());
        return doc;
    }

    public KbDoc require(String docId) {
        KbDoc doc = docId == null ? null : kbDocMapper.selectById(docId);
        if (doc == null) {
            throw new BizException(ErrorCode.DOC_NOT_FOUND);
        }
        return doc;
    }

    /** 在调用者的事务内锁定文档。启动、写批次、终态和删除统一先锁文档，再锁任务。 */
    public KbDoc lock(String docId) {
        return kbDocMapper.selectOne(Wrappers.<KbDoc>lambdaQuery()
                .eq(KbDoc::getId, docId).last("FOR UPDATE"));
    }

    /** 文档是否还在（删除后为 false）：入库流水线写完前用它做防线①的校验 */
    public boolean exists(String docId) {
        return docId != null && kbDocMapper.selectById(docId) != null;
    }

    public IPage<KbDoc> page(String deptId, DocStatus status, String keyword, long pageNum, long pageSize) {
        return kbDocMapper.selectPage(new Page<>(pageNum, pageSize), Wrappers.<KbDoc>lambdaQuery()
                .eq(deptId != null && !deptId.isBlank(), KbDoc::getDeptId, deptId)
                .eq(status != null, KbDoc::getStatus, status)
                .like(keyword != null && !keyword.isBlank(), KbDoc::getTitle, keyword)
                .orderByDesc(KbDoc::getCreatedAt));
    }

    /**
     * 批量取「文档 id → 标题」（术语列表的「来源文档」列用）。
     *
     * <p>一次 {@code selectBatchIds} 而不是逐行 {@code require}：术语一页最多 100 行，
     * N+1 次查询只为显示一列标题不值得。{@code @TableLogic} 过滤掉已删除文档——
     * 调用方据此把「有 docId 但查不到标题」显示成「文档已删除」。
     */
    public Map<String, String> titlesByIds(Collection<String> docIds) {
        if (docIds == null || docIds.isEmpty()) {
            return Map.of();
        }
        return kbDocMapper.selectBatchIds(docIds).stream()
                .collect(Collectors.toMap(KbDoc::getId, KbDoc::getTitle, (a, b) -> a));
    }

    /** 该文档的切片（管理端「查看切片」）：按 seq 排，正文以 MySQL 为准 */
    public List<KbChunk> listChunks(String docId) {
        return kbChunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, docId)
                .orderByAsc(KbChunk::getSeq));
    }

    /** 该文档的切片**页**（管理端「查看切片」分页用）：内容按需取，不在一次响应里把全篇正文捞回来 */
    public IPage<KbChunk> pageChunks(String docId, long pageNum, long pageSize) {
        return kbChunkMapper.selectPage(new Page<>(pageNum, pageSize), Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, docId)
                .orderByAsc(KbChunk::getSeq));
    }

    /** 该文档的父块**页**（管理端「查看切片 · 按父块分组」分页用） */
    public IPage<KbParentBlock> pageParentBlocks(String docId, long pageNum, long pageSize) {
        return kbParentBlockMapper.selectPage(new Page<>(pageNum, pageSize), Wrappers.<KbParentBlock>lambdaQuery()
                .eq(KbParentBlock::getDocId, docId)
                .orderByAsc(KbParentBlock::getSeq));
    }

    /** 批量取指定父块集合下的全量子块（按 seq 升序） */
    public List<KbChunk> listChunksByParentIds(String docId, Collection<String> parentIds) {
        if (parentIds == null || parentIds.isEmpty()) {
            return List.of();
        }
        return kbChunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, docId)
                .in(KbChunk::getParentId, parentIds)
                .orderByAsc(KbChunk::getSeq));
    }

    /** 查单个切片（校验归属 docId，不存在抛 DOC_NOT_FOUND） */
    public KbChunk requireChunk(String docId, String chunkId) {
        KbChunk chunk = kbChunkMapper.selectOne(Wrappers.<KbChunk>lambdaQuery()
                .eq(KbChunk::getDocId, docId)
                .eq(KbChunk::getId, chunkId));
        if (chunk == null) {
            throw new BizException(ErrorCode.DOC_NOT_FOUND.getCode(), "切片不存在");
        }
        return chunk;
    }

    /** 查单个父块（校验归属 docId） */
    public KbParentBlock getParentBlock(String docId, String parentId) {
        if (parentId == null || parentId.isBlank()) {
            return null;
        }
        return kbParentBlockMapper.selectOne(Wrappers.<KbParentBlock>lambdaQuery()
                .eq(KbParentBlock::getDocId, docId)
                .eq(KbParentBlock::getId, parentId));
    }

    /** 统计文档父块总数 */
    public long countParentBlocks(String docId) {
        return kbParentBlockMapper.selectCount(Wrappers.<KbParentBlock>lambdaQuery()
                .eq(KbParentBlock::getDocId, docId));
    }

    /** 批量取「父块 id → 父块序号」（管理端平铺视图展示所属父块号用） */
    public Map<String, Integer> mapParentSeqByIds(Collection<String> parentIds) {
        if (parentIds == null || parentIds.isEmpty()) {
            return Map.of();
        }
        return kbParentBlockMapper.selectBatchIds(parentIds).stream()
                .collect(Collectors.toMap(KbParentBlock::getId, KbParentBlock::getSeq, (a, b) -> a));
    }

    /**
     * 该文档全部切片的**瘦投影**（只有 id 与类型，按 seq 排）。
     *
     * <p>给「本标题下第几块」那条推导用：节会**跨页**，所以推导必须看全篇，不能只看当前页；
     * 但它只需要 id 与 chunk_type 两个字段——正文照旧只按页取，两边的顺序都由 seq 保证、按 id 对齐。
     */
    public List<KbChunk> listChunkSkeleton(String docId) {
        return kbChunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                .select(KbChunk::getId, KbChunk::getChunkType)
                .eq(KbChunk::getDocId, docId)
                .orderByAsc(KbChunk::getSeq));
    }

    /** 每个科室的文档数（上传表单的科室选项要显示"这个科室下有几份"） */
    public Map<String, Long> countByDept() {
        return kbDocMapper.selectList(Wrappers.<KbDoc>lambdaQuery()
                        .select(KbDoc::getDeptId))
                .stream()
                .collect(Collectors.groupingBy(KbDoc::getDeptId, Collectors.counting()));
    }

    /** 仅已完成的文档可供推荐。后台切片统计仍含处理中或失败后保留的切片。 */
    public Set<String> deptIdsWithCompletedChunks() {
        return kbDocMapper.deptIdsWithChunks(DocStatus.DONE.getCode());
    }

    /**
     * 每个科室的**切片数**（科室蓝本 tab 的「切片数」列）。
     *
     * <p>切片表上只有 {@code doc_id}（科室归属在文档上，见数据库设计 §3），所以先取
     * "文档 → 科室"再按文档聚合切片数。聚合走 SQL 的 group by，只回"每份文档几片"，
     * 不把切片行拉回内存——知识库上量后这条路径是列表页每次加载都要走的。
     */
    public Map<String, Long> countChunksByDept() {
        Map<String, String> docDept = kbDocMapper.selectList(Wrappers.<KbDoc>lambdaQuery()
                        .select(KbDoc::getId, KbDoc::getDeptId))
                .stream()
                .collect(Collectors.toMap(KbDoc::getId, KbDoc::getDeptId, (a, b) -> a));
        Map<String, Long> result = new HashMap<>();
        for (Map<String, Object> row : kbChunkMapper.selectMaps(new QueryWrapper<KbChunk>()
                .select("doc_id", "count(*) AS cnt")
                .groupBy("doc_id"))) {
            String deptId = docDept.get(String.valueOf(row.get("doc_id")));
            if (deptId == null) {
                // 文档已删、切片还没收走（删除补偿失败的那种残留）：不计入任何科室
                continue;
            }
            long count = ((Number) row.get("cnt")).longValue();
            result.merge(deptId, count, Long::sum);
        }
        return result;
    }

    // ---------- 状态机 ----------

    /** 进度和错误属于某一次运行，重试时必须显式清空上一轮的值。 */
    public void markParsing(String docId) {
        writeState(docId, DocStatus.PARSING, null);
    }

    public void markDone(String docId, int chunkTotal) {
        writeState(docId, DocStatus.DONE, chunkTotal);
    }

    private void writeState(String docId, DocStatus status, Integer chunks) {
        kbDocMapper.update(null, Wrappers.<KbDoc>lambdaUpdate()
                .set(KbDoc::getStatus, status)
                .set(KbDoc::getFailReason, null)
                .set(KbDoc::getFailType, null)
                .set(KbDoc::getChunkTotal, chunks)
                .set(KbDoc::getChunkDone, chunks)
                .eq(KbDoc::getId, docId));
    }

    public void markFailed(String docId, String reason, DocFailType failType) {
        kbDocMapper.update(null, Wrappers.<KbDoc>lambdaUpdate()
                .set(KbDoc::getStatus, DocStatus.FAILED)
                .set(KbDoc::getFailReason, reason)
                .set(KbDoc::getFailType, failType)
                .eq(KbDoc::getId, docId));
    }

    public void markChunkProgress(String docId, int total, int done) {
        kbDocMapper.update(null, Wrappers.<KbDoc>lambdaUpdate()
                .set(KbDoc::getChunkTotal, total)
                .set(KbDoc::getChunkDone, done)
                .eq(KbDoc::getId, docId));
    }

    /** 与切片批次相同，写父块前须在本事务内确认任务仍有写入资格。 */
    @Transactional
    public void saveParentBlocks(List<KbParentBlock> parents, Runnable lockForWrite) {
        lockForWrite.run();
        parents.forEach(kbParentBlockMapper::insert);
    }

    // ---------- 删除与重新处理 ----------

    /**
     * 外层已锁住文档。在同一连接的保存点内终止运行中任务、清理切片和原件。
     * 失败时撤销「文档已删除」和元数据变更，留给外层记录真实的中止原因。
     * ES、pgvector 和 MinIO 不参与 MySQL 回滚，后续按原有顺序幂等重试。
     */
    @Transactional(propagation = Propagation.NESTED, rollbackFor = Exception.class)
    public void delete(String docId, Runnable terminateRunning) {
        KbDoc doc = require(docId);
        terminateRunning.run();
        deleteChunks(docId);
        if (isMinioObject(doc.getFileUrl())) {
            minioUtil.remove(doc.getFileUrl());
        }
        minioUtil.removePrefix(imagePrefix(docId));
        kbDocMapper.deleteById(docId);
        log.info("文档已删除：docId={} title={}", docId, doc.getTitle());
    }

    /**
     * 只删切片（重新入库的「先删旧再重建」用）：ES → 向量 → MySQL 元数据。
     *
     * <p>**先删旧再重建**是明确的取舍：失败时这份文档的内容会缺席，直到人工再点一次。
     * 不要顺手加"失败回滚到旧切片"——那要先写新再删旧，而两份产物在同一张表里
     * 只能靠 id 区分，回滚路径本身就成了新的故障源。
     */
    public void deleteChunks(String docId) {
        List<String> chunkIds = kbChunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                        .eq(KbChunk::getDocId, docId))
                .stream().map(KbChunk::getId).toList();
        if (!chunkIds.isEmpty()) {
            esChunkUtil.deleteChunks(chunkIds);
            pgVectorUtil.deleteChunkVectorsByDoc(docId);
            kbChunkMapper.delete(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getDocId, docId));
        }
        // 即使 chunkIds 为空（如写入切片前异常中止），仍清理已落库的父块，防止孤儿父块残留
        int removedParents = kbParentBlockMapper.delete(Wrappers.<KbParentBlock>lambdaQuery()
                .eq(KbParentBlock::getDocId, docId));
        if (!chunkIds.isEmpty() || removedParents > 0) {
            log.info("旧切片已清理：docId={} 切片 {} 条 父块 {} 条", docId, chunkIds.size(), removedParents);
        }
        int removedImages = minioUtil.removePrefix(imagePrefix(docId));
        if (removedImages > 0) {
            log.info("旧派生图片已清理：docId={} {} 张", docId, removedImages);
        }
    }

    private String imagePrefix(String docId) {
        return "kb/" + docId + "/images/";
    }

    /** 读取文档派生的图片流（调用方负责关闭）；仅允许安全文件名，防路径穿越 */
    public InputStream openImage(String docId, String fileName) {
        require(docId);
        if (fileName == null || !fileName.matches("^[a-zA-Z0-9._-]+\\.(png|jpg|jpeg|gif|webp)$")) {
            throw new BizException(ErrorCode.PARAM_INVALID, "非法图片文件名");
        }
        return minioUtil.download(imagePrefix(docId) + fileName);
    }

    /** 该文档有没有原文件可重跑（回流容器与种子语料没有） */
    public boolean hasSourceFile(KbDoc doc) {
        String url = doc.getFileUrl();
        return isMinioObject(url);
    }

    private boolean isMinioObject(String fileUrl) {
        return fileUrl != null && !fileUrl.isBlank()
                && !fileUrl.startsWith(SEED_PREFIX) && !fileUrl.startsWith(FEEDBACK_PREFIX);
    }
}
