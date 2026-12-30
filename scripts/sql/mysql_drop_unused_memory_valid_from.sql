-- MySQL 8.0.36。选中目标库并停用旧后端后，在独立连接中执行。
-- 旧版 MyBatis 默认查询包含 valid_from。检查和删列之间禁止并发写入。
SET SESSION lock_wait_timeout = 5;
LOCK TABLES user_memory WRITE;

SELECT COUNT(*), MAX(DATA_TYPE = 'date' AND IS_NULLABLE = 'YES'
                     AND COLUMN_DEFAULT IS NULL AND EXTRA = '')
INTO @has_start, @standard_start
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_memory' AND COLUMN_NAME = 'valid_from';

-- 复合索引中的非首列可能没有 COLUMN_KEY 标记。
SELECT COUNT(*) INTO @start_indexes
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_memory'
  AND (COLUMN_NAME = 'valid_from' OR EXPRESSION LIKE '%valid_from%');

-- 包括逻辑删除行。列已移除时不能直接引用列名。
SET @has_values = 1;
SET @probe = IF(@has_start = 1,
    'SELECT EXISTS (SELECT 1 FROM user_memory WHERE valid_from IS NOT NULL) INTO @has_values',
    'SELECT 0 INTO @has_values');
PREPARE check_memory_start FROM @probe;
EXECUTE check_memory_start;
DEALLOCATE PREPARE check_memory_start;

SET @ddl = CASE
    WHEN @has_start = 0 THEN 'SELECT ''ALREADY_ABSENT'' AS valid_from_migration'
    WHEN @standard_start = 1 AND @start_indexes = 0 AND @has_values = 0 THEN
        'ALTER TABLE user_memory DROP COLUMN valid_from, ALGORITHM=INSTANT'
    ELSE 'SELECT ''SKIPPED: user_memory.valid_from contains data or has a custom definition'' AS valid_from_migration'
END;
PREPARE drop_memory_start FROM @ddl;
EXECUTE drop_memory_start;
DEALLOCATE PREPARE drop_memory_start;
UNLOCK TABLES;
