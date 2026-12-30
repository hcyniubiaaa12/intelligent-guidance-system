-- 先选中目标库。仅为存量表追加列，重复执行不会重置已有版本或改写历史业务数据。
SET @ddl = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_health_profile' AND COLUMN_NAME = 'revision') = 0,
    'ALTER TABLE user_health_profile ADD COLUMN revision BIGINT NOT NULL DEFAULT 1 COMMENT ''档案编辑版本，变更时递增'', ALGORITHM=INSTANT',
    'SELECT 1'
);
PREPARE add_profile_revision FROM @ddl;
EXECUTE add_profile_revision;
DEALLOCATE PREPARE add_profile_revision;

SET @ddl = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'chat_session' AND COLUMN_NAME = 'memory_idle_message_id') = 0,
    'ALTER TABLE chat_session ADD COLUMN memory_idle_message_id VARCHAR(32) NULL COMMENT ''最近一次空闲兜底申领对应的患者消息 id'', ALGORITHM=INSTANT',
    'SELECT 1'
);
PREPARE add_idle_message FROM @ddl;
EXECUTE add_idle_message;
DEALLOCATE PREPARE add_idle_message;
