-- ============================================================
-- 存量库迁移：agent 工具调用轨迹表（chat_tool_trace）
-- 新库直接执行 mysql_init.sql；已存在的库执行本文件。
-- 可重复执行：CREATE TABLE IF NOT EXISTS，只建表、不改数据。
-- 背景：2026-12-02 live 验证发现存量 guide 库没有该表，
--       首轮 agent 调用直接 BadSqlGrammarException。
-- ============================================================

CREATE TABLE IF NOT EXISTS `chat_tool_trace` (
    `id`           VARCHAR(32)  NOT NULL,
    `session_id`   VARCHAR(32)  NOT NULL COMMENT '会话 id',
    `message_id`   VARCHAR(32)  NOT NULL COMMENT '触发该轮的用户消息 id（chat_message.id）',
    `seq`          INT          NOT NULL COMMENT '同轮内工具执行顺序，从 1 开始',
    `tool_call_id` VARCHAR(64)  NULL COMMENT '模型返回的 tool_call id',
    `tool_name`    VARCHAR(64)  NOT NULL COMMENT 'rag_search / recent_visits',
    `arguments`    JSON         NULL COMMENT '工具入参',
    `result`       JSON         NULL COMMENT '工具完整结果（不受当前轮 7k 证据截断影响）',
    `status`       VARCHAR(32)  NOT NULL COMMENT '枚举：ok / error / budget',
    `error_msg`    VARCHAR(512) NULL,
    `latency_ms`   INT          NULL,
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_ctt_session` (`session_id`),
    KEY `idx_ctt_message` (`message_id`)
) ENGINE=InnoDB COMMENT='agent 工具调用轨迹：上下文组装与评测溯源的持久化来源；只追加，无逻辑删除';
