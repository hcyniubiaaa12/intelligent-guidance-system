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
import com.guide.kb.entity.KbParentBlock;
import com.guide.kb.entity.MedicalTerm;
import com.guide.kb.enums.TermSource;
import com.guide.kb.enums.TermType;
import com.guide.kb.service.DeptService;
import com.guide.kb.service.KbDocService;
import com.guide.kb.service.MedicalTermService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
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
    private final MedicalTermService medicalTermService = mock(MedicalTermService.class);
    private final IngestPipeline ingestPipeline = mock(IngestPipeline.class);
    private final IngestTaskService ingestTaskService = mock(IngestTaskService.class);

    private final KbAdminService service = new KbAdminService(kbDocService, deptService,
            medicalTermService, ingestPipeline, ingestTaskService);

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
    @DisplayName("术语白名单：枚举按 code 出（前端认小写编码值，不认大写常量名）")
    void termsUseEnumCodes() {
        Page<MedicalTerm> page = new Page<>(1, 10);
        page.setTotal(1);
        page.setRecords(List.of(term("t1", "反酸", TermType.SYMPTOM, TermSource.LLM_EXTRACT, 0)));
        when(medicalTermService.page(any(), any(), any(), anyLong(), anyLong())).thenReturn(page);

        KbAdminDTO.TermVO row = service.terms(null, null, null, 1, 10).getRecords().get(0);

        assertThat(row.getType()).isEqualTo("symptom");
        assertThat(row.getSource()).isEqualTo("llm_extract");
        assertThat(row.getEnabled()).isZero();
    }

    @Test
    @DisplayName("术语列表：来源文档 id 批量换成标题；已删除文档查不到标题 → 前端显示「文档已删除」")
    void termsAttachSourceDocumentTitle() {
        MedicalTerm withDoc = term("t1", "反酸", TermType.SYMPTOM, TermSource.LLM_EXTRACT, 0);
        withDoc.setDocId("doc-1");
        MedicalTerm deletedDoc = term("t2", "胸闷", TermType.SYMPTOM, TermSource.LLM_EXTRACT, 0);
        deletedDoc.setDocId("doc-gone");
        Page<MedicalTerm> page = new Page<>(1, 10);
        page.setTotal(2);
        page.setRecords(List.of(withDoc, deletedDoc));
        when(medicalTermService.page(any(), any(), any(), anyLong(), anyLong())).thenReturn(page);
        when(kbDocService.titlesByIds(any())).thenReturn(Map.of("doc-1", "呼吸内科分诊知识"));

        List<KbAdminDTO.TermVO> rows = service.terms(null, null, null, 1, 10).getRecords();

        // 来源文档只查一次（批量），不逐行
        verify(kbDocService).titlesByIds(any());
        assertThat(rows.get(0).getDocId()).isEqualTo("doc-1");
        assertThat(rows.get(0).getDocTitle()).isEqualTo("呼吸内科分诊知识");
        // 文档已删：id 还在、标题查不到——前端据「有 id 无标题」显示「文档已删除」
        assertThat(rows.get(1).getDocId()).isEqualTo("doc-gone");
        assertThat(rows.get(1).getDocTitle()).isNull();
    }

    @Test
    @DisplayName("术语列表：source 按 code 解析后与 enabled 一起透传给 kb（前端传小写 llm_extract）")
    void termsPassSourceAndEnabledThrough() {
        Page<MedicalTerm> page = new Page<>(1, 10);
        page.setTotal(0);
        when(medicalTermService.page(any(), any(), any(), anyLong(), anyLong())).thenReturn(page);

        service.terms("胸", false, "llm_extract", 1, 10);

        // 「待确认」口径必须两个条件同时下到查询里；来源用枚举而不是字符串，避免大小写/拼写漂移
        verify(medicalTermService).page(eq("胸"), eq(TermSource.LLM_EXTRACT), eq(false), eq(1L), eq(10L));
    }

    @Test
    @DisplayName("术语列表：source 缺省为 null（全部来源），未知来源给可读的参数错误，不查库")
    void termsRejectUnknownSource() {
        Page<MedicalTerm> page = new Page<>(1, 10);
        when(medicalTermService.page(any(), any(), any(), anyLong(), anyLong())).thenReturn(page);
        service.terms(null, null, null, 1, 10);
        verify(medicalTermService).page(eq(null), eq(null), eq(null), eq(1L), eq(10L));

        assertThatThrownBy(() -> service.terms(null, null, "bogus", 1, 10))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("批量启用：返回实际启用条数（不是请求条数），kb 的两个领域条件由它自己保证")
    void batchEnableReturnsActualCount() {
        when(medicalTermService.batchEnable(List.of("t1", "t2", "t3"))).thenReturn(2);

        assertThat(service.batchEnable(List.of("t1", "t2", "t3"))).isEqualTo(2);
        verify(medicalTermService).batchEnable(List.of("t1", "t2", "t3"));
    }

    @Test
    @DisplayName("批量启用：超过 500 个 id 直接拒绝且不写库（防一次误点全库）")
    void batchEnableRejectsMoreThan500Ids() {
        List<String> ids = java.util.stream.IntStream.rangeClosed(1, 501)
                .mapToObj(i -> "t" + i).toList();

        assertThatThrownBy(() -> service.batchEnable(ids))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
        verify(medicalTermService, never()).batchEnable(any());
    }

    @Test
    @DisplayName("批量启用：恰好 500 个放行（边界是上限本身，不是 499）")
    void batchEnableAllowsExactly500Ids() {
        List<String> ids = java.util.stream.IntStream.rangeClosed(1, 500)
                .mapToObj(i -> "t" + i).toList();
        when(medicalTermService.batchEnable(ids)).thenReturn(500);

        assertThat(service.batchEnable(ids)).isEqualTo(500);
    }

    @Test
    @DisplayName("启停术语：把 kb 返回的结果翻成 code 形状回给前端（页面据此翻转按钮文案）")
    void toggleTermReturnsCodeShape() {
        when(medicalTermService.toggle(eq("t1")))
                .thenReturn(term("t1", "反酸", TermType.SYMPTOM, TermSource.MANUAL, 1));

        KbAdminDTO.TermVO vo = service.toggleTerm("t1");

        assertThat(vo.getEnabled()).isEqualTo(1);
        assertThat(vo.getType()).isEqualTo("symptom");
        assertThat(vo.getSource()).isEqualTo("manual");
    }

    @Test
    @DisplayName("新增术语：type 按 code 解析后交给 kb，返回 code 形状（前端不认大写常量名）")
    void createTermMapsCodeAndReturnsCodeShape() {
        when(medicalTermService.add("肚子疼", TermType.SYMPTOM))
                .thenReturn(term("t9", "肚子疼", TermType.SYMPTOM, TermSource.MANUAL, 1));

        KbAdminDTO.TermVO vo = service.createTerm(req("肚子疼", "symptom"));

        verify(medicalTermService).add("肚子疼", TermType.SYMPTOM);
        assertThat(vo.getId()).isEqualTo("t9");
        assertThat(vo.getType()).isEqualTo("symptom");
        assertThat(vo.getSource()).isEqualTo("manual");
        assertThat(vo.getEnabled()).isEqualTo(1);
    }

    @Test
    @DisplayName("新增术语：部位类型同样按 code 进出")
    void createTermMapsPartType() {
        when(medicalTermService.add("左腹部", TermType.PART))
                .thenReturn(term("t8", "左腹部", TermType.PART, TermSource.MANUAL, 1));

        assertThat(service.createTerm(req("左腹部", "part")).getType()).isEqualTo("part");
    }

    @Test
    @DisplayName("新增术语：未知/缺失类型给可读的参数错误（不猜、不默认）")
    void createTermRejectsUnknownType() {
        for (String bad : new String[]{null, "", "unknown", "PARTT"}) {
            assertThatThrownBy(() -> service.createTerm(req("肚子疼", bad)))
                    .as("非法类型：[%s]", bad)
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getCode())
                    .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
        }
        verify(medicalTermService, never()).add(any(), any());
    }

    @Test
    @DisplayName("新增术语：术语为空交给 kb 校验（编排层不重复一套规则）")
    void createTermDelegatesBlankValidation() {
        when(medicalTermService.add("  ", TermType.SYMPTOM))
                .thenThrow(new BizException(ErrorCode.PARAM_INVALID));

        assertThatThrownBy(() -> service.createTerm(req("  ", "symptom")))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("编辑术语：type 按 code 解析后交给 kb，id 透传，返回 code 形状")
    void updateTermMapsCodeAndReturnsCodeShape() {
        when(medicalTermService.update("t1", "胃食管反流", TermType.SYMPTOM))
                .thenReturn(term("t1", "胃食管反流", TermType.SYMPTOM, TermSource.LLM_EXTRACT, 1));

        KbAdminDTO.TermVO vo = service.updateTerm("t1", req("胃食管反流", "symptom"));

        verify(medicalTermService).update("t1", "胃食管反流", TermType.SYMPTOM);
        assertThat(vo.getId()).isEqualTo("t1");
        assertThat(vo.getType()).isEqualTo("symptom");
        // 来源仍显示模型抽取：编辑不洗审计标签
        assertThat(vo.getSource()).isEqualTo("llm_extract");
    }

    @Test
    @DisplayName("编辑术语：未知类型给可读的参数错误，不调 kb（不猜、不默认）")
    void updateTermRejectsUnknownType() {
        assertThatThrownBy(() -> service.updateTerm("t1", req("胃痛", "PARTT")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
        verify(medicalTermService, never()).update(any(), any(), any());
    }

    @Test
    @DisplayName("删除术语：id 透传给 kb（领域规则在那边），编排层不自己判存在")
    void deleteTermDelegatesToKb() {
        service.deleteTerm("t1");

        verify(medicalTermService).remove("t1");
    }

    private KbAdminDTO.TermReq req(String term, String type) {
        KbAdminDTO.TermReq req = new KbAdminDTO.TermReq();
        req.setTerm(term);
        req.setType(type);
        return req;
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

    private MedicalTerm term(String id, String text, TermType type, TermSource source, int enabled) {
        MedicalTerm term = new MedicalTerm();
        term.setId(id);
        term.setTerm(text);
        term.setType(type);
        term.setSource(source);
        term.setEnabled(enabled);
        return term;
    }
}
