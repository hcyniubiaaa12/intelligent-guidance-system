# 03: 分层路由决策树与双保险 RAG 门禁（含零检索结论卡收口）

**What to build:** 落地「方案 Y」分层路由与双保险 RAG 门禁，使信息不足时能快速走澄清追问而不浪费检索，同时确保每一张推荐科室卡片和医疗资料回答都以医院知识库检索为依据。具体包括：将 agent 工具规则重写为无冲突的优先级决策树（信息不足需追问时直接输出 `ASK` 且不调 `rag_search`；准备推荐科室或回答医疗/流程资料时必须先调 `rag_search`，必要时可改写查询重查；涉及复诊/既往挂号调用 `recent_visits`）；入口侧将「部位声明」非空纳入 `mustRetrieve` 信号，并排查本地医学术语白名单仅余少量皮肤科词的原因、按项目既有知识库术语机制补齐基础常见部位/症状术语；出口侧建立硬闸，只要本轮最终判定为 `RECOMMEND` 且检索次数为 0（无论是否命中白名单），或追问已达上限触发强制结论（`forceConclusion`）且检索次数为 0（即使模型返回 `ASK`），一律拦截并走强制检索路径后再产出结论卡，绝不产出零检索推荐卡。入口规则硬门槛（无效输入与过短模糊首条主诉模板追问）保持不变。

**Blocked by:** 02: 协议漏写预防、后台 JSON Mode 静默补判与无错降级

**Status:** resolved

- [x] agent 工具规则明确路由优先级：信息不足直接追问（`ASK`）不调检索；推荐科室（`RECOMMEND`）与医疗/流程资料回答（`INFO`）必须先调 `rag_search`；静态 system 仍不含动态占位符，旧链路提示词逐字不变
- [x] 入口 `mustRetrieve` 同时采纳启用医学术语白名单命中与本轮采纳的部位声明非空
- [x] 已查明本地医学术语白名单仅 20 条皮肤科词的成因，并通过项目既有术语/知识库机制补齐常见基础部位与症状术语（不引入代码侧硬编码词表）
- [x] 出口硬闸：最终判定为 `RECOMMEND` 且本轮 `retrievals == 0` 时，无论 `mustRetrieve` 真假一律拦截，绝不产出零检索推荐卡（未下发正文时降级旧链路强制检索；已下发正文时安全收敛不出零检索卡）
- [x] 零检索结论卡缺口收口：追问满上限（`forceConclusion == true`）且 `retrievals == 0` 时，即便模型返回 `ASK` 也不直接用兜底科室出零检索卡，而是先触发强制检索路径再生成结论卡
- [x] 未达追问上限且最终判定为 `ASK` 时照常放行澄清，不要求必须检索；入口规则硬门槛（寒暄 / 过短模糊首条主诉）行为保持不变
- [x] 单元测试覆盖部位声明触发 `mustRetrieve`、`RECOMMEND` 零检索拦截、`forceConclusion` 零检索拦截、`ASK` 免检索放行，以及与工单 02 后台补判串联后的出口拦截行为

## Comments

### resolved 2026-12-03

实现提交 `988c2ff`，合并 `130133c`（集成分支 `fix/agentic-rag-hardening`）；审查后加固 `cb83792`，术语种子脚本 `e3072ea`。

- `prompts.agent.tool-rules` 重写为方案 Y 决策树（1 不足→`ASK` 不调检索；2 `RECOMMEND`/`INFO` 必先 `rag_search`，可改写重查；3 复诊/既往→`recent_visits`；4 只引用当前轮证据）。审查发现 `MUST_RETRIEVE_HINT` 仍与第 1 条打架，已改为「作答（非 ASK）必须先检索，追问轮不要求」。
- `ChatService`：`mustRetrieve = medicalTermService.matches(content) || !parts.isEmpty()`；`SufficiencyRule` / `ruleGate` 位置与语义不动。
- `AgentLoopService` 出口硬闸（解析与 02 补判之后统一生效）：`RECOMMEND && retrievals==0` 一律拦截；`forceConclusion && retrievals==0` 即便 `ASK` 也先检索；`mustRetrieve && INFO && retrievals==0` 沿用安全下限。已输出正文时后台 `forceRetrieve`，不重复流式输出，零命中降级普通 `AI` + `done`。审查补强：强制片段必须支撑模型给出的首选科室，否则不出卡。
- `medical_term` 成因：`SeedDataRunner` 只灌 dept / kb_doc / kb_chunk，从不写术语；术语抽取只在链路 B `DocIngestService.splitAndIndex` 里跑。本地 20 条 `llm_extract` 全部来自 2026-11-16 上传的单份皮肤科文档。补齐方式：按既有表结构以 `source='manual'`、`doc_id=NULL`、`enabled=1` 写入 75 条基础部位/症状词（20 `part` + 55 `symptom`），本地共 95 条启用；仓库内可复现脚本 `scripts/sql/medical_term_seed_migration.sql`（`INSERT IGNORE` 幂等，双次执行验证仍 95 条）。代码侧无硬编码词表。
- 新增/更新用例：部位声明置位 `mustRetrieve`、`RECOMMEND` 零检索强制检索 / 零命中降级、`forceConclusion` 零检索、补判 `RECOMMEND` 过硬闸、`ASK` 免检索、`INFO` 违规、强制片段与首选科室不符不出卡。

真实回归（工单 04）：`我腰部疼痛三天了，弯腰时更疼…`（parts=腰部）→ `rag_search` → 骨科卡 `retrievals=1`；`腹部不舒服三天了，饭后胀痛…`（parts=腹部）→ 两次 `rag_search` → 消化内科卡 `retrievals=2`；模糊主诉 `question` 轮 `retrievals=0` 放行。
