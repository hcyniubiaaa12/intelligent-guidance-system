package com.guide.stats.service;

import com.alibaba.excel.EasyExcel;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.RegisterSource;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.util.PageUtil;
import com.guide.kb.entity.Dept;
import com.guide.kb.mapper.DeptMapper;
import com.guide.kb.mapper.KbDocMapper;
import com.guide.kb.service.KbDocService;
import com.guide.stats.dto.DashboardDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 新版数据看板聚合单测：4 张 KPI（导诊转化 / 推荐采纳率 / 盲区 / 知识库待处理）、
 * 每日转化趋势补零、热门科室 Top-8 分布与切片数、记录筛选及单条证据按需回放。
 */
class DashboardServiceTest {

    private GuideRecordMapper guideRecordMapper;
    private ChatMessageMapper chatMessageMapper;
    private DeptMapper deptMapper;
    private KbDocMapper kbDocMapper;
    private KbDocService kbDocService;
    private DashboardService service;

    @BeforeEach
    void setUp() {
        guideRecordMapper = mock(GuideRecordMapper.class);
        chatMessageMapper = mock(ChatMessageMapper.class);
        deptMapper = mock(DeptMapper.class);
        kbDocMapper = mock(KbDocMapper.class);
        kbDocService = mock(KbDocService.class);
        service = new DashboardService(guideRecordMapper, chatMessageMapper, deptMapper,
                kbDocMapper, kbDocService);
    }

    private static Map<String, Object> convRow(long total, long registered) {
        Map<String, Object> row = new HashMap<>();
        row.put("total", total);
        row.put("registered", registered);
        return row;
    }

    private static Map<String, Object> adoptRow(long total, long top1, long agentTotal, long agentModified) {
        Map<String, Object> row = new HashMap<>();
        row.put("total", total);
        row.put("top1_hit", top1);
        row.put("agent_total", agentTotal);
        row.put("agent_modified", agentModified);
        return row;
    }

    private static Map<String, Object> deptCountRow(String deptId, long cnt) {
        Map<String, Object> row = new HashMap<>();
        row.put("rec_dept_id", deptId);
        row.put("cnt", cnt);
        return row;
    }

    private static Dept dept(String id, String name) {
        Dept d = new Dept();
        d.setId(id);
        d.setName(name);
        return d;
    }

    @Test
    @DisplayName("四张 KPI：导诊转化 + 推荐采纳率（含代挂/改科） + 盲区 + 知识库待处理（含直达路由）")
    void overviewFourKpisAndLinkRouting() {
        when(guideRecordMapper.selectMaps(any()))
                .thenReturn(List.of(convRow(20, 12)))
                .thenReturn(List.of(convRow(10, 5)))
                .thenReturn(List.of(adoptRow(10, 7, 4, 1)))
                .thenReturn(List.of(adoptRow(8, 5, 1, 0)))
                .thenReturn(List.of())
                .thenReturn(List.of());
        when(guideRecordMapper.selectCount(any()))
                .thenReturn(3L)
                .thenReturn(30L);
        when(kbDocMapper.selectCount(any()))
                .thenReturn(2L)
                .thenReturn(10L);

        DashboardDTO.OverviewVO overview = service.overview(7);

        assertThat(overview.getDays()).isEqualTo(7);
        assertThat(overview.getSampleSize()).isEqualTo(10L);
        assertThat(overview.getKpis()).hasSize(4);

        DashboardDTO.KpiVO conv = overview.getKpis().get(0);
        assertThat(conv.getLabel()).isEqualTo("导诊转化");
        assertThat(conv.getValue()).isEqualTo("20 次");
        assertThat(conv.getRing()).isEqualTo("60%");
        assertThat(conv.getTone()).isEqualTo("up");
        assertThat(conv.getNote()).contains("已挂号 12 次").contains("↑ 10.0pp 环比");

        DashboardDTO.KpiVO adopt = overview.getKpis().get(1);
        assertThat(adopt.getLabel()).isEqualTo("推荐采纳率（Top-1）");
        assertThat(adopt.getValue()).isEqualTo("70.0%");
        assertThat(adopt.getRing()).isEqualTo("70%");
        assertThat(adopt.getTone()).isEqualTo("up");
        assertThat(adopt.getNote()).contains("↑ 7.5pp 环比").contains("代挂 4 / 改科 1");

        DashboardDTO.KpiVO blind = overview.getKpis().get(2);
        assertThat(blind.getLabel()).isEqualTo("低置信度盲区");
        assertThat(blind.getValue()).isEqualTo("3 条");
        assertThat(blind.getWarn()).isTrue();

        DashboardDTO.KpiVO kbTodo = overview.getKpis().get(3);
        assertThat(kbTodo.getLabel()).isEqualTo("知识库待处理");
        assertThat(kbTodo.getValue()).isEqualTo("2 项");
        assertThat(kbTodo.getWarn()).isTrue();
        assertThat(kbTodo.getNote()).isEqualTo("入库失败文档 2 份，请检查或重新处理");
        assertThat(kbTodo.getLink()).isEqualTo("/admin/kb");
    }

