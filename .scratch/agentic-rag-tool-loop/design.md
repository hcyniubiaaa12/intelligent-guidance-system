# Agentic RAG 工具循环 · 总体架构（待审批）

> 状态：草案 v1 · 2026-12-01 · 待审批后实施
> 范围：链路 A（chat）+ llm 适配层 + 新表 + 评测工具；不改知识库入库、反馈闭环、鉴权主流程
> 依据：`docs/architecture/链路A-导诊对话.md`、`.claude/rules/数据库设计.md`、两份代码探查结论（链路 A / RAG+LLM）

## 0. 一句话

把"每轮必检索、检索后才判是否追问"改成 **chat 内的有界 function-calling 循环**：模型先决定检索 / 调工具 / 澄清 / 直接回答，检索退化为 `rag_search` 工具；历史就诊作为第二个只读工具；规则保留为安全下限；全过程可预算、可降级、可评测。

## 1. 目标、非目标、不变量

### 1.1 目标
- 减少无效检索：追问轮、寒暄轮、资料轮不再无条件付 embedding + rerank。
- 提升澄清质量：长文本、历史信息充足时不再被"<6 字才算模糊"的规则误放行。
- 接入工具：`rag_search` + `recent_visits`（本人最近 2–3 条已挂号记录）。
- 可评测：每次决策与工具调用有轨迹，有金标集与 HTML 报告。

### 1.2 非目标
- 不做多智能体、不做反思重试循环、不做号源/排班/医生数据模型。
- 不改知识库入库、切分、双写、反馈闭环、记忆抽取与档案链路。
- 不做上下文自动摘要压缩（只做预算截断）。

### 1.3 不变量（安全）
1. 症状/诊疗类问题必须检索；模型无权跳过。规则只能"强制检索"，不能"让回答类轮次跳过检索"（规则可直接终止为澄清，这是允许的）。
2. 敏感词校验在进入循环**之前**；拦截/禁言不触发检索与模型。
3. 健康档案只进上下文与最终生成，**不进检索**；硬警报仍在结论轮由 `ProfileAlertDetector` 生成，循环不得绕过。
4. 长期记忆：偏好循环前注入；背景只在 `rag_search` 内召回（复用 query 向量），不在循环前额外 embedding。
5. 工具只读；`recent_visits` 只能读当前登录用户本人的记录。
6. 患者端不展示思维链原文，只展示轻量状态。

## 2. 模块与依赖

```
admin
  └─ chat
       ├─> rag        （既有：检索、Prompt、解析）
       ├─> llm        （新增直接依赖：工具调用）
       └─> common / auth（既有）
  chat 内新增：
       AgentLoopService      循环、预算、失败处理、降级
       AgentContextBuilder   每次模型调用前重建消息列表与证据预算
       ToolRegistry          工具注册与参数校验
       RagSearchTool         包装 RagService.retrieve
       RecentVisitsTool      查本人 guide_record
       ToolTraceService      写/读 chat_tool_trace
llm 新增：
       ToolDefinition / ToolCall / ChatTurnResult / Usage
       ChatMsg 扩展（tool 角色、tool_call_id、tool_calls）
       ChatModel.chatTurn / chatTurnStream
       DeepSeekChatModel 支持 tools 请求与 delta.tool_calls 分片聚合
```

**边界改写（CLAUDE.md §2）**：原"chat 不得直连 LLM，只经 rag → llm"改为
**"chat 不直连向量库/ES；模型调用只经 llm 适配层；检索只经 rag"**。意图不变（不许绕过检索、不许直连厂商 SDK），文字对齐 agent 编排。

**不新增 common 端口**：工具实现依赖 chat 的业务上下文（用户、会话、档案、科室快照），放 common 会反向依赖。`llm` 只接收纯数据 `ToolDefinition`，不认识工具实现。

## 3. 一轮时序

