package com.guide.admin.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.guide.admin.dto.KbAdminDTO;
import com.guide.async.entity.IngestTask;
import com.guide.async.service.IngestPipeline;
import com.guide.async.service.IngestTaskService;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.model.LayoutBlock;
import com.guide.kb.entity.Dept;
import com.guide.kb.entity.KbChunk;
import com.guide.kb.entity.KbDoc;
import com.guide.kb.entity.KbParentBlock;
import com.guide.kb.enums.DocFailType;
import com.guide.kb.enums.DocStatus;
import com.guide.kb.service.DeptService;
import com.guide.kb.service.KbDocService;
import com.guide.kb.support.ChunkMetadataHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 知识库管理端编排（链路 B）：把 kb（文档与切片）与 async（任务表与流水线）拼成管理端要看的形状。
 *
 * <p>编排放在 admin 是本项目的既定分工：**admin 是启动器、只做编排**，
 * 业务规则各归其模块——"一个文档一个科室"归 kb、"同一文档同时最多一个 running 任务"归 async。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbAdminService {

    /** 单次列表最多返回多少行，防止前端传个大数把库拖垮 */
    private static final int MAX_PAGE_SIZE = 100;

    private final KbDocService kbDocService;
    private final DeptService deptService;
    private final IngestPipeline ingestPipeline;
    private final IngestTaskService ingestTaskService;
    private final TransactionOperations transactions;

    /**
     * 上传并开始入库。**同步落 MinIO 与建文档，异步入库**——上传接口不能等解析完才返回。
     */
    public KbAdminDTO.IngestVO upload(MultipartFile file, String deptId, String title) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.UPLOAD_EMPTY_FILE);
        }
        String originalName = file.getOriginalFilename();
        KbDoc doc;
        try {
            doc = kbDocService.create(deptId, title, originalName,
                    file.getInputStream(), file.getSize(), file.getContentType());
        } catch (IOException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "读取上传文件失败");
        }
        String taskId = ingestPipeline.start(doc.getId());
        KbAdminDTO.IngestVO vo = new KbAdminDTO.IngestVO();
        vo.setDocId(doc.getId());
        vo.setTaskId(taskId);
        return vo;
    }

    /**
     * 重新入库（reprocess）：**先删旧切片再重建**，用 MinIO 里的原文件。
     *
     * <p>两条硬语义（见链路 B「重新入库」语义）：① 没有"替换文件"这个操作——要换内容就删掉
     * 这份文档重新上传；② 先删旧再重建，所以**失败时这份文档的内容会缺席**，直到人工再点一次。
     * 这是明知的取舍，不要顺手加"失败回滚到旧切片"。
     */
    public KbAdminDTO.IngestVO reprocess(String docId) {
        String taskId = ingestPipeline.reprocess(docId);
        log.info("重新入库已提交：docId={} taskId={}", docId, taskId);
        KbAdminDTO.IngestVO vo = new KbAdminDTO.IngestVO();
        vo.setDocId(docId);
        vo.setTaskId(taskId);
        return vo;
    }

    /**
     * 删除文档：**先终止在飞的任务，再走删除补偿**。
     *
     * <p>顺序不能反：终止任务覆盖"还在轮询中"的（省下一次白付的解析费），
     * 删除补偿覆盖"已写入的东西"。反过来则可能在删完数据后，被一个刚跑完的解析任务
     * 把切片又写回来。
     */
    public void delete(String docId) {
        RuntimeException failure = transactions.execute(status -> {
            KbDoc doc = kbDocService.lock(docId);
            if (doc == null) {
                throw new BizException(ErrorCode.DOC_NOT_FOUND);
            }
            try {
                kbDocService.delete(docId, () -> ingestTaskService.terminateRunning(docId, "文档已删除"));
            } catch (RuntimeException e) {
                // 删除已回滚到保存点，外层仍持有文档锁。部分 ES 删除无法回滚，不能让原任务继续报成功。
                String reason = "删除文档时清理失败，入库已中止，请重试删除或重新处理";
                if (ingestTaskService.terminateRunning(docId, reason) == 0) {
                    throw e; // 没有被打断的任务，保留原有终态。
                }
                kbDocService.markFailed(docId, reason, DocFailType.RETRYABLE);
                return e;
            }
            return null;
        });
        // 失败终态提交后再向客户端返回原始错误码。
        if (failure != null) {
            throw failure;
        }
    }

    /** 读取文档派生图片流（调用方负责关闭） */
    public java.io.InputStream openImage(String docId, String fileName) {
        return kbDocService.openImage(docId, fileName);
    }

    /** 文档分页（含最近一次运行的阶段与真实进度量） */
    public KbAdminDTO.PageVO<KbAdminDTO.DocVO> page(String deptId, String status, String keyword,
                                                    long pageNum, long pageSize) {
        IPage<KbDoc> page = kbDocService.page(deptId, parseStatus(status), keyword,
                Math.max(1, pageNum), clamp(pageSize));
        List<KbDoc> docs = page.getRecords();
        Map<String, String> deptNames = deptNames();
        Map<String, IngestTask> tasks = latestTasks(docs);

        List<KbAdminDTO.DocVO> records = new ArrayList<>(docs.size());
        for (KbDoc doc : docs) {
            records.add(toVO(doc, deptNames.get(doc.getDeptId()), tasks.get(doc.getId())));
        }
        return pageVO(page.getTotal(), records);
    }

    /** 单次运行的状态（前端上传后按 taskId 轮询进度） */
    public KbAdminDTO.TaskVO task(String taskId) {
        return toTaskVO(ingestTaskService.require(taskId));
    }

    /**
     * 查看切片（**分页**）：切片正文的事实源在 MySQL，pgvector 里那份只是排查用的副本。
     *
     * <p>顺带算出「本标题下第几块」（{@code noInSection}）——**派生数据，不落库**（2026-10-01 定案）：
     * {@code seq} 已经给出文档内位置、{@code chunk_type} 已经标出标题边界，一趟扫就有的东西，
     * 不值得为它加一列、再往 pgvector 同步一份、再回填全部存量文档。
     *
     * <p>两条计数口径都是定过的：**遇到新的标题片就重新计数**（节是**位置**不是**文字**——
     * 两处都叫「注意事项」的标题是两个节，按 title 文字分组会把它们并成一个计数器）；
     * **只统计 text 片**（标题片就是节名本身、表格片是整块语义单元，都不占号）。
     * 文档开头那批没有前置标题片的正文自成一段，同样从 1 起。
     *
     * <p><b>分页与推导的关系</b>（2026-10-14 加）：推导吃的是**全篇的瘦投影**（只有 id 与类型），
     * **不是当前页**——节会跨页，只看这一页会把"从上一页开始的那一节"重新数成第 1 块。
     * 正文则按页取。规则只有下面这一处实现，**不复制到 SQL**（那是第二份事实）。
     */
    public KbAdminDTO.PageVO<KbAdminDTO.ChunkVO> chunks(String docId, long pageNum, long pageSize) {
        kbDocService.require(docId);

        Map<String, Integer> noInSection = new HashMap<>();
        Map<String, Integer> sectionTotal = new HashMap<>();
        numberWithinSections(kbDocService.listChunkSkeleton(docId), noInSection, sectionTotal);

        IPage<KbChunk> page = kbDocService.pageChunks(docId, Math.max(1, pageNum), clamp(pageSize));
        List<String> parentIds = page.getRecords().stream()
                .map(KbChunk::getParentId)
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        Map<String, Integer> parentSeqs = parentIds.isEmpty()
                ? Map.of() : kbDocService.mapParentSeqByIds(parentIds);
        List<KbAdminDTO.ChunkVO> records = new ArrayList<>(page.getRecords().size());
        for (KbChunk chunk : page.getRecords()) {
            records.add(toChunkVO(chunk, noInSection, sectionTotal, parentSeqs));
        }
        return pageVO(page.getTotal(), records);
    }

    /**
     * 按父块分页查看切片（管理端「按父块分组」视图）：避免子块分页把同一个父块撕裂到两页。
     * 老文档无父块时返回 {@code total = 0}，前端据此自动回落纯平铺模式。
     */
    public KbAdminDTO.PageVO<KbAdminDTO.ParentBlockVO> parentBlocks(String docId, long pageNum, long pageSize) {
        kbDocService.require(docId);

        IPage<KbParentBlock> page = kbDocService.pageParentBlocks(docId, Math.max(1, pageNum), clamp(pageSize));
        List<KbParentBlock> parents = page.getRecords();
        if (parents.isEmpty()) {
            return pageVO(page.getTotal(), List.of());
        }

        Map<String, Integer> noInSection = new HashMap<>();
        Map<String, Integer> sectionTotal = new HashMap<>();
        numberWithinSections(kbDocService.listChunkSkeleton(docId), noInSection, sectionTotal);

        List<String> parentIds = parents.stream().map(KbParentBlock::getId).toList();
        Map<String, Integer> parentSeqs = parents.stream()
                .collect(Collectors.toMap(KbParentBlock::getId, KbParentBlock::getSeq, (a, b) -> a));
        Map<String, List<KbAdminDTO.ChunkVO>> childrenByParent = new HashMap<>();
        for (KbChunk child : kbDocService.listChunksByParentIds(docId, parentIds)) {
            if (child.getParentId() == null) {
                continue;
            }
            childrenByParent.computeIfAbsent(child.getParentId(), k -> new ArrayList<>())
                    .add(toChunkVO(child, noInSection, sectionTotal, parentSeqs));
        }

        List<KbAdminDTO.ParentBlockVO> records = new ArrayList<>(parents.size());
        for (KbParentBlock parent : parents) {
            records.add(toParentVO(parent, childrenByParent.getOrDefault(parent.getId(), List.of())));
        }
        return pageVO(page.getTotal(), records);
    }

    /** 切块详情（三段式：当前子块 + 所属父块上下文 + 同父子块关系轨） */
    public KbAdminDTO.ChunkDetailVO chunkDetail(String docId, String chunkId) {
        kbDocService.require(docId);
        KbChunk chunk = kbDocService.requireChunk(docId, chunkId);

        Map<String, Integer> noInSection = new HashMap<>();
        Map<String, Integer> sectionTotal = new HashMap<>();
        numberWithinSections(kbDocService.listChunkSkeleton(docId), noInSection, sectionTotal);

        String parentId = chunk.getParentId();
        KbParentBlock parent = kbDocService.getParentBlock(docId, parentId);
        Map<String, Integer> parentSeqs = parent == null ? Map.of() : Map.of(parent.getId(), parent.getSeq());

        List<KbAdminDTO.ChunkVO> siblings = List.of();
        KbAdminDTO.ParentBlockVO parentVO = null;
        if (parent != null) {
            siblings = kbDocService.listChunksByParentIds(docId, List.of(parent.getId())).stream()
                    .map(c -> toChunkVO(c, noInSection, sectionTotal, parentSeqs))
                    .toList();
            parentVO = toParentVO(parent, siblings);
        }

        KbAdminDTO.ChunkDetailVO detail = new KbAdminDTO.ChunkDetailVO();
        detail.setChunk(toChunkVO(chunk, noInSection, sectionTotal, parentSeqs));
        detail.setParentBlock(parentVO);
        detail.setSiblingChunks(siblings);
        return detail;
    }

    /** 文档全篇切块统计（供切片抽屉顶部统计条展示） */
    public KbAdminDTO.ChunkStatsVO chunkStats(String docId) {
        kbDocService.require(docId);
        List<KbChunk> all = kbDocService.listChunks(docId);
        KbAdminDTO.ChunkStatsVO stats = new KbAdminDTO.ChunkStatsVO();
        stats.setParentCount(kbDocService.countParentBlocks(docId));
        stats.setChunkCount(all.size());
        long titleCount = 0;
        long tableCount = 0;
        long mediaCount = 0;
        long totalChars = 0;
        long totalTokens = 0;
        for (KbChunk c : all) {
            LayoutBlock.BlockType t = c.getChunkType();
            if (t == LayoutBlock.BlockType.TITLE) {
                titleCount++;
            } else if (t == LayoutBlock.BlockType.TABLE) {
                tableCount++;
            } else if (t == LayoutBlock.BlockType.FIGURE || t == LayoutBlock.BlockType.IMAGE) {
                mediaCount++;
            }
            if (t != LayoutBlock.BlockType.TITLE) {
                totalChars += ChunkMetadataHelper.charCount(c.getContent());
                totalTokens += ChunkMetadataHelper.estimateTokens(c.getContent());
            }
        }
        stats.setTitleCount(titleCount);
        stats.setTableCount(tableCount);
        stats.setMediaCount(mediaCount);
        stats.setTotalChars(totalChars);
        stats.setTotalTokens(totalTokens);
        return stats;
    }

    private KbAdminDTO.ParentBlockVO toParentVO(KbParentBlock parent, List<KbAdminDTO.ChunkVO> children) {
        KbAdminDTO.ParentBlockVO vo = new KbAdminDTO.ParentBlockVO();
        vo.setId(parent.getId());
        vo.setSeq(parent.getSeq());
        vo.setTitle(parent.getTitle());
        vo.setContent(parent.getContent());
        vo.setChildCount(parent.getChildCount());
        vo.setCharCount(ChunkMetadataHelper.charCount(parent.getContent()));
        vo.setTokenCount(ChunkMetadataHelper.estimateTokens(parent.getContent()));
        if (!children.isEmpty()) {
            Integer first = children.get(0).getSeq();
            Integer last = children.get(children.size() - 1).getSeq();
            vo.setStartSeq(first);
            vo.setEndSeq(last);
        }
        vo.setChildren(children);
        return vo;
    }

    private KbAdminDTO.ChunkVO toChunkVO(KbChunk chunk,
                                         Map<String, Integer> noInSection,
                                         Map<String, Integer> sectionTotal,
                                         Map<String, Integer> parentSeqs) {
        KbAdminDTO.ChunkVO vo = new KbAdminDTO.ChunkVO();
        vo.setId(chunk.getId());
        vo.setTitle(chunk.getTitle());
        vo.setContent(chunk.getContent());
        vo.setSeq(chunk.getSeq());
        vo.setChunkType(chunk.getChunkType() == null ? null : chunk.getChunkType().getCode());
        vo.setNoInSection(noInSection.get(chunk.getId()));
        vo.setSectionTotal(sectionTotal.get(chunk.getId()));
        vo.setParentId(chunk.getParentId());
        vo.setParentSeq(chunk.getParentId() == null ? null : parentSeqs.get(chunk.getParentId()));
        vo.setCharCount(ChunkMetadataHelper.charCount(chunk.getContent()));
        vo.setTokenCount(ChunkMetadataHelper.estimateTokens(chunk.getContent()));
        return vo;
    }

    /**
     * 「一节 = 一个标题片 + 它之后的块，到下一个标题片为止」——**推导只此一处**（口径见 {@link #chunks}）。
     *
     * <p>入参是**全篇**的瘦投影：节可能跨页，分页只影响"这一响应带哪些片"，不影响编号。
     */
    private void numberWithinSections(List<KbChunk> chunks, Map<String, Integer> noInSection,
                                      Map<String, Integer> sectionTotal) {
        int start = 0;
        while (start < chunks.size()) {
            int end = start + 1;
            while (end < chunks.size() && chunks.get(end).getChunkType() != LayoutBlock.BlockType.TITLE) {
                end++;
            }
            List<KbChunk> texts = chunks.subList(start, end).stream()
                    .filter(chunk -> chunk.getChunkType() == LayoutBlock.BlockType.TEXT)
                    .toList();
            for (int i = 0; i < texts.size(); i++) {
                noInSection.put(texts.get(i).getId(), i + 1);
                sectionTotal.put(texts.get(i).getId(), texts.size());
            }
            start = end;
        }
    }

    /** 科室蓝本（科室 tab 与上传表单共用一份数据；含停用科室——停用只在导诊入口生效） */
    public List<KbAdminDTO.DeptVO> depts() {
        Map<String, Long> docCounts = kbDocService.countByDept();
        Map<String, Long> chunkCounts = kbDocService.countChunksByDept();
        List<KbAdminDTO.DeptVO> options = new ArrayList<>();
        for (Dept dept : deptService.listAll()) {
            KbAdminDTO.DeptVO vo = new KbAdminDTO.DeptVO();
            vo.setId(dept.getId());
            vo.setName(dept.getName());
            vo.setLocation(dept.getLocation());
            vo.setIntro(dept.getIntro());
            vo.setEnabled(dept.getEnabled());
            vo.setDocCount(docCounts.getOrDefault(dept.getId(), 0L));
            vo.setChunkCount(chunkCounts.getOrDefault(dept.getId(), 0L));
            options.add(vo);
        }
        return options;
    }

    /** 编辑科室蓝本（改名 / 位置 / 简介 / 启停）：规则归 kb（含科室名唯一性），这里只做入参兜底 */
    public void updateDept(String deptId, KbAdminDTO.DeptUpdateReq req) {
        deptService.update(deptId, req.getName(), req.getLocation(), req.getIntro(),
                !Boolean.FALSE.equals(req.getEnabled()));
    }

    /** 新增科室蓝本（此前只有编辑）：规则同编辑归 kb，缺省启用 */
    public void createDept(KbAdminDTO.DeptUpdateReq req) {
        deptService.create(req.getName(), req.getLocation(), req.getIntro(),
                !Boolean.FALSE.equals(req.getEnabled()));
    }

    // ---------- 内部 ----------

    private <T> KbAdminDTO.PageVO<T> pageVO(long total, List<T> records) {
        KbAdminDTO.PageVO<T> vo = new KbAdminDTO.PageVO<>();
        vo.setTotal(total);
        vo.setRecords(records);
        return vo;
    }

    private long clamp(long pageSize) {
        return Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize));
    }

    private Map<String, IngestTask> latestTasks(List<KbDoc> docs) {
        if (docs.isEmpty()) {
            return Map.of();
        }
        List<String> docIds = docs.stream().map(KbDoc::getId).toList();
        return ingestTaskService.listByDocs(docIds).stream()
                .collect(Collectors.toMap(IngestTask::getDocId, Function.identity(),
                        // 列表按创建时间倒序，保留第一条即"最近一次"（失败原因看的就是它）
                        (first, second) -> first));
    }

    private Map<String, String> deptNames() {
        return deptService.listAll().stream()
                .collect(Collectors.toMap(Dept::getId, Dept::getName, (a, b) -> a, HashMap::new));
    }

    private KbAdminDTO.DocVO toVO(KbDoc doc, String deptName, IngestTask task) {
        KbAdminDTO.DocVO vo = new KbAdminDTO.DocVO();
        vo.setId(doc.getId());
        vo.setTitle(doc.getTitle());
        vo.setDeptId(doc.getDeptId());
        vo.setDeptName(deptName);
        vo.setStatus(doc.getStatus() == null ? null : doc.getStatus().getCode());
        vo.setFailReason(doc.getFailReason());
        vo.setFailType(doc.getFailType() == null ? null : doc.getFailType().getCode());
        vo.setReprocessable(kbDocService.hasSourceFile(doc));
        vo.setChunkTotal(doc.getChunkTotal());
        vo.setChunkDone(doc.getChunkDone());
        vo.setCreatedAt(doc.getCreatedAt());
        vo.setTask(toTaskVO(task));
        return vo;
    }

    private KbAdminDTO.TaskVO toTaskVO(IngestTask task) {
        if (task == null) {
            return null;
        }
        KbAdminDTO.TaskVO vo = new KbAdminDTO.TaskVO();
        vo.setTaskId(task.getId());
        vo.setStage(task.getStage() == null ? null : task.getStage().getCode());
        vo.setStatus(task.getStatus() == null ? null : task.getStatus().getCode());
        vo.setTotal(task.getTotal());
        vo.setDone(task.getDone());
        vo.setError(task.getError());
        return vo;
    }

    /** 前端传的是小写编码值，**不能用 valueOf**（那是匹配大写常量名）——按 code 遍历匹配 */
    private DocStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        for (DocStatus value : DocStatus.values()) {
            if (value.getCode().equalsIgnoreCase(status)) {
                return value;
            }
        }
        return null;
    }
}