    @Test
    @DisplayName("无样本与上期无样本：采纳率显示「—」或注明不可比")
    void emptyAndIncomparableSamples() {
        when(guideRecordMapper.selectMaps(any()))
                .thenReturn(List.of(convRow(0, 0)))
                .thenReturn(List.of(convRow(0, 0)))
                .thenReturn(List.of(adoptRow(0, 0, 0, 0)))
                .thenReturn(List.of(adoptRow(0, 0, 0, 0)))
                .thenReturn(List.of());
        when(guideRecordMapper.selectCount(any())).thenReturn(0L);
        when(kbDocMapper.selectCount(any())).thenReturn(0L);

        DashboardDTO.OverviewVO empty = service.overview(7);
        assertThat(empty.getKpis().get(0).getRing()).isEqualTo("—");
        assertThat(empty.getKpis().get(1).getValue()).isEqualTo("—");
        assertThat(empty.getKpis().get(1).getNote()).contains("暂无已确认挂号的记录");
        assertThat(empty.getTopDepts()).isEmpty();

        when(guideRecordMapper.selectMaps(any()))
                .thenReturn(List.of(convRow(5, 4)))
                .thenReturn(List.of(convRow(0, 0)))
                .thenReturn(List.of(adoptRow(4, 4, 2, 0)))
                .thenReturn(List.of(adoptRow(0, 0, 0, 0)))
                .thenReturn(List.of())
                .thenReturn(List.of());

        DashboardDTO.OverviewVO firstPeriod = service.overview(7);
        assertThat(firstPeriod.getKpis().get(0).getNote()).contains("不可比").doesNotContain("↑").doesNotContain("↓");
        assertThat(firstPeriod.getKpis().get(1).getNote()).contains("不可比").contains("代挂 2 / 改科 0");
    }

    @Test
    @DisplayName("每日趋势：统计全部导诊的已挂号与仅咨询，空日期补 0")
    void trendFillsMissingDays() {
        LocalDate today = LocalDate.now();
        Map<String, Object> dayRow = new HashMap<>();
        dayRow.put("d", today.toString());
        dayRow.put("registered", 3L);
        dayRow.put("unregistered", 2L);

        when(guideRecordMapper.selectMaps(any()))
                .thenReturn(List.of(convRow(5, 3)))
                .thenReturn(List.of(convRow(0, 0)))
                .thenReturn(List.of(adoptRow(0, 0, 0, 0)))
                .thenReturn(List.of(adoptRow(0, 0, 0, 0)))
                .thenReturn(List.of(dayRow))
                .thenReturn(List.of());
        when(guideRecordMapper.selectCount(any())).thenReturn(0L);
        when(kbDocMapper.selectCount(any())).thenReturn(0L);

        List<DashboardDTO.TrendVO> trend = service.overview(3).getTrend();

        assertThat(trend).hasSize(3);
        assertThat(trend.get(2).getDate()).isEqualTo(today.toString());
        assertThat(trend.get(2).getRegistered()).isEqualTo(3L);
        assertThat(trend.get(2).getUnregistered()).isEqualTo(2L);
        assertThat(trend.get(2).getLabel()).isEqualTo(weekLabel(today.getDayOfWeek()));
        assertThat(trend.get(0).getRegistered()).isZero();
        assertThat(trend.get(0).getUnregistered()).isZero();
    }

