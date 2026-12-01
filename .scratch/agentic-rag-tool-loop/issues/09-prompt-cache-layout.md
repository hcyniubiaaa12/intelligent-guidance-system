# 09: 提示词缓存布局与精简（静态 system + 动态普通消息）

**What to build:** 在不改变工具协议、verdict 协议与安全约束的前提下，把 agent 链路的提示词拆成「逐字节稳定的静态 system 消息」+「每轮变化的普通上下文消息」，让 DeepSeek 自动前缀缓存能命中 system 与历史；再按 token 审计结果删除重复、过度解释的表述，保留医学与安全约束。用 ticket 07 的评测做前后对比：token 降、质量不降，才算通过。

**Blocked by:** 03 (agent 提示词与循环), 07 (评测 harness：质量闸)

**Status:** ready-for-agent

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
