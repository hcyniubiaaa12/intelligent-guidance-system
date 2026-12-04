# 02: 对话内代挂核心链路（Top3 工具、安全红线与提示词布局）

**What to build:** 在链路 A 的 Agent 工具循环中上线对话内代挂能力。当会话已经产出有效导诊结论卡且患者在对话中明确表达委托挂号意愿时，无需事前二次确认，模型调用 `register_dept` 工具直接落库：未指定科室默认按最新结论卡的 Top1 主推荐科室代挂，点名结论卡内的备选第 2 或第 3 科室时按对应备选科室代挂；点名 Top3 之外的科室、尚无结论卡、目标科室已停用或最新结论卡属于低置信度时，服务端硬拒绝代挂并由模型清晰引导。置信度正常但触发健康档案硬警报时允许代挂，模型回复须明确复述硬警报；交互中须让患者清楚 Top3 科室及与自身症状的符合情况；若患者同时补充了新的关键症状，不按旧卡盲挂而是优先重新检索评估并出具新结论卡。代挂成功后立即原子关闭会话（`status = closed`）、写入 `register_source = AGENT` 并通过 `tool_result` SSE 载荷下发结构化代挂卡片数据。

**Blocked by:** 01: 挂号来源基座与管理端挂号方式展示

**Status:** resolved

- [x] 新增 `register_dept` 工具并常驻注册至 `ToolRegistry`（接收可选科室名参数），不按请求动态增删工具定义，确保静态前缀缓存命中不受破坏
- [x] 服务端硬锚定当前登录用户与当前会话最新一条 `guide_record`（忽略模型可能虚构的记录或科室标识），严格按顺序校验：会话进行中且归属本人 → 存在结论卡 → 非低置信度（`low_confidence != 1`） → 目标科室落在最新卡 `rec_top3` 内（缺省取 Top1） → 目标科室存在且启用
- [x] 校验通过后在单库 MySQL 事务内原子执行关会话与写入 `actual_dept_id` / `top1_hit` / `top3_hit`（Top1 为 `1/1`，备选 2/3 为 `0/1`） / `register_source = AGENT`，事务提交后通过应用事件旁路补记 `register_success` 埋点
- [x] 静态 system 模板保持逐字节稳定，仅在 `{tool_rules}` 补充代挂调用边界（区分咨询与委托、夹带新症状先重评出卡、说清 Top3 与症状符合情况、代挂成功复述硬警报），动态背景消息注入最新结论卡的可代挂摘要（Top3 列表、低置信度标记与硬警报摘要）
- [x] 代挂成功时通过 `tool_result` SSE 事件的 `payload` 下发轻量结构化代挂卡片数据（含 `recordId`、`deptId`、`deptName`、`location`、`registerSource`、`modifiable`、`isTop1`、`alerts`）
- [x] 旧链路（`agent.enabled = false`）不暴露代挂工具，原有模板与行为保持逐字不变
- [x] 通过 `AgentLoopService` 接缝单测覆盖：默认 Top1 代挂、指定备选 Top2/Top3 代挂、无卡/低置信度/Top3 之外/科室停用硬拒绝、正常置信度 + 硬警报代挂并复述、以及 `tool_result` 载荷下发

## Comments

- 2026-12-04: Implemented and merged into `feat/agent-register-tool` (`73848dd`, merge `88579af`), plus code-review polish (`ca35e37`: first-turn booking intent bypasses `ruleGate`, post-booking reply unified to `MessageRole.AI`, shared `EvidenceAlertExtractor`). Covers both `terminal-mode: tool` and `marker`.