```
POST /api/chat/message
  └─ ChatService.stream / handleTurn
       ├─ session 事件
       ├─ 落库 user 消息
       ├─ SensitiveGuard.check（BLOCKED/MUTED 直接结束）
       ├─ ruleGate（命中 → 模板追问 question+done，直接结束）
       ├─ 读健康档案、偏好、可推荐科室、mustRetrieve 标记
       ├─ agent.enabled ?
       │    ├─ false → 旧链路：retrieve + streamAnswer + AnswerParser
       │    └─ true  → AgentLoopService.run(...)
       │         ├─ status(analyzing)
       │         ├─ 组装 system + 全量会话回放（含历史工具调用/结果）+ user
       │         ├─ 循环（≤5 工具 / ≤3 RAG / ≤6 LLM / 当前轮证据 7k / 软 20s 硬 30s）
       │         │    ├─ 流式调用（带 tools）
       │         │    ├─ tool_calls → 执行工具 → 写 chat_tool_trace → 重建上下文 → 下一轮
       │         │    └─ content 且无 tool_calls → 最终回答（delta 透传 StreamGate）
       │         ├─ mustRetrieve 校验（没调 RAG 且 verdict≠ASK → 降级旧链路）
       │         └─ meta + done
       └─ AnswerParser.parse(rawOutput) → verdict 分流（与现状一致）
```

- 澄清不是工具：它是最终回答里 `verdict=ASK` 的终止分支，继续走现有 `question` 事件。
- 工具循环与最终回答共用同一次模型调用（最后一次无 tool_calls 的调用就是回答），不额外多一次生成调用。

## 4. 工具定义

### 4.1 rag_search

```json
{
  "name": "rag_search",
  "description": "检索医院知识库中的分诊知识片段。症状、科室、就诊流程相关问题必须调用。",
  "parameters": {
    "type": "object",
    "properties": {
      "query": {"type": "string", "description": "独立、可检索的症状/问题描述，补全指代"}
    },
    "required": ["query"]
  }
}
```

- 执行：用工具参数 `query` 替换当前轮用户原文，复用已装配的 `RagRequest`（档案、部位、偏好、科室快照、`MemoryRecallPort`、`topK/topN`），调 `RagService.retrieve`。
- 返回（tool message 的 content，JSON 字符串）：
  ```json
  {
    "query": "……",
    "results": [
      {"chunkId":"...", "title":"...", "score":0.82, "content":"..."}
    ],
    "memory": ["长期背景……"],
    "truncated": false
  }
  ```
- 注入号：`注1..注N` 不由工具分配，由 `AgentContextBuilder` 在组装证据时按最终顺序统一编号，避免多轮调用号冲突。
- 背景记忆：随本工具结果返回并进入**当前轮**证据预算（计入 7k）。

### 4.2 recent_visits

```json
{
  "name": "recent_visits",
  "description": "查询当前患者最近已挂号的科室记录，仅在用户询问复诊、挂号、既往就诊相关问题时调用。",
  "parameters": {
    "type": "object",
    "properties": {
      "limit": {"type": "integer", "minimum": 1, "maximum": 3, "default": 2}
    }
  }
}
```

- 数据：`guide_record` join `chat_session`，条件 `session.user_id = 当前用户`、`actual_dept_id IS NOT NULL`、`deleted = 0`，按 `created_at DESC`。
- 返回：`time / recommendedDept / actualDept / followedRecommendation(top1_hit)`；不含医生、号源、时段。
- 只读，不允许模型传入 userId。

## 5. 上下文组装与预算

### 5.1 每次模型调用前重建消息列表
```
system（模板 + 档案 + 偏好 + 部位 + 科室 + 工具规则 + mustRetrieve 硬约束）
history（本会话全量回放，见 §5.4）
user（当前原文）
assistant.tool_calls / tool 结果（本轮与历史轮都按协议成对回放）
```

- 不再设历史条数窗口；旧链路仍用 `ChatService.HISTORY_LIMIT = 8`，agent 链路全量回放，只受总上下文预算约束。
- 当前用户原文不截断（与现状一致）；证据预算只管工具结果。
- 档案、偏好放 system；背景记忆在 `rag_search` 结果里。

