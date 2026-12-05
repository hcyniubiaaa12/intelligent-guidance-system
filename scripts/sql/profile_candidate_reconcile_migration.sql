-- ============================================================
-- 档案候选对账升级：为 profile_candidate 幂等补齐 op / relation / compare_note 三列（2026-12-05）
--
-- 为什么需要它：mysql_init.sql 全部是 CREATE TABLE IF NOT EXISTS，重跑不会改已存在的表；
-- 老库缺列时读写 profile_candidate 会直接报 Unknown column。
--
-- 用法（MySQL CLI，不要用 JDBC 执行——本文件用了 DELIMITER）：
--   mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/profile_candidate_reconcile_migration.sql
--
-- 可重复执行：
--   1) 补列前分别查 information_schema.COLUMNS（MySQL 8 不支持 ADD COLUMN IF NOT EXISTS）；
--   2) op 默认值 'add'、relation 默认值 'new'，存量历史行自动兼容为「新增」且无需回填。
-- ============================================================

USE `guide`;

DROP PROCEDURE IF EXISTS `_apply_profile_candidate_reconcile_migration`;
DELIMITER $$
CREATE PROCEDURE `_apply_profile_candidate_reconcile_migration`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'profile_candidate'
          AND COLUMN_NAME = 'op'
    ) THEN
        ALTER TABLE `profile_candidate`
            ADD COLUMN `op` VARCHAR(16) NOT NULL DEFAULT 'add'
                COMMENT '操作枚举：add/remove'
                AFTER `field`;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'profile_candidate'
          AND COLUMN_NAME = 'relation'
    ) THEN
        ALTER TABLE `profile_candidate`
            ADD COLUMN `relation` VARCHAR(32) NOT NULL DEFAULT 'new'
                COMMENT '比较关系枚举：new/supplement/conflict'
                AFTER `status`;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'profile_candidate'
          AND COLUMN_NAME = 'compare_note'
    ) THEN
        ALTER TABLE `profile_candidate`
            ADD COLUMN `compare_note` VARCHAR(128) NULL
                COMMENT '模型给出的档案对照说明（≤40 字）'
                AFTER `relation`;
    END IF;
END$$
DELIMITER ;

CALL `_apply_profile_candidate_reconcile_migration`();
DROP PROCEDURE IF EXISTS `_apply_profile_candidate_reconcile_migration`;
