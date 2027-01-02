package com.guide.admin.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guide.admin.dto.KbAdminDTO;
import com.guide.async.service.IngestPipeline;
import com.guide.async.service.IngestTaskService;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.model.LayoutBlock;
import com.guide.kb.entity.Dept;
import com.guide.kb.entity.KbChunk;
import com.guide.kb.entity.KbDoc;
import com.guide.kb.enums.DocFailType;
import com.guide.kb.entity.KbParentBlock;
import com.guide.kb.service.DeptService;
import com.guide.kb.service.KbDocService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管理端知识库的**编排**：把 kb 的实体翻成页面要看的形状。
 */
class KbAdminServiceTest {

    private final KbDocService kbDocService = mock(KbDocService.class);
    private final DeptService deptService = mock(DeptService.class);
    private final IngestPipeline ingestPipeline = mock(IngestPipeline.class);
    private final IngestTaskService ingestTaskService = mock(IngestTaskService.class);

    private final KbAdminService service = new KbAdminService(kbDocService, deptService,
            ingestPipeline, ingestTaskService, TransactionOperations.withoutTransaction());

    @Test
    @DisplayName("删除清理失败时中止正在运行的入库，返回原错误供管理员重试")
    void failedDeleteStopsRunningIngest() {
        when(kbDocService.lock("d")).thenReturn(new KbDoc());
        var failed = new BizException(ErrorCode.CHUNK_INDEX_DELETE_FAILED);
        doThrow(failed).when(kbDocService).delete(eq("d"), any());
        when(ingestTaskService.terminateRunning(eq("d"), any())).thenReturn(1);

        assertThatThrownBy(() -> service.delete("d")).isSameAs(failed);
        var reason = ArgumentCaptor.forClass(String.class);
        verify(kbDocService).markFailed(eq("d"), reason.capture(), eq(DocFailType.RETRYABLE));
        assertThat(reason.getValue()).contains("删除", "中止");
        verify(ingestTaskService).terminateRunning("d", reason.getValue());
    }

    @Test
    @DisplayName("删除清理失败时已结束的入库保留原终态")
    void failedDeleteDoesNotRewriteFinishedTasks() {
        when(kbDocService.lock("d")).thenReturn(new KbDoc());
        var failed = new BizException(ErrorCode.CHUNK_INDEX_DELETE_FAILED);
        doThrow(failed).when(kbDocService).delete(eq("d"), any());

        assertThatThrownBy(() -> service.delete("d")).isSameAs(failed);
        verify(kbDocService, never()).markFailed(any(), any(), any());
    }

    @Test
    @DisplayName("科室蓝本：文档数与切片数分别来自两处统计，缺的补 0（不是 null）")
    void deptsCarriesDocAndChunkCounts() {
        when(deptService.listAll()).thenReturn(List.of(dept("d1", "骨科", 1), dept("d2", "皮肤科", 0)));
        when(kbDocService.countByDept()).thenReturn(java.util.Map.of("d1", 3L));
        when(kbDocService.countChunksByDept()).thenReturn(java.util.Map.of("d1", 42L));

        List<KbAdminDTO.DeptVO> depts = service.depts();

        assertThat(depts).hasSize(2);
        assertThat(depts.get(0).getDocCount()).isEqualTo(3L);
        assertThat(depts.get(0).getChunkCount()).isEqualTo(42L);
        assertThat(depts.get(1).getDocCount()).isZero();
        assertThat(depts.get(1).getChunkCount()).isZero();
        assertThat(depts.get(1).getEnabled()).isZero();
    }

