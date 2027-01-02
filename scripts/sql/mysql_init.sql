-- ============================================================
-- 智能导诊系统 MySQL 初始化脚本（管理事实数据）
-- 对应《数据库设计.md》v1.12，库字符集 utf8mb4
-- 公共字段：id varchar(32) 雪花主键 / deleted 逻辑删除 / created_at / updated_at
-- 枚举字段：一律存英文小写编码值，列宽统一 varchar(32)（见数据库设计 §0）
-- ============================================================

CREATE DATABASE IF NOT EXISTS `guide`
    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `guide`;

-- ------------------------------------------------------------
-- 1. 用户与鉴权（auth，链路 D）
-- ------------------------------------------------------------

CREATE TABLE IF NOT EXISTS `user` (
    `id`         VARCHAR(32)  NOT NULL COMMENT '雪花主键',
    `username`   VARCHAR(64)  NOT NULL COMMENT '用户名',
    `password`   VARCHAR(128) NOT NULL COMMENT '密码（加密）',
    `role`       VARCHAR(32)  NOT NULL COMMENT '枚举：patient/admin',
    `nickname`   VARCHAR(64)  NULL COMMENT '昵称',
    `status`     VARCHAR(32)  NOT NULL DEFAULT 'normal' COMMENT '枚举：normal/banned，登录时校验（封禁即拒绝）',
    `mute_until` DATETIME     NULL COMMENT '禁言截止时间：NULL 或已过期 = 未禁言。与 status 分离——禁言只禁发言、仍可登录，到期自动解除',
    `memory_enabled` TINYINT  NOT NULL DEFAULT 1 COMMENT '自动记忆开关 1/0：关闭只停抽取与注入，档案照常生效、旧记忆仍可见',
    `memory_extract_failed_at` DATETIME NULL COMMENT '上次记忆状态对账失败时间（可空）；下一次对账成功（含空结果）清空，患者端据此提示',
    `deleted`    TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除 0/1',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_username` (`username`)
) ENGINE=InnoDB COMMENT='用户表；管理员由初始化脚本创建';

CREATE TABLE IF NOT EXISTS `sensitive_word` (
    `id`         VARCHAR(32)  NOT NULL,
    `word`       VARCHAR(128) NOT NULL COMMENT '敏感词',
    `type`       VARCHAR(32)  NOT NULL COMMENT '枚举：banned 禁止词/watch 观察词',
    `hit_count`  INT          NOT NULL DEFAULT 0 COMMENT '命中次数',
    `enabled`    TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用/0 停用',
    `deleted`    TINYINT      NOT NULL DEFAULT 0,
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_sw_word` (`word`)
) ENGINE=InnoDB COMMENT='敏感词库（链路 A 入口前置校验）；管理端可维护、批量导入';

CREATE TABLE IF NOT EXISTS `user_violation` (
    `id`             VARCHAR(32) NOT NULL,
    `user_id`        VARCHAR(32) NOT NULL COMMENT '触发用户',
    `level`          VARCHAR(32) NOT NULL COMMENT '枚举：warn 警告/mute 禁言',
    `hit_type`       VARCHAR(32) NOT NULL COMMENT '触发词类型（枚举同 sensitive_word.type：banned/watch）',
    `hit_count`      INT         NOT NULL COMMENT '判定时窗口内命中词次（含本轮）',
    `window_minutes` INT         NOT NULL COMMENT '统计窗口（分钟），便于事后复现当时口径',
    `threshold`      INT         NOT NULL COMMENT '触发阈值（当时生效值）',
    `mute_until`     DATETIME    NULL COMMENT '禁言截止（level=mute 时与 user.mute_until 同值写入）',
    `occurred_at`    DATETIME    NOT NULL COMMENT '处置时间（滑动窗口计时的锚点）',
    `deleted`        TINYINT     NOT NULL DEFAULT 0,
    `created_at`     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_uv_user_time` (`user_id`, `occurred_at`)
) ENGINE=InnoDB COMMENT='用户违规处置留痕（敏感词/观察词按窗口累计后的警告与禁言）；只记录处置事实，不回写对话或导诊记录';

