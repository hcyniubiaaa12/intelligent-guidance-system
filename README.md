# 医向导 —— 智能导诊系统（Smart Medical Guidance System）

[![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.5-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Vue](https://img.shields.io/badge/Vue-3.4-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![Vite](https://img.shields.io/badge/Vite-5.2-646CFF?logo=vite&logoColor=white)](https://vitejs.dev/)
[![MyBatis-Plus](https://img.shields.io/badge/MyBatis--Plus-3.5.5-007396)](https://baomidou.com/)
[![pgvector](https://img.shields.io/badge/PostgreSQL-pgvector-336791?logo=postgresql&logoColor=white)](https://github.com/pgvector/pgvector)
[![Elasticsearch](https://img.shields.io/badge/Elasticsearch-BM25%20Full--Text-005571?logo=elasticsearch&logoColor=white)](https://www.elastic.co/)

基于 **Spring Boot 3 + Vue 3 + Agentic RAG** 的智能医疗导诊系统（品牌名：**医向导**）。面向患者提供多轮症状问诊、可溯源科室推荐、健康档案硬警报、交互式新手引导与对话内受控代挂服务；面向运营与管理员提供启用科室与多格式知识库异步入库管理、敏感词风控治理、系统运行时参数配置与实时导诊运行看板（含导诊记录流式导出 Excel）。

> ⚠️ **医疗免责声明**：本系统仅提供就医科室导诊建议与流程演示，不构成临床诊断或处方依据；如遇急危重症请立即前往急诊或拨打急救电话。

---

## 项目定位

传统「大模型套壳问答」在医疗导诊场景下存在四个核心痛点：**依据不可溯源**、**缺信息就乱猜科室**、**无法从历史误判中持续进化**、**引入写操作工具后缺乏事务与一致性防线**。

本系统围绕**四条主干链路（A 导诊对话 / B 知识库入库 / C 旁路观测 / D 鉴权治理）**进行工程化落地，详细链路机制见 [总体架构与链路设计.md](总体架构与链路设计.md)：

1. **有界 Agentic RAG 导诊（链路 A）**：
   - 入口先经「进程内轮次互斥 + 敏感词滑动窗口累计处置 + 规则硬门槛」零成本挡掉并发冲突、违规与无信号输入；
   - 进入有界 Agent 工具循环（预算封顶、软硬超时、前缀缓存逐字节稳定），由模型自主调用 `rag_search`（pgvector 语义 + ES 全文 → RRF 融合 → 父块提权与子块重排）与 `recent_visits`（未归档就诊历史），并通过**三分强 Schema 终态工具**（`ask_followup` / `answer_info` / `submit_recommendation`）实时流式推送可溯源结论卡；
   - 患者可通过**明确症状、快捷部位或人体图**确认不适部位（并提供零请求交互式新手引导）。**对话内受控代挂**（`register_dept`）先锁定本人会话再读取最新结论卡，限定候选科室、拒绝低置信度卡、触发健康档案硬警报时强制复述，并具备**五层写工具安全防线**与**「代挂可自改一次、自挂不可改」**权限模型。
2. **健康档案与长期记忆双层画像**：
   - **健康档案**（性别 / 出生日期 / 过敏史 / 近期用药 / 近期手术）由患者确认，**退出检索层**、只注入生成上下文与不可变证据快照，作为**硬警报的唯一来源**。保存时按版本防止跨页覆盖，同名的不同用药疗程或手术月份分别保留。
   - **长期记忆**（表达偏好全量注入 + 稳定背景双路按需召回 + 档案候选确认制）异步对账并按会话限额，空闲兜底对同一条患者消息至多申领一次。患者可查看、编辑、删除或使用精简开关启停自动记忆。
3. **多格式知识库三写一致入库（链路 B）**：
   - 文档按格式分流（`pdf/docx/png` 走阿里云 DocumentMind、`html` 走 Apache Tika、`txt/md` 原生解析）→ 三层递进切分（结构切 → 模型切 + 逐字产出校验 → 递归切）与父子块打包 → 两段式异步编排落库 MySQL / pgvector / Elasticsearch。逐条核对 ES 批量操作结果，失败回滚当批 MySQL 切片并补偿 ES 与向量，清理失败保留重试依据。仅已完成文档的有效切片参与新问诊与推荐。
4. **旁路留痕与实时导诊运行看板（链路 C & `stats`）**：
   - `feedback` 专注敏感词过滤留痕（`filter_log`）与按用户滑动窗口累计处置计数，通过 Spring 事件同步旁路落库，绝不阻塞导诊主流程；
   - `stats` 实时聚合核心转化指标、每日挂号转化趋势（仅标区间峰值）、热门科室分布与导诊记录筛选（骨架屏占位与无跳动切换），支持**按需证据链回放**（不可变历史快照）与 **L2 流式导出 Excel**（EasyExcel 游标分批、时间跨度与行数护栏及公式注入防护）。

---

## 核心特性一览

| 维度 | 核心能力 |
|------|----------|
| **品牌与统一体验** | 全站统一「医向导」品牌名与四瓣花标识（`BrandMark.vue` + `favicon.svg`），覆盖导航页、登录/注册弹窗、患者端侧栏及管理端控制台 |
| **患者端体验** | 选科室后展示相关症状，明确症状自动带入部位，支持快捷部位、3D/静态人体图与零请求新手引导；首轮发送后锁定部位，支持多轮问诊、健康提醒、推荐依据、挂号与单次改科、断连对账及历史回放 |
| **个人资料与 Token 活动** | 按自然年查看累计用量、峰值、最长对话用时、最长连续天数与已完成挂号次数。支持每天、每周、累计总量三种视图，可悬停、点按或用键盘查看数值 |
| **患者设置** | 浅色、深色或跟随系统，侧栏随主题切换。提供九种字体，界面和正文可分别调节字号。按账号保存外观、通知和智能伙伴偏好 |
| **通知与智能伙伴** | 支持回复、追问、代挂、档案候选及挂号提醒。桌面通知隐藏问诊内容。悬浮伙伴可拖动、缩放、自定义，支持发起新对话和返回已有会话。详见[患者端设置与验收](docs/患者端设置与验收.md) |
| **管理端控制台** | 桌面端采用侧栏、面包屑与多页签布局，侧栏菜单接入 `@animate-ui/vue` 点击波纹与回弹动效；支持菜单搜索、数据看板（骨架屏、单峰值趋势图、无跳动记录筛选与 Excel 导出）、启用科室与知识库管理（切片类型色标与字数直显、解析流动进度条）、用户管理、敏感词库与系统配置 |
| **工程与可靠性** | Maven 11 模块严格单向依赖、写工具五层安全防线、全量后端单测 + 前端纯规则与 UI 静态守卫 + 双端 Playwright 浏览器回归 + Git pre-commit/pre-merge 硬闸 + 金标评测集（`eval/`） |

---

## 技术栈

### 后端（Java 17 · Maven 多模块）

| 分类 | 技术选型 | 说明 |
|------|----------|------|
| 核心框架 | Spring Boot `3.2.5`、Spring Security、Spring MVC (SSE) | 统一单体多模块架构，在线流式响应基于 `SseEmitter` |
| 持久层与鉴权 | MyBatis-Plus `3.5.5`、`jjwt 0.12.5`、Springdoc OpenAPI `2.5.0` | 逻辑删除 + 小写 `@EnumValue` 规范；JWT 登录态存 Redis 即时失效 |
| 模型与文档解析 | DeepSeek Chat API、阿里云 DashScope（Embedding + Rerank）、阿里云 DocumentMind、Apache Tika `2.9.4`（仅 HTML） | 全部外部模型调用收敛至 `llm` 唯一适配层，配四档 HTTP/流式静默超时 |
| 数据存储与中间件 | **MySQL**（事实数据）、**PostgreSQL + pgvector**（HNSW 切片向量 / 记忆背景向量）、**Elasticsearch**（全文检索）、**Redis**（JWT 登录态）、**MinIO**（原始文档对象存储） | 严守轻量中间件边界，无额外 MQ / 注册中心，异步入库由独立线程池 + 任务表编排 |

### 前端（Vue 3 · 单工程双端物理隔离）

| 分类 | 技术选型 | 说明 |
|------|----------|------|
| 基础框架 | Vue 3、Vite、Vue Router、Pinia、Axios | 单工程构建，按角色划分路由，开发环境将 `/api` 代理至后端 |
| 患者端 UI | 手写 CSS、Three.js | 个人资料按需加载 Animate UI Vue 滚动数字；使用 `fetch` 与 `ReadableStream` 接收 SSE |
| 管理端 UI | Element Plus、[Animate UI Vue](https://animate-ui.com/docs/vue) | 进入管理路由时按需加载；Element Plus 提供表格、表单与弹层，Animate UI 提供侧栏波纹按钮、折叠、菜单、切换和数字动效 |

---

## 总体架构与核心链路图

### 1. 系统总体架构与模块依赖

```mermaid
flowchart TB
    subgraph FE["表现层（Vue 3 + Vite 单工程 · 双端物理隔离）"]
        P["患者端 · 医向导<br>导航 / 对话 / 人体图 / 新手引导 / 档案 / 挂号与活动"]
        A["管理端 · Element Plus + Animate UI Vue<br>看板(含导出) / 科室 / 知识库 / 用户 / 敏感词 / 系统配置"]
    end

    subgraph BE["业务层（Spring Boot 3 · 11 个 Maven 模块单向依赖）"]
        API["admin 启动器与 Controller 层"]
        AUTH["auth<br>Security + JWT / 封禁 / sys_config"]
        CHAT["chat 链路 A<br>会话状态机 / Agent 循环 / SSE / 挂号与改科 / 年度活动"]
        MEM["memory<br>长期记忆对账 / 按需召回 / 档案候选"]
        RAG["rag<br>查询改写 / 双路召回 / RRF / 重排 / Prompt"]
        KB["kb 链路 B<br>文档解析分流 / 三层切分与父子块 / 切片三写"]
        ASYNC["async<br>离线入库线程池 + ingest_task 编排"]
        FB["feedback 旁路观测<br>敏感词过滤日志与计数"]
        STATS["stats<br>看板纯读聚合 / 证据回放 / L2 流式导出"]
        LLM["llm 唯一外部模型出口<br>DeepSeek · DashScope · DocumentMind"]
    end

    subgraph STORE["数据与存储层"]
        MYSQL[("MySQL<br>业务事实源 / 轨迹 / 记忆 / 模型用量")]
        PG[("PostgreSQL + pgvector<br>切片向量 / 记忆向量")]
        ES[("Elasticsearch<br>BM25 全文检索")]
        REDIS[("Redis<br>JWT 登录态")]
        MINIO[("MinIO<br>原始文档存储")]
    end

    P -->|HTTP + SSE| API
    A -->|HTTP ROLE_ADMIN| API

    API --> AUTH
    API --> CHAT
    API --> KB
    API --> ASYNC
    API --> FB
    API --> STATS

    CHAT --> MEM
    CHAT --> RAG
    CHAT --> LLM
    CHAT --> AUTH
    MEM --> AUTH
    MEM --> LLM
    RAG --> LLM
    ASYNC --> KB

    FB -.->|Spring 事件单向监听| CHAT
    STATS -.->|纯读聚合| MYSQL

    AUTH --> REDIS
    AUTH --> MYSQL
    CHAT --> MYSQL
    KB --> MYSQL
    KB --> PG
    KB --> ES
    KB --> MINIO
    FB --> MYSQL
    MEM --> MYSQL
    MEM --> PG
```

---

### 2. 链路 A：患者智能导诊、Agent 工具循环与受控代挂闭环

```mermaid
flowchart TD
    U["患者输入主诉（首轮必选不适部位并提交 parts）"] --> S1["POST /api/chat/message SSE<br>进程内互斥 + 会话解析 + 消息落库"]
    S1 --> G1{"① 敏感词入口校验<br>滑动窗口累计处置"}
    G1 -->|禁止词或禁言期| B1["返回固定引导话术 + done（不调模型）"]
    G1 -->|通过或观察词留痕| G2{"② 规则硬门槛<br>无信号或首轮过泛"}
    G2 -->|命中且非挂号意愿| B2["返回模板追问 + done<br>不调模型、不占追问轮次"]
    G2 -->|放行| AG{"③ 编排开关<br>agent.enabled"}

    AG -->|false 回滚基线| LEG["旧直通 RAG 链路<br>改写 → 双路召回 → RRF → 重排 → 流式生成"]
    AG -->|true 默认开启| LOOP["有界 Agent 工具循环<br>静态 System 前缀 + 动态档案/记忆/最新卡摘要"]

    LOOP -->|只读检索| T1["rag_search<br>pgvector + ES 双路 → RRF → 父块提权与子块重排<br>双证据桶隔离，硬警报仅扫主证据"]
    LOOP -->|只读复诊| T2["recent_visits<br>查询本人未归档挂号记录<br>输出速览卡"]
    LOOP -->|明确委托代挂| T3["register_dept 受控写工具 · 五层安全防线<br>① 写前硬超时余量预检<br>② 先锁本人会话再查最新卡（限候选、拒低置信度）<br>③ 单事务原子关会话并写代挂记录<br>④ CAS 冲突共享锁回查（幂等 / 防覆盖）<br>⑤ 已提交副作用锁：撤工具 / 禁降级 / 兜底含警报"]

    T1 --> LOOP
    T2 --> LOOP
    T3 --> LOOP

    LOOP --> TERM["三分强 Schema 终态输出<br>ask_followup / answer_info / submit_recommendation<br>含零检索出口硬闸"]
    TERM --> OUT["SSE 流式推送前端<br>结论卡 / 代挂成功卡收尾 + 断连自动对账"]

    OUT -->|代挂记录允许改科一次| MOD["挂号页 · PUT /api/chat/register<br>CAS 更新锁定并重算命中位"]
    MOD -.->|实时反映| STATS_VIEW["管理端看板实时聚合"]
```

---

### 3. 链路 B：知识库多格式异步入库与三写一致性

```mermaid
flowchart LR
    UP["管理端上传文档<br>POST /api/admin/kb/docs"] --> MIO[("MinIO 存原文件")]
    MIO --> TASK["创建 kb_doc 与 ingest_task<br>提交离线异步线程池"]
    TASK --> PARSE{"格式分流解析"}
    PARSE -->|pdf docx png| DM["阿里云 DocumentMind<br>唯一路径 · 不降级"]
    PARSE -->|html| TIKA["Apache Tika<br>仅解析 HTML"]
    PARSE -->|txt md| NATIVE["原生解析<br>去 Front Matter · 识别标题与表格"]

    DM --> SPLIT["三层递进切分与父子块打包<br>结构切 → 模型切含产出校验 → 递归切兜底"]
    TIKA --> SPLIT
    NATIVE --> SPLIT

    SPLIT --> WRITE["三写入库<br>MySQL 分批事务 + ES 逐条确认<br>当批失败补偿 ES 与向量"]
    WRITE --> DB1[("MySQL<br>kb_parent_block / kb_chunk")]
    WRITE --> DB2[("pgvector<br>kb_chunk_vec HNSW")]
    WRITE --> DB3[("Elasticsearch<br>全文索引")]
    WRITE -->|全部批次完成| DONE["文档 done，参与新问诊与推荐"]
    WRITE -->|任一批次失败| FAIL["文档 failed，保留原件和重试依据"]
```

---

### 4. 旁路观测、患者年度活动与管理端看板

```mermaid
flowchart LR
    GUARD["敏感词入口校验<br>禁止词拦截 / 观察词命中"] -->|旁路留痕| FL["filter_log<br>滑动窗口累计警告与禁言"]
    MODEL["在线模型响应"] --> USAGE["chat_token_usage<br>按响应追加记录"]
    USAGE --> ACT["chat 按登录用户和自然年汇总"]
    HIST["user / chat_session / chat_message<br>账号、会话归属和对话时长"] --> ACT
    REC["guide_record<br>结论与挂号事实"] -->|首次挂号时间| ACT
    ACT --> PROFILE["个人资料<br>年度指标与用量热力图"]
    REC -->|结论创建时间| STATS_AGG["stats 实时只读聚合"]
    KB_META["kb 元数据<br>失败文档 / 科室切片状态"] --> STATS_AGG
    STATS_AGG --> DASH["管理端数据看板<br>KPI / 单峰值转化趋势 / 热门科室 / 证据回放 / Excel 导出"]
```

---

## 目录结构

```text
.
├── backend/                     # Spring Boot 3 + Maven 11 模块后端
│   ├── common/                  # 公共返回体、错误码、枚举/工具、端口接口、提示词属性校验
│   ├── auth/                    # 链路 D：Security + JWT(Redis)、登录注册、用户封禁、健康档案、患者设置、sys_config
│   ├── chat/                    # 链路 A：问诊对话、Agent 循环、SSE、挂号与单次改科、模型用量记录和年度统计
│   ├── rag/                     # RAG 检索层：改写 → 双路召回 → RRF → 重排 → Prompt → 解析与归一化
│   ├── llm/                     # LLM 适配层（唯一外部模型出口）：DeepSeek / DashScope / DocumentMind
│   ├── kb/                      # 链路 B：科室/文档维护、格式分流解析、三层切分与父子块、唯一切片三写入口
│   ├── async/                   # 离线侧：入库流水线独立线程池与 ingest_task 阶段编排
│   ├── feedback/                # 旁路观测：敏感词过滤日志（filter_log）与窗口累计计数
│   ├── stats/                   # 统计看板纯读实时聚合（转化/采纳/盲区/热门科室/证据回放/Excel 流式导出）
│   ├── memory/                  # 长期记忆：偏好/背景对账、召回文本扩写、按需召回、档案候选
│   └── admin/                   # 启动器、Controller 聚合、application.yml、prompts.yml
├── frontend/                    # Vue 3 + Vite 单工程前端
│   ├── public/favicon.svg       # 医向导四瓣花站点图标
│   ├── src/views/patient/       # 患者端页面（与管理端物理隔离）
│   ├── src/views/admin/         # 桌面管理端（Element Plus + Animate UI Vue）
│   ├── src/views/common/        # 共用登录/注册弹窗与四瓣花品牌标识（BrandMark）
│   ├── src/components/patient/  # 人体图、新手引导、导诊卡、健康档案、个人资料、设置、通知和智能伙伴
│   ├── src/utils/               # SSE 客户端、纯规则模块（人体图/请求体/代挂对账/挂号三态/活动日历等）
│   └── scripts/                 # 前端自动化检查与浏览器测试
├── scripts/mw-up.cmd            # Windows 本地启动入口，同目录 mw-up.ps1 负责检查和启动
├── scripts/sql/                 # MySQL / pgvector 全量初始化脚本与升级说明
├── docs/测试语料/                # 按 pdf / docx / png / html / md / txt 六种格式分类的真实医疗导诊测试语料
├── eval/                        # 脱敏金标评测集、HTTP+SSE runner 与基线对比报告生成器
├── .githooks/                   # pre-commit / pre-merge-commit 硬闸（前端自检 + 后端编译 + 密钥守卫）
└── 总体架构与链路设计.md          # 架构与链路基线总册
```

---

## 快速开始

### 1. 环境准备

- **JDK 17+**、**Maven 3.9+**、**Node.js 18+**
- 中间件：**MySQL 8.0**、**PostgreSQL 15+（含 `pgvector` 扩展）**、**Elasticsearch 8.x**、**Redis**、**MinIO**
- 模型 API Key：DeepSeek API Key、阿里云 DashScope API Key（Embedding + Rerank）；如需上传解析 `pdf/docx/png` 文档，另需阿里云 DocumentMind AccessKey

### 2. 初始化数据库

**已有库升级**请先停用旧后端，按 [scripts/sql/README.md](scripts/sql/README.md) 核对并执行幂等升级脚本，再同步更新前后端。重跑初始化脚本不会修改已有表。

新环境按以下步骤初始化：

```bash
# 1. 初始化 MySQL 业务库（新建库已包含全部最新表结构）
mysql --default-character-set=utf8mb4 -u root -p < scripts/sql/mysql_init.sql

# 2. 首次创建并初始化 PostgreSQL + pgvector 向量库
psql -U postgres -c "CREATE DATABASE guide_vec;"
psql -U postgres -d guide_vec -f scripts/sql/pgvector_init.sql
```

### 3. 配置私密密钥（不入库）

仓库中 `application.yml` 仅保留 `${...}` 占位符，**切勿提交真实密钥**。复制模板创建本地覆盖配置（已写入 `.gitignore`）：

```bash
cp backend/admin/src/main/resources/application-local.yml.example \
   backend/admin/src/main/resources/application-local.yml
```

在 `application-local.yml` 中填入 MySQL、Redis、MinIO、pgvector、Elasticsearch 密码、32 位以上 `jwt.secret` 及 DeepSeek / DashScope / DocumentMind 密钥。

### 4. 启动后端与前端

**Windows + VMware Workstation** 可使用[一键启动脚本](scripts/README.md)。先完成数据库和本地配置，启动 MySQL，首次在仓库根目录执行 `npm --prefix frontend ci`。核对虚拟机路径和地址后，在 PowerShell 中执行以下命令。

```powershell
.\scripts\mw-up.cmd status
.\scripts\mw-up.cmd
```

重复运行脚本会自动重启占用 8080 的本项目后端，保留已运行的 5173 前端。修改后端代码或本地配置后直接运行 `.\scripts\mw-up.cmd up -Rebuild`，脚本会先停旧后端再打包。若 8080 由其他程序占用，脚本会提示进程号并退出。如需分别启动前后端，可使用以下命令。

```bash
# 首次或改完子模块后安装多模块 jar，再启动 admin 模块（默认端口 8080）
mvn -f backend/pom.xml install -DskipTests
mvn -f backend/pom.xml -pl admin spring-boot:run

# 启动前端开发服务器（默认端口 5173，/api 自动代理到 8080）
cd frontend
npm install
npm run dev
```

患者端入口为 `http://localhost:5173/`，管理端入口为 `http://localhost:5173/admin`。两端共用登录/注册弹窗（注册用户名长度限制为 `2–32` 位）。管理员登录后默认进入数据看板，按 `Ctrl+K` 搜索菜单。

> 演示快速装载预置科室与种子语料：启动后端时附加 `--guide.seed.enabled=true`；真实医疗测试语料位于 `docs/测试语料/`，按解析格式分类，可直接在管理端知识库上传体验入库流水线。

### 5. 前端校验

在 `frontend/` 目录执行以下命令。浏览器回归会先构建前端，再启动临时预览服务，业务数据由模拟接口提供。通知专项默认使用本机 Edge，其他浏览器回归默认使用 Chrome。可通过 `CHROME_BIN` 指定浏览器可执行文件。

| 命令 | 检查内容 |
|---|---|
| `npm run check` | 前端纯规则、样式令牌、双端物理隔离和活动日历计算 |
| `npm run build` | 生成生产构建，输出到 `frontend/dist/` |
| `npm run test:admin` | 桌面布局、侧栏点击波纹、看板骨架屏与峰值图、知识库启用科室与切片展示、导入备份及导出限制 |
| `npm run test:patient` | 首轮部位、新手引导、角色分流、活动图、主题与字号、偏好保存、提醒与伙伴、挂号和 3D 导览 |
| `npm run test:patient:notifications` | 通知规则组合、权限与降级、跨标签页撤销、声音和伙伴联动、档案候选、挂号与改科、浏览器原生回执 |

---

## 相关文档

- [总体架构与链路设计.md](总体架构与链路设计.md) — 全局分层视图、四条核心链路机制、模块依赖边界与配置分层
- [AGENTS.md](AGENTS.md) — 项目全局协作与工程规范
- [患者端开发规范](.claude/rules/前端设计方案-患者端.md) — 患者端与共用登录入口约束
- [患者端设置与验收](docs/患者端设置与验收.md) — 活动图、外观、伙伴、通知触发条件和复测步骤
- [Windows 本地启动脚本](scripts/README.md) — 虚拟机与服务启动、状态检查和常见问题
- [管理端开发规范](.claude/rules/前端设计方案-管理端.md) — 桌面管理端布局、组件库与回归约束
- [数据库设计](.claude/rules/数据库设计.md) — 枚举编码、逻辑删除与唯一键防线、表结构说明
- [SQL 脚本说明](scripts/sql/README.md) — 初始化与存量 MySQL 升级步骤