    @Test
    @DisplayName("查看切片：标「本标题下第几块」——遇新标题重置、只数 text 片、表格与标题不占号")
    void chunksNumberWithinSection() {
        List<KbChunk> all = eightChunks();
        stubChunks("doc1", all, 1, 100);

        KbAdminDTO.PageVO<KbAdminDTO.ChunkVO> page = service.chunks("doc1", 1, 100);
        List<KbAdminDTO.ChunkVO> vos = page.getRecords();

        assertThat(page.getTotal()).isEqualTo(8);
        assertThat(vos).hasSize(8);
        assertThat(vos.get(0).getNoInSection()).isEqualTo(1);
        assertThat(vos.get(0).getSectionTotal()).isEqualTo(2);
        // 标题片是节名本身、表格片是整块语义单元——都不占号，前端见 null 就不显示
        assertThat(vos.get(2).getNoInSection()).isNull();
        assertThat(vos.get(4).getNoInSection()).isNull();
        assertThat(vos.get(4).getSectionTotal()).isNull();
        // 表格被跳过，正文接上第 2 块；这一节共 2 块 text
        assertThat(vos.get(5).getNoInSection()).isEqualTo(2);
        assertThat(vos.get(5).getSectionTotal()).isEqualTo(2);
        // 重置点：c7 与 c3 的标题**文字相同**，但它们是两个结构上独立的节。
        // 若有人改成"按 title 文字分组"，这里会算成 3 —— 这正是本用例要钉住的口径
        assertThat(vos.get(7).getNoInSection()).isEqualTo(1);
        assertThat(vos.get(7).getSectionTotal()).isEqualTo(1);
        // 类型原样透出（枚举编码值）：标题片的 content 与 title 是同一个字符串，没有这个字段
        // 管理端只能靠"两行长得一样"去猜，看起来像重复入库
        assertThat(vos.get(0).getChunkType()).isEqualTo("text");
        assertThat(vos.get(2).getChunkType()).isEqualTo("title");
        assertThat(vos.get(4).getChunkType()).isEqualTo("table");
    }

    @Test
    @DisplayName("查看切片分页：节跨页时「第几块 / 共几块」仍按全篇算（页内重新推导会算成 1/1）")
    void chunksNumberingSurvivesPaging() {
        // 第 3 页、每页 2 条 ⇒ 只有 c5（表格）与 c6（正文）回来。
        // c6 所属的那一节从**上一页**的标题片 c3 开始，正文是 c4 与 c6 ⇒ c6 该是「第 2 块 / 共 2 块」。
        // 若实现改成"只看这一页"，页内第一个片就是节首、正文只有 c6 一个，会算成「第 1 块 / 共 1 块」。
        stubChunks("doc1", eightChunks(), 3, 2);

        KbAdminDTO.PageVO<KbAdminDTO.ChunkVO> page = service.chunks("doc1", 3, 2);

        assertThat(page.getTotal()).isEqualTo(8);
        assertThat(page.getRecords()).hasSize(2);
        assertThat(page.getRecords().get(0).getSeq()).isEqualTo(5);
        assertThat(page.getRecords().get(0).getNoInSection()).isNull();   // 表格片不占号
        assertThat(page.getRecords().get(1).getId()).isEqualTo("c6");
        assertThat(page.getRecords().get(1).getNoInSection()).isEqualTo(2);
        assertThat(page.getRecords().get(1).getSectionTotal()).isEqualTo(2);
    }

    @Test
    @DisplayName("查看切片分页：页码与每页条数按既有口径夹紧，总数取分页结果")
    void chunksClampsPageArgs() {
        when(kbDocService.listChunkSkeleton("doc1")).thenReturn(eightChunks());
        Page<KbChunk> any = new Page<>(1, 100, 8);
        any.setRecords(eightChunks());
        when(kbDocService.pageChunks(eq("doc1"), anyLong(), anyLong())).thenReturn(any);

        KbAdminDTO.PageVO<KbAdminDTO.ChunkVO> page = service.chunks("doc1", 0, 9999);

        // 与文档列表同一套口径：页码最小 1，每页条数夹在 1..100（MAX_PAGE_SIZE）
        ArgumentCaptor<Long> num = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Long> size = ArgumentCaptor.forClass(Long.class);
        verify(kbDocService).pageChunks(eq("doc1"), num.capture(), size.capture());
        assertThat(num.getValue()).isEqualTo(1);
        assertThat(size.getValue()).isEqualTo(100);
        assertThat(page.getTotal()).isEqualTo(8);
    }