### 5.2 当前轮证据预算（只约束本轮新检索）
- **适用范围**：只统计**本轮** `rag_search` 新产生的证据；历史轮次的工具结果原样回放，不计入 7k、不裁剪。
- 每次 `rag_search` 最多 5 条（`retrieve.top.n=5` 已对齐）。
- 跨调用按 `chunk_id` 去重。
- 按检索发生顺序累计证据文本，**总量 7k token**；超出时在尾部截断，追加：
  `……（后续证据因上下文预算已裁剪）`
- 不丢弃、不重排、不做摘要；截断只在尾部。
- 注号按"当前纳入的证据顺序"统一分配，最终回答的 `cites` 与之一一对应。
- 除这 7k 外，不加任何单轮 token 总预算。

### 5.3 流式细节
- 每次循环调用都走流式；`delta.tool_calls` 按 `index` 聚合 `id/name/arguments` 分片，`finish_reason=tool_calls` 后解析。
- `delta.content` 进入短缓冲（首 80 字或 200ms）：未出现 tool_calls 立即透传；出现 tool_calls 则丢弃缓冲并记 WARN。
- 最终回答的 content 经 `StreamGate` 截留 `---RESULT---` 后的 JSON，自然语言继续以 `delta` 下发。
- 已知风险：模型若先输出正文再调工具，前端可能看到少量过程文字；靠提示词约束 + WARN 观测，不做反转。

### 5.4 全量上下文回放

- 每次模型调用回放本会话**全部**内容：`chat_message` 的 user/ai/question/info 文本 + `chat_tool_trace` 的 `assistant.tool_calls` 与 `tool` 结果。顺序按"用户消息 → 该轮工具轨迹 → 该轮回复"重建；工具轨迹用 `message_id` 挂到触发它的用户消息上。
- 历史工具调用与结果**原样回放**（不截断、不摘要）；它们只作为历史，不作为本轮证据、不参与本轮注号。
- 只有**当前轮新检索**的证据受 7k 预算约束；历史证据不裁剪。
- **首版不做任何上下文窗口逻辑**：不设总预算、不压缩、不摘要、不整轮丢弃；全量回放，超出模型窗口时由 API 报错，按失败矩阵转 `error + done`。与 Claude Code 的差别就在这里——它会在窗口到顶时压缩，我们先不做。
- 代价：循环每轮重复发送全量历史，token 成本随会话长度增长；评测按实际 token 记，并把"撞窗口"的会话单独统计，后续再决定是否引入压缩/裁剪。

## 6. 数据模型

### 6.1 新表 chat_tool_trace（append-only，不存 token）

