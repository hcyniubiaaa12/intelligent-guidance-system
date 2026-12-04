# 05: 代挂记录单次自主改科闭环（改科接口 + 挂号页三态 + 归桶兼容）

**What to build:** 打通「代挂后患者可自主修改 1 次、修改后永久锁定、自挂不可改」的端到端改科闭环。患者从代挂成功卡、回放结论卡或挂号历史进入挂号页时，若该记录属于未改过的代挂（`AGENT`），即使对应会话已关闭（`closed`），仍可随时选择一个不同于当前已挂科室的启用科室提交修改；提交后后端在单条 CAS 原子更新内重算 `top1_hit` / `top3_hit` 并将来源永久锁定为 `AGENT_MODIFIED`，页面切为只读锁定成功态，此后不可再次修改。若改科后落到 Top3 之外，记录在下次离线聚合时自然进入链路 C 错误模式桶归桶流程。

**Blocked by:** 01: 挂号来源基座与管理端挂号方式展示

**Status:** resolved

- [x] 新增患者端修改挂号科室接口，校验用户归属（非本人按记录不存在处理）、目标科室存在且启用、目标科室不同于当前 `actual_dept_id`，允许在会话 `closed` 状态下执行，不设时间过期限制
- [x] 改科落库使用单条 CAS 原子更新（仅匹配 `register_source = 'AGENT'` 且 `actual_dept_id <> newDeptId`），同事务更新 `actual_dept_id`、重算 `top1_hit` 与 `top3_hit` 并写入 `register_source = 'AGENT_MODIFIED'`；并发双击或已锁定记录返回明确拒绝提示
- [x] 患者端挂号页按挂号状态查询结果实现三态呈现：未挂号走首次确认；`booked && modifiable` 进入「修改科室（仅限 1 次）」态（标示当前已代挂科室，选原科室时禁用提交并提示「当前已挂该科室」，提交成功后切锁定成功态）；`booked && !modifiable`（`MANUAL` 或 `AGENT_MODIFIED`）直接呈现只读锁定成功态
- [x] 验证代挂改科为 Top3 之外科室后 `top3_hit = 0` 且 `aggregated = 0`，能被链路 C 离线聚合任务正常拾取归桶，且因永久锁定不存在已归桶后被二次篡改的风险
- [x] 通过 `GuideService` 接缝单测覆盖改科全部分支（正常改科重算命中位并锁定、`MANUAL` / `AGENT_MODIFIED` / 同科室 / 停用科室 / 越权 / CAS 返回 0 拒绝），并把挂号页三态与同科禁用规则抽为纯函数接入前端 `npm run check` 自检

## Comments

- 2026-12-04: Implemented and merged into `feat/agent-register-tool` (`950735a`, merge `5e95281`), plus code-review polish (`ca35e37`: unified copy in `registerState.js` and deduplicated `openSessionReplay()` in `SimRegister.vue`).
