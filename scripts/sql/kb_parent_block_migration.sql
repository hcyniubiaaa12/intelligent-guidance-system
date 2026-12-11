-- ============================================================
-- 知识库父子块升级：新建 kb_parent_block 表，并为 kb_chunk 幂等补齐 parent_id 列与索引
--
-- 为什么需要它：mysql_init.sql 全部是 CREATE TABLE IF NOT EXISTS，重跑不会改已存在的表；
-- 老库缺表/缺列时入库、检索回填与管理端切片查询会报 Unknown table / Unknown column。
--
-- 用法（MySQL CLI，不要用 JDBC 执行——本文件用了 DELIMITER）：
--   mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/kb_parent_block_migration.sql
--
-- 可重复执行：
--   1) kb_parent_block 使用 CREATE TABLE IF NOT EXISTS；
--   2) 补列前查 information_schema.COLUMNS，补索引前查 information_schema.STATISTICS；
--   3) 幂等写入 sys_config（kb.parent.enabled / kb.parent.max_length，不覆盖已存在配置）；
--   4) 存量切片与种子语料 parent_id 默认 NULL，100% 向前兼容。
-- ============================================================

USE `guide`;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库父块表：按小节与长度窗口聚合子块提供完整背景上下文，只存 MySQL，不建向量与 ES 索引';

DROP PROCEDURE IF EXISTS `_apply_kb_parent_block_migration`;
DELIMITER $$
CREATE PROCEDURE `_apply_kb_parent_block_migration`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'kb_chunk'
          AND COLUMN_NAME = 'parent_id'
    ) THEN
        ALTER TABLE `kb_chunk`
            ADD COLUMN `parent_id` VARCHAR(32) NULL
                COMMENT '所属父块 id（存量切片/种子语料/标题片为 NULL）'
                AFTER `doc_id`;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'kb_chunk'
          AND INDEX_NAME = 'idx_kc_parent'
    ) THEN
        ALTER TABLE `kb_chunk`
            ADD KEY `idx_kc_parent` (`parent_id`);
    END IF;
END$$
DELIMITER ;

CALL `_apply_kb_parent_block_migration`();
DROP PROCEDURE IF EXISTS `_apply_kb_parent_block_migration`;

INSERT INTO `sys_config` (`id`, `config_key`, `config_value`, `remark`) VALUES
('c30', 'kb.parent.enabled',    'true', '父子块切分开关（关闭时仅切分子块，不生成父块上下文）'),
('c31', 'kb.parent.max_length', '1400', '父块聚合上下文字符上限（400–2000）')
ON DUPLICATE KEY UPDATE `updated_at` = `updated_at`;
