-- ============================================================
-- 导诊记录：新增挂号方式/来源 register_source 并回填存量已挂号记录（2026-12-04）
--
-- 为什么需要它：mysql_init.sql 全部是 CREATE TABLE IF NOT EXISTS，重跑不会改已存在的表；
-- 老库缺 register_source 列时读写 guide_record 会直接 Unknown column。
--
-- 用法（MySQL CLI，不要用 JDBC 执行——本文件用了 DELIMITER）：
--   mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/guide_record_register_source_migration.sql
--
-- 可重复执行：
--   1) 补列先查 information_schema（MySQL 8 不支持 ADD COLUMN IF NOT EXISTS）；
--   2) 存量回填仅更新 actual_dept_id IS NOT NULL AND register_source IS NULL 的行，
--      统一标记为 'manual'（自挂永久锁定语义），不影响后续写入的 'agent' / 'agent_modified'。
-- ============================================================

USE `guide`;

DROP PROCEDURE IF EXISTS `_apply_guide_record_register_source_migration`;
DELIMITER $$
CREATE PROCEDURE `_apply_guide_record_register_source_migration`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'guide_record'
          AND COLUMN_NAME = 'register_source'
    ) THEN
        ALTER TABLE `guide_record`
            ADD COLUMN `register_source` VARCHAR(32) NULL
                COMMENT '挂号方式/来源枚举：manual/agent/agent_modified；NULL=未挂号'
                AFTER `actual_dept_id`;
    END IF;
END$$
DELIMITER ;

CALL `_apply_guide_record_register_source_migration`();
DROP PROCEDURE IF EXISTS `_apply_guide_record_register_source_migration`;

-- 存量已挂号记录全部回填为自挂（manual），保持永久锁定、不可修改的既有语义
UPDATE `guide_record`
SET `register_source` = 'manual'
WHERE `actual_dept_id` IS NOT NULL
  AND `register_source` IS NULL;
