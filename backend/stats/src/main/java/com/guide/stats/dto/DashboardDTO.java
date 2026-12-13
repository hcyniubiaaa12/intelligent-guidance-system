package com.guide.stats.dto;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 数据看板 DTO（管理端 Dashboard 页）。
 *
 * <p>口径字段刻意放在后端算完再下发：前端只负责展示、样式映射与路由跳转。
 */
public final class DashboardDTO {

    private DashboardDTO() {
    }

    /** KPI 卡：环形 + 标签 + 数值 + 附注 + 可选跳转路由 */
    @Getter
    @Setter
    public static class KpiVO {
        private String label;
        /** 主数值（比率类带 %，计数类带「次 / 条 / 项」） */
        private String value;
        /** 环内文字 */
        private String ring;
        /** 环形弧长比例 0–1 */
        private Double pct;
        /** 附注色调：up / down / flat */
        private String tone;
        /** 附注文案（环比等），null 表示不显示 */
        private String note;
        private Boolean warn;
        /** 点击卡片跳转的管理端路由（如 /admin/kb），不可点击为 null */
        private String link;
    }

    /** 每日导诊量（全部导诊记录）的挂号转化构成 */
    @Getter
    @Setter
    public static class TrendVO {
        /** yyyy-MM-dd */
        private String date;
        /** 周一…周日 */
        private String label;
        /** 已挂号（含自挂 / 代挂 / 代挂·已改） */
        private Long registered;
        /** 仅咨询未挂号 */
        private Long unregistered;
    }

    /** 热门科室分布：按窗口内推荐频次取 Top-N，并附当前知识库切片数 */
    @Getter
    @Setter
    public static class DeptDistVO {
        private String deptId;
        private String name;
        private Long count;
        /** 占窗口内全部导诊推荐次数的百分比 */
        private Double pct;
        /** 该科室当前在知识库中的有效切片数（用于识别资料缺口） */
        private Long chunkCount;
    }

    /** 看板首屏聚合 */
    @Getter
    @Setter
    public static class OverviewVO {
        private Integer days;
        private List<KpiVO> kpis;
        private List<TrendVO> trend;
        private List<DeptDistVO> topDepts;
        /** 推荐采纳率口径的有效已挂号样本量；0 表示还没有已确认挂号的记录 */
        private Long sampleSize;
    }

    /** 最近导诊记录行 */
    @Getter
    @Setter
    public static class RecordVO {
        private String id;
        private LocalDateTime time;
        /** 主诉摘要（该会话第一条患者消息，截断） */
        private String complaint;
        private String recDept;
        /** 置信度百分比（整数）；null = 模型未给合法值/兜底科室 */
        private Integer confidence;
        private String actualDept;
        /** 挂号方式/来源编码（manual / agent / agent_modified）；未挂号为 null */
        private String registerSource;
        /** 结果文案 */
        private String result;
        /** 结果色调：ok / plain / warn */
        private String tone;
        /** 是否存有可查看的证据快照 JSON */
        private Boolean hasEvidence;
    }

    /** 导诊记录导出预检条数 */
    @Getter
    @Setter
    public static class ExportCountVO {
        private Long count;
        private Integer maxRows;
        private Boolean exceeded;
    }

    /** 单条导诊记录的证据回放详情（按需加载） */
    @Getter
    @Setter
    public static class RecordEvidenceVO {
        private String id;
        private LocalDateTime time;
        private String complaint;
        private String recDept;
        private Integer confidence;
        private String actualDept;
        private String registerSource;
        private String result;
        private String tone;
        /** 原始证据快照 JSON */
        private String evidence;
    }
}
