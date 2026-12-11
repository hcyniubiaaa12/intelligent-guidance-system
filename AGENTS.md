# CLAUDE.md —— 智能导诊系统 全局规范

## 0. 规范文档路由

@.claude/rules/README.md

## 1. 目录层级

### 1.1 前端（单工程，Vite）

```
frontend/
├── src/
│   ├── views/patient/   # 患者端（**手写 CSS、无组件库**；样式：导诊伙伴 方向 04）：对话、推荐卡片、健康档案、模拟挂号
│   ├── views/admin/     # 管理端（Element Plus，样式：曜石清瓷 Deep Slate & Clinical Teal）：看板、知识库、用户管理、LLM 配置
│   ├── views/common/    # 双端共用（新增）：登录/注册页
│   ├── api/             # HTTP 统一封装
│   ├── stores/          # Pinia：登录态、会话状态
│   ├── utils/           # SSE 客户端、纯规则模块（人体图/请求体/代挂对账等）
│   └── router/          # 路由守卫：admin 路由校验 ROLE_ADMIN
└── vite.config.js       # /api 代理到后端
```

- 患者端与管理端物理隔离，不互相 import
- 患者端视觉风格遵循 `.claude/rules/前端设计方案-患者端.md`（方向 04「导诊伙伴」），管理端遵循 `.claude/rules/前端设计方案-管理端.md`（「曜石清瓷」方案），均已定稿；新页面不得偏离对应方案的色板、字体与部件规范

### 1.2 后端（Maven 多模块）

```
backend/
├── common/     # 公共件：统一返回体、异常、工具类、常量；被所有模块依赖，不依赖任何业务模块
├── auth/       # 链路 D：Security + JWT 签发/校验、登录注册、角色权限、用户封禁状态校验；sys_config 运行时参数
├── chat/       # 链路 A：问诊对话编排、agent 工具循环（rag_search/recent_visits/register_dept、工具轨迹、预算/写工具安全防线与降级）、SSE 事件流（旧八事件 + status/tool_call/tool_result/meta）、会话/消息与挂号/单次改科落库、信息充足性判定与追问、敏感词入口前置校验
├── rag/        # RAG 检索层：查询改写→召回→重排→Prompt→解析
├── llm/        # LLM 适配层：DeepSeek 对话 / 阿里 embedding / 阿里 rerank / 阿里 DocumentMind 文档解析；唯一外部模型出口
├── kb/         # 链路 B：知识库管理、科室/文档/术语维护；唯一写向量库入口；文档解析（格式分流）与切分（三层策略）
├── async/      # 离线侧：入库流水线线程池 + 任务表编排（阶段推进；解析与切分在 kb）
├── feedback/   # 旁路观测：敏感词过滤日志（filter_log）与滑动窗口计数端口实现
├── stats/      # 统计看板：转化/采纳/盲区/热门科室/按需证据回放（纯读 chat + kb）
├── memory/     # 长期记忆：偏好/稳定背景的存储、抽取、按需召回、档案候选与控制面
└── admin/      # 启动器：聚合全部模块、controller 层、application.yml
```

### 1.3 本地临时文件

`temp/`：**临时文件、排查日志、一次性脚本产物一律放这里**（已 gitignore，不入库）；应用日志也写 `temp/logs/guide.log`。不要放在仓库根、桌面或系统临时目录——清理时找不到，提交时又容易误带。

## 2. 依赖规范（单向，禁止循环）

