-- ============================================================
-- 管理端瘦身：移除审核队列、聚合归桶、根因归因与映射台账相关表/列/配置（2026-12-05）
--
-- 保留范围：track_event（三触点埋点）与 filter_log（敏感词过滤日志）完整保留。
-- 可重复执行：先查 information_schema 再删索引与列；删表用 DROP TABLE IF EXISTS。
--
-- 用法：
--   mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/drop_review_tables_migration.sql
-- ============================================================

USE `guide`;

DROP TABLE IF EXISTS `review_task`, `root_cause_log`, `root_cause`, `cluster_bucket`, `dept_mapping`;

DROP PROCEDURE IF EXISTS `_apply_drop_review_tables_migration`;
DELIMITER $$
CREATE PROCEDURE `_apply_drop_review_tables_migration`()
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'guide_record'
          AND INDEX_NAME = 'idx_gr_aggregated'
    ) THEN
        ALTER TABLE `guide_record` DROP INDEX `idx_gr_aggregated`;
    END IF;

    IF EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'guide_record'
          AND INDEX_NAME = 'idx_gr_bucket'
    ) THEN
        ALTER TABLE `guide_record` DROP INDEX `idx_gr_bucket`;
    END IF;

    IF EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'guide_record'
          AND COLUMN_NAME = 'bucket_id'
    ) THEN
        ALTER TABLE `guide_record` DROP COLUMN `bucket_id`;
    END IF;

    IF EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'guide_record'
          AND COLUMN_NAME = 'aggregated'
    ) THEN
        ALTER TABLE `guide_record` DROP COLUMN `aggregated`;
    END IF;
END$$
DELIMITER ;

CALL `_apply_drop_review_tables_migration`();
DROP PROCEDURE IF EXISTS `_apply_drop_review_tables_migration`;

DELETE FROM `sys_config` WHERE `config_key` = 'cluster.bucket.threshold';
