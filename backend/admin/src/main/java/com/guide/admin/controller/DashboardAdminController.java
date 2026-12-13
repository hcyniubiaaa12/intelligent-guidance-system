package com.guide.admin.controller;

import com.guide.common.api.Result;
import com.guide.common.util.PageUtil;
import com.guide.stats.dto.DashboardDTO;
import com.guide.stats.service.DashboardService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/**
 * 管理端数据看板（仅 ROLE_ADMIN）：
 * 首屏聚合（4 张 KPI / 每日转化趋势 / 热门科室分布）+ 最近导诊记录分页 + L2 流式导出 + 按需证据回放。
 */
@RestController
@RequestMapping("/api/admin/dashboard")
@RequiredArgsConstructor
public class DashboardAdminController {

    private final DashboardService dashboardService;

    /** days 缺省 7（页面口径：近 7 天），上限 90 天 */
    @GetMapping("/overview")
    public Result<DashboardDTO.OverviewVO> overview(@RequestParam(defaultValue = "7") int days) {
        return Result.ok(dashboardService.overview(days));
    }

    @GetMapping("/records")
    public Result<PageUtil> records(@RequestParam(defaultValue = "1") long current,
                                    @RequestParam(defaultValue = "10") long size,
                                    @RequestParam(defaultValue = "all") String filter) {
        return Result.ok(dashboardService.records(current, size, filter));
    }

    @GetMapping("/records/export/count")
    public Result<DashboardDTO.ExportCountVO> exportCount(
            @RequestParam(defaultValue = "all") String filter,
            @RequestParam(required = false) Integer days,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return Result.ok(dashboardService.countExportRecords(filter, days, startDate, endDate));
    }

    @GetMapping("/records/export")
    public void exportRecords(
            @RequestParam(defaultValue = "all") String filter,
            @RequestParam(required = false) Integer days,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            HttpServletResponse response) throws IOException {
        DashboardService.ExportPlan plan = dashboardService.prepareExport(filter, days, startDate, endDate);
        String encodedName = URLEncoder.encode("导诊记录导出.xlsx", StandardCharsets.UTF_8).replace("+", "%20");
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Content-Disposition",
                "attachment; filename=\"guide-records.xlsx\"; filename*=UTF-8''" + encodedName);
        response.setHeader("Cache-Control", "no-store");
        dashboardService.writeExport(plan, response.getOutputStream());
        response.flushBuffer();
    }

    @GetMapping("/records/{id}/evidence")
    public Result<DashboardDTO.RecordEvidenceVO> evidence(@PathVariable String id) {
        return Result.ok(dashboardService.evidence(id));
    }
}
