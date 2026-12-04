# 03: 写工具安全防线（副作用锁、幂等并发与超时预检）

**What to build:** 为对话内代挂这个首个带数据库写副作用的 Agent 工具补齐完整的后端可靠性防线，彻底消除超临界点写库、同轮重复写、双入口并发写以及工具提交后模型崩溃/超时触发重试或降级旧链路导致的状态撕裂，确保数据库事实、工具轨迹与患者收到的终答在所有异常路径下保持一致。

**Blocked by:** 02: 对话内代挂核心链路（Top3 工具、安全红线与提示词布局）

**Status:** resolved

- [x] **执行前硬超时余量预检**：调用 `register_dept` 执行写操作前检查本轮距 30s 硬超时的剩余余量，剩余低于阈值（默认 2000 ms）时直接拒绝写库，并直接短路收尾（**不降级旧链路**，防止旧链路拿「帮我挂号」重跑 RAG），向患者下发明确提示文案：「本次响应超时，暂未为您完成挂号。您可以直接点击上方结论卡的『去挂号』自行确认科室，或重新发送『帮我挂号』再试一次。」
- [x] **幂等与并发回包**：当关会话 CAS 返回 0 时回查会话挂号结果——若属本轮刚才代挂成功则返回幂等成功结构提醒模型直接收尾；若属并发输给患者手动挂号（`MANUAL`）则返回明确已自挂错误码与已挂科室名
- [x] **已提交副作用锁**：轮次状态记录已提交代挂结果；一旦落库成功，本轮后续模型调用立即撤下 `register_dept` 写工具、严禁重试模型调用、严禁降级旧链路、并豁免 `mustRetrieve` 零检索出口硬闸
- [x] **确定性收尾兜底**：若工具落库成功后模型生成收尾回复超时、报错或返回空，后端不发 `error` 红框，直接基于已提交代挂结果（含已挂科室、位置、支持修改 1 次提示及原卡硬警报原文）拼装确定性回复落库并发送 `delta + done`
- [x] **轨迹失败隔离**：`chat_tool_trace` 写失败只记 WARN，不回滚已提交的挂号事务，不影响终答交付
- [x] 通过 `AgentLoopService` 接缝与可控时钟单测覆盖全部防线场景（剩余时间不足拒绝、同轮连调幂等、并发输给手动挂号、提交后模型超时/异常确定性兜底且不降级旧链路、`mustRetrieve=true` 豁免、轨迹写失败不回滚）

## Comments

- 2026-12-04: Implemented and merged into `feat/agent-register-tool` (`baad692`, merge `a4566bb`), plus code-review refactor (`ca35e37`: unified booking result JSON serialization via `RegisterDeptTool.toBookingResultJson`). Uses `LOCK IN SHARE MODE` current read on CAS race.
