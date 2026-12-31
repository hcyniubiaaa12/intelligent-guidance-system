# 链路 C：反馈闭环链路（差异化核心）

> 本文是《总体架构与链路设计.md》（仓库根，**总册**）的分册之一。全局约定——分层视图与设计原则、模块职责边界与依赖方向、部署形态、已定参数汇总——都在总册；动本册前先读总册 §1 / §3 / §5。
>
> **状态变更（2026-12-05）**：管理端已下线「审核队列」与「映射台账」，同步移除离线聚合归桶定时任务、根因归因对应 6 张库表以及三触点埋点表 `track_event`（对话内代挂跳过挂号页直落 `guide_record`，挂号与采纳事实完全由 `guide_record` 承载）。`feedback` 模块现专注**敏感词过滤日志**（`filter_log`）旁路留痕与按用户滑动窗口计数；导诊记录的证据快照回放迁移至管理端「数据看板」。

### 敏感词旁路留痕

每个命中词次使用独立于导诊主流程的 MySQL 事务。chat 更新词条的全站累计命中后，`SensitiveHitListener` 同步加入该事务，写入一条 `filter_log`。监听器写入失败须向外抛出，保证两处一起回滚。`SensitiveGuard` 在事务外捕获异常，不中断导诊。按用户统计时以 `matched_at` 和当时的 `blocked` / `watched` 动作为准。

### 首次挂号时间

手动挂号与对话代挂在 [tryConfirmRegister](../../backend/chat/src/main/java/com/guide/chat/mapper/GuideRecordMapper.java) 成功时一并写入 `guide_record.registered_at`。单次改科保留首次挂号时间。旧代挂若尚未改科，首次改科时先用原 `updated_at` 补齐挂号时间，再更新修改时间。

