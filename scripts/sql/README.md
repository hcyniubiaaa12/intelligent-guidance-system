# SQL 初始化与增量脚本

对应《数据库设计.md》v1.7。双库分工：MySQL 管事实，pgvector 管语义。

## 1. MySQL 初始化（新库执行）

```bash
mysql -uroot -p < scripts/sql/mysql_init.sql
```

包含当前全部 **21 张业务表**与初始数据（`admin` 默认账号与 **29 条** `sys_config` 默认配置）。

- **枚举约定**：状态与类型列统一存英文小写编码值（如 `ongoing` / `pending` / `add` / `remove`），Java 侧经 MyBatis-Plus `@EnumValue` 映射；布尔语义字段保持 `tinyint(0/1)`。
- **全表 `CREATE TABLE IF NOT EXISTS`**：新环境建库一次到位；**已有存量库重跑本文件不会修改已存在的表结构**。
- ⚠️ `admin` 初始密码为示例 BCrypt 值（明文 `123456`），上线前请替换；连接参数配置于 `backend/admin/src/main/resources/application-local.yml`（不入库）。

### 存量库增量迁移脚本

若存量库此前已初始化旧版本表结构，上线新版本前按需执行对应幂等脚本：

- **2026-12-11（知识库父子块切分与背景上下文）**：建 `kb_parent_block`、补 `kb_chunk.parent_id` 与索引，并写入 `kb.parent.enabled` / `kb.parent.max_length` 配置：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/kb_parent_block_migration.sql
```

- **2026-12-10（患者端 Agent 断点暂停与恢复）**：补建 `chat_checkpoint` 断点表：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/agent_checkpoint_migration.sql
```

- **2026-12-05（单次状态对账）**：依次补齐 `profile_candidate` 的 `op`、`relation`、`compare_note` 三列：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/profile_candidate_reconcile_migration.sql
```

### 可选：基础医学术语白名单种子

新环境若只跑启动种子语料、尚未经链路 B 上传文档，可按需导入 75 条基础部位/症状词（幂等 `INSERT IGNORE`，`source=manual`）：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/medical_term_seed_migration.sql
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

## 3. 种子语料与科室

应用启动且 `guide.seed.enabled=true`（默认开启）时，自动幂等装载 12 个科室蓝本及前 7 个科室共 14 条鉴别语料；旧健康档案慢病数据由 `MemoryMigrationRunner` 在启动时幂等迁移至 `user_memory`。