- 依赖方向：admin → 各业务模块 → rag → llm；所有模块 → common；禁止反向与循环。`chat → memory → auth/llm`（记忆读取与控制面），`memory` 不依赖 chat/rag/kb（会话与消息经 common 的 `SessionActivityPort` 由 chat 实现）
- rag 不依赖业务模块，不感知业务状态（会话、用户）；稳定背景召回经 common 的 `MemoryRecallPort`，由 chat 按「用户 + 会话」构造闭包传入，rag 只把已算好的 query 向量交给它
- **运行时参数一律经 `auth` 的 `SysConfigService` 读**（`sys_config` 表的属主是 auth）：chat 读检索/追问参数、kb 读切分参数、memory 读记忆参数，都是这一条边。它不是业务模块互相依赖——auth 只依赖 common，不成环；参数是全局配置，不是某个模块的领域能力。8 个 `memory.*` 键**不进管理端白名单**（没有管理端记忆配置页），改库即生效
- chat 不直连向量库/ES；模型调用只经 llm 适配层（`ChatModel`）；检索只经 rag（agent 循环的 `rag_search` 工具包装 `RagService.retrieve`，不得绕过它自建召回）
- kb 是唯一写向量库与 ES chunk 索引入口（上传流水线 + 种子语料）；**双写不是同一事务**——MySQL 在事务内，pgvector 走独立连接、ES 走 HTTP，都吃不到事务，故写入失败必须走写时补偿回删已写入的向量；**`user_memory_vec` 是唯一的写入例外**，归 memory 模块直写（记忆的事实源在 MySQL `user_memory`，向量只服务稳定背景的按需召回；不建 HNSW，写失败靠回填任务收敛）
- 健康档案（`user_health_profile`）**已退出检索层**：只注入生成提示词与证据快照，是硬警报的唯一来源；**别把档案重新塞回召回**。**档案候选未确认永远不进 prompt、不产生预警**——候选接受后才写档案
- 文档解析：`pdf`/`docx`/`png` 只经 `llm` 适配层调 DocumentMind（**唯一路径，不降级**）；`html` 走 Tika、`txt`/`md` 原生读；**Tika 不得接 pdf/docx**——降级路径会顺着依赖爬回来
- feedback 只做敏感词过滤日志旁路留痕与按用户滑动窗口计数实现；留痕旁路执行，不阻塞主流程
- async 线程池与在线导诊线程隔离，不共用
- 历史导诊记录只读不改（`actual_dept_id` 与 `register_source` 只由挂号确认/单次改科写入）
- JWT 登录态存 Redis，登出/过期即时失效；其余业务状态一律落库，不经 Redis

## 3. 中间件（只许用这些，不额外引入）

MySQL、PostgreSQL + pgvector、MinIO、Spring Security + JWT、MyBatis、Redis（存储用户登录 JWT）、Elasticsearch（chunk 全文检索 + 医疗术语加分）。
不引入消息队列、注册中心；新依赖先确认现有组件无法等价实现。
双库分工：MySQL 管事实，pgvector 管语义，ES 管全文检索与术语加分。

## 4. Git 提交规范

`<type>(<scope>): <subject>`，一次提交一件事。
type：feat / fix / docs / style / refactor / perf / test / chore。
scope：common / chat / kb / feedback / auth / admin / patient / rag / llm / async / stats / memory。

密钥安全：配置文件（application.yml、.env 等）含密钥/API Key 时，提交前必须提醒用户不要提交。
配置分工：`application.yml` 公共配置（占位符 `${...}`，提交）；`application-local.yml` 私密配置（真实密钥，不提交，已 gitignore）；`prompts.yml` 提示词配置（导诊主提示词/查询改写/话术，经 `spring.config.import` 引入，改提示词不改代码，启动时校验占位符完整性）。
日志：链路 A 关键节点（入口校验/召回/融合/精排/生成/解析/落库）打 INFO 且带轮次标记 `[sXXXXXX-rN]`（MDC `turn`），需要模型请求与召回明细时把 `com.guide.rag`/`com.guide.llm` 调到 DEBUG。
新增密钥流程：cp application.yml application-local.yml → 在 local 填真实值 → 正常启动（active 叠加覆盖）；同时更新 `application-local.yml.example` 模板（占位符，提交）。

## 5. 开发前置（开工前必读）

- 开始任何功能改动前，先读 `进度.md` 的**「总览」「已知坑」「下一步」三节**——各链路完成度、未接通的假数据点、已知坑都在这里；`进度-施工日志.md` **不必读**（只在考古单个功能当初怎么落地时才翻）
- 再读 `CONTEXT.md`（领域词汇表）：领域术语以它为准，代码、文档、接口命名与词表保持一致
- 遇到词表未覆盖的新领域概念，先把词条补进 `CONTEXT.md` 再写代码；发现用词与词表冲突，先改词表再动手

## 6. 功能完成后的校验（提交前逐项过）

- 数据流：entity / mapper / dto / 前端 api / 页面五处同步；检查统计看板、导出、关联页面是否漏改

- 检索存储双写：chunk 改动必须同步 pgvector 与 ES 两路，外加 MySQL 里的切片正文副本（三处）；**不是同一事务**——MySQL 在事务内，pgvector 与 ES 不在，失败靠写时补偿（回删已写向量）与删除补偿顺序收敛

- 约束：同 §2（无新中间件、依赖方向、LLM 适配层、埋点旁路、线程池隔离）

- 健康档案与记忆：档案只进 prompt / 快照、**不进检索**；`memory` 的抽取与召回是旁路（失败只 WARN，不阻塞对话）；**关闭自动记忆只停记忆、不停档案**；**未确认候选不进 prompt、不预警**；`user_memory_vec` 只写 `background_*`、不建 HNSW，写失败靠 `MemoryVectorBackfillJob` 回填

