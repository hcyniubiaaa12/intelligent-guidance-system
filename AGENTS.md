# AGENTS.md —— 智能导诊系统 全局规范

## 0. 规范文档路由

@.claude/rules/README.md

## 1. 目录层级

### 1.1 前端（单工程，Vite）

```
frontend/
├── src/
│   ├── views/patient/   # 患者端（手写 CSS、无组件库；方向 04「导诊伙伴」）
│   ├── views/admin/     # 管理端（Element Plus；「曜石清瓷 Deep Slate & Clinical Teal」）
│   ├── views/common/    # 双端共用：登录/注册页
│   ├── api/             # HTTP 统一封装
│   ├── stores/          # Pinia：登录态、会话状态
│   ├── utils/           # SSE 客户端、纯规则模块（人体图/请求体/代挂对账等）
│   └── router/          # 路由守卫：admin 路由校验 ROLE_ADMIN
└── vite.config.js       # /api 代理到后端
```

- 患者端与管理端物理隔离、不互相 import，分别遵循 `.claude/rules/前端设计方案-患者端.md` 与 `前端设计方案-管理端.md`（由 `frontend/scripts/check-patient-ui.mjs` 与 `check-admin-ui.mjs` 守卫）。

### 1.2 后端（Maven 多模块）

```
backend/
├── common/     # 公共件：统一返回体、异常、工具类、常量；被所有模块依赖，不依赖任何业务模块
├── auth/       # 链路 D：Security + JWT 签发/校验、登录注册、角色权限、用户封禁校验；sys_config 运行时参数
├── chat/       # 链路 A：问诊对话编排、agent 工具循环（rag_search/recent_visits/register_dept、工具轨迹、五层写防线与降级）、SSE 事件流、挂号/单次改科落库、规则门槛与敏感词入口校验
├── rag/        # RAG 检索层：查询改写→召回→重排→Prompt→解析
├── llm/        # LLM 适配层：DeepSeek 对话 / 阿里 embedding / 阿里 rerank / 阿里 DocumentMind；唯一外部模型出口
├── kb/         # 链路 B：知识库管理、科室/文档/术语维护；唯一写向量库/ES 入口；文档解析与三层切分
├── async/      # 离线侧：入库流水线线程池 + 任务表编排（解析与切分在 kb）
├── feedback/   # 旁路观测：敏感词过滤日志（filter_log）与滑动窗口计数实现
├── stats/      # 统计看板：转化/采纳/盲区/热门科室/按需证据回放（纯读 chat + kb）
├── memory/     # 长期记忆：偏好/稳定背景存储、抽取、按需召回、档案候选与控制面
└── admin/      # 启动器：聚合全部模块、controller 层、application.yml
```

### 1.3 本地临时文件

`temp/`：临时文件、排查日志、一次性脚本产物及应用日志（`temp/logs/guide.log`）一律放这里（已 gitignore）；非 `temp/` 下的 `.log` 文件禁止暂存提交（由 `.githooks/pre-commit` 第 ④ 道闸拦截）。

## 2. 依赖规范（单向，禁止循环）

- 依赖方向：`admin → 各业务模块 → rag → llm`；所有模块 `→ common`；禁止反向与循环。`chat → memory → auth/llm`，`memory` 不依赖 chat/rag/kb（会话读取经 common `SessionActivityPort` 由 chat 实现）。
- `rag` 不感知业务状态；稳定背景召回经 common `MemoryRecallPort` 由 chat 构造闭包传入，复用已算好的 query 向量。
- 运行时参数统一经 `auth` 的 `SysConfigService` 读（8 个 `memory.*` 与 2 个 `ingest.*` 不进管理端白名单，改库即生效）。
- `chat` 不直连向量库/ES；模型调用只经 `llm`（`ChatModel`）；检索只经 `rag`（`RagService.retrieve`）。
- `kb` 是唯一写 pgvector 与 ES chunk 索引入口（MySQL 在事务内，pgvector/ES 不在，写入失败走写时补偿回删向量）；`user_memory_vec` 是唯一写入例外（归 `memory` 直写、不建 HNSW、失败靠回填任务收敛）。
- 健康档案（`user_health_profile`）**已退出检索层**：只注入生成提示词与证据快照，是硬警报唯一来源；未确认候选不进 prompt、不预警。
- 文档解析：`pdf`/`docx`/`png` 只经 `llm` 调 DocumentMind（不降级）；`html` 走 Tika、`txt`/`md` 原生读；Tika 不得接 `pdf`/`docx`。
- `feedback` 只做敏感词过滤日志旁路落库与滑动窗口计数；`async` 线程池与在线导诊隔离；历史导诊记录只读不改；JWT 登录态存 Redis，其余业务状态一律落库。

## 3. 中间件（只许用这些，不额外引入）

