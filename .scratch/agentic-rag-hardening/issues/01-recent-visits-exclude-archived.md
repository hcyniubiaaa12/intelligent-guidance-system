# 01: `recent_visits` 排除已归档会话的就诊记录

**What to build:** 让患者在将历史会话收进「已归档」后，导诊助手调用 `recent_visits` 工具查询既往就诊记录时不再查出已归档会话下的导诊记录；只返回当前患者本人、未逻辑删除、所属会话未归档且已挂号（实际科室非空）的最近记录。全部历史挂号会话都归档时返回空列表且正常应答；患者将已归档会话取回主区后，该会话的已挂号记录自动恢复可查。同步更新工具面向模型的描述文案，不对测试脏数据科室名做硬编码过滤。

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `recent_visits` 查询固定过滤所属会话为未归档状态，同时保留既有约束（服务端注入当前用户归属、会话与导诊记录均未逻辑删除、实际科室非空、按时间倒序取 1–3 条）
- [x] 工具面向模型的描述明确说明查询范围是当前患者最近未归档的已挂号科室记录
- [x] 已归档会话的已挂号导诊记录不会出现在工具返回结果中；全部归档时返回空列表（`count=0`）
- [x] 将已归档会话取回主区后，其已挂号导诊记录能重新被 `recent_visits` 查出
- [x] 单元测试覆盖 SQL 归档过滤契约与工具行为，既有 `recent_visits` 相关测试全部通过

## Comments

### resolved 2026-12-03

实现提交 `2fddfa7`，合并 `680181c`（`--no-ff`，集成分支 `fix/agentic-rag-hardening`）。

- `GuideRecordMapper.findRecentVisits` 增加 `AND cs.archived = 0`（自定义 `@Select` 绕过 `@TableLogic`，归档条件显式写）。
- `RecentVisitsTool` 描述改为「查询当前患者最近未归档的已挂号科室记录……」，无科室名黑名单。
- `RecentVisitsToolTest` 增加 SQL 契约（`cs.archived = 0` 恰好一次）与描述断言；chat 模块 190 例全绿。
- 全归档 → `count=0` 与取回后恢复可见由同一过滤条件自然成立，无需额外分支。

真实回归（工单 04）：`我之前的就诊记录挂了哪几个科` → `recent_visits` 返回 3 条（呼吸内科 / 皮肤科 / 皮肤科），已归档会话（泌尿外科 10-14、骨科 10-14 等）均未泄露，`info + done`，无 `error`。
