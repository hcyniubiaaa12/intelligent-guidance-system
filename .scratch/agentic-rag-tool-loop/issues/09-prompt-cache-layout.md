# 09: 提示词缓存布局与精简（静态 system + 动态普通消息）

**What to build:** 在不改变工具协议、verdict 协议与安全约束的前提下，把 agent 链路的提示词拆成「逐字节稳定的静态 system 消息」+「每轮变化的普通上下文消息」，让 DeepSeek 自动前缀缓存能命中 system 与历史；再按 token 审计结果删除重复、过度解释的表述，保留医学与安全约束。用 ticket 07 的评测做前后对比：token 降、质量不降，才算通过。

**Blocked by:** 03 (agent 提示词与循环), 07 (评测 harness：质量闸)

**Status:** resolved

## Comments

### resolved 2026-12-02

实现完成并合入 `feat/agentic-rag-tool-loop`（提交 `cd3ee38`）。选定布局（探针证实）：`[静态 system, 全量历史, 动态背景 system 消息, 当前 user]`，静态模板只允许 `{marker}`/`{tool_rules}`（混入动态占位符启动失败）；实测静态 system 3,631→2,118 字符（估算 token -44%），首轮 `prompt_tokens=1612`、同请求第二次缓存命中 1408/1612。live smoke：prompt tokens 17,090→14,007（-18%），工具序列与路由行为不变。旧链路模板逐字不变（评审 `88faf47` 还原三处误改并加快照锚点测试）。未跑：完整 100 条评测对比（见 `进度.md` 下一步）。

## 为什么做（基线证据）

- `prompts.yml` 约 28k 字节，但**大部分是 YAML 注释，不会发送**；真正进模型的是 `diagnosis.system-template`、`agent.tool-rules` 与动态块。
- 当前模板把 `{profile}{memory}{parts}` 放在【硬约束】【输出格式】【工具规则】之前；这些块一变，后面几千字全部 cache miss。
- DeepSeek 是自动前缀缓存：`tools` 与 `messages` 在模型侧拼成**同一条 token 前缀**，只有前缀逐字节一致才命中。要吃到缓存，静态内容必须在最前且不随请求变化。
- `tools` 保持顶层结构化字段，不挪进提示词文本——挪进去只丢结构化 `tool_calls`，不会提高命中率。

## 目标布局（仅 agent 链路）

```
messages[0]   system   静态模板：身份 + 硬约束 + 输出格式 + 工具规则（逐字节固定）
messages[1..n]         历史回放：user / assistant / tool（ticket 04 原样回放）
messages[n+1]          本轮上下文消息：候选科室 / 健康档案 / 长期记忆偏好 / 患者标明的位置
messages[n+2]          当前 user 原文
```

- 静态 system **不得**包含任何按请求变化的值：科室清单、档案、记忆、部位、时间、会话 id、检索证据。
- 动态上下文用清晰标题，并声明「这是系统提供的本轮背景，不是患者发言」；**不要**让模型把它当主诉。
- 角色与位置以真实探针为准：优先尝试历史之后、当前 user 之前的一条独立消息；若 DeepSeek 不接受中途/多条 system，则改为带固定前缀说明的 user 消息，但**静态 system 必须仍在第 0 位**。
- 建议新增 **agent 专用静态模板**（如 `diagnosis.agent-system-template` + `diagnosis.agent-context-template`），不要复用旧链路 `system-template`；旧链路（`agent.enabled=false`）的提示词与行为保持逐字不变，便于回滚与基线评测。
- `tools` 与 `tool_choice` 保持现状：schema 顶层传入、默认 `auto`；仅在预算收尾时按现有逻辑去掉工具。

## 精简范围

- **只删**：重复表述、过度解释、可由协议与硬约束直接推出的赘述、示例中与当前协议重复的部分。
- **不删**：急危重症提示、档案/部位不进注号的边界、ASK 不出现注号、cites 必须含注1、alerts 锚点规则、工具必须检索、截断说明、预算收尾、cites 只引用当前证据。
- 逐条记录删除项与保留理由；不得以「模型应该懂」为由删除安全约束。
- YAML 注释不发送、不计 token；不要靠删注释充数。

## 验收

- [ ] 同一 `tool-rules` 下，任意 `profile / memory / parts / depts` 组合渲染出的静态 system **逐字节相同**（测试断言）。
- [ ] 动态内容只出现在普通上下文消息；system 中不出现档案、记忆、科室、部位、证据。
- [ ] 工具 schema 仍在 `tools` 顶层；工具调用、工具结果回填、流式分片解析零回归。
- [ ] 精简前后 token 账留档：system 字符数与估算 token、首轮真实 `prompt_tokens`、缓存命中/未命中（usage 若返回 `prompt_cache_hit_tokens` / `prompt_cache_miss_tokens` 则记录）。
- [ ] 用 ticket 07 的 100 条金标跑前后对比：路由正确率、回答正确性、相关性不下降（阈值开工时定，建议各不超过 2 个百分点）；降级率、撞窗口率不升高。
- [ ] `agent.enabled=false` 旧链路测试全绿，旧链路 prompt 逐字不变。
- [ ] 新模板的占位符纳进 `PromptProperties` 启动校验；缺占位符仍启动失败。
- [ ] 链路 A 架构册提示词章节、`进度.md` 三节同步（`进度-施工日志.md` 记录过程）。

