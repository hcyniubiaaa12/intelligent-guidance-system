# SQL 初始化脚本

对应《数据库设计.md》v1.12。MySQL 管事实，pgvector 管语义。新环境按全量脚本初始化，已有环境按下文的存量库说明升级。

## 1. MySQL 初始化

```bash
mysql --default-character-set=utf8mb4 -uroot -p < scripts/sql/mysql_init.sql
```

包含当前全部 **22 张业务表、251 个字段**与初始数据（`admin` 默认账号与 **26 条** `sys_config` 默认配置）。

- **枚举约定**：状态与类型列统一存英文小写编码值（如 `ongoing` / `pending` / `add` / `remove`），Java 侧经 MyBatis-Plus `@EnumValue` 映射；布尔语义字段保持 `tinyint(0/1)`。
- **全表 `CREATE TABLE IF NOT EXISTS`**：新环境建库一次到位；**已有存量库重跑本文件不会修改已存在的表结构**（后续若演进表结构，仍须单独执行幂等 `ALTER` 并与 `mysql_init.sql` 对账）。
- ⚠️ `admin` 初始密码为示例 BCrypt 值（明文 `123456`），上线前请替换；连接参数配置于 `backend/admin/src/main/resources/application-local.yml`（不入库）。

### 存量 MySQL 升级

先停用所有旧版后端实例，按当前库版本选择脚本。新建库只需上面的初始化脚本。

| 当前库状态 | 执行范围 |
|---|---|
| v1.12，已有完整的 22 列设置表 | 核对下方第 5 组查询的字段和唯一键，无需重复升级 |
| 已完成 v1.11 升级，尚无设置表或只有 18 列 | 仅执行第 4 份 [mysql_user_settings.sql](mysql_user_settings.sql)，随后核对下方第 5 组查询 |
| 已完成 v1.10 升级 | 依次执行第 3、4 份 [mysql_patient_activity.sql](mysql_patient_activity.sql)、[mysql_user_settings.sql](mysql_user_settings.sql)，随后核对下方第 3、4、5 条查询 |
| 尚未完成 v1.10 升级 | 在独立连接中依次执行第 1、2、3、4 份脚本，逐项核对执行结果。旧版 MyBatis 默认查询包含 `user_memory.valid_from`，删列后只能运行已去掉该映射的版本 |

```bash
mysql --default-character-set=utf8mb4 -uroot -p guide < scripts/sql/mysql_write_guards.sql
mysql --default-character-set=utf8mb4 -uroot -p guide < scripts/sql/mysql_drop_unused_memory_valid_from.sql
mysql --default-character-set=utf8mb4 -uroot -p guide < scripts/sql/mysql_patient_activity.sql
mysql --default-character-set=utf8mb4 -uroot -p guide < scripts/sql/mysql_user_settings.sql
```

在 Windows 上，可从项目根目录启动 `mysql --default-character-set=utf8mb4 -uroot -p guide`，在 MySQL 客户端中按上表选择脚本。从 v1.10 升级时先运行 `SOURCE scripts/sql/mysql_patient_activity.sql`，再运行 `SOURCE scripts/sql/mysql_user_settings.sql`。完成后退出该连接。脚本均已在 MySQL 8.0.36 验证。

1. 第一份脚本按需追加 `user_health_profile.revision`（已有档案初始版本为 1）和 `chat_session.memory_idle_message_id`（初始为 NULL）。重复执行保留原值和旧配额。同步更新患者端，旧页面需重新打开档案再保存。
2. 第二份脚本短暂锁定 `user_memory`，检查包括软删除行在内的全部记忆。仅当起始日为标准可空日期列、无索引且全部为 NULL 时才以 `ALGORITHM=INSTANT` 删除该列。若返回 `ALREADY_ABSENT`，说明已完成。若返回 `SKIPPED`，列与数据均保留，请先核实非空值、字段定义和索引。遇到 SQL 报错时应退出连接释放锁，排查后再执行。
3. 第三份脚本按需创建 `chat_token_usage`，并在 `guide_record` 补充 `registered_at DATETIME NULL`。脚本可重复执行，不改写既有导诊记录。用量从新版服务收到模型响应时开始记录，旧消息不估算。用量采集和首次挂号时间口径见[总体架构与链路设计](../../总体架构与链路设计.md)。
4. 第四份脚本创建 `user_settings`，或为旧表逐列补齐 `companion_size`、`custom_companion_base`、`custom_companion_name`、`custom_companion_greeting`。重复执行保留原有偏好。默认大小为 72 px，自定义名称和问候语初始为空。九种字体共用 `font_family VARCHAR(32)`，不需要另加列。

