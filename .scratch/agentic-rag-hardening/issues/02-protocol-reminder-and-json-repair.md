# 02: 协议漏写预防、后台 JSON Mode 静默补判与无错降级

**What to build:** 消除轻量对话模型在流式输出自然语言回复后漏写结论分隔符与 `verdict` JSON 导致前端弹出红框错误的问题，让信息不足的较长主诉能顺畅进入正规「追问（ASK）」路线、信息充分时能正常出「推荐卡（RECOMMEND）」或「资料回答（INFO）」。包含三道防线：一是在每轮动态背景消息末尾补充极短的协议格式提醒（静态 system 提示词逐字节不变，保证前缀缓存不受影响）；二是在 LLM 适配层增加非流式 JSON Mode 调用能力（`response_format: json_object`，不带工具），当 agent 终答有正文但解析为「未声明（UNKNOWN）」时，在后台静默补判 1 次仅获取结构化 JSON 并与已流出的原正文拼合，走正常定性分流与落库（不向前端重复下发正文）；三是当后台补判异常或仍无法解析时，对齐旧链路降级为普通助手消息落库并正常发送 `done`，后端记 WARN 日志与 `meta(parseOk=false)`，绝不向前端发送 `error` 事件。

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] LLM 适配层新增非流式 JSON Mode 调用能力，请求体显式携带 `response_format: {"type":"json_object"}` 且不携带工具定义，复用到期超时与用量统计；原有流式与非流式接口契约不变
- [x] 动态背景消息末尾包含简短的协议收尾提醒；静态 system 提示词逐字节不变，旧链路主提示词逐字不变，启动占位符校验通过
- [x] 模型终答有正文但漏写结论分隔符或 JSON 非法时，后台静默触发 1 次 JSON Mode 补判且不再向用户下发任何新的 `delta`；补判返回的 token 计入本轮 `meta`
- [x] 后台补判返回合法 `ASK` / `RECOMMEND` / `INFO` JSON 时，与原正文拼合后完整执行对应的追问（落 `question`、递增追问轮次、发 `question + done`）、资料回答（落 `info`、不占轮次、发 `info + done`）或推荐结论（科室校验、落导诊记录、发 `result + done`），并记录 WARN 留痕
- [x] 后台补判调用失败或返回仍不可解析时，降级为普通助手消息落库并发送 `done`，不向前端发送 `error` 事件、不占追问轮次、不出结论卡，后端记录 WARN 且 `meta` 中 `parseOk=false`
- [x] 单元测试覆盖 `llm` JSON Mode 契约、`rag` 提示词静态稳定性与动态背景提醒、以及 `chat` 补判恢复三类 verdict 与极端降级无 `error` 的全部外部可观察行为

## Comments

### resolved 2026-12-03

实现提交 `6b3a8d1`，合并 `e101ce8`（集成分支 `fix/agentic-rag-hardening`）；审查后加固 `cb83792`。

- `ChatModel.chatJson(messages)`：`response_format={"type":"json_object"}`，不带 `tools` / `tool_choice` / `stream_options`，复用读超时与用量解析；旧签名不动。`ToolCallingClientTest` 钉住线上形态与 500 → `LLM_CALL_FAILED`。
- `prompts.yml` 的 `agent-context-template` 末尾追加一行 `【协议】最终回复末尾必须另起一行输出 {marker} 与含 verdict 的 JSON 对象。`（`{marker}` 由 `PromptBuilder` 渲染为 `AnswerParser.MARKER`）。静态 system 与旧链路模板逐字节不动（`AgentPromptLayoutTest` / `PromptBuilderTest` 钉住）。
- `AgentLoopService`：UNKNOWN 且可见正文非空 → 1 次静默 `chatJson`，拼合后重新经 `AnswerParser` 走既有 `finish` 分流；补判用量并入 `meta`；失败 → 普通 `AI` 消息 + `done`，无 `error`。
- 审查补强：补判指令外置为 `prompts.agent.repair-instruction`（启动非空校验）；`hardTimedOut` 已触发时跳过补判直接降级（避免 30 s 硬超时后再拖 60 s）；`mustRetrieve && INFO && retrievals==0` 且已输出正文时同样降级普通回复，不再 `failAndFinish` 弹红框。
- `AgentLoopServiceTest` 新增补判 ASK / INFO / RECOMMEND、调用失败、不可解析、标记后 JSON 非法、硬超时跳过、补判 INFO 零检索等用例。

真实回归（工单 04）：12-02 三句失败原句全部无 `error`，「我腰部疼痛持续很久了」走 `question(askRound=1)`，「腹部不舒服，根据我之前的就诊记录……」先 `recent_visits` 再 `question`。
