# 01: 挂号来源基座与管理端挂号方式展示

**What to build:** 为全系统建立「挂号来源（自挂 / 代挂 / 代挂已改）」事实基础并打通管理端展示。患者经挂号页自行挂号后，系统记录其来源为 `MANUAL`（存量已挂号记录同步回填为 `MANUAL`），保持永久锁定语义；挂号成功埋点重构为事务提交后的应用事件旁路，为后续对话内代挂解耦模块依赖铺路；患者端与管理端读侧接口透出挂号来源与是否可修改标记，管理员在数据看板的「最近导诊记录」表格中可直接看到每条记录的挂号方式标签，同时所有现有准确率 KPI、每日趋势与错误根因分布保持不变。

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] 领域词汇表补充「代挂」「挂号方式（挂号来源）」词条，口径与规格文档完全一致
- [x] `guide_record` 新增可空 `register_source` 列（`MANUAL` / `AGENT` / `AGENT_MODIFIED`），同步更新初始化建表脚本并提供面向存量库的幂等迁移脚本（将所有存量已挂号记录回填为 `MANUAL`）
- [x] 首次手工挂号同事务写入 `register_source = MANUAL`，并发 CAS 语义保持不变
- [x] `register_success` 埋点改为在挂号事务提交后经应用事件由 `feedback` 模块旁路消费，保持 `chat` 不反向依赖 `feedback`，且埋点失败不回滚挂号事实
- [x] 患者端 `CardVO` 与 `RegisterStatusVO` 透出 `registerSource`、`modifiable`（仅 `AGENT` 为 `true`）及修改页所需的 `actualDeptId` / 推荐科室信息
- [x] 管理端数据看板 `DashboardDTO.RecordVO` 透出 `registerSource`，管理端「最近导诊记录」表格新增「挂号方式」展示（未挂号显示 `—`、自挂、代挂、代挂·已改），KPI 环、每日趋势与错误根因分布不受影响
- [x] 通过 `GuideService`、`RecordService` 与 `stats` 看板单测，验证手工挂号写 `MANUAL`、读侧 `modifiable` 判定与管理端来源透出正确

## Comments

- 2026-12-04: Implemented and merged into `feat/agent-register-tool` (`2699370`, merge `eb61d9f`). DB/JSON codes follow repo lowercase enum convention (`manual` / `agent` / `agent_modified`, registered in `EnumConventionTest`). All unit tests & frontend build passed.