    @Test
    @DisplayName("查看切片平铺视图：透传 parentId 与 parentSeq，无父块老切片不额外回查父块")
    void chunksEnrichParentSeqWhenPresent() {
        KbChunk c1 = chunk("c1", 1, LayoutBlock.BlockType.TEXT, "胸痛");
        c1.setParentId("p1");
        KbChunk c2 = chunk("c2", 2, LayoutBlock.BlockType.TEXT, "老切片");
        stubChunks("doc1", List.of(c1, c2), 1, 10);
        when(kbDocService.mapParentSeqByIds(List.of("p1"))).thenReturn(Map.of("p1", 3));

        List<KbAdminDTO.ChunkVO> records = service.chunks("doc1", 1, 10).getRecords();

        assertThat(records.get(0).getParentId()).isEqualTo("p1");
        assertThat(records.get(0).getParentSeq()).isEqualTo(3);
        assertThat(records.get(1).getParentId()).isNull();
        assertThat(records.get(1).getParentSeq()).isNull();
    }

    @Test
    @DisplayName("按父块分页查询：老文档无父块返回空列表；有父块时按 parentId 组装完整有序子块与节内序号")
    void parentBlocksPageAssemblesOrderedChildren() {
        Page<KbParentBlock> emptyPage = new Page<>(1, 10, 0);
        emptyPage.setRecords(List.of());
        when(kbDocService.pageParentBlocks("legacy-doc", 1, 10)).thenReturn(emptyPage);

        KbAdminDTO.PageVO<KbAdminDTO.ParentBlockVO> legacy = service.parentBlocks("legacy-doc", 1, 10);
        assertThat(legacy.getTotal()).isZero();
        assertThat(legacy.getRecords()).isEmpty();
        verify(kbDocService, never()).listChunksByParentIds(eq("legacy-doc"), any());

        KbParentBlock p1 = new KbParentBlock();
        p1.setId("p1");
        p1.setDocId("doc1");
        p1.setSeq(1);
        p1.setTitle("胸痛");
        p1.setContent("表1\n\n表2");
        p1.setChildCount(2);

        KbChunk title = chunk("t1", 1, LayoutBlock.BlockType.TITLE, "胸痛");
        KbChunk child1 = chunk("c1", 2, LayoutBlock.BlockType.TEXT, "胸痛");
        child1.setParentId("p1");
        KbChunk child2 = chunk("c2", 3, LayoutBlock.BlockType.TABLE, "胸痛");
        child2.setParentId("p1");

        Page<KbParentBlock> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(p1));
        when(kbDocService.pageParentBlocks("doc1", 1, 10)).thenReturn(page);
        when(kbDocService.listChunkSkeleton("doc1")).thenReturn(List.of(title, child1, child2));
        when(kbDocService.listChunksByParentIds("doc1", List.of("p1"))).thenReturn(List.of(child1, child2));

        KbAdminDTO.PageVO<KbAdminDTO.ParentBlockVO> grouped = service.parentBlocks("doc1", 1, 10);

