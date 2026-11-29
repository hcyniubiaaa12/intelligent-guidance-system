-- ============================================================
-- 健康档案：出生日期补齐月 / 日（2026-11-29）
--
-- 为什么需要它：mysql_init.sql 全部是 CREATE TABLE IF NOT EXISTS，重跑不会改已存在的表；
-- 老库停在只有 birth_year 的结构上，应用保存出生月/日时会 Unknown column。
--
-- 用法（MySQL CLI，不要用 JDBC 执行——本文件用了 DELIMITER）：
--   mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/profile_birthdate_migration.sql
--
-- 可重复执行：补列先查 information_schema（MySQL 8 不支持 ADD COLUMN IF NOT EXISTS）。
-- 只补结构、不改数据：已有只填出生年的档案保持原样（日月为 NULL）。
-- ============================================================

USE `guide`;

DROP PROCEDURE IF EXISTS `_apply_profile_birthdate_migration`;
DELIMITER $$
CREATE PROCEDURE `_apply_profile_birthdate_migration`()
BEGIN
    -- 1) 出生月（1–12；填了日必须有月）
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_health_profile'
          AND COLUMN_NAME = 'birth_month'
    ) THEN
        ALTER TABLE `user_health_profile`
            ADD COLUMN `birth_month` TINYINT NULL
                COMMENT '出生月 1–12（选填；填了日必须有月；NULL=未填）'
                AFTER `birth_year`;
    END IF;

    -- 2) 出生日（按当月天数，含闰年；不得晚于今天）
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_health_profile'
          AND COLUMN_NAME = 'birth_day'
    ) THEN
        ALTER TABLE `user_health_profile`
            ADD COLUMN `birth_day` TINYINT NULL
                COMMENT '出生日（按当月天数含闰年；选填；不得晚于今天）'
                AFTER `birth_month`;
    END IF;
END$$
DELIMITER ;

CALL `_apply_profile_birthdate_migration`();
DROP PROCEDURE IF EXISTS `_apply_profile_birthdate_migration`;
