# SQL 初始化脚本

对应《数据库设计.md》v0.7。双库分工：MySQL 管事实，pgvector 管语义。

## MySQL（先执行）

```bash
mysql -uroot -p < mysql_init.sql
```

包含：全部 20 张业务表（公共字段 id/deleted/created_at/updated_at）+ 初始数据（admin 账号 + 26 条默认 sys_config）。

**枚举字段**：状态列一律存英文小写编码值（如 `ongoing` / `parsing` / `pending`），列宽统一 `varchar(32)`；Java 侧由各模块 `enums` 包的枚举经 `@EnumValue` 自动装载，两端对齐关系见《数据库设计.md》§0 全字段枚举清单。布尔语义字段（`deleted`/`enabled`/`top1_hit` 等）保持 tinyint 0/1。

⚠️ admin 初始密码为示例 BCrypt 值（明文 `123456`），上线前请重新生成替换。

脚本即最终形态：历次增量（`has_result`、`mute_until` / `user_violation`、**患者健康档案两表 `user_health_profile` / `health_tag`（2026-10-03）**、敏感词与入库的 `sys_config`、`ingest_task.external_job_id`、`kb_chunk.chunk_type`、**长期记忆与档案候选三表及 `user.memory_enabled` / `chat_session.memory_extract_count` / 档案时间列（2026-11-14）**、**2026-12-05 移除审核队列与映射台账 5 张表及 `guide_record.aggregated`/`bucket_id`**）都已并入本文件。

⚠️ **全表都是 `CREATE TABLE IF NOT EXISTS`——重跑本脚本不会修改已存在的表。** 表已经建过、而后续版本改过列或索引时，重跑等于什么都没做，库会停在旧结构上。**改过表结构之后，对已有的库要单独执行一次迁移脚本。**

### 怎么查一个已有库漏了什么

把脚本灌进一个**临时库**，再拿两边真实的 `information_schema` 逐表、逐列、逐索引对——别靠读脚本肉眼看，列多、索引更多。

⚠️ 演练前先把脚本第 8 / 10 行的库名改掉：那里写死了 `CREATE DATABASE IF NOT EXISTS \`guide\`` + `USE \`guide\``，**直接 `mysql 临时库 < mysql_init.sql` 会灌到线上库去**（语句都幂等，不会损坏数据，但"临时库"是空的、结论全错）。

### 已知需要单独 ALTER 的四处

本机 2026-09-29（前两处）、2026-09-30（第三处）与 2026-10-18（第四处，术语来源追溯）已执行；别的环境照抄（都在 `guide` 库上）：

```sql
-- 审核任务的主科室列改过名：旧库是 result_dept_id
ALTER TABLE review_task RENAME COLUMN result_dept_id TO main_dept_id;

-- 台账键 (symptom, main_dept_id) 的唯一键是后加的：旧库只有普通索引 idx_dm_symptom，
-- 不补的话同键会静默堆出重复行（approve 的 upsert 是"先查后插"，没有唯一键兜不住并发）
ALTER TABLE dept_mapping DROP INDEX idx_dm_symptom, ADD UNIQUE KEY uk_dm_symptom_main (symptom, main_dept_id);

-- 会话归档（患者端「收纳」）：旧库没有 archived 列
ALTER TABLE chat_session ADD COLUMN archived TINYINT NOT NULL DEFAULT 0
    COMMENT '0/1 患者把这条会话收进「已归档」（只是收纳，非删除）' AFTER has_result;

-- 术语来源追溯：旧库没有 doc_id 列（模型抽取的词记下首次抽到它的文档；人工新增为 NULL）
ALTER TABLE medical_term ADD COLUMN doc_id VARCHAR(32) NULL
    COMMENT '首次抽到该词的入库文档（source=llm_extract）；人工新增为 NULL' AFTER source;
```

若某条索引在库里不存在，`DROP INDEX` 会报 `Can't DROP ... check that column/key exists`——把该子句去掉再执行即可。

### 长期记忆（memory）存量迁移

2026-11-14 起新增 `memory` 模块，老库要单独执行一次：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/memory_migration.sql
```

脚本可重复执行：补列先查 `information_schema`（MySQL 8 不支持 `ADD COLUMN IF NOT EXISTS`），
建表用 `CREATE TABLE IF NOT EXISTS`，配置用 `INSERT IGNORE`。只补结构，不删数据、不改旧列——
旧档案由 `MemoryMigrationRunner` 在应用启动后幂等迁移成长期记忆。

### 健康档案出生日期补月 / 日（2026-11-29）

出生日期从「只存年份」改为「年必填、月/日可空」后，老库要补两列：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/profile_birthdate_migration.sql
```

脚本可重复执行（先查 `information_schema`），只补结构、不改数据：已有只填年份的档案保持原样。

### agent 工具轨迹表 `chat_tool_trace`（2026-12-02）