```sql
CREATE TABLE IF NOT EXISTS `chat_tool_trace` (
    `id`           VARCHAR(32)  NOT NULL,
    `session_id`   VARCHAR(32)  NOT NULL COMMENT '会话 id',
    `message_id`   VARCHAR(32)  NOT NULL COMMENT '触发该轮的用户消息 id（chat_message.id）',
    `seq`          INT          NOT NULL COMMENT '同轮内工具执行顺序，从 1 开始',
    `tool_call_id` VARCHAR(64)  NULL COMMENT '模型返回的 tool_call id',
    `tool_name`    VARCHAR(64)  NOT NULL COMMENT 'rag_search / recent_visits',
    `arguments`    JSON         NULL COMMENT '工具入参',
    `result`       JSON         NULL COMMENT '工具完整结果（不受 7k 截断影响）',
    `status`       VARCHAR(32)  NOT NULL COMMENT '枚举：ok / error / budget',
    `error_msg`    VARCHAR(512) NULL,
    `latency_ms`   INT          NULL,
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_ctt_session` (`session_id`),
    KEY `idx_ctt_message` (`message_id`)
) ENGINE=InnoDB COMMENT='agent 工具调用轨迹：上下文组装与评测溯源的持久化来源；只追加，无逻辑删除';
```

- 枚举 `ToolTraceStatus`：`ok` / `error` / `budget`（登记进《数据库设计.md》枚举清单）。
- 不存 token：token 汇总走 SSE `meta` 事件（符合"暂不记录消耗"）。
- 上下文组装器每轮从本表按 `seq` 读回轨迹，保证"上下文 = 落库轨迹"，不出现两套状态。
- 跨轮不把旧结果当**本轮证据**复用（澄清后仍重新调用工具），但旧轮轨迹会作为**历史上下文**回放给模型；本表同时承担回放来源与评测溯源。

### 6.2 evidence 扩展
`guide_record.evidence` 增加（只写快照，不改表）：
```json
{
  "agent_trace": [
    {"seq":1,"tool":"rag_search","status":"ok","latencyMs":820,"traceId":"..."},
    {"seq":2,"tool":"recent_visits","status":"ok","latencyMs":12,"traceId":"..."}
  ],
  "retrieved": [ ... 最终纳入的片段 ... ]
}
```
非结论轮不建 `guide_record`，轨迹只在 `chat_tool_trace` 与日志。

## 7. 提示词改动（prompts.yml）

- `diagnosis.system-template` 增加 `{tool_rules}` 占位符；旧链路传空串，agent 链路传工具规则。
- 将"上方【知识库片段】"表述改为兼容两种来源（"上方或工具返回的【知识库片段】"），避免 agent 模式下语义错位。
- 新增 `prompts.agent.tool-rules`，内容要点：
  1. 症状/诊疗/科室问题必须先调 `rag_search`，不得凭记忆作答；
  2. 复诊、挂号、既往就诊类问题可调 `recent_visits`；
  3. 信息不足时输出 `verdict=ASK` 并追问，不再调工具；
  4. 引用片段用 `注N`，`cites` 只能引用当前证据的注号；
  5. 证据被截断时按已有内容作答并说明把握有限；
  6. 预算耗尽时基于现有证据收尾，不得编造。
- 启动校验：`PromptProperties` 的占位符校验加入 `{tool_rules}`。
- 最终输出协议不变：自然语言 + `---RESULT---` + JSON（RECOMMEND/ASK/INFO）。

## 8. SSE 协议改动

新增事件（旧事件不变）：

| 事件 | payload | 用途 |
|---|---|---|
| `status` | `{sessionId, stage: analyzing/tool/answering, tool?}` | 患者端显示"正在分析/正在查询…"；不展示思维链 |
| `tool_call` | `{sessionId, callId, tool}` | 评测与排障 |
| `tool_result` | `{sessionId, callId, tool, ok, latencyMs}` | 评测与排障 |
| `meta` | `{sessionId, llmCalls, toolCalls, retrievals, promptTokens, completionTokens, latencyMs, fallback, parseOk}` | 评测汇总；前端忽略 |

- 患者端只需消费 `status`（可选）；未知事件不影响现有客户端。
- 现有 `session/delta/question/info/result/notice/done/error` 语义不变。

## 9. 失败与降级矩阵

| 场景 | 行为 |
|---|---|
| 工具异常（DB/检索失败） | 写 `status=error` 轨迹；返回错误 JSON 的 tool 消息，模型自行换路或收尾 |
| 预算耗尽（工具/检索/LLM/时间/当前轮证据 7k） | 注入"预算已用尽，请基于现有证据作答"，下一次调用不带 tools；仍无最终回答则降级/报错 |
| 输出解析失败（无合法 `---RESULT---` JSON） | **不重试、不出结论卡；正文已流出的照常展示，随后 `error + done`**（按确认） |
| LLM 调用失败/超时（尚未向用户输出任何 delta、且本轮未执行工具） | 重试 1 次；仍失败 → 降级旧链路 |
| LLM 调用失败（已输出 delta 或已执行工具） | `error + done`（不重复生成，避免二次输出） |
| 必须检索但未检索（mustRetrieve 且 verdict≠ASK） | 记录违规；降级旧链路强制检索 |
| 旧链路也失败 | `error + done`（现状） |

- 降级只在"用户尚未看到任何内容"时发生；保证不出现"半句 + 重新生成"的错乱。

### 9.1 "模型判断不出路由"的兜底

"判断不出"不是一种状态，而是下面几种具体输出，分别处理：

| 表现 | 处理 |
|---|---|
| 返回空内容、且无 `tool_calls` | 追加系统提示"请调用工具或直接回答"重试 1 次（计入 LLM 往返预算）；仍为空 → **兜底旧链路（强制检索 + 生成）** |
| 调用不存在的工具 | 返回 tool 错误结果（列出可用工具名），让模型重试；计入工具预算，不静默丢弃 |
| 工具参数非法（JSON 坏、类型错） | 同上，返回参数错误结果 |
| 重复相同工具 + 相同参数 | 不重复执行，返回上次结果并提示"已调用过"；连续 3 次相同 → 强制收尾 |
| 有正文但无 `---RESULT---` JSON | 按已确认：直接 `error + done`，不兜底 |
| verdict 非法（不在 RECOMMEND/ASK/INFO 内） | 视为解析失败 → `error + done` |
| 预算/超时耗尽仍无有效回答 | 用户尚未看到任何 delta 且未过硬超时 → 兜底旧链路；否则 `error + done` |
| mustRetrieve 未检索且 verdict≠ASK | 兜底旧链路强制检索 |

**兜底原则**：
1. 默认动作是**检索**，不是澄清、更不是无依据回答。模型判断不出时，澄清可能问偏；旧链路"先检索、再由同一次生成判 ASK/RECOMMEND"仍保留澄清能力。
2. 兜底只在"用户尚未看到任何内容"时执行，避免半句 + 重跑重复输出。
3. 每次兜底记 `meta.fallback=true`、WARN 日志与评测指标；兜底频率进评测报告，过高说明循环提示词或工具描述有问题。
4. 兜底成本按一次正常检索计（embedding + rerank + 生成），不额外重试。

## 10. 运行时配置（配置文件，不进 sys_config）

全部放 `backend/admin/src/main/resources/application.yml` 的 `agent` 前缀，`application-local.yml` 按环境覆盖；用 `@ConfigurationProperties(prefix = "agent")` 绑定（`AgentProperties` 放 chat），**不读 `sys_config`、不占管理端白名单**。

```yaml
agent:
  enabled: true                 # 默认开启；回滚/基线评测时置 false
  max-tool-calls: 5
  max-retrievals: 3
  max-llm-rounds: 6
  evidence-token-budget: 7000   # 当前轮新检索证据
  time-soft-ms: 20000
  time-hard-ms: 30000
