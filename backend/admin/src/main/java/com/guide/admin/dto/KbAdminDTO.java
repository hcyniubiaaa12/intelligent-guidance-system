package com.guide.admin.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端知识库（链路 B）的传输对象。
 *
 * <p>进度字段的写法是刻意的：**不给前端一个 0–100% 的总进度**。解析的百分比来自外部服务、
 * 写入的计数来自自己，两段耗时差着数量级，硬拼成一根条必须拍一个分段比例，而那个比例
 * 在任何一份文档上都不会对——症状是"卡在 60% 不动"，人读成"卡死了"，
 * 于是再点一次（那正是「同一文档同时跑两次入库」的触发条件，白付一次解析费）。
 */
public final class KbAdminDTO {

    private KbAdminDTO() {
    }

    /** 上传/重新处理的结果：交回 docId 与 taskId，前者定位文档、后者定位这一次运行 */
    @Getter
    @Setter
    public static class IngestVO {
        private String docId;
        private String taskId;
    }

    /** 文档行 = 文档当前态（kb_doc） + 最近一次运行（ingest_task） */
    @Getter
    @Setter
    public static class DocVO {
        private String id;
        private String title;
        private String deptId;
        private String deptName;
        private String status;
        private String failReason;
        /** retryable / fatal —— 决定「重新处理」按钮给不给 */
        private String failType;
        /** 能不能重新处理：有原文件的才能重跑（回流容器没有） */
        private Boolean reprocessable;
        private Integer chunkTotal;
        private Integer chunkDone;
        private LocalDateTime createdAt;
        private TaskVO task;
    }

    /** 最近一次运行：阶段 + 真实进度量 */
    @Getter
    @Setter
    public static class TaskVO {
        private String taskId;
        /** parse / split / embed / done */
        private String stage;
        /** running / success / failed */
        private String status;
        /** parse 阶段 = 100（百分比口径）；embed 阶段 = 切片数；split 阶段为 null */
        private Integer total;
        private Integer done;
        private String error;
    }

    /** 切片（「查看切片」抽屉）：只看标题与正文，不改——三处存储的正文以 MySQL 为准 */
    @Getter
    @Setter
    public static class ChunkVO {
        private String id;
        private String title;
        private String content;
        /**
         * 版面类型（枚举编码值：{@code title} / {@code text} / {@code table} / {@code figure} /
         * {@code image} / {@code formula} / {@code code} / {@code header} / {@code footer} /
         * {@code unknown}）。
         *
         * <p>**不是新采集的数据**：{@code kb_chunk.chunk_type} 一直有，只是此前没往这个 VO 上传，
         * 于是抽屉里"哪片是标题、哪片是表格"只能靠 {@code title == content} 猜——而标题片的正文
         * 与 title 列**就是同一个字符串**，两行长得一模一样，看起来像重复入库。
         */
        private String chunkType;

        private Integer seq;

        /**
         * 「这是本标题下第几块」——**派生数据，不落库**（2026-10-01 定案）。
         *
         * <p>{@code seq} 已给出文档内位置、{@code chunk_type} 已标出标题边界，一趟扫就能算出来，
         * 不值得为它加列、再同步 pgvector、再回填全部存量文档。
         *
         * <p>只有 {@code text} 片有值；标题片（它是节名本身）与表格片（它是整块语义单元）不占号，
         * 一律 null —— 前端见 null 就不显示。
         */
        private Integer noInSection;

        /** 所在节里 text 片的**总数**，与 {@link #noInSection} 配成「第 k 块 / 共 N 块」 */
        private Integer sectionTotal;

        /** 所属父块 id（存量、种子与标题片为 null） */
        private String parentId;

        /** 所属父块序号（平铺视图辅助展示所属父块） */
        private Integer parentSeq;
    }

    /** 父块（「查看切片 · 按父块分组」抽屉）：展示完整聚合上下文及其下属有序子块 */
    @Getter
    @Setter
    public static class ParentBlockVO {
        private String id;
        private Integer seq;
        private String title;
        private String content;
        private Integer childCount;
        private List<ChunkVO> children;
    }

    /**
     * 科室蓝本行（科室蓝本 tab 与上传表单的科室选项**共用一份**）。
     *
     * <p>含停用科室——停用只在导诊入口生效，知识库该挂哪个科室与它此刻开不开诊是两件事。
     * {@code chunkCount} 是该科室下所有文档的切片总数（切片表上没有科室列，由文档归属聚合而来）。
     */
    @Getter
    @Setter
    public static class DeptVO {
        private String id;
        private String name;
        private String location;
        private String intro;
        private Integer enabled;
        private Long docCount;
        private Long chunkCount;
    }

    /** 科室蓝本**新增/编辑共用**：改名 / 位置 / 简介 / 启停。name 必填且全库唯一（模型按名字回填科室） */
    @Getter
    @Setter
    public static class DeptUpdateReq {
        @NotBlank(message = "科室名不能为空")
        private String name;
        private String location;
        private String intro;
        private Boolean enabled;
    }

    /** 术语白名单行（**含停用**：停用只是不生效，行留着可重新启用） */
    @Getter
    @Setter
    public static class TermVO {
        private String id;
        private String term;
        /** part / symptom */
        private String type;
        /** llm_extract / manual */
        private String source;
        /**
         * 首次抽到该词的入库文档 id（人工新增为 null）。
         *
         * <p>只给列表页带 {@code docTitle}；单行响应（新增/编辑/启停）不带——
         * 那些场景页面不回显来源文档，多查一次只是浪费。
         */
        private String docId;
        /** 来源文档标题；文档已删除或人工新增时为 null（前端据此显示「文档已删除」/「—」） */
        private String docTitle;
        private Integer enabled;
    }

    /** 新增术语：只有词面与类型，**不放启用状态**——启停只有 toggle 一个入口 */
    @Getter
    @Setter
    public static class TermReq {
        /**
         * 词面。{@code @NotBlank} 只挡"完全没填"；长度、单字、内部空白这些**领域规则归 kb**
         * （{@code MedicalTermService.add}），这里不复制第二套，否则两处的文案迟早对不上。
         */
        @NotBlank(message = "术语不能为空")
        private String term;

        /** part / symptom（英文小写编码值）；不标 @NotBlank，由编排层给出可读的类型错误 */
        private String type;
    }

    /**
     * 批量启用待确认术语（管理端「待确认 N · 全部启用」）：前端把这 N 条的 id 交上来。
     *
     * <p><b>为什么是 id 清单而不是"全部"</b>：「全部启用」是不可撤销的大动作，而 id 清单让
     * "这次会动哪些词"在请求里就是确定的——前端照着待确认计数取的那一页传，数量不会因并发而漂移。
     * 上限 500 由编排层拦（防一次误点全库）。
     */
    @Getter
    @Setter
    public static class TermBatchEnableReq {
        private List<String> ids;
    }

    /** 分页结果（与其他管理端接口同一形状） */
    @Getter
    @Setter
    public static class PageVO<T> {
        private long total;
        private List<T> records;
    }
}