        assertThat(grouped.getTotal()).isEqualTo(1);
        KbAdminDTO.ParentBlockVO vo = grouped.getRecords().get(0);
        assertThat(vo.getSeq()).isEqualTo(1);
        assertThat(vo.getChildCount()).isEqualTo(2);
        assertThat(vo.getChildren()).extracting(KbAdminDTO.ChunkVO::getId).containsExactly("c1", "c2");
        assertThat(vo.getChildren().get(0).getNoInSection()).isEqualTo(1);
        assertThat(vo.getChildren().get(0).getSectionTotal()).isEqualTo(1);
        assertThat(vo.getChildren().get(0).getParentSeq()).isEqualTo(1);
        assertThat(vo.getStartSeq()).isEqualTo(2);
        assertThat(vo.getEndSeq()).isEqualTo(3);
        assertThat(vo.getCharCount()).isEqualTo(6);
    }

    @Test
    @DisplayName("切块详情返回三段式（当前子块 + 所属父块 + 同父子块）及全篇统计")
    void chunkDetailAndStats() {
        KbParentBlock p1 = new KbParentBlock();
        p1.setId("p1");
        p1.setDocId("doc1");
        p1.setSeq(1);
        p1.setTitle("胸痛");
        p1.setContent("胸痛伴出汗");
        p1.setChildCount(2);

        KbChunk c1 = chunk("c1", 2, LayoutBlock.BlockType.TEXT, "胸痛");
        c1.setParentId("p1");
        c1.setContent("胸痛伴出汗");
        KbChunk c2 = chunk("c2", 3, LayoutBlock.BlockType.IMAGE, "胸痛");
        c2.setParentId("p1");
        c2.setContent("![胸痛示意](/api/admin/kb/docs/doc1/images/1.png)");

        when(kbDocService.requireChunk("doc1", "c1")).thenReturn(c1);
        when(kbDocService.listChunkSkeleton("doc1")).thenReturn(List.of(c1, c2));
        when(kbDocService.getParentBlock("doc1", "p1")).thenReturn(p1);
        when(kbDocService.listChunksByParentIds("doc1", List.of("p1"))).thenReturn(List.of(c1, c2));
        when(kbDocService.listChunks("doc1")).thenReturn(List.of(c1, c2));
        when(kbDocService.countParentBlocks("doc1")).thenReturn(1L);

        KbAdminDTO.ChunkDetailVO detail = service.chunkDetail("doc1", "c1");
        assertThat(detail.getChunk().getId()).isEqualTo("c1");
        assertThat(detail.getParentBlock().getSeq()).isEqualTo(1);
        assertThat(detail.getParentBlock().getStartSeq()).isEqualTo(2);
        assertThat(detail.getParentBlock().getEndSeq()).isEqualTo(3);
        assertThat(detail.getSiblingChunks()).hasSize(2);

        KbAdminDTO.ChunkStatsVO stats = service.chunkStats("doc1");
        assertThat(stats.getParentCount()).isEqualTo(1);
        assertThat(stats.getChunkCount()).isEqualTo(2);
        assertThat(stats.getMediaCount()).isEqualTo(1);
        assertThat(stats.getTotalTokens()).isGreaterThan(0);
    }

    /** 查看切片那条链路的夹具：开头无标题的一节（2 块正文）+ 两节同名标题（各自的 text 片） */
    private List<KbChunk> eightChunks() {
        return List.of(
                chunk("c1", 1, LayoutBlock.BlockType.TEXT, "腰痛挂什么科"),     // 开头无标题片，自成一段
                chunk("c2", 2, LayoutBlock.BlockType.TEXT, "腰痛挂什么科"),
                chunk("c3", 3, LayoutBlock.BlockType.TITLE, "注意事项"),        // 标题一
                chunk("c4", 4, LayoutBlock.BlockType.TEXT, "注意事项"),
                chunk("c5", 5, LayoutBlock.BlockType.TABLE, "注意事项"),        // 表格不占号，也不打断计数
                chunk("c6", 6, LayoutBlock.BlockType.TEXT, "注意事项"),
                chunk("c7", 7, LayoutBlock.BlockType.TITLE, "注意事项"),        // 同名标题——仍是新的一节
                chunk("c8", 8, LayoutBlock.BlockType.TEXT, "注意事项"));
    }

    /** 按"SQL 只取这一页"的方式打桩：瘦投影给全篇（推导要看全篇），正文只给这一页 */
    private void stubChunks(String docId, List<KbChunk> all, long pageNum, long pageSize) {
        when(kbDocService.listChunkSkeleton(docId)).thenReturn(all);
        long from = Math.min(all.size(), Math.max(0, (pageNum - 1) * pageSize));
        long to = Math.min(all.size(), from + pageSize);
        Page<KbChunk> page = new Page<>(pageNum, pageSize, all.size());
        page.setRecords(List.copyOf(all.subList((int) from, (int) to)));
        when(kbDocService.pageChunks(docId, pageNum, pageSize)).thenReturn(page);
    }

    private KbChunk chunk(String id, int seq, LayoutBlock.BlockType type, String title) {
        KbChunk chunk = new KbChunk();
        chunk.setId(id);
        chunk.setSeq(seq);
        chunk.setChunkType(type);
        chunk.setTitle(title);
        return chunk;
    }

    private Dept dept(String id, String name, int enabled) {
        Dept dept = new Dept();
        dept.setId(id);
        dept.setName(name);
        dept.setEnabled(enabled);
        return dept;
    }
}