```

- 改配置需重启生效；环境差异以 `application-local.yml` 覆盖。
- 基线/回滚：以 `--agent.enabled=false` 启动（Spring Boot 命令行属性）或改 local 配置后重启。

## 11. 安全护栏

1. 敏感词：循环前 `SensitiveGuard`，行为不变。
2. mustRetrieve：`MedicalTermService.matches(content)` 为真即标记；违规由第 9 节兜底。
3. 档案：循环前 `assembleForChat` 注入 system；结论轮 `mergeAlerts` 仍走 `ProfileAlertDetector`，规则警报优先且不被模型挤掉。
4. 记忆：偏好前置；背景只在 `rag_search` 内召回；`MemoryRecallPort` 失败只 WARN。
5. 工具：`recent_visits` 的 userId 由服务端注入，模型参数不能指定；两工具均只读。
6. 前端：只展示状态与最终内容；`tool_call/tool_result/meta` 不渲染思维链。
7. 日志：链路 A 关键节点继续 `[sXXXXXX-rN]`，新增 `[tool=...]` 标记。

## 12. 评测方案

### 12.1 目录与执行
```
eval/
  cases/cases.jsonl      100 条金标
  run.mjs                runner（Node，零新依赖，全局 fetch）
  lib/sse.mjs            SSE 解析
  lib/report.mjs         自包含 HTML
  README.md