CREATE TABLE IF NOT EXISTS `sys_config` (
    `id`           VARCHAR(32)  NOT NULL,
    `config_key`   VARCHAR(64)  NOT NULL COMMENT '配置键：低置信度阈值/检索Top-K/Top-N/切分与父块参数/敏感词风控/长期记忆等',
    `config_value` VARCHAR(255) NOT NULL COMMENT '配置值',
    `remark`       VARCHAR(255) NULL COMMENT '说明',
    `deleted`      TINYINT      NOT NULL DEFAULT 0,
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_cfg_key` (`config_key`)
) ENGINE=InnoDB COMMENT='运行时可调配置字典表（管理端 16 项受管白名单 + 10 项运维/记忆参数）；LLM API Key/模型名不走本表（密钥不进库）';

-- 患者健康档案（选填，一人一份）——缩表后只保留性别/出生年/过敏/近期用药/近期手术；
-- 只注入生成提示词与证据快照，永远没有决定推荐科室的权力；
-- 历史导诊记录不回读本表（回放靠证据快照里的档案节点，见链路 A）
-- 旧列 age_range / history_* 保留但不再写、不再展示、不再注入：前者是出生年缺失时的只读兜底，
-- 后者只作迁移与回滚依据。
CREATE TABLE IF NOT EXISTS `user_health_profile` (
    `id`               VARCHAR(32)  NOT NULL,
    `user_id`          VARCHAR(32)  NOT NULL COMMENT '用户 id（一人一份）',
    `gender`           VARCHAR(32)  NULL COMMENT '枚举：male/female（选填；NULL=未填）',
    `birth_year`       SMALLINT     NULL COMMENT '出生年（1900–当前年；选填；NULL=未填）',
    `birth_month`      TINYINT      NULL COMMENT '出生月 1–12（选填；填了日必须有月；NULL=未填）',
    `birth_day`        TINYINT      NULL COMMENT '出生日（按当月天数含闰年；选填；不得晚于今天）',
    `age_range`        VARCHAR(32)  NULL COMMENT '旧年龄段区间：0-3/4-6/7-14/15-44/45-59/60+（缺出生年时只读兜底）',
    `history_tags`     JSON         NULL COMMENT '旧既往病史标签数组（只作迁移与回滚依据，不再写/展示/注入）',
    `history_other`    VARCHAR(512) NULL COMMENT '旧既往病史自由文本（保留不回写）',
    `medication_tags`  JSON         NULL COMMENT '近期用药标签数组',
    `medication_other` VARCHAR(512) NULL COMMENT '近期用药自由文本补充',
    `allergy_tags`     JSON         NULL COMMENT '过敏史标签数组（类别）',
    `allergy_other`    VARCHAR(512) NULL COMMENT '过敏史自由文本补充（具体药名等）',
    `surgery_tags`     JSON         NULL COMMENT '近期手术标签数组',
    `surgery_other`    VARCHAR(512) NULL COMMENT '近期手术自由文本补充',
    `revision`         BIGINT       NOT NULL DEFAULT 1 COMMENT '档案编辑版本，变更时递增',
    `deleted`          TINYINT      NOT NULL DEFAULT 0,
    `created_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_uhp_user` (`user_id`)
) ENGINE=InnoDB COMMENT='患者健康档案（用户级、一人一份、选填）；只作生成背景与硬警报来源，不参与科室排序与注号体系';

CREATE TABLE IF NOT EXISTS `health_tag` (
    `id`         VARCHAR(32)  NOT NULL,
    `term`       VARCHAR(128) NOT NULL COMMENT '标签词（用药/过敏/手术类别）',
    `type`       VARCHAR(32)  NOT NULL COMMENT '枚举：chronic 旧慢病（保留）/medication 用药/allergy 过敏/surgery 手术',
    `enabled`    TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用/0 停用；停用只作用于患者端选项加载，历史已选不受影响',
    `deleted`    TINYINT      NOT NULL DEFAULT 0,
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ht_term_type` (`term`, `type`)
) ENGINE=InnoDB COMMENT='健康档案标签词表（受控词汇）：患者端多选选项的唯一来源；管理端可启停';

