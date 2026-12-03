# 04: 真实环境回归验证、文档同步与远期待办登记

**What to build:** 在真实运行环境（真实后端 + 本地 MySQL / pgvector / ES + 真实对话模型）中端到端验证工单 01–03 的全部交付行为，确认 2026-12-02 暴露的归档泄露、漏协议弹 `error`、模糊主诉无法澄清与医疗主诉未触发 RAG 等问题全部解决；同步更新链路 A 基线架构文档与项目进度文档，并将「终态 Function Calling 工具替代文本分隔符（D8）」登记为远期待办。

**Blocked by:** 01: `recent_visits` 排除已归档会话的就诊记录, 02: 协议漏写预防、后台 JSON Mode 静默补判与无错降级, 03: 分层路由决策树与双保险 RAG 门禁（含零检索结论卡收口）

**Status:** resolved

- [x] 全量后端单元测试通过（无新增失败或跳过异常）
- [x] 真实环境验证 1b：已归档会话的已挂号记录不再被 `recent_visits` 返回，未归档会话的已挂号记录正常返回且数据真实准确
- [x] 真实环境验证 2 & 3a：复测 12-02 失败原句（含「腹部不舒服，根据我之前的就诊记录你看下可能是哪些问题」「我腰部疼痛持续很久了」），全程不弹出红框 `error`，信息不足时正常走追问（`question`），追问轮次与消息落库正确
- [x] 真实环境验证 3b：明确症状主诉（含非皮肤科症状与人体图部位声明）正常触发 `rag_search` 并产出基于知识片段的推荐卡；问既往挂号记录正常触发 `recent_visits` 并返回资料回答（`info`）；静态 system 前缀缓存布局未被破坏
- [x] 同步更新《链路A-导诊对话.md》、《进度.md》（含登记 D8 终态 Function Calling 工具远期待办、更新零检索结论卡已知坑状态）与《进度-施工日志.md》，并确认基线文档不含指向 `.scratch/` 的链接

## Comments

### resolved 2026-12-03

实现提交 `c9ae61b`，合并 `e1a8a82`；审查修复 `cb83792` / `e3072ea` 落在集成分支 `fix/agentic-rag-hardening`，未开 PR（本地 Markdown 工单，无 PR 流程）。

- 单测：`mvn -o -pl admin -am test` 11 模块通过；审查修复后 916 例，0 失败 0 错误（2 条跳过为 memory 评测 opt-in）。`node eval/run.mjs --dry-run` 100 条校验通过（全量对比评测仍按既有待办独立安排）。
- 真实回归（真实 jar + 本地 MySQL/Redis/pgvector/ES + `deepseek-flash`，测试账号 `userId=2101180291258970114`，全部 `hasErrorEvent=false`，JVM 已停）：
  - 1b `我之前的就诊记录挂了哪几个科` → `tool_call(recent_visits)` → `count=3`（呼吸内科 11-29、皮肤科 11-22、皮肤科 09-20），`archived=1` 的泌尿外科/骨科记录未出现 → `info + done`，`ask_round=0`。
  - 2 `腹部不舒服，根据我之前的就诊记录你看下可能是哪些问题` → `recent_visits` → `question(askRound=1)`，`chat_message` 落 `user` + `question`。
  - 3a `我腰部疼痛持续很久了` → `llmCalls=1, toolCalls=0, retrievals=0` → `question(askRound=1)`（方案 Y：不足即追问，不调检索）。
  - 3b `我腰部疼痛三天了，弯腰时更疼，没有发烧，小便也正常`（parts=腰部）→ `rag_search` → 骨科 `confidence=0.58`，引用《颈肩腰腿痛的分诊要点》；`腹部不舒服三天了，饭后胀痛，还有一点反酸`（parts=腹部）→ 2 次 `rag_search` → 消化内科 `confidence=0.82`，引用《上腹痛与反酸的规律性鉴别》；两轮均 `has_result=1`。
  - 启动时 `PromptProperties` 校验零报错，静态 system 布局不变。
- 文档：《链路A-导诊对话.md》补归档过滤、动态背景协议提醒、三道防线、决策树、`mustRetrieve` 含部位声明、出口硬闸；《进度.md》总览 / 已知坑（零检索结论卡已收口、术语表成因与种子脚本）/ 下一步（登记 D8）；《进度-施工日志.md》追加 12-03 条目。基线文档无 `.scratch/` 链接。