```
- 鉴权：`POST /api/auth/login` 取 JWT；账号/密码走环境变量 `EVAL_BASE_URL/EVAL_USER/EVAL_PASS`，不写进仓库。
- 模式：`--dry-run` 只校验用例；真跑打真实 HTTP，消费 SSE（`tool_call/tool_result/meta/result/done`）。
- 对比：基线以 `--agent.enabled=false` 启动后端（或改 `application-local.yml` 后重启），新链路默认 `true`；runner 不连库、不切配置。
- 报告输出 `temp/eval-report-<ts>.html`（不入库）。

### 12.2 用例字段
`id / category（首轮/追问/长文本/寒暄/资料/复诊）/ turns[]（同一会话按顺序发送的多轮输入）/ expect{retrieve,clarify,tools[],dept,answer,severity}`。

- 客户端不能传历史：历史由服务端按会话回放，runner 只按顺序发 `turns`，保证评测走的是真实链路。

### 12.3 指标
- 路由正确率：实际工具与 `expect.tools`、实际澄清与 `expect.clarify` 的一致性。
- 轨迹：工具调用顺序与次数。
- 回答正确性：核心 30 条人工标准答案；其余 LLM-as-judge + 20% 人工复核。
- 相关性：期望科室命中 / Top3 命中 / judge 相关度。
- token：`meta` 汇总，缺失时按字符估算并标注。
- 延迟：p50/p95、软/硬超时次数、降级率。

## 13. 分期落地

| 期 | 内容 | 验收 |
|---|---|---|
| 1 | llm 工具调用能力：`ChatMsg` 扩展、DTO、`DeepSeekChatModel` tools/流式分片、usage；真实探针 | 真实 DeepSeek 工具调用成功；流式分片聚合正确；旧调用方不回归 |
| 2 | chat 循环 + `ToolRegistry` + `RagSearchTool` + 轨迹表 + 提示词 + SSE + 开关 + mustRetrieve 兜底 | 10 个手工场景跑通；开关关闭时旧链路完全不变；工具失败/预算耗尽/降级可用 |
| 3 | `recent_visits` 工具与新查询 | 只返回本人已挂号记录；隐私与空数据正确 |
| 4 | eval 一套 + 100 条金标 + 基线与新链路对比报告 | 生成 HTML；路由/回答/token/延迟有数；无 P0 回归 |
| 5 | 文档与进度同步 | 见 §14 |

## 14. 文档同步清单

- `CLAUDE.md` §2 边界条目改写。
- `docs/architecture/链路A-导诊对话.md`：新增 agent 循环、工具、预算、失败矩阵、SSE 事件。
- `.claude/rules/数据库设计.md`：`chat_tool_trace`、`ToolTraceStatus` 枚举、`evidence.agent_trace`。
- `进度.md` 三节 + `进度-施工日志.md`。
- `prompts` 配置说明（若架构文档里有提示词章节）。

## 15. 风险与待验证

1. **DeepSeek 流式 function calling 支持（最高风险）**：需先做真实探针，确认 `tools` + `stream` + `delta.tool_calls` + `finish_reason`；不支持则退回"非流式决策 + 最终流式"两段式。
2. **usage 是否随流返回**：不支持 `stream_options.include_usage` 时按字符估算并标注。
3. **模型在中文医疗场景的工具选择稳定性**：靠金标集量，不靠体感。
4. **成本可能不降反升**：决策调用本身要钱；以评测的 token/延迟为准，不预设结论。
5. **尾部截断可能截掉关键证据**：按确认口径执行，评测观察是否造成回答错误率上升。
6. **正文先于 tool_calls 流出**：短缓冲 + WARN，不保证 100% 不泄露过程文字。
7. **规则与 agent 澄清重叠**：保留规则，评测做"有规则/无规则"对比后再定去留。
8. **长会话撞模型窗口**：首版不裁剪，超窗口直接 `error + done`；评测统计撞窗率，后续再定压缩/丢弃策略。

## 16. 待审批的取舍点

1. agent 运行参数全部进 `application.yml`（`enabled` 默认 `true`），不占 `sys_config`；回滚/基线用启动参数或 local 配置切换。
2. 新增 SSE `status/tool_call/tool_result/meta` 四类事件；患者端只消费 `status`。
3. 降级边界：只有"用户尚未看到任何 delta"时才降级旧链路；已输出则 `error+done`。
4. 不新增 common 端口；`ToolRegistry` 放 chat，llm 只认 `ToolDefinition` 纯数据。
5. 证据预算按"顺序累计到 7k，尾部截断 + 省略号提示"，不丢弃、不重排（只约束**当前轮**新检索）。
6. `chat_tool_trace` 只追加、不存 token；token 汇总走 `meta` 事件。
7. 全量上下文回放（含历史工具调用/结果）；首版不做窗口压缩、不设总预算、不丢弃历史，超模型窗口由 API 报错并 `error + done`。