CREATE TABLE IF NOT EXISTS `user_settings` (
    `id`                       VARCHAR(32) NOT NULL COMMENT '雪花主键',
    `user_id`                  VARCHAR(32) NOT NULL COMMENT '用户 id（一人一份）',
    `color_mode`               VARCHAR(32) NOT NULL DEFAULT 'light' COMMENT '枚举：system/light/dark',
    `font_family`              VARCHAR(32) NOT NULL DEFAULT 'system' COMMENT '界面与对话字体，见 UiFontFamily',
    `ui_font_size`             INT         NOT NULL DEFAULT 14 COMMENT '界面字号（12–18 px）',
    `content_font_size`        INT         NOT NULL DEFAULT 15 COMMENT '内容字体大小（13–22 px）',
    `turn_done_notify`         VARCHAR(32) NOT NULL DEFAULT 'unfocused' COMMENT '枚举：unfocused/always/off',
    `notify_booking_confirm`   TINYINT     NOT NULL DEFAULT 1 COMMENT '启用代挂确认通知 1/0',
    `notify_followup`          TINYINT     NOT NULL DEFAULT 1 COMMENT '启用追问提醒通知 1/0',
    `notify_companion`         TINYINT     NOT NULL DEFAULT 1 COMMENT '启用智能伙伴通知 1/0',
    `notify_sound`             VARCHAR(32) NOT NULL DEFAULT 'default' COMMENT '枚举：default/chime/drop/mute',
    `notify_profile_candidate` VARCHAR(32) NOT NULL DEFAULT 'push' COMMENT '枚举：push/in_app/off',
    `notify_visit_care`        VARCHAR(32) NOT NULL DEFAULT 'push_and_app' COMMENT '枚举：push_and_app/in_app/off',
    `companion_id`             VARCHAR(32) NOT NULL DEFAULT 'xiaoxing' COMMENT '枚举：xiaoxing/qingnang/nuandeng/custom',
    `companion_visible`        TINYINT     NOT NULL DEFAULT 0 COMMENT '是否显示悬浮智能伙伴 1/0',
    `companion_size`             INT         NOT NULL DEFAULT 72 COMMENT '悬浮伙伴边长（48–120 px）',
    `custom_companion_base`      VARCHAR(32) NOT NULL DEFAULT 'xiaoxing' COMMENT '自定义形象：xiaoxing/qingnang/nuandeng',
    `custom_companion_name`      VARCHAR(12) NOT NULL DEFAULT '' COMMENT '自定义伙伴名称（空表示未创建）',
    `custom_companion_greeting`  VARCHAR(60) NOT NULL DEFAULT '' COMMENT '自定义问候语，仅用于界面展示',
    `deleted`                  TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除 0/1',
    `created_at`               DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`               DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_us_user` (`user_id`)
) ENGINE=InnoDB COMMENT='患者个性化设置（外观、通知与智能伙伴，一人一份）';

-- ------------------------------------------------------------
-- 2. 会话与导诊（chat，链路 A）
-- ------------------------------------------------------------

CREATE TABLE IF NOT EXISTS `chat_session` (
    `id`         VARCHAR(32) NOT NULL,
    `user_id`    VARCHAR(32) NOT NULL COMMENT '用户 id',
    `status`     VARCHAR(32) NOT NULL DEFAULT 'ongoing' COMMENT '枚举：ongoing/closed；register_success 即置 closed',
    `ask_round`  INT         NOT NULL DEFAULT 0 COMMENT '追问轮次 0–3',
    `has_result` TINYINT     NOT NULL DEFAULT 0 COMMENT '0/1 已出导诊结论（仍可续聊）',
    `archived`   TINYINT     NOT NULL DEFAULT 0 COMMENT '0/1 患者把这条会话收进「已归档」（只是收纳，非删除；不参与列表主区，可随时取回）',
    `memory_extract_count` INT NOT NULL DEFAULT 0 COMMENT '本会话已被长期记忆抽取消费的次数（每会话上限 memory.extract.session.max，原子递增）',
    `memory_idle_message_id` VARCHAR(32) NULL COMMENT '最近一次空闲兜底申领对应的患者消息 id',
    `deleted`    TINYINT     NOT NULL DEFAULT 0,
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_cs_user` (`user_id`)
) ENGINE=InnoDB COMMENT='会话表：挂号关闭后继续发言才新开会话，出卡和归档不关闭会话';

CREATE TABLE IF NOT EXISTS `chat_message` (
    `id`         VARCHAR(32) NOT NULL,
    `session_id` VARCHAR(32) NOT NULL COMMENT '会话 id',
    `role`       VARCHAR(32) NOT NULL COMMENT '枚举：user/ai/question/info/notice（追问 question，资料回答 info，系统提示 notice）',
    `content`    TEXT        NOT NULL COMMENT '消息内容',
    `deleted`    TINYINT     NOT NULL DEFAULT 0,
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_cm_session` (`session_id`)
) ENGINE=InnoDB COMMENT='会话消息表';

