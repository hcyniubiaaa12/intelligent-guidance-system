# 编排设计备忘（工单 02–05 的落地口径）

> 本文件是实现期对 spec 的落地细化，**不替代 spec**。冲突时以 spec 为准；本文件只解决「接口怎么切、测试钉在哪」。

## 01 产出的判重能力（02 复用）

- `MemoryExtractor.dedup(List<MemoryDedupItem> items, List<ExistingMemory> existing)`
  - `MemoryDedupItem`：`type`（PREFERENCE / BACKGROUND_HEALTH / BACKGROUND_OTHER）、`key`、`value`；序号 = 列表下标 + 1。
  - 返回 `List<MemoryDedupDecision>`，每条 `item` / `action` / `target`。
  - 模型失败 / 整体 JSON 不可解析 → 抛 `IllegalStateException`（类似 `merge()`）；单条非法只丢弃该条。
- 待判清单顺序在 02 里固定为：**偏好在前、背景在后**（提示词与解析共用同一份列表，序号只认这一份）。

## 02 编排切分

- P1：`memoryExtractor.extract(dialogue)`，只给对话；返回的草稿不再带 `action` / `target`。
  - P1 模型失败 / 坏 JSON → 抛异常，服务层捕获后**零写入**并 WARN；不要把它伪装成「空结果」。
- 取生效旧记忆快照：**在患者更正收回之后**取一次，P2 的提示词与落库解析都用这同一份 `List<Memory>`。
- P2 只在「P1 有偏好或背景」且「旧记忆非空」时调用。
  - P2 整次失败 → 本批偏好/背景零写入，WARN，**档案候选照常落表**，配额不退还。
  - 单条非法 → 只跳过该条；同批合法条目继续。
  - 没有 P2（空结果 / 只有候选 / 旧记忆为空）→ 偏好与背景直接按 `new` 落库。
- 分派：`MemoryDedupPlanner.plan(drafts, itemOffset, decisions, remembered)`。
  - `itemOffset` = 该组草稿在待判总清单里的起始下标（偏好为 0，背景为偏好条数）。
  - `new` → 插入 + `add` 审计；`update` → 原地改 + `update` 审计；`skip` → 零写入零审计。
  - 目标行不 ACTIVE、跨组、同批重复 target、**CAS 未命中** → 本条跳过（**不再降级为新增**），WARN，不写审计。
- CAS 条件：`id` + `user_id` + `status=active` + 快照 `updated_at` + 快照旧值（`mvalue`，可再带 `mkey`）。快照 `updated_at` 为空时用 `isNull`，不要生成 `= null`。
- 背景 `update` 仍要刷新 `retrieval_text` / 向量 / 异步扩写；偏好不碰向量。
- 满额合并（`memory-merge`）保留为兜底，但它只应接收真正要新增且已被判重放行的草稿。

## 03 失败标记

- `user.memory_extract_failed_at`（可空）。
- `MemorySettingService` 增加 `markExtractFailed(userId)` / `clearExtractFailed(userId)` / `getLastExtractFailedAt(userId)`；memory 模块只经它读写，不注入 `UserMapper`。
- 置位：P1 失败或 P2 整次失败；单条非法/CAS 未命中不置位。
- 清除：P1 成功且 P2 未整次失败（包括空结果、只抽到候选）。
- `GET /memory` 读回体加 `lastExtractFailedAt`；前端只读现成读回体。
- 迁移：`scripts/sql/memory_migration.sql`（幂等）+ `scripts/sql/mysql_init.sql`（最终形态）都补列。

## 04 开关

- 开关在 `extract()` 入口读一次；P1/P2 中途不再读。
- 测试：`isEnabled` 第一次返回 true、之后返回 false，断言仍只调用一次且 P2 照常执行（证明「中途切换不打断当前批次」）。

## 05 评估

- 抽取样本：P1 only。
- 判重样本：P1 → 用实际抽到的条目建待判清单 → P2 → 按 `item` 把 decision 挂回实际草稿，再按值/aliases 匹配期望的 `action` / `target`。
- 抽取 P/R/F1 与判重 action/target 继续分开汇总；82 条抽取口径不变。