    @Test
    @DisplayName("热门科室分布：回填科室名、占比与知识库切片数")
    void topDeptsEnrichesNamesAndChunkCounts() {
        when(guideRecordMapper.selectMaps(any()))
                .thenReturn(List.of(convRow(10, 6)))
                .thenReturn(List.of(convRow(0, 0)))
                .thenReturn(List.of(adoptRow(6, 5, 2, 0)))
                .thenReturn(List.of(adoptRow(0, 0, 0, 0)))
                .thenReturn(List.of())
                .thenReturn(List.of(deptCountRow("d1", 6L), deptCountRow("d2", 2L)));
        when(guideRecordMapper.selectCount(any())).thenReturn(0L);
        when(kbDocMapper.selectCount(any())).thenReturn(0L);
        when(deptMapper.selectList(any())).thenReturn(List.of(dept("d1", "心血管内科"), dept("d2", "呼吸内科")));
        when(kbDocService.countChunksByDept()).thenReturn(Map.of("d1", 18L));

        List<DashboardDTO.DeptDistVO> topDepts = service.overview(7).getTopDepts();

        assertThat(topDepts).hasSize(2);
        assertThat(topDepts.get(0).getName()).isEqualTo("心血管内科");
        assertThat(topDepts.get(0).getCount()).isEqualTo(6L);
        assertThat(topDepts.get(0).getPct()).isEqualTo(60.0);
        assertThat(topDepts.get(0).getChunkCount()).isEqualTo(18L);
        assertThat(topDepts.get(1).getName()).isEqualTo("呼吸内科");
        assertThat(topDepts.get(1).getPct()).isEqualTo(20.0);
        assertThat(topDepts.get(1).getChunkCount()).isZero();
    }

    @Test
    @DisplayName("记录列表：支持结果映射、挂号方式、hasEvidence 标记与筛选条件")
    void recordsMappingAndFiltering() {
        GuideRecord registered = new GuideRecord();
        registered.setId("g1");
        registered.setSessionId("s1");
        registered.setRecDeptId("d1");
        registered.setActualDeptId("d2");
        registered.setRegisterSource(RegisterSource.MANUAL);
        registered.setConfidence(0.876);
        registered.setTop1Hit(0);
        registered.setTop3Hit(1);
        registered.setEvidence("{\"retrieved\":[]}");
        registered.setCreatedAt(LocalDateTime.now());

        GuideRecord agentModified = new GuideRecord();
        agentModified.setId("g4");
        agentModified.setSessionId("s4");
        agentModified.setRecDeptId("d1");
        agentModified.setActualDeptId("d2");
        agentModified.setRegisterSource(RegisterSource.AGENT_MODIFIED);
        agentModified.setConfidence(0.75);
        agentModified.setTop1Hit(0);
        agentModified.setTop3Hit(0);
        agentModified.setCreatedAt(LocalDateTime.now());

        GuideRecord notRegistered = new GuideRecord();
        notRegistered.setId("g2");
        notRegistered.setSessionId("s2");
        notRegistered.setRecDeptId("d1");
        notRegistered.setConfidence(null);
        notRegistered.setLowConfidence(1);
        notRegistered.setCreatedAt(LocalDateTime.now());

        Page<GuideRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(registered, notRegistered, agentModified));
        page.setTotal(3);

        String longComplaint = "胸口闷，爬楼梯的时候更明显，休息一会儿能缓过来，最近这几天都是这样，"
                + "晚上躺下的时候也会觉得憋气，坐起来能好一点";
        ChatMessage first = new ChatMessage();
        first.setSessionId("s1");
        first.setContent(longComplaint);
        ChatMessage other = new ChatMessage();
        other.setSessionId("s2");
        other.setContent("胳膊起疹子");

