# 智能导诊系统（Smart Medical Guidance System）

[![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.5-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Vue](https://img.shields.io/badge/Vue-3.4-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![Vite](https://img.shields.io/badge/Vite-5.2-646CFF?logo=vite&logoColor=white)](https://vitejs.dev/)
[![MyBatis-Plus](https://img.shields.io/badge/MyBatis--Plus-3.5.5-007396)](https://baomidou.com/)
[![pgvector](https://img.shields.io/badge/PostgreSQL-pgvector-336791?logo=postgresql&logoColor=white)](https://github.com/pgvector/pgvector)
[![Elasticsearch](https://img.shields.io/badge/Elasticsearch-BM25%20%2B%20Term%20Boost-005571?logo=elasticsearch&logoColor=white)](https://www.elastic.co/)

基于 **Spring Boot 3 + Vue 3 + Agentic RAG + 反馈回流闭环** 的智能医疗导诊系统。面向患者提供多轮症状问诊、可溯源科室推荐、健康档案硬警报与对话内受控代挂服务；面向运营与医学审核人员提供多格式知识库异步入库、错误模式聚合归桶、人工审核合成语料回流与实时统计看板。

> ⚠️ **医疗免责声明**：本系统仅提供就医科室导诊建议与流程演示，不构成临床诊断或处方依据；如遇急危重症请立即前往急诊或拨打急救电话。

---

## 项目定位

传统「大模型套壳问答」在医疗导诊场景下存在四个核心痛点：**依据不可溯源**、**缺信息就乱猜科室**、**无法从历史误判中持续进化**、**引入写操作工具后缺乏事务与一致性防线**。

本系统围绕**四条主干链路（A 导诊对话 / B 知识库入库 / C 反馈闭环 / D 鉴权治理）**进行工程化落地：

1. **有界 Agentic RAG 导诊（链路 A）**：
   - 入口先经「敏感词滑动窗口累计处置 + 规则硬门槛（`ruleGate`）」零成本挡掉违规与无信号输入；
   - 进入有界 Agent 工具循环（预算封顶、软硬超时、前缀缓存逐字节稳定），由模型自主调用 `rag_search`（pgvector 语义 + ES BM25 术语加分 → RRF 融合 → 重排）与 `recent_visits`（未归档就诊历史），并通过**三分强 Schema 终态工具**（`ask_followup` / `answer_info` / `submit_recommendation`）+ 首字段 `reply` 实时流式推送输出可溯源的 Top3 结论卡；
   - 支持**人体图交互式部位声明**与**对话内受控代挂**（`register_dept`）：限定最新结论卡 Top3、低置信度硬拒绝、触发健康档案硬警报时强制复述，并具备**五层写工具安全防线**与**「代挂可自改 1 次、自挂不可改」**权限模型。
2. **健康档案与长期记忆双层画像**：
   - **健康档案**（性别 / 出生日期 / 过敏史 / 近期用药 / 近期手术）由患者确认，**退出检索层**、只注入生成上下文与不可变证据快照，作为**硬警报的唯一来源**；
   - **长期记忆**（表达偏好全量注入 + 稳定背景 pgvector/词面双路按需召回 + 档案候选确认制）独立异步抽取与两阶段判重（P1 抽取 + P2 判重），支持患者可见、可改、可删与自动记忆一键开关。
3. **多格式知识库三写一致入库（链路 B）**：
   - 文档按格式分流（`pdf/docx/png` 走阿里云 DocumentMind、`html` 走 Tika、`txt/md` 原生解析）→ 三层递进切分（结构切 → 模型切 + 逐字产出校验 → 递归切）→ 入库即术语抽取 → 两段式异步编排落库 MySQL / pgvector / Elasticsearch，辅以写时补偿与删除补偿顺序保证多存储收敛。
4. **以人工审核为质量闸门的反馈闭环（链路 C）**：
   - 对比「推荐科室」与「患者实际挂号科室（含代挂后单次改科结果）」，离线批处理将 Top3 未命中样本按方向进行两级归桶（症状归一化精确归桶 → 锚点向量余弦语义归桶），达到阈值自动升级待审；
   - 管理员审核时可回放当时不可变的**证据快照**、标注错误根因并预览编辑**鉴别诊断合成 chunk**，经人工 `approve` 前向回流写入知识库，不回改历史导诊记录。

---

## 核心特性一览

| 维度 | 核心能力 |
|------|----------|
| **患者端体验** | 手写原生 CSS（零组件库，方向 04「导诊伙伴」设计系统）、支持游客预览与草稿暂存、正反面 13 区人体图部位声明、实时 SSE 阶段提示、多轮对话与结论卡溯源引用、对话内代挂成功卡与原地只读收尾、SSE 断连静默对账、挂号页三态（首次确认 / 代挂单次改科 / 锁定态）、会话归档与历史回放 |
| **管理端控制台** | Element Plus（方案 B3「冷靛控制台」）、五页全接通：数据看板（准确率 KPI / 每日趋势 / 错误根因分布 / 最近导诊记录含挂号方式标签）、审核队列（待归桶计数 / 证据链回放 / 根因归因 / 合成语料预览与入库 / 修正重审）、知识库管理（科室蓝本 / 文档入库与切片 / 映射台账 / 术语白名单）、用户与敏感词治理（封禁 / 滑动窗口警告与禁言）、LLM 与运行时参数配置 |
| **工程与可靠性** | Maven 11 模块严格单向依赖、静态 system 前缀缓存优化（实测缓存命中率 87%+）、写工具五层安全防线（ACID 事务 + `LOCK IN SHARE MODE` 并发回查 + 已提交副作用锁与确定性兜底 + 硬超时余量预检 + 前端断连对账）、985 条后端单测 + 9 组前端纯规则自检 + Git pre-commit/pre-merge 硬闸 + 100 条金标评测集（`eval/`） |

---

## 技术栈

### 后端（Java 17 · Maven 多模块）

| 分类 | 技术选型 | 说明 |
|------|----------|------|
| 核心框架 | Spring Boot `3.2.5`、Spring Security、Spring MVC (SSE) | 统一单体多模块架构，在线流式响应基于 `SseEmitter` |
| 持久层与鉴权 | MyBatis-Plus `3.5.5`、`jjwt 0.12.5`、Springdoc OpenAPI `2.5.0` | 逻辑删除 + 小写 `@EnumValue` 规范；JWT 登录态存 Redis 即时失效 |
| 模型与文档解析 | DeepSeek Chat API（流式 Function Calling + JSON Mode）、阿里云 DashScope（`text-embedding-v3` 1024 维 + `qwen3-rerank`）、阿里云 DocumentMind、Apache Tika `2.9.4`（仅 HTML） | 全部外部模型调用收敛至 `llm` 唯一适配层，带四档 HTTP/流式静默超时 |
| 数据存储与中间件 | **MySQL**（事实数据）、**PostgreSQL + pgvector**（HNSW 切片向量 / 聚类锚点 / 记忆背景向量）、**Elasticsearch**（chunk BM25 全文检索 + 医疗术语加分）、**Redis**（JWT 登录态）、**MinIO**（原始文档对象存储） | 严守轻量中间件边界，无额外 MQ / 注册中心，异步入库由独立线程池 + 任务表编排 |

### 前端（Vue 3 · 单工程双端物理隔离）

| 分类 | 技术选型 | 说明 |
|------|----------|------|
| 基础框架 | Vue `3.4`、Vite `5.2`、Vue Router `4.3`、Pinia `2.1`、Axios `1.20` | `/api` 代理转发至后端；路由守卫按角色隔离患者端与管理端 |
| 患者端 UI | **手写 CSS**（无第三方组件库） | `src/views/patient/` 与 `src/components/patient/`，自研 `fetch + ReadableStream` SSE 客户端与纯规则校验模块 |
| 管理端 UI | **Element Plus `2.7`** | `src/views/admin/`，与患者端物理隔离、不互相 import |

---

## 总体架构与核心链路图

### 1. 系统总体架构与模块依赖

```mermaid
flowchart TB
    subgraph FE["表现层（Vue 3 + Vite 单工程 · 双端物理隔离）"]
        P["患者端（手写 CSS · 导诊伙伴）<br/>对话 / 人体图 / 结论卡 / 健康档案 / 挂号与改科"]
        A["管理端（Element Plus · 冷靛控制台）<br/>知识库 / 审核队列 / 数据看板 / 用户治理 / LLM 配置"]
    end

    subgraph BE["业务层（Spring Boot 3 · 11 个 Maven 模块单向依赖）"]
        API["admin（启动器与 Controller 层）"]
        AUTH["auth<br/>Security + JWT / 封禁 / sys_config"]
        CHAT["chat（链路 A）<br/>会话状态机 / Agent 循环 / SSE / 挂号与改科"]
        MEM["memory<br/>长期记忆抽取 / 判重 / 按需召回 / 档案候选"]
        RAG["rag<br/>查询改写 / 双路召回 / RRF / 重排 / Prompt"]
        KB["kb（链路 B）<br/>文档解析分流 / 三层切分 / 术语抽取 / 唯一切片写入口"]
        ASYNC["async<br/>离线入库线程池 + ingest_task 编排"]
        FB["feedback（链路 C）<br/>事件旁路埋点 / 两级归桶 / 审核与回流"]
        STATS["stats<br/>看板纯读实时聚合"]
        LLM["llm（唯一外部模型出口）<br/>DeepSeek · DashScope Embedding/Rerank · DocumentMind"]
    end

    subgraph STORE["数据与存储层"]
        MYSQL[("MySQL<br/>业务事实源 / 轨迹 / 记忆")]
        PG[("PostgreSQL + pgvector<br/>切片向量 / 聚类锚点 / 记忆向量")]
        ES[("Elasticsearch<br/>BM25 全文 + 术语加分")]
        REDIS[("Redis<br/>JWT 登录态")]
        MINIO[("MinIO<br/>原始文档存储")]
    end

    P -->|"HTTP + SSE (JWT)"| API
    A -->|"HTTP (JWT · ROLE_ADMIN)"| API
    API --> AUTH & CHAT & KB & ASYNC & FB & STATS
    CHAT --> MEM & RAG & LLM & AUTH
    MEM --> AUTH & LLM
    RAG --> LLM
    ASYNC --> KB
    FB -.->|"Spring 事件单向监听<br/>SensitiveHit / RegisterSuccess"| CHAT
    FB -->|"approve 合成语料回流"| KB
    STATS -.->|"纯读聚合"| MYSQL

    AUTH --> REDIS & MYSQL
    CHAT --> MYSQL
    KB --> MYSQL & PG & ES & MINIO
    FB --> MYSQL & PG
    MEM --> MYSQL & PG
```

---

### 2. 链路 A：患者智能导诊、Agent 工具循环与受控代挂闭环

```mermaid
flowchart TD
    U["患者输入主诉（首轮可携带人体图部位声明 parts）"] --> S1["POST /api/chat/message (SSE)<br/>会话解析（ONGOING 续聊 / CLOSED 开新会话）+ 消息落库"]
    S1 --> G1{"① 敏感词入口校验<br/>（滑动窗口累计处置）"}
    G1 -->|"禁止词 / 禁言期"| B1["返回固定引导话术 + done（不调模型）"]
    G1 -->|"通过 / 观察词留痕"| G2{"② 规则硬门槛 ruleGate<br/>noSignal / 首轮 tooVague"}
    G2 -->|"命中（明确挂号意愿除外）"| B2["毫秒级返回模板追问 + done<br/>（0 模型 / 0 检索）"]
    G2 -->|"放行"| AG{"③ 编排开关<br/>agent.enabled"}

    AG -->|"false（回滚 / 基线）"| LEG["旧 RAG 直通链路<br/>改写 → 双路召回 → RRF → 重排 → 流式生成"]
    AG -->|"true（默认）"| LOOP["Agent 有界工具循环<br/>静态 System（高缓存命中）+ 全量历史 + 动态背景（含最新结论卡摘要）"]

    LOOP -->|"只读检索"| T1["rag_search<br/>pgvector + ES 双路 → RRF → Rerank<br/>（当前轮 7k 证据预算 + 未截断硬警报扫描）"]
    LOOP -->|"只读复诊"| T2["recent_visits<br/>查询本人未归档挂号记录<br/>→ tool_result 速览卡"]
    LOOP -->|"明确委托代挂"| T3["register_dept（受控写工具 · 五层安全防线）<br/>1. 硬超时余量预检（>=2s）<br/>2. 服务端锚定最新卡：非低置信度 + 限 Top3 + 科室启用<br/>3. 单库 ACID 关会话(closed) + 写 guide_record(agent)<br/>4. CAS 冲突 LOCK IN SHARE MODE 幂等/防覆盖回查<br/>5. 已提交副作用锁：撤写工具 / 禁降级 / 含硬警报确定性兜底"]

    T1 & T2 & T3 --> LOOP
    T3 -.->|"afterCommit 旁路"| EV["RegisterSuccessEvent → feedback 补记埋点"]

    LOOP --> TERM["三分强 Schema 终态输出（首字段 reply 实时流式 delta）<br/>ask_followup / answer_info / submit_recommendation<br/>（含零检索出口硬闸与 JSON Mode 补判防线）"]
    TERM --> OUT["SSE 事件流推送前端<br/>结论卡 / 代挂成功卡（原地切只读收尾）+ SSE 断连自动对账"]

    OUT -->|"代挂记录可改 1 次（允许 closed 会话）"| MOD["挂号页 SimRegister · PUT /api/chat/register<br/>单条 CAS：agent → agent_modified 永久锁定并重算命中位"]
    MOD -.->|"改至 Top3 外（top3_hit=0）"| C["自动进入链路 C 下次离线聚合归桶"]
```

---

### 3. 链路 B：知识库多格式异步入库与三写一致性

```mermaid
flowchart LR
    UP["管理端上传文档<br/>POST /api/admin/kb/docs"] --> MIO[("MinIO 存原文件")]
    MIO --> TASK["创建 kb_doc + ingest_task<br/>提交离线异步线程池"]
    TASK --> PARSE{"格式分流解析"}
    PARSE -->|"pdf / docx / png"| DM["阿里云 DocumentMind<br/>（唯一路径，不降级）"]
    PARSE -->|"html"| TIKA["Apache Tika<br/>（仅解析 HTML）"]
    PARSE -->|"txt / md"| NATIVE["原生解析<br/>（去 Front Matter / 识别标题与表格）"]

    DM & TIKA & NATIVE --> SPLIT["三层递进切分<br/>结构切（标题边界）→ 模型切（含逐字产出校验）→ 递归切（兜底）"]
    SPLIT --> TERM["入库即术语抽取（旁路 · 20 片/批 · 连续 3 批熔断）<br/>→ ES medical_terms 加分 + 术语白名单候选"]
    TERM --> WRITE["三写入库（MySQL 事务 + 写时补偿回删向量）"]
    WRITE --> DB1[("MySQL<br/>kb_chunk 事实源")]
    WRITE --> DB2[("pgvector<br/>kb_chunk_vec HNSW")]
    WRITE --> DB3[("Elasticsearch<br/>guide_chunk 全文索引")]
```

---

### 4. 链路 C：反馈闭环与前向知识回流

```mermaid
flowchart LR
    REC["guide_record<br/>实际挂号结果（manual / agent / agent_modified）<br/>筛选：top3_hit=0 & low_confidence=0 & aggregated=0"] --> AGG["离线聚合归桶（定时 / 手动触发）"]
    AGG --> L1["一级：症状归一化精确归桶"]
    AGG --> L2["二级：同方向锚点向量语义归桶<br/>（cluster_bucket_vec 余弦 >= 0.85）"]
    L1 & L2 --> BKT["cluster_bucket<br/>monitoring → 满阈值升级 pending"]
    BKT --> REV["管理端审核队列<br/>证据链快照回放 + 根因归因 + 鉴别诊断预览"]
    REV -->|"人工 approve（唯一写回路径）"| FLOW["前向回流（永不回改历史记录）<br/>1. 写 dept_mapping 映射台账<br/>2. 生成鉴别诊断合成 chunk 送入链路 B 入库"]
    REV -->|"驳回 / 忽略 / 修正重审"| STATE["更新桶状态，根因进统计看板"]
```

---

## 目录结构

```text
.
├── backend/                     # Spring Boot 3 + Maven 11 模块后端
│   ├── common/                  # 公共返回体、错误码、枚举/工具、端口接口、提示词属性校验
│   ├── auth/                    # 链路 D：Security + JWT(Redis)、登录注册、用户封禁、健康档案、sys_config
│   ├── chat/                    # 链路 A：问诊对话、Agent 循环（rag_search/recent_visits/register_dept）、SSE、挂号与单次改科
│   ├── rag/                     # RAG 检索层：改写 → 双路召回 → RRF → 重排 → Prompt → 解析与归一化
│   ├── llm/                     # LLM 适配层（唯一外部模型出口）：DeepSeek / DashScope / DocumentMind
│   ├── kb/                      # 链路 B：科室/文档/术语维护、格式分流解析、三层切分、唯一切片三写入口
│   ├── async/                   # 离线侧：入库流水线独立线程池与 ingest_task 阶段编排
│   ├── feedback/                # 链路 C：事件监听埋点、聚合归桶、审核与合成语料回流
│   ├── stats/                   # 统计看板纯读实时聚合
│   ├── memory/                  # 长期记忆：偏好/背景抽取、两阶段判重、富增强扩写、按需召回、档案候选
│   └── admin/                   # 启动器、Controller 聚合、application.yml、prompts.yml
├── frontend/                    # Vue 3 + Vite 单工程前端
│   ├── src/views/patient/       # 患者端（手写 CSS，无组件库）
│   ├── src/views/admin/         # 管理端（Element Plus）
│   ├── src/views/common/        # 共用登录/注册页
│   ├── src/components/patient/  # 人体图覆盖层、结论卡、代挂成功卡、速览卡、健康档案浮层等
│   ├── src/utils/               # SSE 客户端、纯规则模块（人体图/请求体/代挂对账/挂号三态等）
│   └── scripts/                 # 9 组零依赖 Node 纯规则自检脚本（npm run check）
├── scripts/sql/                 # MySQL / pgvector 初始化脚本与存量库幂等迁移脚本
├── eval/                        # 100 条脱敏金标评测集、HTTP+SSE runner 与基线对比报告生成器
├── docs/architecture/           # 分册架构设计文档（链路 A / B / C / D / 管理端控制台）
├── .githooks/                   # pre-commit / pre-merge-commit 硬闸（前端自检 + 后端编译）
├── CONTEXT.md                   # 全项目领域词汇表
└── 总体架构与链路设计.md          # 架构总册（全局约定、模块边界与参数汇总）
```

---

## 快速开始

### 1. 环境准备

- **JDK 17+**、**Maven 3.9+**、**Node.js 18+**
- 中间件：**MySQL 8.0**、**PostgreSQL 15+（含 `pgvector` 扩展）**、**Elasticsearch 8.x**、**Redis**、**MinIO**
- 模型 API Key：DeepSeek API Key、阿里云 DashScope API Key（Embedding + Rerank）；如需上传解析 `pdf/docx/png` 文档，另需阿里云 DocumentMind AccessKey

### 2. 初始化数据库

按 [scripts/sql/README.md](scripts/sql/README.md) 执行初始化脚本：

```bash
# 1. 初始化 MySQL 业务库（新建库已包含全部最新表结构）
mysql -u root -p < scripts/sql/mysql_init.sql

# 2. 初始化 PostgreSQL + pgvector 向量库
psql -U postgres -d guide_vec -f scripts/sql/pgvector_init.sql
```

> 若从旧版本库升级，按需执行 `scripts/sql/` 下对应的幂等迁移脚本（如 `agent_tool_trace_migration.sql`、`guide_record_register_source_migration.sql`、`medical_term_seed_migration.sql` 等）。

### 3. 配置私密密钥（不入库）

仓库中 `application.yml` 仅保留 `${...}` 占位符，**切勿提交真实密钥**。复制模板创建本地覆盖配置（已写入 `.gitignore`）：

```bash
cp backend/admin/src/main/resources/application-local.yml.example \
   backend/admin/src/main/resources/application-local.yml
```

在 `application-local.yml` 中填入 MySQL、Redis、MinIO、pgvector、Elasticsearch 密码、32 位以上 `jwt.secret` 及 DeepSeek / DashScope / DocumentMind 密钥（若中间件在本机，一并覆盖对应 host/url 即可）。

### 4. 启动后端与前端

```bash
# 首次或改完子模块后安装多模块 jar，再启动 admin 模块（默认端口 8080）
mvn -f backend/pom.xml install -DskipTests
mvn -f backend/pom.xml -pl admin spring-boot:run

# 启动前端开发服务器（默认端口 5173，/api 自动代理到 8080）
cd frontend
npm install
npm run dev
```

访问地址：
- 患者端：`http://localhost:5173/`
- 管理端：`http://localhost:5173/admin`
- OpenAPI 文档：`http://localhost:8080/swagger-ui.html`

> 演示快速装载科室蓝本与种子语料：启动后端时附加 `--guide.seed.enabled=true`（幂等按科室名补齐，正式通过知识库上传文档后关闭）。

---

## 测试、评测与提交硬闸

```bash
# 后端全量单测（11 业务/启动模块，985 条单测）
mvn -f backend/pom.xml -B test

# 前端纯规则自检（9 组脚本）与生产构建
npm --prefix frontend run check
npm --prefix frontend run build

# 链路 A 评测集校验（100 条金标离线 dry-run）
node eval/run.mjs --dry-run

# 启用本地 Git 提交/合并硬闸（推荐）
git config core.hooksPath .githooks
```

完整评测对比（`--agent on` vs `--agent off`）用法见 [eval/README.md](eval/README.md)。

---

## 相关文档

- [总体架构与链路设计.md](总体架构与链路设计.md) — 全局分层视图、模块依赖规范与默认参数汇总
- [CONTEXT.md](CONTEXT.md) — 全系统领域词汇表与术语边界
- [docs/architecture/链路A-导诊对话.md](docs/architecture/链路A-导诊对话.md) — 导诊状态机、Agent 工具循环、写工具五层防线、健康档案与长期记忆、敏感词治理
- [docs/architecture/链路B-知识库入库.md](docs/architecture/链路B-知识库入库.md) — 文档解析、三层切分、术语抽取与多存储一致性
- [docs/architecture/链路C-反馈闭环.md](docs/architecture/链路C-反馈闭环.md) — 埋点、两级归桶、审核与合成语料回流
- [docs/architecture/链路D-鉴权.md](docs/architecture/链路D-鉴权.md) — 登录鉴权、JWT 与封禁/禁言分工
- [docs/architecture/管理端控制台.md](docs/architecture/管理端控制台.md) — 管理端五页接口与配置白名单