- 验证：后端编译通过；接口真实请求跑通；涉及链路 A/B/C/D 时核对基线文档对齐点

- 前端：改完 `frontend/` 跑 `npm run check`（人体图纯规则自检）。它已接进 **pre-commit 硬闸**——暂存区含 `frontend/` 才触发，断言失败拒绝提交；一次性启用 `git config core.hooksPath .githooks`（见 `.githooks/README.md`）

- 文档：涉及链路对齐点、参数、模块边界的改动，同步更新《总体架构与链路设计.md》（**总册**：全局约定 + 分册清单；四条链路与敏感词、管理端控制面各在 `docs/architecture/` 的一册里，改哪条链路就改哪一册）

- 进度：功能完成后立即回写——**过程记录**（完成内容、耗时、困难点与解法）写 `进度-施工日志.md`；**「总览」「已知坑」「下一步」三节**更新在 `进度.md`

- 校验：功能修改后检查 `.claude/rules/` 下**全部**文档是否过时（清单与触发条件见 §0 导入的索引，新增文档也要登记进去），CLAUDE.md 本身同样校验；过时即同步更新

### agent 工具循环（链路 A 新增校验项）

- 工具轨迹与存量迁移：`chat_tool_trace` append-only、无逻辑删除、不存 token；**存量库须跑 `scripts/sql/agent_tool_trace_migration.sql`**（缺表时 agent 第一轮直接 BadSqlGrammarException）与 **`scripts/sql/guide_record_register_source_migration.sql`**（幂等补 `guide_record.register_source` 列并将存量已挂号记录回填为 `manual`）
- 写工具（`register_dept`）五层安全防线：① 单库 ACID 事务原子关会话+写记录（`actual_dept_id`/`register_source`/`top1_hit`/`top3_hit` 同事务收口）；② 并发关会话 CAS 返回 0 时经 `LOCK IN SHARE MODE` 当前读回查，区分同轮/代挂幂等回包与并发输给手动挂号（绝不覆盖）；③ 已提交副作用锁（`committedBooking`）：撤下写工具、严禁重试、严禁降级旧链路、豁免 `mustRetrieve`/零检索出口硬闸、模型终答失败走确定性收尾文案（必含原卡硬警报原文，绝不弹 `error`）；④ 写工具执行前硬超时余量预检（`agent.write-tool-min-remaining-ms`，默认 `2000ms`），余量不足直接拒绝写库并短路提示（不降级旧链路），轨迹写失败只 WARN 不回滚挂号；⑤ 前端 SSE 断连自动静默对账，已代挂则原地只读收尾
- 证据预算：5k 主证据（子块 + 长期记忆）与 8k 父块背景双独立桶，只约束**当前轮**新检索（子块 5 条/次 `chunkId` 去重、父块 Top-3 `parentId` 去重、各自尾部截断且父块截断不置位主 `truncated`）；历史工具结果原样回放、不计入
- 降级纪律：只在用户**尚未看到任何 delta** 且本轮**未提交写工具副作用**时降级旧链路；`meta` 单点守卫恰好一次，降级时 agent 不补 `done`
- mustRetrieve 口径：`retrievals` 计**检索尝试**（失败/零命中都算），保证"症状类必须尝试检索"，不保证"有证据"
- 提示词布局：agent 静态 system（`diagnosis.agent-system-template` / `agent-tool-system-template`）不得混入任何按请求变化的值（启动校验拦截）；最新结论卡摘要等动态内容只进背景消息；`register_dept` 常驻工具清单；旧链路模板逐字不动
- 评测：链路 A 行为改动后跑 `eval/run.mjs`（至少 dry-run + 4 条 smoke），基线对比用后端 `--agent.enabled=false`

## Agent skills

### Code review

审查 agent（或任何执行代码审查的任务）开始前，**先读仓库根的 `REVIEW.md`**，按其中的 Bug 分级（P0 / P1 / P2）与输出约束（一次最多 5 个、P0 优先不受上限）执行审查。See `REVIEW.md`.

### Issue tracker

issue 与 spec 以本地 Markdown 形式存放在 `.scratch/<feature-slug>/`。See `docs/agents/issue-tracker.md`.

### Triage labels

五个角色标签沿用默认词表（`needs-triage` / `needs-info` / `ready-for-agent` / `ready-for-human` / `wontfix`）。See `docs/agents/triage-labels.md`.

### Domain docs

single-context：`CONTEXT.md`（领域词汇表）在仓库根。See `docs/agents/domain.md`.