CREATE TABLE IF NOT EXISTS `chat_token_usage` (
    `id`                VARCHAR(32) NOT NULL COMMENT '雪花主键',
    `session_id`        VARCHAR(32) NOT NULL COMMENT '归属会话，患者身份从 chat_session 取',
    `message_id`        VARCHAR(32) NOT NULL COMMENT '触发本轮的患者消息，续答沿用原消息',
    `prompt_tokens`     BIGINT      NULL COMMENT '输入量，已含缓存命中部分',
    `completion_tokens` BIGINT      NULL COMMENT '输出量',
    `total_tokens`      BIGINT      NULL COMMENT '模型返回的总量或完整输入加输出；未知保留 NULL',
    `created_at`        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收到用量的时间',
    PRIMARY KEY (`id`),
    KEY `idx_ctu_session_time` (`session_id`, `created_at`)
) ENGINE=InnoDB COMMENT='在线导诊对话模型调用用量，每次调用一行，只追加，不存正文';

CREATE TABLE IF NOT EXISTS `guide_record` (
    `id`              VARCHAR(32)   NOT NULL,
    `session_id`      VARCHAR(32)   NOT NULL COMMENT '会话 id（一条主诉一条导诊记录）',
    `rec_dept_id`     VARCHAR(32)   NOT NULL COMMENT '推荐科室 id',
    `confidence`      DECIMAL(5,4)  NULL COMMENT '置信度',
    `rec_top3`        JSON          NULL COMMENT 'Top3 候选快照（只写）',
    `low_confidence`  TINYINT       NOT NULL DEFAULT 0 COMMENT '0/1 布尔语义，不枚举化',
    `actual_dept_id`  VARCHAR(32)   NULL COMMENT '实际科室：挂号确认接口在 register_success 时同事务写入',
    `registered_at`   DATETIME      NULL COMMENT '首次成功挂号时间，改科不变；未挂号或旧数据可空',
    `register_source` VARCHAR(32)   NULL COMMENT '挂号方式/来源枚举：manual/agent/agent_modified；NULL=未挂号',
    `top1_hit`        TINYINT       NULL COMMENT '0/1',
    `top3_hit`        TINYINT       NULL COMMENT '0/1',
    `evidence`        JSON          NULL COMMENT '证据快照（只写，看板证据回放）',
    `deleted`         TINYINT       NOT NULL DEFAULT 0,
    `created_at`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_gr_session` (`session_id`),
    KEY `idx_gr_actual` (`actual_dept_id`)
) ENGINE=InnoDB COMMENT='导诊记录表；历史不回改，rec_top3/evidence 供看板统计与证据回放';

CREATE TABLE IF NOT EXISTS `chat_tool_trace` (
    `id`           VARCHAR(32)  NOT NULL,
    `session_id`   VARCHAR(32)  NOT NULL COMMENT '会话 id',
    `message_id`   VARCHAR(32)  NOT NULL COMMENT '触发该轮的用户消息 id（chat_message.id）',
    `seq`          INT          NOT NULL COMMENT '同轮内工具执行顺序，从 1 开始',
    `tool_call_id` VARCHAR(64)  NULL COMMENT '模型返回的 tool_call id',
    `tool_name`    VARCHAR(64)  NOT NULL COMMENT 'rag_search / recent_visits',
    `arguments`    JSON         NULL COMMENT '工具入参',
    `result`       JSON         NULL COMMENT '工具完整结果（不受本轮主证据与父块预算截断影响）',
    `status`       VARCHAR(32)  NOT NULL COMMENT '枚举：ok / error / budget',
    `error_msg`    VARCHAR(512) NULL,
    `latency_ms`   INT          NULL,
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_ctt_session` (`session_id`),
    KEY `idx_ctt_message` (`message_id`)
) ENGINE=InnoDB COMMENT='agent 工具调用轨迹：上下文组装与评测溯源的持久化来源；只追加，无逻辑删除';

