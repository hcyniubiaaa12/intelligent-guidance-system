# 02: llm 工具调用能力（含真实探针）

**What to build:** llm 适配层能发起带工具定义的模型请求，并解析非流式与流式的工具调用、结束原因与 token 用量；旧的纯文本对话调用保持原样。第一步先跑真实 DeepSeek 探针，确认流式工具调用可用；若不可用，停在探针并回报，后续改为"非流式决策 + 最终流式"。

**Blocked by:** None (can start immediately)

**Status:** resolved

- [ ] 真实探针结果留档：`tools` + `stream` + 增量工具调用 + `finish_reason` + usage 是否可用
- [ ] 请求可携带工具定义与工具选择；消息可表达 assistant 工具调用与 tool 角色，可空正文不触发空指针
- [ ] 流式增量工具调用按 index 聚合 id/名称/参数；非流式工具调用可解析；usage 缺失时有明确降级
- [ ] 旧纯文本调用零回归；本地桩 SSE 单测覆盖分片聚合、结束原因、可空正文

## Comments

### 2026-12-01 · 真实 DeepSeek 探针（流式工具调用）

- 模型：`deepseek-flash`（取自 `llm.deepseek.model` 本地覆盖，base-url 为 `https://api.deepseek.com`）。
- 结论：**流式 function calling 可用**，无需退回"非流式决策 + 最终流式"两段式。
- 非流式带 `tools`：HTTP 200，`choices[0].finish_reason=tool_calls`，`message.tool_calls` 1 条，含 `id` / `type=function` / `function.name` / `function.arguments`（`{"limit": 2}`）；`usage` 存在。
- 流式带 `tools` + `stream_options.include_usage`：HTTP 200，`Content-Type: text/event-stream`，约 26 个 chunk，收到 `[DONE]`。
  - `delta.tool_calls` 按 `index=0` 聚合：`id` 只出现在 1 个分片，`function.name` 完整，`function.arguments` 分 **6 个分片**到达，按序拼接后为 `{"limit": 2}`。
  - `finish_reason=tool_calls`。
  - `usage` 存在，字段：`prompt_tokens` / `completion_tokens` / `total_tokens` / `prompt_cache_hit_tokens` / `prompt_cache_miss_tokens` / `prompt_tokens_details` / `completion_tokens_details`。
- 流式**不带** `stream_options` 的对照：工具调用与分片行为一致，`usage` 仍存在（实现仍按"可能缺失"降级，不依赖该字段）。
- `delta.content` 在本次工具调用轮为空（没有正文分片）。
- 探针脚本为一次性、放在 gitignore 的 `temp/`，未入库；未打印或记录密钥与请求头。

### resolved 2026-12-02

实现完成并合入 `feat/agentic-rag-tool-loop`（提交 `6541b68` / `5c48ef3` / `8fb3f97`）：探针结论流式 function calling 可用（见上方 Comments），`ChatTurnResult`/`ToolDefinition`/`ToolCall`/`Usage` + `chatTurn`/`chatTurnStream` 落地，旧纯文本调用零回归（llm 37 例全绿）。后续评审（`8b0ff8a`）给 `chatTurn` 补 Javadoc 标注非生产路径。