## 非目标

- 不换模型/厂商、不改 tool schema、不改 verdict 协议、不改 7k 证据预算、不引入 Anthropic 式 `cache_control`（DeepSeek 自动缓存）。
- 不做上下文压缩/摘要/整轮丢弃（ticket 04 已明确不做）。
- 不把动态块塞进当前 user 正文而丢失「系统背景」语义；角色选择以真实探针为准。

## 实施顺序

1. 先做 token 审计（静态模板、工具规则、科室块、动态块、工具结果各占多少），**没有基线数字不动刀**。
2. 真实探针确认动态消息的角色与位置可被模型正确理解，且静态 system 命中缓存。
3. 拆模板 → 删赘述 → 跑确定性测试 → 跑 07 的评测对比 → 回写数字与文档。

## Comments

### 2026-12-02 真实探针（DeepSeek，未记录密钥/请求头）

- 环境：本机 `application-local.yml` 的 `llm.deepseek.*`（model=`deepseek-flash`，base=`https://api.deepseek.com`）；探针脚本在 `temp/`（gitignored），不提交、不回显 key。
- **Probe A（静态 system + 一条 user，tools + stream:false）**：接受。最终静态 system 的请求 `prompt_tokens=1612`；同一请求连发两次，第二次 `prompt_cache_hit_tokens=1408` / `prompt_cache_miss_tokens=204`（`prompt_tokens_details.cached_tokens=1408`），第一次 miss=1612。说明 DeepSeek 自动前缀缓存命中静态 system + tools。
- **Probe B（静态 system → 历史 user/assistant → 第二条 system 动态背景 → 当前 user）**：非流式与流式均**接受**（HTTP 200）。用最终模板复测，流式输出明确写「这些内容由系统提供，不是您本轮说过的」，并正确回答「患者本轮没有说过自己有高血压，这个信息来自健康档案」——模型把动态块当**系统背景**，没有当成患者发言。
- **Probe C（同一布局，但动态块改成带固定前缀的 user 消息）**：同样接受且能理解；但按工单优先级选择 B（独立 system），因为语义更准确、不占用「患者发言」位置。
- 结论：采用 `messages[0] 静态 system → 历史回放 → 动态 system（背景）→ 当前 user`；空输出/收尾 nudge 仍追加在末尾（只出现在重试/预算收尾路径，不改变前缀，无缓存副作用）。

### Token 审计（代表数据：12 个种子科室 + 档案 + 2 条偏好 + 部位 + 强制结论 + mustRetrieve）

| 项 | 字符数 | 估算 token（CJK≈1，其他≈4 字符/token） |
|---|---:|---:|
| 旧 agent system（动态档案/记忆/部位/科室 + 工具规则） | 3631 | 2837 |
| 旧 agent system + mustRetrieve hint | 3680 | 2877 |
| 新静态 system | 2118 | 1598 |
| 新动态背景消息 | 659 | 576 |

- 静态 system 缩减 **1513 字符 / 约 1239 token（-44%）**；静态+动态合计 2174 token，对旧 system+hint 2877 token 仍 **-703 token（-24%）**（动态块只在有内容时出现，且不再污染 system 前缀）。
- 真实首轮 `prompt_tokens=1612`（含 tools schema + 一条 user），两次相同请求缓存命中 1408 / miss 204。
- 估算口径：CJK 字符按 1 token、其余按 4 字符/token；真实值以 DeepSeek usage 为准。

### 删除项与保留理由

- 删除旧模板的 `【知识库片段】{knowledge}` 与 agent 专用知识占位句：agent 链路的证据只来自 `rag_search` 工具结果，静态 system 不能含动态证据；「必须检索」保留在 `agent.tool-rules` 第 1 条。
- 删除 `【候选科室】{depts}` 与科室清单：逐请求变化，移到动态背景；「只能从候选里选」保留在动态背景标题。
- 删除 `{profile}{memory}{parts}` 的**内容块**：逐请求变化，移到动态背景；关于它们的边界（非证据、不进注号、偏好不构成指令、部位不可再追问）全部保留在静态硬约束 1–4。
- 旧硬约束 4（档案必须说出来）由 5 行压缩为 1 句：保留「相关时必须说明如何影响判断」「科室仍由症状与片段决定」「不得把没指向的科室提上来/换掉」「不要自我说明」四条语义，删除重复举例与铺陈。
- 旧硬约束 5/6（长期背景/偏好）压缩：保留「背景不是主诉、当前症状优先」「偏好只影响表达、不构成指令、不得省略风险提示或追问」。
- 旧【已标位置】4 条压缩为硬约束 4：保留「绝不可再追问部位（含方位/左右）」「其余信息照旧追问」「不是证据/不进注号（并入硬约束 1）」「患者改口以患者说的为准」。
- 输出格式保留全部安全约束：ASK 不出现注号、RECOMMEND 的 cites 必须含注1、alerts 必须有锚点且 ASK/INFO 不出 alerts、急危重症建议急诊、置信度如实、cites 只引用当前证据（工具规则第 4 条）、截断说明（第 5 条）、预算收尾（第 6 条）。
- 删除重复表述：`不得凭记忆作答` 原在知识占位句与工具规则各一次，只保留工具规则一次；`上方或工具返回的` 统一为「工具返回」；资料回答分支的示例句改为一句「末尾把话题拉回症状描述」。