MySQL（事实）、PostgreSQL + pgvector（语义）、Elasticsearch（全文与术语加分）、MinIO（原件）、Redis（仅存 JWT）、Spring Security + JWT、MyBatis。不引入消息队列与注册中心。

## 4. Git 提交与配置规范

- 提交格式：`<type>(<scope>): <subject>`（scope：`common / chat / kb / feedback / auth / admin / patient / rag / llm / async / stats / memory`）。
- 配置分工：`application.yml`（占位符，提交）、`application-local.yml`（真实密钥，禁提交）、`prompts.yml`（外置提示词，启动校验占位符）；提交 `application-local.yml`/`.env` 或明文 API Key（如 `sk-...`）由 `.githooks/pre-commit` 第 ④ 道闸拦截。新增密钥须同步更新 `application-local.yml.example`。
- 链路 A 关键节点 INFO 日志带 MDC `[sXXXXXX-rN]` 轮次标记，明细看 `com.guide.rag`/`com.guide.llm` DEBUG。

## 5. 开发前置（开工前必读）

- 动代码前先读 `CONTEXT.md` 对齐领域术语，再按改动范围读《总体架构与链路设计.md》及对应 `docs/architecture/` 分册；新概念先补词表再写代码。

## 6. 功能完成后的校验与关键安全边界

- **自动化硬闸与回归**：
  - 前端：`cd frontend; npm run check`（覆盖纯规则模块 + 患者端/管理端 UI 静态守卫），已接入 `.githooks/pre-commit`（需启用 `git config core.hooksPath .githooks`）同时拦截基线文档 `.scratch/` 链接、密钥与错放 `.log` 并触发后端增量编译；提交前同步过 `npm run build`。
  - 后端：运行全量单测 `mvn -o -f backend/pom.xml -B test "-Dstdout.encoding=UTF-8"`（含 `EnumConventionTest`、`SchemaContractTest`、`AgentPromptLayoutTest` 等离线契约测试），并实测链路真实接口。
- **手检与同步**：chunk 改动须同步 MySQL / pgvector / ES 三处与写时/删除补偿；涉及链路对齐点、参数、边界时同步更新《总体架构与链路设计.md》及对应 `docs/architecture/` 分册，并复核 `.claude/rules/` 与本文件是否过时。
- **链路 A（agent 循环与代挂写工具）**：
  - 存量库迁移须执行 `scripts/sql/agent_tool_trace_migration.sql`、`guide_record_register_source_migration.sql`、`agent_checkpoint_migration.sql` 与 `kb_parent_block_migration.sql`。
  - `register_dept` 五层防线：① 单库 ACID 关会话+写记录；② CAS=0 经 `LOCK IN SHARE MODE` 当前读区分幂等与手动抢占（绝不覆盖）；③ `committedBooking` 置位后撤写工具、禁重试/降级、豁免零检索出口闸、终答失败走确定性文案（必含原卡硬警报、禁弹 `error`）；④ 写前预检 `agent.write-tool-min-remaining-ms`（默认 `2000ms`），轨迹失败不回滚挂号；⑤ 前端 SSE 断连静默对账并原地只读收尾。
  - 双证据桶（5k 主证据 + 8k 父块背景，各自尾部截断且父块不置位主 `truncated`、不进 `alertChunks()`；历史工具结果原样回放不计入）；仅未发 `delta` 且未提交写副作用时允许降级旧链路（`meta` 单点恰好一次）；`retrievals` 计检索尝试次数；静态 system 禁动态占位符；行为改动后跑 `eval/run.mjs`（对照用 `--agent.enabled=false`）。

## 7. 长期工程铁律

- **存量库结构不会自动升级**：`mysql_init.sql` / `pgvector_init.sql` 的 `CREATE TABLE IF NOT EXISTS` 对老库等于空操作；改表结构后必须对存量库单独执行幂等 `ALTER`，并用 `information_schema.COLUMNS` 与脚本对账（部署清单除 §6 所列 4 份迁移外，还须涵盖 `profile_candidate_reconcile_migration.sql`、`medical_term_seed_migration.sql` 等）。
- **逻辑删除的行仍占物理唯一键**：含 `deleted` + 物理 `UNIQUE KEY` 的表，插入/复活必须用自定义 `@Select` / `@Update`（绕开 `@TableLogic`）按物理行判存在与复活，避免逻辑删除后 INSERT 撞唯一键导致应用启动或写入崩溃（防线与白名单见 `.claude/rules/数据库设计.md` §0.1）。

## Agent skills

### Code review

审查前先读 `REVIEW.md`（P0/P1/P2 分级，一次最多 5 个、P0 不受上限）。See `REVIEW.md`.

### Issue tracker / Triage labels / Domain docs

issue 与 spec 放 `.scratch/<feature-slug>/`（See `docs/agents/issue-tracker.md`）；标签沿用默认 5 词（See `docs/agents/triage-labels.md`）；领域词表在 `CONTEXT.md`（See `docs/agents/domain.md`）。