CREATE TABLE IF NOT EXISTS `chat_checkpoint` (
    `id`                       VARCHAR(32) NOT NULL,
    `session_id`               VARCHAR(32) NOT NULL COMMENT '所属会话 id',
    `user_id`                  VARCHAR(32) NOT NULL COMMENT '所属患者 id',
    `user_message_id`          VARCHAR(32) NOT NULL COMMENT '触发本轮的用户消息 id（与 chat_tool_trace.message_id 对齐）',
    `status`                   VARCHAR(32) NOT NULL DEFAULT 'paused' COMMENT '枚举：paused / resuming / completed / discarded',
    `stage`                    VARCHAR(32) NOT NULL COMMENT '枚举：before_llm / tool_running / streaming_output',
    `parts_json`               JSON        NULL COMMENT '本轮采纳的部位声明（JSON 数组）',
    `must_retrieve`            TINYINT     NOT NULL DEFAULT 0 COMMENT '0/1 本轮是否必须检索下限',
    `terminal_tool_mode`       TINYINT     NOT NULL DEFAULT 1 COMMENT '0/1 本轮使用的终态协议模式',
    `partial_reply`            MEDIUMTEXT  NULL COMMENT '暂停前已通过 SSE delta 下发给患者的精确可见文本',
    `pending_tool_calls_json`  JSON        NULL COMMENT '同批尚未执行的剩余工具调用队列',
    `executed_batch_calls_json` JSON       NULL COMMENT '当前批次已发起的全部工具调用头信息',
    `evidence_state_json`      MEDIUMTEXT  NULL COMMENT '当前轮 EvidenceBudget 序列化快照',
    `turn_state_json`          JSON        NULL COMMENT '本轮 TurnState 预算计数与状态快照',
    `deleted`                  TINYINT     NOT NULL DEFAULT 0,
    `created_at`               DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`               DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_cc_session_status` (`session_id`, `status`),
    KEY `idx_cc_user` (`user_id`)
) ENGINE=InnoDB COMMENT='患者端 Agent 断点快照：支持暂停与恢复；不建 session 物理唯一键，防与逻辑删除冲突';

-- ------------------------------------------------------------
-- 3. 知识库（kb，链路 B）
-- ------------------------------------------------------------

CREATE TABLE IF NOT EXISTS `dept` (
    `id`         VARCHAR(32)  NOT NULL,
    `name`       VARCHAR(64)  NOT NULL COMMENT '科室名（模拟挂号科室范围）',
    `enabled`    TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用/0 停用；停用仅入口生效（chunk 留库不删、历史引用不受影响）',
    `location`   VARCHAR(128) NULL COMMENT '位置',
    `intro`      VARCHAR(512) NULL COMMENT '简介',
    `deleted`    TINYINT      NOT NULL DEFAULT 0,
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`)
) ENGINE=InnoDB COMMENT='科室管理';

CREATE TABLE IF NOT EXISTS `kb_doc` (
    `id`          VARCHAR(32)  NOT NULL,
    `dept_id`     VARCHAR(32)  NOT NULL COMMENT '科室 id',
    `title`       VARCHAR(255) NOT NULL COMMENT '文档标题',
    `file_url`    VARCHAR(512) NOT NULL COMMENT 'MinIO 链接',
    `status`      VARCHAR(32)  NOT NULL DEFAULT 'parsing' COMMENT '枚举：parsing/done/failed（状态机）',
    `fail_reason` VARCHAR(512) NULL COMMENT '失败原因',
    `fail_type`   VARCHAR(32)  NULL COMMENT '枚举：retryable/fatal',
    `chunk_total` INT          NULL COMMENT '切片总数',
    `chunk_done`  INT          NULL COMMENT '已向量化切片数',
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_kd_dept` (`dept_id`)
) ENGINE=InnoDB COMMENT='知识库文档表';

