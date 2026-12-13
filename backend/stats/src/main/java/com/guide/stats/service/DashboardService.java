package com.guide.stats.service;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.alibaba.excel.write.metadata.WriteSheet;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.RegisterSource;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.util.PageUtil;
import com.guide.kb.entity.Dept;
import com.guide.kb.entity.KbDoc;
import com.guide.kb.enums.DocStatus;
import com.guide.kb.mapper.DeptMapper;
import com.guide.kb.mapper.KbDocMapper;
import com.guide.kb.service.KbDocService;
import com.guide.stats.dto.DashboardDTO;
import com.guide.stats.dto.GuideRecordExportRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.OutputStream;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 数据看板聚合（stats）：导诊运行、Agent 效能与知识库健康度实时只读聚合。
 *
 * <p>跨模块只读：guide_record / chat_message（chat）、dept / kb_doc / 切片计数（kb）。
 * 不建汇总表、不写任何业务表。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DashboardService {

    /** 主诉摘要截断长度（看板一行放不下整段主诉） */
    private static final int COMPLAINT_MAX = 40;
    private static final int TOP_DEPT_LIMIT = 8;

    public static final int EXPORT_MAX_ROWS = 10_000;
    public static final int EXPORT_MAX_DAYS = 90;
    static final int EXPORT_BATCH_SIZE = 500;
    private static final int EXPORT_COMPLAINT_MAX = 500;

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter EXPORT_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String[] WEEK_LABELS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private final GuideRecordMapper guideRecordMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final DeptMapper deptMapper;
    private final KbDocMapper kbDocMapper;
    private final KbDocService kbDocService;

    /** 看板首屏：4 张 KPI + 每日挂号转化趋势 + 热门科室分布 Top-8 */
    public DashboardDTO.OverviewVO overview(int days) {
        int window = days <= 0 ? 7 : Math.min(days, 90);
        LocalDate fromDate = LocalDate.now().minusDays(window - 1L);
        LocalDateTime from = fromDate.atStartOfDay();
        LocalDateTime prevFrom = from.minusDays(window);

        Conversion currentConv = conversion(from, null);
        Conversion previousConv = conversion(prevFrom, from);
        Adoption currentAdopt = adoption(from, null);
        Adoption previousAdopt = adoption(prevFrom, from);

        DashboardDTO.OverviewVO vo = new DashboardDTO.OverviewVO();
        vo.setDays(window);
        vo.setKpis(kpis(window, currentConv, previousConv, currentAdopt, previousAdopt));
        vo.setTrend(trend(fromDate, window));
        vo.setTopDepts(topDepts(from, currentConv.total()));
        vo.setSampleSize(currentAdopt.total());
        log.info("看板聚合：窗口 {} 天｜总导诊 {} 条（已挂号 {}）｜采纳样本 {} 条（top1 命中 {} / 代挂 {} / 改科 {}）",
                window, currentConv.total(), currentConv.registered(),
                currentAdopt.total(), currentAdopt.top1(), currentAdopt.agentTotal(), currentAdopt.agentModified());
        return vo;
    }

    /** 最近导诊记录分页（支持 all / blind / miss 筛选） */
    public PageUtil records(long current, long size) {
        return records(current, size, "all");
    }

    /** 最近导诊记录分页（按创建时间倒序，支持状态筛选） */
    public PageUtil records(long current, long size, String filter) {
        QueryWrapper<GuideRecord> wrapper = new QueryWrapper<GuideRecord>()
                .orderByDesc("created_at", "id");
        applyRecordFilter(wrapper, filter);

        Page<GuideRecord> page = guideRecordMapper.selectPage(PageUtil.page(current, size), wrapper);
        List<GuideRecord> rows = page.getRecords();
        if (rows.isEmpty()) {
            return PageUtil.of(page, record -> toVO(record, Map.of(), Map.of()));
        }
        Map<String, String> deptNames = deptNames(rows);
        Map<String, String> complaints = complaints(rows);
        return PageUtil.of(page, record -> toVO(record, deptNames, complaints));
    }

    /** 单条导诊记录的证据链快照（按需加载） */
    public DashboardDTO.RecordEvidenceVO evidence(String recordId) {
        GuideRecord record = recordId == null || recordId.isBlank() ? null : guideRecordMapper.selectById(recordId);
        if (record == null) {
            throw new BizException(ErrorCode.RECORD_NOT_FOUND);
        }
        List<GuideRecord> rows = List.of(record);
        Map<String, String> deptNames = deptNames(rows);
        Map<String, String> complaints = complaints(rows);
        DashboardDTO.RecordVO base = toVO(record, deptNames, complaints);

        DashboardDTO.RecordEvidenceVO vo = new DashboardDTO.RecordEvidenceVO();
        vo.setId(base.getId());
        vo.setTime(base.getTime());
        vo.setComplaint(base.getComplaint());
        vo.setRecDept(base.getRecDept());
        vo.setConfidence(base.getConfidence());
        vo.setActualDept(base.getActualDept());
        vo.setRegisterSource(base.getRegisterSource());
        vo.setResult(base.getResult());
        vo.setTone(base.getTone());
        vo.setEvidence(record.getEvidence());
        return vo;
    }

    /** 导诊记录导出预检：校验时间口径并返回命中总数（供前端确认弹窗核对上限） */
    public DashboardDTO.ExportCountVO countExportRecords(String filter, Integer days,
                                                         LocalDate startDate, LocalDate endDate) {
        TimeWindow window = resolveExportWindow(days, startDate, endDate);
        String normalizedFilter = normalizeFilter(filter);
        Long raw = guideRecordMapper.selectCount(buildExportWrapper(normalizedFilter, window.from(), window.toExclusive()));
        long count = raw == null ? 0L : raw;

        DashboardDTO.ExportCountVO vo = new DashboardDTO.ExportCountVO();
        vo.setCount(count);
        vo.setMaxRows(EXPORT_MAX_ROWS);
        vo.setExceeded(count > EXPORT_MAX_ROWS);
        return vo;
    }

    /** 导出前预检与护栏拦截：必须先于写入响应头执行，以便异常时能正常吐 JSON Result */
    public ExportPlan prepareExport(String filter, Integer days, LocalDate startDate, LocalDate endDate) {
        TimeWindow window = resolveExportWindow(days, startDate, endDate);
        String normalizedFilter = normalizeFilter(filter);
        Long raw = guideRecordMapper.selectCount(buildExportWrapper(normalizedFilter, window.from(), window.toExclusive()));
        long total = raw == null ? 0L : raw;

        if (total <= 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "当前条件下暂无可导出的导诊记录");
        }
        if (total > EXPORT_MAX_ROWS) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "当前筛选共 " + total + " 条，超过单次导出上限 " + EXPORT_MAX_ROWS + " 条，请缩小时间范围或筛选条件");
        }
        return new ExportPlan(normalizedFilter, window.from(), window.toExclusive(), total);
    }

    /** L2 同步流式导出：按 (created_at, id) 游标分批查询并流式写入 Excel，内存恒定且防深分页漂移 */
    public void writeExport(ExportPlan plan, OutputStream outputStream) {
        long startNanos = System.nanoTime();
        long written = 0L;
        LocalDateTime lastCreatedAt = null;
        String lastId = null;

        try (ExcelWriter excelWriter = EasyExcel.write(outputStream, GuideRecordExportRow.class)
                .autoCloseStream(false)
                .build()) {
            WriteSheet sheet = EasyExcel.writerSheet("导诊记录").build();

            while (written < EXPORT_MAX_ROWS) {
                int limit = (int) Math.min(EXPORT_BATCH_SIZE, EXPORT_MAX_ROWS - written);
                QueryWrapper<GuideRecord> wrapper = buildExportWrapper(plan.filter(), plan.from(), plan.toExclusive());
                if (lastCreatedAt != null && lastId != null) {
                    LocalDateTime cursorTime = lastCreatedAt;
                    String cursorId = lastId;
                    wrapper.and(w -> w.lt("created_at", cursorTime)
                            .or(o -> o.eq("created_at", cursorTime).lt("id", cursorId)));
                }
                wrapper.orderByDesc("created_at", "id").last("LIMIT " + limit);

                List<GuideRecord> batch = guideRecordMapper.selectList(wrapper);
                if (batch == null || batch.isEmpty()) {
                    break;
                }

                Map<String, String> deptNames = deptNames(batch);
                Map<String, String> complaints = complaints(batch, EXPORT_COMPLAINT_MAX);
                List<GuideRecordExportRow> exportRows = new ArrayList<>(batch.size());
                for (GuideRecord record : batch) {
                    exportRows.add(toExportRow(record, deptNames, complaints));
                }
                excelWriter.write(exportRows, sheet);
                written += batch.size();

                GuideRecord tail = batch.get(batch.size() - 1);
                lastCreatedAt = tail.getCreatedAt();
                lastId = tail.getId();
                if (batch.size() < limit || lastCreatedAt == null || lastId == null) {
                    break;
                }
            }
        }

        long costMs = (System.nanoTime() - startNanos) / 1_000_000L;
        log.info("导出导诊记录：filter={}｜窗口 {}~{}｜实际导出 {} 条｜耗时 {}ms",
                plan.filter(), plan.from(), plan.toExclusive() == null ? "now" : plan.toExclusive(), written, costMs);
    }

    // ---------------------------------------------------------------- KPI

    private List<DashboardDTO.KpiVO> kpis(int window, Conversion currentConv, Conversion previousConv,
                                          Adoption currentAdopt, Adoption previousAdopt) {
        List<DashboardDTO.KpiVO> kpis = new ArrayList<>(4);
        kpis.add(conversionKpi(window, currentConv, previousConv));
        kpis.add(adoptionKpi(currentAdopt, previousAdopt));
        kpis.add(blindSpotKpi());
        kpis.add(kbTodoKpi());
        return kpis;
    }

    private DashboardDTO.KpiVO conversionKpi(int window, Conversion current, Conversion previous) {
        double convRate = percent(current.registered(), current.total());
        DashboardDTO.KpiVO kpi = new DashboardDTO.KpiVO();
        kpi.setLabel("导诊转化");
        kpi.setValue(current.total() + " 次");
        kpi.setRing(current.total() == 0 ? "—" : Math.round(convRate) + "%");
        kpi.setPct(convRate / 100d);
        kpi.setWarn(false);

        if (current.total() == 0) {
            kpi.setTone("flat");
            kpi.setNote("近 " + window + " 天暂无导诊记录");
            return kpi;
        }
        if (previous.total() == 0) {
            kpi.setTone("flat");
            kpi.setNote("已挂号 " + current.registered() + " 次 · 上期无记录，不可比");
            return kpi;
        }
        double delta = convRate - percent(previous.registered(), previous.total());
        kpi.setTone(deltaTone(delta));
        kpi.setNote("已挂号 " + current.registered() + " 次 · 转化率 " + deltaText(delta));
        return kpi;
    }

    private DashboardDTO.KpiVO adoptionKpi(Adoption current, Adoption previous) {
        double ratio = percent(current.top1(), current.total());
        DashboardDTO.KpiVO kpi = new DashboardDTO.KpiVO();
        kpi.setLabel("推荐采纳率（Top-1）");
        kpi.setValue(current.total() == 0 ? "—" : String.format("%.1f%%", ratio));
        kpi.setRing(current.total() == 0 ? "—" : Math.round(ratio) + "%");
        kpi.setPct(ratio / 100d);
        kpi.setWarn(false);

        if (current.total() == 0) {
            kpi.setTone("flat");
            kpi.setNote("暂无已确认挂号的记录");
            return kpi;
        }
        String agentPart = "代挂 " + current.agentTotal() + " / 改科 " + current.agentModified();
        if (previous.total() == 0) {
            kpi.setTone("flat");
            kpi.setNote("上期无样本，不可比 · " + agentPart);
            return kpi;
        }
        double delta = ratio - percent(previous.top1(), previous.total());
        kpi.setTone(deltaTone(delta));
        kpi.setNote(deltaText(delta) + " · " + agentPart);
        return kpi;
    }

    private DashboardDTO.KpiVO blindSpotKpi() {
        long blind = guideRecordMapper.selectCount(Wrappers.<GuideRecord>lambdaQuery()
                .eq(GuideRecord::getLowConfidence, 1));
        long allRecords = guideRecordMapper.selectCount(Wrappers.<GuideRecord>lambdaQuery());
        return countKpi("低置信度盲区", "条", blind, allRecords,
                "系统把握不足，建议补充知识库文档", null);
    }

    private DashboardDTO.KpiVO kbTodoKpi() {
        long failedDocs = kbDocMapper.selectCount(Wrappers.<KbDoc>lambdaQuery()
                .eq(KbDoc::getStatus, DocStatus.FAILED));
        long allDocs = kbDocMapper.selectCount(Wrappers.<KbDoc>lambdaQuery());

        String note = failedDocs > 0
                ? "入库失败文档 " + failedDocs + " 份，请检查或重新处理"
                : "暂无入库失败文档";
        return countKpi("知识库待处理", "项", failedDocs, allDocs, note, "/admin/kb");
    }

    private DashboardDTO.KpiVO countKpi(String label, String unit, long count, long base, String note, String link) {
        DashboardDTO.KpiVO kpi = new DashboardDTO.KpiVO();
        kpi.setLabel(label);
        kpi.setValue(count + " " + unit);
        kpi.setRing(count > 999 ? "999+" : String.valueOf(count));
        kpi.setPct(base <= 0 ? 0d : Math.min(1d, (double) count / base));
        kpi.setTone("flat");
        kpi.setNote(note);
        kpi.setWarn(count > 0);
        kpi.setLink(link);
        return kpi;
    }

    // ---------------------------------------------------------------- 趋势

    private List<DashboardDTO.TrendVO> trend(LocalDate fromDate, int window) {
        QueryWrapper<GuideRecord> wrapper = new QueryWrapper<>();
        wrapper.select("DATE(created_at) AS d",
                        "SUM(CASE WHEN actual_dept_id IS NOT NULL THEN 1 ELSE 0 END) AS registered",
                        "SUM(CASE WHEN actual_dept_id IS NULL THEN 1 ELSE 0 END) AS unregistered")
                .ge("created_at", fromDate.atStartOfDay())
                .groupBy("DATE(created_at)")
                .orderByAsc("d");

        Map<String, long[]> byDate = new HashMap<>();
        for (Map<String, Object> row : guideRecordMapper.selectMaps(wrapper)) {
            byDate.put(String.valueOf(row.get("d")),
                    new long[]{toLong(row.get("registered")), toLong(row.get("unregistered"))});
        }

        List<DashboardDTO.TrendVO> trend = new ArrayList<>(window);
        for (int i = 0; i < window; i++) {
            LocalDate date = fromDate.plusDays(i);
            long[] counts = byDate.getOrDefault(date.format(DATE_FMT), new long[]{0, 0});
            DashboardDTO.TrendVO vo = new DashboardDTO.TrendVO();
            vo.setDate(date.format(DATE_FMT));
            vo.setLabel(weekLabel(date.getDayOfWeek()));
            vo.setRegistered(counts[0]);
            vo.setUnregistered(counts[1]);
            trend.add(vo);
        }
        return trend;
    }

    // ---------------------------------------------------------------- 热门科室

    private List<DashboardDTO.DeptDistVO> topDepts(LocalDateTime from, long windowTotal) {
        if (windowTotal <= 0) {
            return List.of();
        }
        QueryWrapper<GuideRecord> wrapper = new QueryWrapper<>();
        wrapper.select("rec_dept_id", "COUNT(*) AS cnt")
                .isNotNull("rec_dept_id")
                .ge("created_at", from)
                .groupBy("rec_dept_id")
                .orderByDesc("cnt")
                .last("LIMIT " + TOP_DEPT_LIMIT);

        List<Map<String, Object>> rows = guideRecordMapper.selectMaps(wrapper);
        if (rows.isEmpty()) {
            return List.of();
        }

        Set<String> deptIds = new HashSet<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("rec_dept_id");
            if (id != null) {
                deptIds.add(String.valueOf(id));
            }
        }
        Map<String, String> deptNames = fetchDeptNames(deptIds);
        Map<String, Long> chunkCounts = kbDocService.countChunksByDept();

        List<DashboardDTO.DeptDistVO> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String deptId = row.get("rec_dept_id") == null ? null : String.valueOf(row.get("rec_dept_id"));
            if (deptId == null) {
                continue;
            }
            long count = toLong(row.get("cnt"));
            DashboardDTO.DeptDistVO vo = new DashboardDTO.DeptDistVO();
            vo.setDeptId(deptId);
            vo.setName(deptNames.getOrDefault(deptId, "（已删除科室）"));
            vo.setCount(count);
            vo.setPct(round1(count * 100d / windowTotal));
            vo.setChunkCount(chunkCounts.getOrDefault(deptId, 0L));
            result.add(vo);
        }
        return result;
    }

    // ---------------------------------------------------------------- 记录列表

    private static void applyRecordFilter(QueryWrapper<GuideRecord> wrapper, String filter) {
        if ("blind".equalsIgnoreCase(filter)) {
            wrapper.eq("low_confidence", 1);
        } else if ("miss".equalsIgnoreCase(filter)) {
            wrapper.and(w -> w
                    .nested(n -> n.isNotNull("actual_dept_id").eq("top3_hit", 0))
                    .or()
                    .eq("register_source", RegisterSource.AGENT_MODIFIED.getCode()));
        }
    }

    private Map<String, String> deptNames(List<GuideRecord> rows) {
        Set<String> ids = new HashSet<>();
        for (GuideRecord row : rows) {
            if (row.getRecDeptId() != null) {
                ids.add(row.getRecDeptId());
            }
            if (row.getActualDeptId() != null) {
                ids.add(row.getActualDeptId());
            }
        }
        return fetchDeptNames(ids);
    }

    private Map<String, String> fetchDeptNames(Set<String> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, String> names = new HashMap<>();
        // 用 mapper 直查而不是 DeptService.listEnabled()：停用科室的历史记录也要显示科室名
        for (Dept dept : deptMapper.selectList(Wrappers.<Dept>lambdaQuery().in(Dept::getId, ids))) {
            names.put(dept.getId(), dept.getName());
        }
        return names;
    }

    private Map<String, String> complaints(List<GuideRecord> rows) {
        return complaints(rows, COMPLAINT_MAX);
    }

    /** 各会话的第一条患者消息 = 主诉（一次批量查，避免逐条回表） */
    private Map<String, String> complaints(List<GuideRecord> rows, int maxLen) {
        Set<String> sessionIds = new HashSet<>();
        for (GuideRecord row : rows) {
            if (row.getSessionId() != null) {
                sessionIds.add(row.getSessionId());
            }
        }
        if (sessionIds.isEmpty()) {
            return Map.of();
        }
        List<ChatMessage> messages = chatMessageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .in(ChatMessage::getSessionId, sessionIds)
                .eq(ChatMessage::getRole, MessageRole.USER)
                .orderByAsc(ChatMessage::getCreatedAt)
                .orderByAsc(ChatMessage::getId));
        Map<String, String> complaints = new HashMap<>();
        for (ChatMessage message : messages) {
            complaints.putIfAbsent(message.getSessionId(), abbreviate(message.getContent(), maxLen));
        }
        return complaints;
    }

    private DashboardDTO.RecordVO toVO(GuideRecord record, Map<String, String> deptNames,
                                       Map<String, String> complaints) {
        DashboardDTO.RecordVO vo = new DashboardDTO.RecordVO();
        vo.setId(record.getId());
        vo.setTime(record.getCreatedAt());
        vo.setComplaint(complaints.getOrDefault(record.getSessionId(), "—"));
        vo.setRecDept(deptNames.getOrDefault(record.getRecDeptId(), "—"));
        vo.setActualDept(record.getActualDeptId() == null ? null
                : deptNames.getOrDefault(record.getActualDeptId(), "—"));
        vo.setRegisterSource(record.getRegisterSource() == null ? null
                : record.getRegisterSource().getCode());
        vo.setConfidence(record.getConfidence() == null ? null
                : (int) Math.round(record.getConfidence() * 100));
        vo.setHasEvidence(record.getEvidence() != null && !record.getEvidence().isBlank());

        ResultStatus status = resolveResultStatus(record);
        vo.setResult(status.label());
        vo.setTone(status.tone());
        return vo;
    }

    private GuideRecordExportRow toExportRow(GuideRecord record, Map<String, String> deptNames,
                                             Map<String, String> complaints) {
        GuideRecordExportRow row = new GuideRecordExportRow();
        row.setTime(record.getCreatedAt() == null ? "—" : record.getCreatedAt().format(EXPORT_TIME_FMT));
        row.setComplaint(sanitizeExcelCell(complaints.getOrDefault(record.getSessionId(), "—")));
        row.setRecDept(sanitizeExcelCell(deptNames.getOrDefault(record.getRecDeptId(), "—")));
        row.setConfidence(record.getConfidence() == null ? "—" : Math.round(record.getConfidence() * 100) + "%");
        row.setActualDept(record.getActualDeptId() == null ? "—"
                : sanitizeExcelCell(deptNames.getOrDefault(record.getActualDeptId(), "—")));
        row.setRegisterSource(registerSourceLabel(record.getRegisterSource()));
        row.setResult(resolveResultStatus(record).label());
        return row;
    }

    private static ResultStatus resolveResultStatus(GuideRecord record) {
        if (record.getActualDeptId() == null) {
            return new ResultStatus("未反馈", "plain");
        }
        if (record.getTop1Hit() != null && record.getTop1Hit() == 1) {
            return new ResultStatus("top-1 命中", "ok");
        }
        if (record.getTop3Hit() != null && record.getTop3Hit() == 1) {
            return new ResultStatus("top-3 命中", "plain");
        }
        return new ResultStatus("未命中", "warn");
    }

    private static String registerSourceLabel(RegisterSource source) {
        if (source == null) {
            return "—";
        }
        return switch (source) {
            case MANUAL -> "自挂";
            case AGENT -> "代挂";
            case AGENT_MODIFIED -> "代挂·已改";
        };
    }

    private static TimeWindow resolveExportWindow(Integer days, LocalDate startDate, LocalDate endDate) {
        if ((startDate == null) != (endDate == null)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请同时指定开始日期和结束日期");
        }
        if (startDate != null) {
            if (startDate.isAfter(endDate)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "开始日期不能晚于结束日期");
            }
            long spanDays = ChronoUnit.DAYS.between(startDate, endDate) + 1;
            if (spanDays > EXPORT_MAX_DAYS) {
                throw new BizException(ErrorCode.PARAM_INVALID, "单次导出时间跨度不能超过 " + EXPORT_MAX_DAYS + " 天");
            }
            return new TimeWindow(startDate.atStartOfDay(), endDate.plusDays(1).atStartOfDay());
        }
        int window = (days == null || days <= 0) ? 7 : days;
        if (window > EXPORT_MAX_DAYS) {
            throw new BizException(ErrorCode.PARAM_INVALID, "单次导出时间跨度不能超过 " + EXPORT_MAX_DAYS + " 天");
        }
        return new TimeWindow(LocalDate.now().minusDays(window - 1L).atStartOfDay(), null);
    }

    private static String normalizeFilter(String filter) {
        return filter == null || filter.isBlank() ? "all" : filter.trim().toLowerCase(Locale.ROOT);
    }

    private static QueryWrapper<GuideRecord> buildExportWrapper(String filter, LocalDateTime from,
                                                              LocalDateTime toExclusive) {
        QueryWrapper<GuideRecord> wrapper = new QueryWrapper<>();
        applyRecordFilter(wrapper, filter);
        wrapper.ge("created_at", from);
        if (toExclusive != null) {
            wrapper.lt("created_at", toExclusive);
        }
        return wrapper;
    }

    /** 防止公式注入（= + - @ 开头前导单引号降级为纯文本）并压平换行/制表符 */
    static String sanitizeExcelCell(String raw) {
        if (raw == null || raw.isBlank()) {
            return "—";
        }
        String normalized = raw.replace("\r\n", " ")
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace('\t', ' ')
                .trim();
        if (normalized.isEmpty()) {
            return "—";
        }
        char first = normalized.charAt(0);
        if (!"—".equals(normalized) && (first == '=' || first == '+' || first == '-' || first == '@')) {
            return "'" + normalized;
        }
        return normalized;
    }

    // ---------------------------------------------------------------- 口径计数

    private Conversion conversion(LocalDateTime from, LocalDateTime toExclusive) {
        QueryWrapper<GuideRecord> wrapper = new QueryWrapper<>();
        wrapper.select("COUNT(*) AS total",
                        "SUM(CASE WHEN actual_dept_id IS NOT NULL THEN 1 ELSE 0 END) AS registered")
                .ge("created_at", from);
        if (toExclusive != null) {
            wrapper.lt("created_at", toExclusive);
        }
        Map<String, Object> row = guideRecordMapper.selectMaps(wrapper).stream().findFirst().orElse(Map.of());
        return new Conversion(toLong(row.get("total")), toLong(row.get("registered")));
    }

    private Adoption adoption(LocalDateTime from, LocalDateTime toExclusive) {
        QueryWrapper<GuideRecord> wrapper = new QueryWrapper<>();
        wrapper.select("COUNT(*) AS total",
                        "SUM(CASE WHEN top1_hit = 1 THEN 1 ELSE 0 END) AS top1_hit",
                        "SUM(CASE WHEN register_source IN ('agent', 'agent_modified') THEN 1 ELSE 0 END) AS agent_total",
                        "SUM(CASE WHEN register_source = 'agent_modified' THEN 1 ELSE 0 END) AS agent_modified")
                .isNotNull("actual_dept_id")
                .eq("low_confidence", 0)
                .ge("created_at", from);
        if (toExclusive != null) {
            wrapper.lt("created_at", toExclusive);
        }
        Map<String, Object> row = guideRecordMapper.selectMaps(wrapper).stream().findFirst().orElse(Map.of());
        return new Adoption(toLong(row.get("total")), toLong(row.get("top1_hit")),
                toLong(row.get("agent_total")), toLong(row.get("agent_modified")));
    }

    private static String deltaTone(double delta) {
        return delta > 0.05 ? "up" : delta < -0.05 ? "down" : "flat";
    }

    private static String deltaText(double delta) {
        String arrow = delta > 0.05 ? "↑ " : delta < -0.05 ? "↓ " : "— ";
        return String.format("%s%.1fpp 环比", arrow, Math.abs(delta));
    }

    private static String weekLabel(DayOfWeek dayOfWeek) {
        return WEEK_LABELS[dayOfWeek.getValue() - 1];
    }

    private static long toLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private static double percent(long numerator, long denominator) {
        return denominator <= 0 ? 0d : round1(numerator * 100d / denominator);
    }

    private static double round1(double value) {
        return Math.round(value * 10d) / 10d;
    }

    private static String abbreviate(String text, int max) {
        if (text == null || text.isBlank()) {
            return "—";
        }
        String trimmed = text.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max) + "…";
    }

    public record ExportPlan(String filter, LocalDateTime from, LocalDateTime toExclusive, long total) {
    }

    private record TimeWindow(LocalDateTime from, LocalDateTime toExclusive) {
    }

    private record ResultStatus(String label, String tone) {
    }

    private record Conversion(long total, long registered) {
    }

    private record Adoption(long total, long top1, long agentTotal, long agentModified) {
    }
}
