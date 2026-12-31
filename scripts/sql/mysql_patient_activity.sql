-- 选中业务库后执行，可重复运行。保留所有既有导诊记录，不推算历史 Token。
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

SET @ddl = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'guide_record' AND COLUMN_NAME = 'registered_at') = 0,
    'ALTER TABLE guide_record ADD COLUMN registered_at DATETIME NULL COMMENT ''首次成功挂号时间，改科不变；未挂号或旧数据可空'' AFTER actual_dept_id, ALGORITHM=INSTANT',
    'SELECT 1'
);
PREPARE add_registered_at FROM @ddl;
EXECUTE add_registered_at;
DEALLOCATE PREPARE add_registered_at;