CREATE TABLE IF NOT EXISTS `kb_parent_block` (
    `id`          VARCHAR(32)  NOT NULL,
    `doc_id`      VARCHAR(32)  NOT NULL COMMENT '文档 id',
    `seq`         INT          NOT NULL COMMENT '父块序号（从 1 连续）',
    `title`       VARCHAR(255) NULL COMMENT '所属小节标题（无标题回落文档标题）',
    `content`     MEDIUMTEXT   NOT NULL COMMENT '父块聚合正文（仅助理解，不写 pgvector / ES）',
    `child_count` INT          NOT NULL DEFAULT 0 COMMENT '下属可检索子块数量（不含 title 片）',
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_kpb_doc_seq` (`doc_id`, `seq`)
) ENGINE=InnoDB COMMENT='知识库父块表：按小节与长度窗口聚合子块提供完整背景上下文，只存 MySQL，不建向量与 ES 索引';

CREATE TABLE IF NOT EXISTS `kb_chunk` (
    `id`         VARCHAR(32) NOT NULL,
    `doc_id`     VARCHAR(32) NOT NULL COMMENT '文档 id',
    `parent_id`  VARCHAR(32) NULL COMMENT '所属父块 id（存量切片/种子语料/标题片为 NULL）',
    `title`      VARCHAR(255) NULL COMMENT '切片标题（溯源引用）',
    `content`    TEXT        NOT NULL COMMENT '切片内容',
    `seq`        INT         NOT NULL COMMENT '切片序号',
    `chunk_type` VARCHAR(32) NOT NULL DEFAULT 'unknown' COMMENT '版面类型：title/text/table/figure/image/formula/code/header/footer/unknown',
    `deleted`    TINYINT     NOT NULL DEFAULT 0,
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_kc_doc` (`doc_id`),
    KEY `idx_kc_parent` (`parent_id`)
) ENGINE=InnoDB COMMENT='知识片段表：MySQL 存事实，向量在 pgvector 同步';

-- ------------------------------------------------------------
-- 4. 反馈观测（feedback，链路 C）
-- ------------------------------------------------------------

CREATE TABLE IF NOT EXISTS `filter_log` (
    `id`         VARCHAR(32) NOT NULL,
    `user_id`    VARCHAR(32) NOT NULL,
    `session_id` VARCHAR(32) NOT NULL,
    `word_id`    VARCHAR(32) NOT NULL COMMENT '命中敏感词 id',
    `action`     VARCHAR(32) NOT NULL COMMENT '枚举：blocked/watched',
    `matched_at` DATETIME    NOT NULL COMMENT '命中时间',
    `deleted`    TINYINT     NOT NULL DEFAULT 0,
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_fl_session` (`session_id`),
    KEY `idx_fl_user_time` (`user_id`, `matched_at`)
) ENGINE=InnoDB COMMENT='敏感词过滤日志，旁路落库不阻塞主流程；窗口计数与按词明细都按 (user_id, matched_at) 查';

-- ------------------------------------------------------------
-- 5. 离线任务（async，链路 B 流水线）
-- ------------------------------------------------------------

CREATE TABLE IF NOT EXISTS `ingest_task` (
    `id`         VARCHAR(32)  NOT NULL COMMENT 'taskId，幂等与重试以本键为准',
    `doc_id`     VARCHAR(32)  NOT NULL COMMENT '文档 id',
    `external_job_id` VARCHAR(128) NULL COMMENT '外部解析服务（DocumentMind）的任务号；两段式编排靠它重启后接着轮询',
    `stage`      VARCHAR(32)  NOT NULL DEFAULT 'parse' COMMENT '枚举：parse/split/embed/done',
    `status`     VARCHAR(32)  NOT NULL DEFAULT 'running' COMMENT '枚举：running/success/failed（任务表是权威状态）',
    `total`      INT          NULL COMMENT '总数',
    `done`       INT          NULL COMMENT '已处理数',
    `error`      VARCHAR(512) NULL COMMENT '错误信息',
    `deleted`    TINYINT      NOT NULL DEFAULT 0,
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_it_doc` (`doc_id`)
) ENGINE=InnoDB COMMENT='离线入库任务表：解析→切分→向量化→入库';

-- ------------------------------------------------------------
-- 6. 长期记忆（memory）
-- ------------------------------------------------------------

CREATE TABLE IF NOT EXISTS `user_memory` (
    `id`             VARCHAR(32)  NOT NULL,
    `user_id`        VARCHAR(32)  NOT NULL COMMENT '归属用户',
    `type`           VARCHAR(32)  NOT NULL COMMENT '枚举：preference / background_health / background_other',
    `mkey`           VARCHAR(32)  NOT NULL COMMENT '记忆键（≤8 字）',
    `mvalue`         VARCHAR(128) NOT NULL COMMENT '记忆值（≤60 字）',
    `retrieval_text` VARCHAR(256) NULL COMMENT '供 embedding 的扩展文本，不注入',
    `source_quote`   VARCHAR(512) NULL COMMENT '患者原话出处',
    `confidence`     DECIMAL(4,3) NULL COMMENT '抽取置信度 0–1',
    `observed_at`    DATETIME     NOT NULL COMMENT '观察时间：这条事实从哪一刻起被记住',
    `valid_to`       DATE         NULL COMMENT '有效期止（空=无期限）',
    `status`         VARCHAR(32)  NOT NULL DEFAULT 'active' COMMENT '枚举：active/expired',
    `deleted`        TINYINT      NOT NULL DEFAULT 0,
    `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_um_user_type` (`user_id`, `type`, `status`)
) ENGINE=InnoDB COMMENT='长期记忆：偏好与稳定背景（用户级、跨会话；带原话出处，可查可改可删）';

