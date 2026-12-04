# 06: 端到端联调、链路 A 评测回归与基线文档收口

**What to build:** 完成对话内代挂与单次改科功能的全链路集成验收、真实模型评测回归以及基线文档同步，确认全系统无功能缺口、无普通问诊误触发代挂回归，所有规范文档与进度台账处于最新状态。

**Blocked by:** 03: 写工具安全防线（副作用锁、幂等并发与超时预检）, 04: 患者端对话代挂呈现、原地收尾与 SSE 断连对账, 05: 代挂记录单次自主改科闭环（改科接口 + 挂号页三态 + 归桶兼容）

**Status:** ready-for-human

- [x] 后端全量单测、前端 `npm run check` 自检与前端生产构建全部通过，零编译与断言错误
- [ ] 真机浏览器完成全场景端到端联调（console 零报错）：Top1 默认代挂 → 原地只读收尾 → 修改科室 1 次锁定；点名 Top2/Top3 备选代挂；点名 Top3 之外拒挂引导自挂；低置信度拒挂；正常置信度 + 硬警报代挂复述警报；夹带新症状重评出卡；手工自挂不可修改；管理端看板「最近导诊记录」正确显示 4 种挂号方式标签
- [ ] 运行链路 A 评测脚本（至少包含 dry-run 与冒烟集），验证普通问诊与流程咨询类主诉未出现误触发代挂的回归
- [x] 同步更新架构文档（链路 A、链路 C 分册）、数据库设计规范、全局规则校验清单与进度文档，且严格遵守基线文档与生产代码不得引用 `.scratch/` 的提交硬闸

## Comments

- 2026-12-04: Offline verification, dual-axis code review & fixes, eval `--dry-run` (100/100), full backend tests (985 run, 0 failures, 2 skipped), 9 frontend pure-rule checks, Vite production build, and all baseline docs + progress logs are complete and merged on `feat/agent-register-tool` (`4db1bc2`, `ca35e37`).
- Remaining live-environment gate (`ready-for-human`): local 8080 was running a pre-existing server instance without `scripts/sql/guide_record_register_source_migration.sql` applied. After applying the idempotent migration and restarting backend + frontend from `feat/agent-register-tool`, run the 4-case live `eval/run.mjs` smoke test and live browser E2E walkthrough, then mark this ticket `resolved`.
