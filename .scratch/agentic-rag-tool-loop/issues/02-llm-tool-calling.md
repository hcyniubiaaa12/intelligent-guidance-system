# 02: llm 工具调用能力（含真实探针）

**What to build:** llm 适配层能发起带工具定义的模型请求，并解析非流式与流式的工具调用、结束原因与 token 用量；旧的纯文本对话调用保持原样。第一步先跑真实 DeepSeek 探针，确认流式工具调用可用；若不可用，停在探针并回报，后续改为"非流式决策 + 最终流式"。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] 真实探针结果留档：`tools` + `stream` + 增量工具调用 + `finish_reason` + usage 是否可用
- [ ] 请求可携带工具定义与工具选择；消息可表达 assistant 工具调用与 tool 角色，可空正文不触发空指针
- [ ] 流式增量工具调用按 index 聚合 id/名称/参数；非流式工具调用可解析；usage 缺失时有明确降级
- [ ] 旧纯文本调用零回归；本地桩 SSE 单测覆盖分片聚合、结束原因、可空正文