-- 档案候选：抽取出的、能落进档案字段的健康事实（过敏 / 用药 / 手术）。
-- **不是记忆**：不写 user_memory、不进 prompt、不产生预警；患者接受后才写 user_health_profile。
CREATE TABLE IF NOT EXISTS `profile_candidate` (
    `id`           VARCHAR(32)  NOT NULL,
    `user_id`      VARCHAR(32)  NOT NULL COMMENT '归属用户',
    `field`        VARCHAR(32)  NOT NULL COMMENT '枚举：allergy / medication / surgery',
    `op`           VARCHAR(16)  NOT NULL DEFAULT 'add' COMMENT '操作枚举：add/remove',
    `value`        VARCHAR(128) NOT NULL COMMENT '候选值（≤60 字）',
    `occurred_on`  VARCHAR(7)   NULL COMMENT '发生月份 YYYY-MM（用药=开始、手术=发生；过敏不用）',
    `source_quote` VARCHAR(512) NULL COMMENT '患者原话出处',
    `confidence`   DECIMAL(4,3) NULL COMMENT '抽取置信度 0–1',
    `status`       VARCHAR(32)  NOT NULL DEFAULT 'pending' COMMENT '枚举：pending/accepted/rejected/expired',
    `relation`     VARCHAR(32)  NOT NULL DEFAULT 'new' COMMENT '比较关系枚举：new/supplement/conflict',
    `compare_note` VARCHAR(128) NULL COMMENT '模型给出的档案对照说明（≤40 字）',
    `deleted`      TINYINT      NOT NULL DEFAULT 0,
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_pc_user_status` (`user_id`, `status`)
) ENGINE=InnoDB COMMENT='档案候选：二手健康事实，患者确认后才写档案；未确认不注入、不预警';

-- 只追加的审计日志：刻意不带 deleted/updated_at（没有更新语义，也没有软删除需求）
CREATE TABLE IF NOT EXISTS `user_memory_log` (
    `id`         VARCHAR(32)  NOT NULL,
    `memory_id`  VARCHAR(32)  NOT NULL COMMENT '被变更的记忆 id',
    `user_id`    VARCHAR(32)  NOT NULL COMMENT '归属用户',
    `op`         VARCHAR(32)  NOT NULL COMMENT '枚举：add/update/delete/merge/promote',
    `old_value`  VARCHAR(512) NULL COMMENT '变更前值（新增时为空）',
    `new_value`  VARCHAR(512) NULL COMMENT '变更后值（删除时为空）',
    `actor`      VARCHAR(32)  NOT NULL COMMENT '枚举：extract/user/migration',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_uml_memory` (`memory_id`),
    KEY `idx_uml_user` (`user_id`)
) ENGINE=InnoDB COMMENT='记忆变更审计：只追加，每次新增/修改/删除/合并/提升一行';

-- ------------------------------------------------------------
-- 初始化数据：管理员账号 + 默认配置（密码请用 BCrypt 重新生成后替换）
-- ------------------------------------------------------------

INSERT INTO `user` (`id`, `username`, `password`, `role`, `nickname`, `status`)
VALUES
('1', 'admin',   '$2a$10$cFq.XOvb3iQqj1AyM/Pv1eZYgA61LoOXza0g/hVpGLp1RPYhg6CCe', 'admin', '系统管理员', 'normal'),
('2', 'admin02', '$2a$10$cFq.XOvb3iQqj1AyM/Pv1eZYgA61LoOXza0g/hVpGLp1RPYhg6CCe', 'admin', '管理员二号', 'normal'),
('3', 'admin03', '$2a$10$cFq.XOvb3iQqj1AyM/Pv1eZYgA61LoOXza0g/hVpGLp1RPYhg6CCe', 'admin', '管理员三号', 'normal')
ON DUPLICATE KEY UPDATE `updated_at` = `updated_at`;

