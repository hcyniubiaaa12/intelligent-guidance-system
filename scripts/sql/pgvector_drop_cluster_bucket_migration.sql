-- ============================================================
-- 管理端瘦身：移除 pgvector 聚类锚点表 cluster_bucket_vec（2026-12-05）
--
-- 用法：
--   psql -U postgres -d guide_vec -f scripts/sql/pgvector_drop_cluster_bucket_migration.sql
--   或 java -cp <postgresql.jar> scripts/sql/PgExec.java scripts/sql/pgvector_drop_cluster_bucket_migration.sql
-- ============================================================

DROP TABLE IF EXISTS cluster_bucket_vec;