[个人资料](链路A-导诊对话.md#个人资料与-token-活动)只取本人未删除会话中未删除且 `actual_dept_id` 非空的记录，按会话去重。升级脚本不批量改写历史记录。旧数据缺少 `registered_at` 时，未改科记录沿用 `updated_at`。已经改科的旧记录（`register_source='agent_modified'`）无法还原首次挂号时间，按结论创建年归属，跨年挂号时可能有偏差。

| 查看位置 | 统计范围 | 日期依据 |
|---|---|---|
| 个人资料的「已完成挂号次数」 | 本人所选年内已挂号的会话，含归档 | 首次挂号时间 |
| 「我的挂号」弹窗标题旁的数量（未搜索） | `GET /api/records/sessions` 返回的 `totalBooked`，仅含本人未归档的已挂号会话 | 不限年份，列表按会话开始日分组 |
| 「我的挂号」搜索结果数 | 主区和归档区中匹配搜索词的已挂号会话 | 不限年份 |
| [管理端导诊转化趋势](管理端控制台.md#72-数据看板页) | 所有患者在统计窗口内产生的导诊记录，按有无实际科室区分挂号状态 | 结论创建时间 `guide_record.created_at` |

例如，12 月 31 日出结论，次年 1 月 1 日代挂，1 月 2 日改科。个人资料只在次年增加 1 次，管理端将这次挂号归入 12 月 31 日的结论。归档后，「我的挂号」主区少 1 条，个人资料中的年度次数不变。

### 链路 C：挂号事实记录与不可变证据快照

同一会话可有多张结论卡，最多一张挂号成功。归档和取回只按归属修改 `archived`，不会重新开放已挂号会话。新发言、追问和出卡写入前在短事务中锁住进行中的会话，追问与预算、结论与轮次重置分别一起提交。代挂先锁定本人会话再读最新卡。若新结论先提交，按新卡的置信度和 Top3 重新校验。先提交挂号时，迟到的追问和结论不得落库，代挂成功后的正常终答可继续发送。最近就诊工具返回原会话 `sessionId`，归档期间不参与查询。患者打开「历史对话」或「我的挂号」时刷新列表，以读取其他页面已提交的挂号和归档。

```
患者端行为                           后端（chat 挂号 + stats 只读）    管理端
───────┬───────────────────────────┬─────────────────────────────────┬──────
  ① 推荐卡片渲染 / 对话内代挂或        │                                 │
  ② 模拟挂号页确认 ───────────────→ │ ③ actual_dept_id / registered_at│
       │           (deptId)        │    register_source 同事务写入    │
       │                            │ ④ 比对 top1_hit / top3_hit      │
       │                            │ ⑤ 数据看板实时聚合 + 按需证据回放│ ◄── 数据看板
```

**对齐点**：
- 首页症状索引与科室导航可带入[问诊草稿](链路A-导诊对话.md)。只有患者主动点选的科室才会显示为关注科室，选择和浏览均不产生挂号记录。登录后用 `GET /api/chat/depts` 的科室 ID 和登记地址定位，示意地点单独标注。打开、切换或关闭 3D 导览都不会提交挂号或修改已选科室。确认挂号后经 `/chat` 回放，`/records` 可按挂号历史查找会话。
- **患者端状态核实**。进入挂号页先校验 `recordId` 并调用 `GET /api/chat/register-status`。仅当 `booked=false` 时允许首次挂号。`booked=true` 且 `modifiable=true` 时提供一次改科，其余已挂记录回显只读凭条。缺少记录、查询失败、缺少布尔状态时不加载科室且不显示提交。提交结果不明确时，重试仅重新读取状态，禁止自动重发写请求。
- 出结论后，患者可以继续咨询。未挂号时会话保持 `ongoing`，`actual_dept_id` 为空。推荐采纳率只统计 `actual_dept_id` 非空且 `low_confidence=0` 的记录。
- **新主诉判定（2026-10-14 改口径：由"双信号"收成"单信号"）**：**只有 `closed`（挂号成功）之后**，患者的下一条输入才 = 开新会话、新主诉；`has_result=1`（已出结论）**不再是**边界——出结论之后患者仍可在同一会话里补充症状、继续追问，判定信号仍是状态机字段，不做模型语义判断。配套三条：出卡后 `ask_round` 归零（语义改为"距最近一张卡已追问几轮"）、`forceConclusion` 加 `!hasResult`（结论后不再强制造卡，否则补充后兜底出的低置信度卡会挡住患者要挂的那张——前端只有最后一张卡能挂号）、一条会话可多张卡 ⇒ 回放改多卡、统计按**患者实际挂号的那张**。
- 手动挂号 `POST /api/chat/register` 与对话内代挂工具 `register_dept` 共用挂号服务。`chat` 在同一事务中写入 `actual_dept_id`、`registered_at`、`register_source`、`top1_hit` 和 `top3_hit`，同时将会话置为 `closed`。只打开挂号页或重复确认不会增加次数。
- **挂号来源与「代挂可改 1 次，自挂不可改」权限模型（2026-12-04）**：`guide_record.register_source` 取值 `manual`（患者自挂，永久锁定）/ `agent`（模型经 `register_dept` 代挂，患者可在任意时间通过挂号页 `PUT /api/chat/register` 自主修改 1 次，放行已 `closed` 会话）/ `agent_modified`（代挂后经患者改科的最终态，永久锁定，与 `manual` 同权）。改科走单条 CAS 条件更新（仅放行 `register_source='agent' AND actual_dept_id <> newDeptId`），同语句重算 `top1_hit` / `top3_hit` 并锁为 `agent_modified`（历史存量已挂号记录按 `manual` 语义对待）。
- 采纳率按 `actual_dept_id` 与推荐结果的匹配情况计算，无需前端另写事件流水。

#### 证据快照（看板按需回放能力）

每条导诊记录留存 RAG 证据快照（JSON），供管理端「数据看板 → 最近导诊记录 → 查看证据」按需还原"系统当时看到了什么、怎么答的"：

```json
{
  "retrieved": [{"chunk_id": "12", "title": "骨科科室介绍", "score": 0.71, "rank": 1}],
  "retrieved_query": "（查询改写后的实际检索串；未改写时等于患者原话）",
  "model_cited": [1, 2],
  "profile": {
    "text": "（待注入模型的健康档案文本；为空 = 本轮无档案）",
    "content": {"gender": "male", "birthYear": 1980, "ageRange": "45-59",
                "historyTags": ["2型糖尿病"], "historyOther": null,
                "medicationTags": [{"value": "二甲双胍", "startedOn": "2024-03", "endedOn": null}],
                "medicationOther": null, "allergyTags": ["青霉素类"], "allergyOther": null,
                "surgeryTags": [{"value": "阑尾切除术", "occurredOn": "2023-10"}], "surgeryOther": null}
  },
  "memory": {
    "text": "（本轮实际注入 Prompt 的【长期记忆】段原文；无背景命中 = null）",
    "hits": [{"id": "m1", "type": "background_health", "key": "慢病", "value": "2型糖尿病", "score": 0.83}],
    "query": "（稳定背景召回用的改写 query）",
    "threshold": 0.70
  },
  "alerts": [
    {"level": "hard", "text": "与您的过敏史「青霉素类」相关：知识片段提到青霉素，请务必向医生说明过敏史。",
     "anchor": "field:allergy", "source": "rule", "memoryId": null},
    {"level": "advisory", "text": "与您提到的「2型糖尿病」相关",
     "anchor": "memory:m1", "source": "memory", "memoryId": "m1"}
  ],
  "prompt_snippet": "（实际送入模型的上下文摘要）",
  "model_output_raw": "（模型原始输出）"
}
```

> `profile` 是**健康档案快照**：`text` 是模型看到的背景、`content` 是**患者当时填的结构化档案**（审核时能看清勾了什么、写了什么，而不只是加工后的文本）。**2026-11-14 起新快照不再写 `query`**——档案已退出检索层，没有检索用串可记；老快照的该键原样留在库里、读取侧只取 `text`，安全可读、不需迁移。`content` 新增 `birthYear` 与 `surgeryTags`，用药改为对象数组（老快照的字符串数组读取侧必须两种都认）。**只写不读**：回放与审核读的就是这一份，**绝不**在读取时回查当前档案补全——档案可变而导诊记录不可改，实时回读等于把历史改掉（患者今天删掉"糖尿病"，旧记录的推荐理由就当场失真）。无档案 ⇒ 节点为 `null`（老记录无该节点），回放侧用 `path()` 取值、不炸。

> `memory` / `alerts` 是长期记忆快照（2026-11-14 加），同样**只写不读**：回放 / 审核读快照，**不回查当前记忆或当前档案**。`memory.text` 是 `PromptBuilder.memoryBlock` 的**原样产出**（模型真正看到的那一段），不是回放时重新拼的；`query` / `threshold` 是取证字段，事后能复现「当时按什么串、多少分算命中」。无背景命中写 `memory: null`（开关关闭 / 无召回端口 / 未命中都算「没有发生」），无警报写 `alerts: []`——「空」与「没有这个节点」在回放侧是两件事。`alerts` 与实时下发的 `ResultVO.alerts` **逐条一致**（含锚点与来源），回放要能还原患者当时看到了什么；`memoryId` 只在快照里，读取时不补查。老记录缺这两个节点 ⇒ 按空处理、不报错。挂号回放接口 `RecordDTO.CardVO.alerts` 直接读该节点。

> `score` 是精排（rerank）相关度；精排降级（退化为 RRF 顺序）时该值为 RRF 分（量级 ~0.01），日志有 WARN 可查。
>
> 2026-12-05 起离线聚合归桶与根因归因已下线；证据快照本身仍作为不可变历史记录随导诊结论写入，并在数据看板「最近导诊记录 → 查看证据」弹窗按需展示。