INSERT INTO `sys_config` (`id`, `config_key`, `config_value`, `remark`) VALUES
('c03', 'guide.low.confidence',      '0.5',  '低置信度阈值'),
('c05', 'retrieve.top.k',            '10',   '单路召回 Top-K（向量 / ES 各取）'),
('c06', 'retrieve.top.n',            '5',    '重排后 Top-N（进 Prompt）'),
('c07', 'chat.ask.max.rounds',       '3',    '追问轮数上限（超限强制出低置信度结论）'),
('c08', 'sensitive.window.minutes',      '60', '敏感词违规统计窗口（分钟，滑动窗口）'),
('c09', 'sensitive.banned.warn.count',   '10', '窗口内禁止词命中词次达此值 → 警告'),
('c10', 'sensitive.banned.mute.count',   '30', '窗口内禁止词命中词次达此值 → 禁言'),
('c11', 'sensitive.watch.warn.count',    '25', '窗口内观察词命中词次达此值 → 警告（不禁言）'),
('c12', 'sensitive.mute.minutes',        '60', '禁言时长（分钟，到期自动解除）'),
('c13', 'chunk.target.length',           '400',  '切分：目标切片长度（字），递归切尽量往它靠'),
('c14', 'chunk.max.length',              '800',  '切分：单切片上限（字），超过它必走递归切'),
('c15', 'chunk.model.min.length',        '1200', '切分：模型切触发长度（字），无标题的连续文本达到它才调模型'),
('c16', 'ingest.poll.interval.seconds',  '3',    '入库：轮询外部解析进度的间隔（秒）'),
('c17', 'ingest.parse.timeout.minutes',  '30',   '入库：单次解析总超时（分钟），超了标 failed 可重试'),
('c18', 'profile.tag.max',               '10',   '健康档案：每类标签（既往病史/长期用药/过敏史）最多可选条数'),
('c19', 'profile.text.max',              '50',   '健康档案：每个「其他」自由文本框最多字数'),
('c20', 'profile.text.total.max',        '120',  '健康档案：三个「其他」自由文本框合计最多字数（每框上限之外的总量闸，防「既往史挤掉用药史」）'),
('c21', 'memory.preference.max',             '5',    '长期记忆：偏好最多条数（满了由模型合并去重）'),
('c22', 'memory.background.max',             '10',   '长期记忆：稳定背景最多条数（满了提示患者整理，不静默淘汰）'),
('c23', 'memory.background.recall.top.k',    '3',    '长期记忆：背景召回 top-K'),
('c24', 'memory.background.recall.threshold','0.70', '长期记忆：背景召回余弦阈值'),
('c25', 'memory.extract.confidence.min',     '0.6',  '长期记忆：抽取结果最小置信度（低于它丢弃）'),
('c26', 'memory.extract.session.max',        '3',    '长期记忆：单会话最多抽取次数'),
('c27', 'memory.candidate.expire.days',      '30',   '档案候选：未处理自动失效天数'),
('c28', 'memory.block.chars',                '500',  '长期记忆：注入块总字数上限'),
('c30', 'kb.parent.max_length',                  '1400', '聚合父块的最大字数（400–20000）'),
('c31', 'chunk.structure.enabled',               'true', '切分：是否启用结构切块（按标题分节与父块聚合）'),
('c32', 'chunk.semantic.enabled',                'true', '切分：是否启用语义切块（句间词汇重合度断点）'),
('c33', 'chunk.llm.enabled',                     'true', '切分：是否启用大模型智能切块'),
('c34', 'chunk.recursive.overlap_chars',         '120',  '切分：递归子块尾部重叠字数'),
('c35', 'chunk.semantic.min_chars',              '240',  '切分：语义子块最小字数'),
('c36', 'chunk.semantic.max_chars',              '700',  '切分：语义子块最大字数'),
('c37', 'chunk.semantic.similarity_threshold',   '0.18', '切分：语义合并相似度阈值（0–1）'),
('c38', 'chunk.parent.semantic_min_chars',       '480',  '切分：父块语义最小字数'),
('c39', 'chunk.parent.semantic_max_chars',       '1600', '切分：父块语义最大字数'),
('c40', 'chunk.parent.overlap_chars',            '180',  '切分：父块递归裁切重叠字数'),
('c41', 'chunk.llm.max_chars',                   '3500', '切分：单次送给智能切块模型的最大字符数')
ON DUPLICATE KEY UPDATE `updated_at` = `updated_at`;