agent 链路新增 `chat_tool_trace` 后，存量库要单独执行一次：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/agent_tool_trace_migration.sql
```

可重复执行（`CREATE TABLE IF NOT EXISTS`），只建表、不改数据。**不建这张表时，agent 第一轮就会
`BadSqlGrammarException: Table 'guide.chat_tool_trace' doesn't exist`，用户侧只看到 `error + done`。**

### 导诊记录挂号方式/来源 `guide_record.register_source`（2026-12-04）

`guide_record` 新增可空 `register_source` 列（`manual` / `agent` / `agent_modified`）后，存量库要单独执行一次：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/guide_record_register_source_migration.sql
```

可重复执行：先查 `information_schema` 补列，再将所有存量已挂号记录（`actual_dept_id IS NOT NULL AND register_source IS NULL`）幂等回填为 `manual`（保持既有自挂永久锁定语义），不触碰后续已标明来源的记录。

### 管理端瘦身：移除审核队列与映射台账表（2026-12-05）

下线审核队列、聚合归桶、根因归因与映射台账后，存量库执行一次幂等清理脚本（同步删 `guide_record.aggregated`/`bucket_id` 与 `sys_config` 里的 `cluster.bucket.threshold`，保留 `filter_log`）：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/drop_review_tables_migration.sql
```

### 下线三触点埋点表 `track_event`（2026-12-05）

存量库执行一次幂等清理脚本（仅删 `track_event`，完整保留 `filter_log`）：

```bash
mysql -uroot -p --default-character-set=utf8mb4 < scripts/sql/drop_track_event_migration.sql
```

## PostgreSQL + pgvector（后执行）

```bash
psql -U postgres -c "CREATE DATABASE guide_vec;"
psql -U postgres -d guide_vec -f pgvector_init.sql
```

包含：`kb_chunk_vec`（RAG 向量召回）与 `user_memory_vec`（长期记忆稳定背景），embedding 维度 1024 对应阿里 text-embedding-v3——**换 embedding 模型需同步修改维度并重建向量**。

存量库清理聚类锚点向量表 `cluster_bucket_vec`：

```bash
psql -U postgres -d guide_vec -f scripts/sql/pgvector_drop_cluster_bucket_migration.sql
```

`kb_chunk_vec` 除向量外还存 `doc_id`（行自证归属、按文档批量清理）、`title` / `content`（MySQL 切片正文的**副本**）与 `chunk_type`（版面类型，历史与未知为 `unknown`）。副本**只作人工排查用**：`searchChunks` 不 SELECT 它们，检索仍经 `ChunkTextProvider` 回填 MySQL——**MySQL 为准，副本不作数**，故 `kb_chunk` 只写不改（任何引入 UPDATE 路径的改动都要同步三处）。

脚本即最终形态：`doc_id` / `title` / `content` / `chunk_type` 都已并入本文件，不再单发迁移脚本。

同样受 `CREATE TABLE IF NOT EXISTS` 保护——**旧库不会因为重跑本文件而补上新列**。2026-09-29 已用 JDBC 探针（无 psql 客户端）核对过本机实库：两张表的列、HNSW 索引、`vector` 扩展与 `chunk_type` 默认值都与本文件一致，无需补 ALTER。

长期记忆的向量表 `user_memory_vec` 另有一份独立迁移脚本，老库执行一次即可：

```bash
psql -U postgres -d guide_vec -f scripts/sql/pgvector_memory_migration.sql
```

没有 psql 客户端时用 `scripts/sql/PgExec.java`（JDBC 单文件运行器，连接参数只从
`PGVECTOR_URL` / `PGVECTOR_USER` / `PGVECTOR_PASSWORD` 环境变量读）。

## 语料与科室（可挂号范围）

科室蓝本与知识片段由应用侧装载：`guide.seed.enabled=true`（默认开启）时启动即幂等装载
12 个科室——**它是挂号科室与知识库的唯一默认来源**，链路 B 上传流水线就绪后可关闭。
术语白名单**不在种子里**（2026-10-17 起）：空表是合法状态，由管理端人工新增或入库抽取生长。

幂等判据是**逐科室按名判存在**（`DeptService.findByName`）：已存在的科室跳过（不改它的
位置/简介/启停，那是运营动作），缺失的科室补建。**不要退回"科室表非空即跳过"**——那样在
已有数据的库上会整体跳过，往 `SeedCorpus.DEPTS` 里新增的科室永远装不进去（管理端虽有
「新增科室」入口，但种子应能自收敛到目标集合，不依赖人工补录）。

其中前 7 个科室各带 2 条鉴别语料（共 14 条，供 RAG 链路演示）；后 5 个科室
（内分泌科、泌尿外科、妇科、风湿免疫科、老年医学科）只建蓝本、**切片留空**，
语料走《docs/测试语料/健康档案语料/》的上传链路，`kb_doc.chunk_total=0` 是
「科室已建、语料待上传」的合法中间态。

连接参数写入 `backend/admin/src/main/resources/application-local.yml`（不提交）。