        when(guideRecordMapper.selectPage(any(), any())).thenReturn(page);
        when(chatMessageMapper.selectList(any())).thenReturn(List.of(first, other));
        when(deptMapper.selectList(any())).thenReturn(List.of(dept("d1", "心血管内科"), dept("d2", "呼吸内科")));

        PageUtil result = service.records(1, 10, "all");

        @SuppressWarnings("unchecked")
        List<DashboardDTO.RecordVO> records = (List<DashboardDTO.RecordVO>) result.getRecords();
        assertThat(records).hasSize(3);
        assertThat(records.get(0).getComplaint()).startsWith("胸口闷").endsWith("…");
        assertThat(records.get(0).getHasEvidence()).isTrue();
        assertThat(records.get(0).getResult()).isEqualTo("top-3 命中");
        assertThat(records.get(1).getHasEvidence()).isFalse();
        assertThat(records.get(1).getResult()).isEqualTo("未反馈");
        assertThat(records.get(2).getRegisterSource()).isEqualTo("agent_modified");

        service.records(1, 10, "blind");
        service.records(1, 10, "miss");
        ArgumentCaptor<QueryWrapper<GuideRecord>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(guideRecordMapper, atLeastOnce()).selectPage(any(), captor.capture());
        assertThat(captor.getAllValues().get(1).getSqlSegment()).contains("low_confidence");
        assertThat(captor.getAllValues().get(2).getSqlSegment()).contains("top3_hit").contains("register_source");
    }

    @Test
    @DisplayName("没有记录时不查科室与消息，避免空 IN 查询")
    void recordsEmptyPageSkipsLookups() {
        Page<GuideRecord> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(guideRecordMapper.selectPage(any(), any())).thenReturn(page);

        PageUtil result = service.records(1, 10, "all");

        assertThat(result.getRecords()).isEmpty();
        verify(chatMessageMapper, never()).selectList(any());
        verify(deptMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("单条证据查询：返回回放摘要与原始 JSON；记录不存在抛 RECORD_NOT_FOUND")
    void evidenceReturnsSnapshotOrThrowsWhenMissing() {
        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d1");
        record.setConfidence(0.85);
        record.setEvidence("{\"retrieved\":[{\"title\":\"心内科\"}]}");
        record.setCreatedAt(LocalDateTime.now());

        ChatMessage msg = new ChatMessage();
        msg.setSessionId("s1");
        msg.setContent("胸闷三天");

        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(chatMessageMapper.selectList(any())).thenReturn(List.of(msg));
        when(deptMapper.selectList(any())).thenReturn(List.of(dept("d1", "心血管内科")));

        DashboardDTO.RecordEvidenceVO vo = service.evidence("r1");

        assertThat(vo.getId()).isEqualTo("r1");
        assertThat(vo.getComplaint()).isEqualTo("胸闷三天");
        assertThat(vo.getRecDept()).isEqualTo("心血管内科");
        assertThat(vo.getEvidence()).isEqualTo("{\"retrieved\":[{\"title\":\"心内科\"}]}");

        when(guideRecordMapper.selectById("missing")).thenReturn(null);
        assertThatThrownBy(() -> service.evidence("missing"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.RECORD_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("导出预检：支持预设天数与自定义日期区间，校验超限标记与非法参数")
    void countExportRecordsValidatesWindowAndOverflow() {
        when(guideRecordMapper.selectCount(any()))
                .thenReturn(42L)
                .thenReturn(10_001L);

        DashboardDTO.ExportCountVO normal = service.countExportRecords("blind", 7, null, null);
        assertThat(normal.getCount()).isEqualTo(42L);
        assertThat(normal.getMaxRows()).isEqualTo(DashboardService.EXPORT_MAX_ROWS);
        assertThat(normal.getExceeded()).isFalse();

        LocalDate today = LocalDate.now();
        DashboardDTO.ExportCountVO overflow = service.countExportRecords("all", null, today.minusDays(2), today);
        assertThat(overflow.getCount()).isEqualTo(10_001L);
        assertThat(overflow.getExceeded()).isTrue();

        assertThatThrownBy(() -> service.countExportRecords("all", null, today, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        assertThatThrownBy(() -> service.countExportRecords("all", null, today, today.minusDays(1)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        assertThatThrownBy(() -> service.countExportRecords("all", null, today.minusDays(90), today))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        assertThatThrownBy(() -> service.countExportRecords("all", 91, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("导出拦截：0 条或超过 10,000 条直接拒绝，正常条数返回导出计划")
    void prepareExportEnforcesGuards() {
        when(guideRecordMapper.selectCount(any()))
                .thenReturn(0L)
                .thenReturn(10_001L)
                .thenReturn(128L);

        assertThatThrownBy(() -> service.prepareExport("all", 7, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        assertThatThrownBy(() -> service.prepareExport("all", 30, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        DashboardService.ExportPlan plan = service.prepareExport("BLIND", 7, null, null);
        assertThat(plan.filter()).isEqualTo("blind");
        assertThat(plan.total()).isEqualTo(128L);
    }

    @Test
    @DisplayName("流式导出 Excel：验证 7 列表头、完整主诉、挂号方式中文与公式注入转义")
    void writeExportStreamsSevenColumnsWithSanitization() {
        GuideRecord r1 = guideRecord("g1", "s1", "d1", "d1", RegisterSource.AGENT,
                0.88, 1, 1, LocalDateTime.of(2026, 12, 13, 17, 12, 48));
        GuideRecord r2 = guideRecord("g2", "s2", "d1", "d2", RegisterSource.AGENT_MODIFIED,
                0.74, 0, 1, LocalDateTime.of(2026, 12, 13, 16, 45, 19));
        GuideRecord r3 = guideRecord("g3", "s3", "d2", "d1", RegisterSource.MANUAL,
                0.53, 0, 0, LocalDateTime.of(2026, 12, 13, 15, 20, 7));
        GuideRecord r4 = guideRecord("g4", "s4", "d1", null, null,
                null, null, null, LocalDateTime.of(2026, 12, 13, 14, 3, 52));
        GuideRecord r5 = guideRecord("g5", "s5", "d1", null, null,
                0.42, null, null, LocalDateTime.of(2026, 12, 13, 11, 1, 2));

        String longComplaint = "连续三天晚饭后右上腹隐痛并伴随轻微恶心反酸，弯腰或平躺时加重，无发热黄疸，想问该挂消化内科还是肝胆外科";
        when(guideRecordMapper.selectList(any())).thenReturn(List.of(r1, r2, r3, r4, r5));
        when(chatMessageMapper.selectList(any())).thenReturn(List.of(
                userMsg("s1", longComplaint),
                userMsg("s2", "=1+1 恶意表达式"),
                userMsg("s3", "+86 联系方式"),
                userMsg("s4", "-cmd|calc"),
                userMsg("s5", "\t@SUM(A1:A2)")
        ));
        when(deptMapper.selectList(any())).thenReturn(List.of(dept("d1", "消化内科"), dept("d2", "心血管内科")));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DashboardService.ExportPlan plan = new DashboardService.ExportPlan(
                "all", LocalDateTime.of(2026, 12, 7, 0, 0), null, 5);
        service.writeExport(plan, out);

        List<Map<Integer, String>> rows = EasyExcel.read(new ByteArrayInputStream(out.toByteArray()))
                .headRowNumber(0)
                .sheet()
                .doReadSync();

        assertThat(rows).hasSize(6);
        Map<Integer, String> header = rows.get(0);
        assertThat(header).containsEntry(0, "时间")
                .containsEntry(1, "主诉摘要")
                .containsEntry(2, "推荐科室")
                .containsEntry(3, "置信度")
                .containsEntry(4, "实际科室")
                .containsEntry(5, "挂号方式")
                .containsEntry(6, "结果");
        assertThat(header).hasSize(7);

        Map<Integer, String> row1 = rows.get(1);
        assertThat(row1.get(0)).isEqualTo("2026-12-13 17:12:48");
        assertThat(row1.get(1)).isEqualTo(longComplaint);
        assertThat(row1.get(2)).isEqualTo("消化内科");
        assertThat(row1.get(3)).isEqualTo("88%");
        assertThat(row1.get(4)).isEqualTo("消化内科");
        assertThat(row1.get(5)).isEqualTo("代挂");
        assertThat(row1.get(6)).isEqualTo("top-1 命中");

        assertThat(rows.get(2).get(1)).isEqualTo("'=1+1 恶意表达式");
        assertThat(rows.get(2).get(5)).isEqualTo("代挂·已改");
        assertThat(rows.get(2).get(6)).isEqualTo("top-3 命中");

        assertThat(rows.get(3).get(1)).isEqualTo("'+86 联系方式");
        assertThat(rows.get(3).get(5)).isEqualTo("自挂");
        assertThat(rows.get(3).get(6)).isEqualTo("未命中");

        assertThat(rows.get(4).get(1)).isEqualTo("'-cmd|calc");
        assertThat(rows.get(4).get(3)).isEqualTo("—");
        assertThat(rows.get(4).get(4)).isEqualTo("—");
        assertThat(rows.get(4).get(5)).isEqualTo("—");
        assertThat(rows.get(4).get(6)).isEqualTo("未反馈");

        assertThat(rows.get(5).get(1)).isEqualTo("'@SUM(A1:A2)");
    }

    @Test
    @DisplayName("流式导出游标分批：超过单批 500 条时自动带 (created_at, id) 键集游标续拉")
    void writeExportPaginatesWithKeysetCursorAcrossBatches() {
        List<GuideRecord> batch1 = new ArrayList<>(DashboardService.EXPORT_BATCH_SIZE);
        LocalDateTime base = LocalDateTime.of(2026, 12, 13, 12, 0, 0);
        for (int i = 0; i < DashboardService.EXPORT_BATCH_SIZE; i++) {
            batch1.add(guideRecord("id_" + i, "s_" + i, "d1", null, null, 0.8, null, null, base.minusSeconds(i)));
        }
        GuideRecord lastRow = guideRecord("id_tail", "s_tail", "d1", null, null, 0.8, null, null, base.minusHours(2));

        when(guideRecordMapper.selectList(any()))
                .thenReturn(batch1)
                .thenReturn(List.of(lastRow));
        when(deptMapper.selectList(any())).thenReturn(List.of(dept("d1", "消化内科")));
        when(chatMessageMapper.selectList(any())).thenReturn(List.of());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DashboardService.ExportPlan plan = new DashboardService.ExportPlan("all", base.minusDays(7), null, 501);
        service.writeExport(plan, out);

        ArgumentCaptor<QueryWrapper<GuideRecord>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(guideRecordMapper, times(2)).selectList(captor.capture());
        assertThat(captor.getAllValues().get(1).getSqlSegment()).contains("created_at").contains("id");

        List<Map<Integer, String>> rows = EasyExcel.read(new ByteArrayInputStream(out.toByteArray()))
                .headRowNumber(0)
                .sheet()
                .doReadSync();
        assertThat(rows).hasSize(DashboardService.EXPORT_BATCH_SIZE + 2);
    }

    private static GuideRecord guideRecord(String id, String sessionId, String recDeptId, String actualDeptId,
                                           RegisterSource source, Double confidence, Integer top1, Integer top3,
                                           LocalDateTime createdAt) {
        GuideRecord record = new GuideRecord();
        record.setId(id);
        record.setSessionId(sessionId);
        record.setRecDeptId(recDeptId);
        record.setActualDeptId(actualDeptId);
        record.setRegisterSource(source);
        record.setConfidence(confidence);
        record.setTop1Hit(top1);
        record.setTop3Hit(top3);
        record.setCreatedAt(createdAt);
        return record;
    }

    private static ChatMessage userMsg(String sessionId, String content) {
        ChatMessage m = new ChatMessage();
        m.setSessionId(sessionId);
        m.setContent(content);
        return m;
    }

    private static String weekLabel(DayOfWeek dayOfWeek) {
        return new String[]{"周一", "周二", "周三", "周四", "周五", "周六", "周日"}[dayOfWeek.getValue() - 1];
    }
}