先完成表结构核对，再启动支持 `PATCH /api/settings` 的后端，最后更新前端。回退到 v1.11 时可保留设置表。若回退到只识别旧字体或旧伙伴枚举的过渡版本，需要先核对其兼容性。

在目标业务库中执行以下只读查询，对照 [mysql_init.sql](mysql_init.sql) 核验。已有表的历史注释差异不影响字段读写。本次升级不改变 pgvector 表和 ES 映射，无需重建向量或全文索引。

```sql
-- 1. revision 为 BIGINT NOT NULL DEFAULT 1，memory_idle_message_id 为 VARCHAR(32) NULL
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND (TABLE_NAME, COLUMN_NAME) IN (
    ('user_health_profile', 'revision'), ('chat_session', 'memory_idle_message_id')
  );

-- 2. 仅有 observed_at、valid_to 和 status
SELECT COLUMN_NAME FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_memory'
  AND COLUMN_NAME IN ('observed_at', 'valid_from', 'valid_to', 'status')
ORDER BY ORDINAL_POSITION;

-- 3. 用量表 7 列和首次挂号时间 1 列，共 8 行。registered_at 为 DATETIME，可空
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND (TABLE_NAME = 'chat_token_usage'
       OR (TABLE_NAME = 'guide_record' AND COLUMN_NAME = 'registered_at'))
ORDER BY TABLE_NAME, ORDINAL_POSITION;

-- 4. 复合索引应有两行，依次为 session_id、created_at
SELECT INDEX_NAME, SEQ_IN_INDEX, COLUMN_NAME
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'chat_token_usage'
  AND INDEX_NAME = 'idx_ctu_session_time'
ORDER BY SEQ_IN_INDEX;

-- 5. 患者个性化设置表应有 22 列，主键为 id，uk_us_user 仅包含 user_id 且 NON_UNIQUE=0
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_settings'
ORDER BY ORDINAL_POSITION;
SELECT INDEX_NAME, NON_UNIQUE, COLUMN_NAME FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_settings';
```

**回退应用版本**时先停服。仅回退到 v1.10 可保留用量表和可空的 `registered_at`，无需删除已采集数据。只有目标旧版仍读取 `user_memory.valid_from` 且已确认该列被移除时，才执行以下语句恢复原有的全空列后再启动旧版。

```sql
ALTER TABLE user_memory ADD COLUMN valid_from DATE NULL COMMENT '有效期起（空=无期限）'
    AFTER observed_at, ALGORITHM=INSTANT;
```

## 2. PostgreSQL + pgvector 初始化（后执行）

```bash
psql -U postgres -c "CREATE DATABASE guide_vec;"
psql -U postgres -d guide_vec -f scripts/sql/pgvector_init.sql
```

包含 **2 张向量表**：
- `kb_chunk_vec`（RAG 知识切片向量，HNSW 余弦索引，embedding 维度 1024 对应阿里 `text-embedding-v3`）；
- `user_memory_vec`（长期记忆稳定背景向量，不建 HNSW，按 `(user_id, type)` 过滤后顺序扫描）。

若本地无 `psql` 客户端，可使用同目录下的单文件 JDBC 运行器 `scripts/sql/PgExec.java`（连接参数从 `PGVECTOR_URL` / `PGVECTOR_USER` / `PGVECTOR_PASSWORD` 环境变量读取）。

## 3. 启动种子语料与科室

应用启动且 `guide.seed.enabled=true`（默认关闭）时，按名称补齐 12 个预置科室，每个新增科室单独提交。前 7 个科室共 12 条鉴别语料，后 5 个科室需上传并完成文档入库后才会参与推荐。旧健康档案慢病数据由 `MemoryMigrationRunner` 在启动时幂等迁移至 `user_memory`。
