# 链路 A：患者导诊对话链路（主链路）

> 本文是《总体架构与链路设计.md》（仓库根，**总册**）的分册之一。全局约定——分层视图与设计原则、模块职责边界与依赖方向、部署形态、已定参数汇总——都在总册；动本册前先读总册 §1 / §3 / §5。
> 本册**含链路 A 与它配套的敏感词章（§6）**，§6 的编号沿用原文——`SensitiveGuard` / `SensitiveViolationService` 等代码注释正是按「链路 A 的 6.1 / 6.6」引用它。

### 链路 A：患者导诊对话链路（主链路）

患者端按[首轮必选部位规则](../../.claude/rules/前端设计方案-患者端.md)发起问诊。公开目录仅用于浏览，患者主动选择的内容可带入内存草稿，禁止写入 URL、自动提交或作为导诊结论。

首页顶部和症状索引使用同一份选择。症状、部位与科室的关系见 [visitIndex.js](../../frontend/src/utils/visitIndex.js)，草稿编辑与时长合并见 [consultDraft.js](../../frontend/src/utils/consultDraft.js)。

| 患者操作 | 发送前的行为 |
| --- | --- |
| 点选「膝盖疼」等明确症状 | 带入原文及对应部位，显示「已选膝部」与「修改部位」。例如将开头改成「我左膝盖疼了三天」仍保留 `膝`，手写内容不会新增方位。 |
| 点选「咳嗽」 | 保留原文，等待患者点选「咽喉」或「胸口」，也可从「其他部位」打开人体图。未确认时禁用发送。 |
| 主动选科室 | 显示关注科室和相关快捷症状，科室本身不产生主诉或部位。没有配置关联的科室使用通用症状。 |
| 修改或清空草稿 | 允许修改部位。删除原有部位描述时重新确认，清空主诉会清除部位和时长。 |

首轮快捷选项位于提问标题与输入框之间。科室和症状入口缺少部位时，回车将焦点移至快捷选项。普通空白对话保留人体图入口。患者首次发送后，部位仅供查看。上述选择复用既有接口，无新增数据表。

患者端首轮请求必须用 `parts` 传递所选部位，细分位置和时长保留在主诉文本中。手写文字、时长和关注科室均不能代替部位。续聊与断点续答不重复提交部位。服务端兼容未携带 `parts` 的旧客户端和评测请求，仅在判定为首轮时采纳声明。建流前的校验错误按 `Result` JSON 返回，客户端同时声明接受 JSON 与事件流。

```
患者端 Chat 页                        后端（对话编排 + RAG）              外部
───────┬───────────────────────────┬──────────────────────────┬────────
  ① 输入症状描述                     │                          │
  ② POST /api/chat/message 开启SSE   │                          │
       │ ─────────────────────────→ │                          │
       │                            │ ③ 会话/消息落库           │
       │                            │ ④ 入 RAG 编排            │
       │                            │    ├ 查询改写(多轮时)     │
       │                            │    ├ embedding           │ ──→ 阿里 embedding
       │                            │    ├ pgvector 召回 Top20  │
       │                            │    ├ ES 关键词召回 Top20  │ ──→ ES(BM25)
       │                            │    ├ [长期记忆] 背景召回   │ ──→ pgvector（复用 query 向量）
       │                            │    ├ RRF 融合去重+通道追踪 │
       │                            │    ├ 精排前按父块聚合提权   │
       │                            │    ├ rerank 重排 Top5(子块) │ ──→ 阿里 rerank
       │                            │    ├ 精排后父块去重筛选 Top3│
       │                            │    └ 拼 Prompt            │
       │                            │      （知识+背景→档案→记忆→部位→科室→硬约束）│
       │                            │ ⑤ 流式生成               │ ──→ DeepSeek
       │ ◄── SSE: delta 增量文本 ─── │    （逐字转发）           │
       │ 逐字显示回答正文             │                          │
       │ ◄── SSE: result 结构化结果 ─ │ ⑥ 解析 JSON→校验科室名   │
       │ 渲染推荐卡片(科室+置信度+    │ ⑦ 导诊记录落库            │
       │   溯源引用)                 │ ◄── SSE: done ─────────── │
  ⑧ 导诊记录与不可变证据快照落库  │                          │
───────┴───────────────────────────┴──────────────────────────┴────────
```

**对齐点**：
- **流式事件**。建流时 `session` 返回会话编号和 `firstTurn`。客户端据此识别本轮是否为首条主诉。这个事件在请求发出后才到达，本轮请求体仍需在发送前构建。正文由 `delta` 逐段追加，推荐卡由 `result` 提供，`muted` 更新发言限制。工具循环中的进度与轨迹事件见下节。
- **回复类型**。以终态工具或协议中的显式 `verdict` 区分 `RECOMMEND`、`ASK` 和 `INFO`。协议补判后仍无法确定类型时，保留普通回答并记录异常，不消耗追问轮次，也不更改会话状态。
- **追问与资料回答**。`ASK` 请求补充信息，不生成低置信度卡片，以免覆盖当前可挂号的推荐。`INFO` 回复资料或说明操作结果，本身不生成导诊记录、不占追问轮次、不推进会话状态。会话是否可继续取决于 `ChatSession.continuable()`，即状态为 `ONGOING`。仅展示结论卡不结束会话。
- **正文显示**。`question` 和 `info` 在当前回答位置更新类型和全文。没有先行 `delta` 时直接显示事件正文。普通回答、追问和资料回答在实时对话与历史回放中共用正文排版，保留换行、读屏说明与复制操作。
- **提示独立显示**。`notice` 单独落库为 `chat_message.role=notice`，前端分开展示提示与后续正文。若直接收到 `done`，移除空回答占位。旧版 `ai` 消息仅在整条内容与当前警告话术完全相同时按提示回放，原记录保持不变。健康档案警报在结论卡内优先展示。
- **SSE 客户端形态（实现定案）**：前端用 `fetch` + `ReadableStream` 手写解析，**不用 EventSource**——EventSource 既不能带 `Authorization` 头也不支持 POST 请求体。事件名与载荷见 `chat/dto/SseEvents`，`streamAnswer` 的分流闸门保证结论 JSON 不进入气泡。
  - 按 UTF-8 增量解码，兼容 CRLF、分片与最后一条事件缺少空行。`done`、`error`、`paused` 以第一条有效终态收尾一次。未收到终态，或关键业务事件载荷损坏时走断连处理，有会话编号时先核对挂号结果。离开页面已取消的请求不再触发清理登录态或错误回调。
- **推荐卡的「判断依据」= 注号 + 切片标题 + 证据原文（截断 400 字）**（2026-09-26 改，起因见下）：
  - **只列模型真正引用的注**，不列"召回了但没用上"的——全列会让人以为系统参考了 5 条，而实际只用了 2 条
  - 但**正文里写到的每个注号都必须能查到**：模型的 `cites` 数组与正文会不一致（实测：正文写「（注3、注5）」而数组只有 `[1,3]`），所以取**并集**——`cites` ∪ 正文里的「注N」。判断依据的最低保证是"正文引用得到解释"
  - 光有标题不足以自证：同一节的多个切片共用一个小标题（一份期刊 PDF 只识别出 1 个标题块时，8 片的标题一模一样），标题给不出区分度，**原文才是能自证的那部分**
  - 一条都没引用时**退回列出全部召回**——模型没标「（注N）」不代表没有依据，而这一块空着比多列几条更糟
  - 注号仍等于证据快照 `retrieved` 顺序（与 Prompt 里的「注N」同一套编号）；原文随证据快照一并落库（`retrieved[].content`），就诊记录回放据此重建，老快照缺原文时仍按原切片 ID 调用 `loadTexts` 从 MySQL 补读，不按当前文档状态改写历史证据
  - **注号的处置按分支分开（2026-10-03 提示词修正）**：RECOMMEND 轮产出推荐卡、卡片按注号列切片，故正文照旧标注「注1」「注2」，且 `cites` **必须包含相关度最高的那条注（注1）**（实测模型漏掉注1、只引尾部低相关注，推荐卡列出的"依据"不是最相关那条）；**ASK 轮不产出推荐卡/判断依据**，正文里的「注4」患者无处可查——故提示词**禁止 ASK 分支出现「注N」字样**（无判断依据卡时，注号是悬空引用）
- 挂号事实归口：挂号确认接口（手动挂号或对话代挂）在同一本地事务内原子关闭会话并写入 `guide_record.actual_dept_id` / `register_source` / `top1_hit` / `top3_hit`，作为看板统计与回放的唯一事实源（2026-12-05 已下线 `track_event` 三触点埋点）
- 置信度口径：**模型自报**——LLM 输出 JSON 里给出 Top3 各自的置信度，后端校验合法性（0–1 区间、单调递减），异常时置 null 并按低置信度分流处理（进盲区榜）。链路位置：精排之后拼 Prompt 时 **rerank 分数随 Top5 片段透传入上下文**，作为模型自报置信度的客观锚点（精排产出顺序与分数，置信度在生成阶段自报，不单独产生）
- **Top3 顺序归一化（2026-10-02，链路 A 第 ⑥ 步解析时）**：模型给的候选数组顺序与归属都**不可信**，解析层一律归一化成「首位 = 顶层声明的 `dept`，其后按置信度降序、null 垫底、稳定排序、同名去重、收全再截断到 3 条」；顶层 `confidence` 落在首位那条（顶层 `dept` 才是结论主体、`rec_dept` 的来源），顶层没给时回落用候选里自带的值。**为什么必须做**：① 模型不遵守提示词的「按置信度递减」时，top1 会落到列表末尾，推荐卡第一根条显示的是备选科室；② 顶层 `dept` 与候选第 0 条不一致时，顶层 confidence 会被安到错误科室上，卡片科室名与百分比对不上。**下游不再按下标直取 top1**；前端另有一层同口径的防御性渲染（`rankedTop3()`），因为 `rec_top3` 是只写快照、2026-10-02 之前落库的记录顺序确实是乱的。附带好处：归一化后「Top3 单调递减」从惩罚项变成兜底项，原先因乱序被判不可信、整条进盲区榜的记录现在能正常出置信度
- **提示词外置**（prompts.yml，经 `spring.config.import` 引入）：导诊主提示词、查询改写、模板追问、拦截话术、长期记忆对账/合并/扩写提示词都在配置里，改提示词不改代码；模板占位符 `{knowledge}/{profile}/{memory}/{parts}/{depts}/{marker}/{extra}/{tool_rules}/{dialogue}` 由代码填充（`{tool_rules}` 旧链路传空串、agent 链路传 `prompts.agent.tool-rules`），**结论分隔符是代码侧协议常量**（提示词用 `{marker}` 引用，避免两边不一致）；启动时校验必填项与占位符，配错直接启动失败。**旧链路 `diagnosis.system-template` 保持逐字不变**（回滚与基线评测锚点）。**agent 链路（2026-12-02 工单 09）拆成两份模板**：`diagnosis.agent-system-template` 只含身份 + 硬约束 + 输出格式，占位符**只允许** `{marker}` 与 `{tool_rules}`（逐字节稳定）；`diagnosis.agent-context-template` 承载 `{depts}/{profile}/{memory}/{parts}/{must_retrieve}/{extra}` 以及末尾的一句协议收尾提醒（引用 `{marker}`），作为历史之后、当前用户之前的一条**普通背景消息**。静态模板混入任一动态占位符会**启动失败**（否则前缀缓存静默整段 miss）。
- **健康档案只进生成侧（2026-11-14 缩表并退出检索层，取代单据 02 / 03）**：缩表后只保留**性别 / 出生年 / 过敏 / 近期用药 / 近期手术**；由 `chat` 读档、`auth` 的 `HealthProfileAssembler` 纯函数组装成**待注入文本**，经 `RagRequest.profileText` 传入 `rag`（**`rag` 不感知业务状态、不查档案**），由 `PromptBuilder.profileBlock()` 渲染成主模板的 `{profile}`（`【患者健康档案】` 一节；为空则整段不出现）。时间语义：用药 `endedOn` 非空归「已停用药」、手术超过 12 个月归「既往手术」，出生年缺失时回落旧年龄段（**只读兜底**）；旧 `history_*` 不再注入、只留证据快照审计。三条硬边界不变：① **不进检索 / 排序**；② **不进注号体系**（推荐卡「判断依据」只列知识片段，档案另起「已参考您的健康档案：…」行，数据来自后端读档 `ResultVO.profileText`、非模型输出）；③ **不消解当前症状的追问**。**「相关时必须说出来」仍是主模板硬约束**（2026-10-03 端到端实测补）。**档案现在是硬警报的唯一来源**（见下节）。
- **档案扩召回已删除（2026-11-14）**：单据 03 的「档案另开向量 + 关键词两路召回（RRF 4 路）」整体移除，`RagRequest.profileQuery` 与档案召回串随之删除。理由：档案本来就不该决定科室，作为召回通道既没有排序话语权，又让过敏 / 手术这类安全关键信息去和普通切片竞争语义相似度。现在召回**固定两路**（主诉向量 + 主诉关键词），档案只进生成与快照。**别把档案重新塞回检索层**——这是 spec 的明确约束，不是待办。
- **标题片不进召回（2026-10-03）**：两路召回（pgvector 谓词 + ES `mustNot`）都排除 `chunk_type='title'` 的片，规则同源在 `common/util/ChunkRetrievalFilter`。**为什么**：标题片没有正文（`content` 等于标题本身），而同一个标题已被正文片的 `title` 列携带（实测 70 片标题片里 69 片被重复）⇒ 排除它对召回语义**零损失**；不排除的后果是它占掉 Top-K——实测 26 次检索里 **12 次（46%）Top1 是标题片**，模型没有正文可依却仍被要求"结论必须由注号支撑"，于是把结论挂到空洞标题上（推荐卡「判断依据」出现零医学内容的条目）。**只关召回、不动三处写入**（MySQL / ES / pgvector 的 `chunk_type` 全保留，管理端仍可据此判"标题有没有被认出来"），所以是可随时撤回的读侧过滤、不需要重建索引
- **可观测性**：链路各阶段（入口校验/双路召回/RRF/精排/生成/解析/落库）打 INFO 日志并带轮次标记 `[sXXXXXX-rN]`（MDC `turn`），一行一个关键数据（条数、分数、置信度、耗时）；逐条召回明细与模型原始输出走 DEBUG
- **父子块检索增强与四层防噪（2026-12-11 上线）**：
  - **Layer 1（RRF 融合 + 仅子块重排）**：`RrfFuser.fuseWithChannels` 除累加 RRF 分数外，按向量/ES 两路追踪子块命中掩码（`channelMask` / `channelCount`）；新问诊经 `loadRetrievableTexts` 从 MySQL 批量回填子块正文与 `parentId`。知识库只返回未删除、已完成文档的有效切片，避免失败批次之前已提交的内容进入新问诊。随后**仅把子块送入阿里 rerank 产 Top-N（默认 5）**，保证推荐卡 `注1..注N` 与证据引用精准粒度不被大段父块稀释。
  - **Layer 2（精排前按父块聚合提权）**：对含非空 `parentId` 的有效融合子块按父块聚合，按公式 `bestChildRrfScore * (1 + min(0.36, (hitChildCount - 1) * 0.12) + (bothChannels ? 0.10 : 0))` 排序（其中 `bothChannels` 表示同一父块下命中的子块集合综合覆盖向量+ES 双通道，`parentId == null` 的历史老片/种子片/关闭开关入库片不进入父块池），**不在精排前截断为 3**，保留全量有序候选供精排后筛选。
  - **Layer 3（精排后四重冗余过滤，Top-M = 3）**：按提权序列批量回查已完成且未删除文档的 `kb_parent_block` 文本，依次过滤：① 已删除或空白内容；② `childCount <= 1` 的单子块父块；③ 同父块全部子块已尽数入选 Top-N（`selectedCountByParent >= childCount`）；④ 去空白后正文与任一已入选 Top-N 子块完全一致的父块。取前 3 条形成 `parentContexts`。
  - **提示词呈现（不动 `prompts.yml`）与独立管道开关**：旧链路 `PromptBuilder.knowledgeBlock` **仅在 `parentContexts` 非空时**才在主证据列表末尾追加 `【背景上下文（仅助理解，不作引用注号）】`；全老文档无父块命中时生成上下文逐字不变。旧链路与 Agent 链路分别通过 `guide.rag.legacy-parent-context-enabled` 与 `agent.parent-context-enabled`（均为 `application.yml` 参数、默认 `true`）独立控制是否在检索侧跳过父块提权与加载（关闭时跳过父块 SQL 与提权、便于在不重切文档的情况下对照评测）。agent 链路则由 `rag_search` 在结果 JSON 中按需附带 `backgroundNote` / `backgroundContexts` / `backgroundTruncated`。
- **模型调用必须有超时（2026-09-30 补，llm 适配层唯一出口）**：三种——非流式请求整体超时；流式"等响应头"超时；流式**静默超时**（两行 SSE 之间最长的无数据间隔）＋整条流的总预算兜底。**流式不设整条流的死线**（生成时长由模型侧决定），但**长时间一个字都不吐就是挂住了**——这正是此前缺的那条：实测 DeepSeek 流式调用挂住后，SSE 一直开着、后端线程卡在模型调用上不返回也不打错误日志，患者端只是无限转圈。超时一律按 `LLM_CALL_FAILED`(7001) 抛出，走既有的 error 事件路径（链路 A 早有该路径，缺的只是"什么时候放弃"）。实现上流式用 `sendAsync` + 看门狗：超时即关闭响应体，让阻塞中的读取立刻抛 IOException（JDK 的 `ofInputStream` 关闭会即时打断 `readLine`，已实测）
- **科室校验（⑥）**。Agent、旧链路与 `GuideService.saveConclusion` 共用 `RecommendableDepts`。科室须已启用，且至少有一条未删除切片属于该科室未删除、状态为 `done` 的文档。`KbDocMapper.deptIdsWithChunks` 一次查询符合条件的科室 ID。模型返回的 Top3 逐项按此范围过滤。
  > 例如，某科室只有一份文档，共 26 片。入库 20 片后中断，管理端仍展示进度和已写切片，患者端暂不推荐该科室。重处理完成后自动进入候选。手动挂号页始终列出所有启用科室。
- `{depts}` 占位符渲染**候选科室：`- 科室名：简介`**（简介取自 `dept.intro`，由 chat 组装进 `DeptOption`；简介为空时只渲染 `- 科室名`）——让模型对候选科室的认知来自本项目数据，而不是自身先验
  > 全部候选被过滤时，`fallbackDept` 按召回顺序选取白名单内的第一个科室，未命中则取白名单首项，标记低置信度。白名单为空时返回 `RAG_EMPTY`。检索覆盖全库，停用科室的有效正文仍可作证据，停用科室本身不能被推荐。
  > 反过来讲：**文档的科室标签不约束模型能推荐谁** —— 一篇跨科室的文档挂在任一科室名下，它的切片照样能被任意主诉召回，模型也照样可以推荐别的科室。所以「一份文档 = 一个科室」是**归口与可维护性**上的约束（见 `docs/architecture/链路B-知识库入库.md`），不是推荐质量上的约束。历史记录引用不受影响。
- 一条主诉只产出一条导诊记录（追问轮只补信息，不重复出结论）；信息不足时先发 `question` 追问、不发 `result`；问资料内容时发 `info` 资料回答，既不追问也不出结论（见上文对齐点）
- 后端返回 recordId 是后续挂号与改科的唯一凭证

#### agent 工具循环（2026-12-01，工单 03）

- **开关**：`agent.enabled`（`application.yml` 的 `agent.*`，默认 `true`，不进 `sys_config`、不占管理端白名单）。`false` 时 `ChatService` 完全走旧链路入口 `LegacyGuidePipeline.run`，行为与今天一致。**终态输出模式开关（2026-12-04，工单 D8）**：`agent.terminal-mode` 默认 `tool`（三分终态 Function Calling + 首字段 `reply` 实时流式提取），支持 `--agent.terminal-mode=marker` 一键回滚或做传统 `---RESULT---` 分隔符基线对比；**父块背景开关**：`agent.parent-context-enabled`（默认 `true`）与旧链路 `guide.rag.legacy-parent-context-enabled`（默认 `true`）相互独立。
- **终态结构化输出（2026-12-04，工单 D8 · 四方案实测选优）**：在 `agent.terminal-mode=tool` 下，模型除业务工具（`rag_search` / `recent_visits` / `register_dept`）外，另挂载三个独立强 Schema 终态工具 `TerminalTools`：`ask_followup(reply)`、`answer_info(reply)`、`submit_recommendation(reply, dept, confidence, top3, note, cites, alerts?)`（`tool_choice=auto`；**不注册进 `ToolRegistry`、不写入 `chat_tool_trace`**，不污染历史回放；预算/软超时收尾轮剥离业务工具但**保留三个终态工具**）。`ChatModel.chatTurnStream` 新增 5 参流式工具参数回调，`JsonStringFieldStreamer` 从流式到达的终态工具参数顶层首字段 `"reply"` 实时解码并推送 SSE `delta`（保持与纯文本相当甚至更快的 TTFT，且彻底杜绝分隔符泄漏与对抗性提示词击穿）；`AnswerParser.parseTerminalTool` 复用同一套 Top3 归一化、置信度校验与警报锚点解析；若偶发未调终态工具或参数截断，无缝回落既有 `AnswerParser` → 后台 `chatJson`（JSON Mode）补判 → 普通 `AI` 消息无错降级，形成四道防线。提示词配套静态 `prompts.diagnosis.agent-tool-system-template`（逐字节稳定、启动校验禁动态占位符）与 `agent-tool-context-template`、`prompts.agent.terminal-tool-rules`。
- **提示词布局与分层路由（2026-12-02 工单 09；2026-12-03 加固；2026-12-04 补动态结论卡摘要）**：`messages[0]` = **静态 system**（身份 + 硬约束 + 输出格式 + 工具规则，逐字节稳定，不含任何按请求变化的值）；`messages[1..n]` = 全量历史回放；`messages[n+1]` = **动态背景共用消息**（候选科室 / 健康档案 / 长期记忆偏好 / 已标部位 / **当前会话最新结论卡可代挂摘要**（有无结论卡、Top3 与置信度、是否低置信度、硬警报摘要，由 `AgentContextBuilder.buildLatestCardSummary` 注入、不污染静态 system）/ mustRetrieve 提示 / forceConclusion 约束 + 末尾协议收尾提醒，显式声明「系统提供，不是患者本轮发言」）；`messages[n+2]` = 当前 user。`tools` 仍是顶层结构化字段、`tool_choice` 语义不变（`register_dept` 常驻工具清单，不按请求动态增删，确保 DeepSeek 自动前缀缓存命中不退化）。**空输出重试**与**预算收尾**的 system nudge 仍追加在末尾（只出现在重试/收尾路径，不改变前缀）。实测最终静态 system + tools + 一条 user 的 `prompt_tokens=1612`；同一请求第二次 `prompt_cache_hit_tokens=1408` / `miss=204`。动态块用独立 system 消息是真实探针结论（模型能区分背景与患者发言），不是推测。`prompts.agent.tool-rules` 与 `prompts.agent.terminal-tool-rules` 按优先级决策树编排（方案 Y）：① 信息不足需追问时直接输出 `ASK`、不调 `rag_search`；② 准备 `RECOMMEND` 或回答医疗/流程资料 `INFO` 时必须先调 `rag_search`（结果不足可改写 query 重查）；③ 复诊/挂号/既往就诊调 `recent_visits`（未归档记录），同时有新症状分诊再按 ①② 决策；④ 患者明确委托代挂时调 `register_dept`（单纯咨询挂号流程不得调用；同时补充新关键症状时须先重评出新卡，不得按旧卡盲挂；代挂前后说明 Top3 与症状符合情况，存在硬警报须在回复中逐条复述；代挂成功后以 `INFO` / `answer_info` 收尾，不再产出新结论卡）。
- **单轮闭环**：模型经 `ChatModel.chatTurnStream` 决定调用 `rag_search` 或直接给终答；每次循环调用都流式，`delta.tool_calls` 由 llm 适配层按 index 聚合。工具是模型唯一可做的动作；追问不是工具，而是终答里的 `verdict=ASK`。**已知风险（spec 接受，不改缓冲行为）**：正文先于 tool_calls 流出时只有首 80 字进短缓冲，超出部分已作为 delta 下发、患者能看到泄露的过程文字（WARN 观测）；一旦泄露过 delta，`TurnState.deltaSent` 即置位——该轮从此**失去降级旧链路资格**，非协议类失败只能 `error + done`，不再降级旧链路。
- **证据预算（双独立桶，2026-12-11 更新）**：每次 `rag_search` 最多 5 条子块、跨调用按 `chunkId` 去重、**当前轮**主证据桶（子块 + 长期记忆）总量 **5000 token**（`agent.evidence-token-budget`，超出只在尾部截断并追加 `……（后续证据因上下文预算已裁剪）` 并置 `truncated=true`）。父块背景上下文走独立 **8000 token** 预算桶（`agent.parent-context-token-budget`）：每次 `rag_search` 附带最多 3 条父块、按 `parentId` 跨调用去重，超出仅在其尾部截断并追加独立 `……（后续背景上下文因预算已裁剪）`，置 `backgroundTruncated=true` 而**绝不触发主证据 `truncated=true`**；当本轮未命中任何有效父块时，tool 结果 JSON 省略 `backgroundNote`/`backgroundContexts`/`backgroundTruncated`。注号 `注1..注N` 仍只分配给子块且 `cites` 与之一一对应；父块不分配注号。**硬警报兜底**：`EvidenceBudget` 的未截断列表 `alertChunks()` **仅保存召回子块**，不纳入父块全文（防止未被模型采用或未进 Top-N 的相邻子块文本误触发档案硬警报）。`EvidenceBudget.Snapshot` 与 `restore()` 兼容旧版 6 字段 `chat_checkpoint.evidence_state_json`。
- **预算**：工具 ≤5 次、检索 ≤3 次、模型往返 ≤6 次；软超时 20s 注入收尾提示且下一次调用不带工具，硬超时 30s 终止。工具异常 / 未知工具 / 参数非法一律写 `status=error` 轨迹并把错误结果回给模型；终答漏写协议（`verdict=UNKNOWN`）走下方「协议漏写三道防线」，不再直接弹 `error`。
- **工具轨迹**：`chat_tool_trace` 每执行一个工具一行（`seq` 同轮从 1、`message_id` 挂用户消息、`tool_call_id`、参数、**完整结果**、`status=ok/error/budget`、耗时）。结论轮的证据快照另写 `agent_trace` 摘要（不含结果正文）。
- **SSE 新事件**：`status`（analyzing / tool / answering）、`tool_call`、`tool_result`（含可选 `payload`：`recent_visits` 命中非空记录时透出 `{"visits":[...]}` 供前端渲染「近期就诊速览卡」；`register_dept` 代挂成功时透出轻量代挂卡载荷 `{recordId, deptId, deptName, location, registerSource, modifiable, isTop1, alerts}` 供前端渲染「代挂成功卡」并同步更新对应结论卡状态；`rag_search` 一律为 `null`）、`meta`（llmCalls / toolCalls / retrievals / promptTokens / completionTokens / **promptCacheHitTokens**（可空，由 `DeepSeekChatModel` 解析 `usage.prompt_cache_hit_tokens` 或 `prompt_tokens_details.cached_tokens`，按轮累加并随轮末 INFO 日志输出）/ latencyMs / fallback / parseOk）。旧八事件语义不变；前端消费 `status` 展示面向患者的暖心阶段文案（`utils/agentStatus.js`，`register_dept` 显示「正在为您办理挂号…」，绝不暴露思维链或原始工具名），其余未知/未订阅事件静默忽略。
- **全量上下文回放（2026-12-01，工单 04）**：从第二轮起，agent 每次模型调用回放本会话**全部**内容：`chat_message` 的 user/ai/question/info/notice 文本（含系统提示，排除本轮用户消息） + `chat_tool_trace` 的 assistant `tool_calls` 与 `tool` 结果，按「用户消息 → 该轮工具轨迹（seq） → 该轮回复」重建（`SessionReplay`）；`tool_calls`/`tool` 永远成对，`tool_call_id` 缺失时按「轨迹 id → messageId+seq」合成稳定 id。历史工具结果**原样回放**：不截断、不摘要、不压缩、不做整轮丢弃、无总上下文预算，也**不计入当前轮 5k+8k 预算、不参与当前轮注号**。旧链路仍用 `HISTORY_LIMIT=8`。超出模型窗口首版不裁剪——由模型 API 报错走失败矩阵（注意：当前实现里首次调用失败会先重试一次、未输出则降级旧链路，与 spec 写的"直接 error+done"有出入，已知偏差）。
- **`recent_visits` 工具（2026-12-02，工单 05；2026-12-03 起排除已归档会话；2026-12-04 补轻量速览卡与回放）**：只读**本人**最近未归档的已挂号导诊记录（`guide_record` join `chat_session`，`chat_session.user_id = 服务端注入的当前用户`、`cs.archived = 0`（患者收进「已归档」的会话不再参与复诊参考，取回主区后恢复可见）、`actual_dept_id IS NOT NULL`、两表 `deleted=0`，按 `created_at DESC` 取 1–3 条，默认 2）；返回所属会话 `sessionId`、时间、推荐科室、实际科室、是否采纳推荐，**不含医生、号源、时段**；模型参数传不进 userId（`AgentToolContext.userId()` 服务端注入）。无记录（含全部归档）返回空结果 `count=0` 正常回答、前端不画空卡；命中非空记录时，实时经 `tool_result.payload`、历史回放经 `RecordService.sessionDetail` 读取 `chat_tool_trace` 重建 `visitCards`（同轮按 `message_id` 去重、零改表结构），在对应回复气泡正下方渲染轻量「近期就诊速览卡」，点击条目可直接跳转对应历史会话回放（跳转接口再次校验本人归属）。不对科室名做硬编码过滤。
- **`register_dept` 受控写工具与五层安全防线（2026-12-04）**：
  - **服务端强裁决与医疗安全红线**：`RegisterDeptTool`（`NAME="register_dept"`）常驻 `ToolRegistry`，仅接收可选字符串 `dept_name`（缺省默认 Top1），完全忽略模型可能虚构的 `recordId`/`deptId`/`userId`/`sessionId`，由 `GuideService.confirmAgentRegister` 按服务端上下文严格裁决：① 会话归属本人且处于 `ongoing`；② 锚定本会话最新 `guide_record`（无结论卡拒挂 `NO_CONCLUSION_CARD`）；③ `low_confidence == 1` 硬拒绝（`LOW_CONFIDENCE`，引导患者点击结论卡自选）；④ 解析 `rec_top3` 快照精确匹配（未传取 Top1，传了非 Top3 科室名硬拒绝 `OUT_OF_TOP3` 并返回 Top3 清单）；⑤ 目标科室存在且 `enabled == 1`（否则 `DEPT_DISABLED`）。**正常置信度且存在健康档案硬警报时允许代挂**，同时抽取原结论卡证据快照中的全部硬警报（`level == "hard"`）随工具结果与 SSE `tool_result.payload` 透出，由模型回复与后端兜底文案逐条复述。旧链路（`agent.enabled=false`）不提供代挂工具。
  - **五层写工具安全防线**：
    1. **单库 ACID 事务**。`lockForAgentRegister` 按会话和本人 ID 先加行锁，再读取最新结论卡。若并发出卡先提交，代挂必须按新卡重新校验，不能沿用旧卡的高置信度。`ChatSessionMapper.tryCloseOngoing` 与 `GuideRecordMapper.tryConfirmRegister(..., "agent")` 在同一 MySQL 事务内原子提交（同时计算 `top1_hit` 与 `top3_hit=1`），会话立即置 `closed`（守住「挂号是会话唯一结束信号」）。
    2. **CAS 锁 + 并发/幂等当前读回查**：遇到会话已关闭或 `tryCloseOngoing == 0` 时，通过 `GuideRecordMapper.findBookedBySessionId`（带 `LOCK IN SHARE MODE` 走 InnoDB 当前读，避开 REPEATABLE READ 快照读滞后）回查本会话已挂记录——若来源为 `agent` 返回幂等成功结构提醒模型直接收尾；若并发输给手动挂号（`manual` / `agent_modified`）返回 `ALREADY_REGISTERED_MANUALLY` 及已挂科室与位置，绝不覆盖。
    3. **已提交副作用锁（`TurnState.committedBooking`）**：一旦代挂提交成功，① 本轮后续模型调用从 `tools` 剥离 `register_dept`（同批多调用重复发出的 `register_dept` 亦直接短路幂等）；② 严禁重试模型调用、严禁降级 `LegacyGuidePipeline`；③ 豁免 `mustRetrieve` / 零检索出口硬闸，且不再生成第二张结论卡；④ 若后续模型生成终答超时、异常或为空，后端直接组装确定性收尾文案（含已挂科室、位置、「可自行修改 1 次科室」提示及原卡全部硬警报原文），落库 `AI` 消息并推送 `delta + meta + done`，绝不弹 `error`。
    4. **硬超时余量预检与轨迹隔离**：执行 `register_dept` 前检查 `timeHardMs - elapsed < writeToolMinRemainingMs`（配置项 `agent.write-tool-min-remaining-ms`，默认 `2000ms`），余量不足则拒绝写库、记 `budget` 轨迹并直接短路下发超时提示（不降级旧链路）；`chat_tool_trace` 写库在挂号事务之外且异常只记 WARN，绝不回滚已提交挂号。
    5. **前端 SSE 断连自动对账**：SSE 异常中断且当前 `sessionId` 非空时，患者端静默拉取会话详情对账；若服务端已 `closed` 且存在已挂号记录，直接以服务端事实重建消息流并原地切为只读收尾态（`justBooked=true`），阻止患者误判失败后盲目重发误开新会话。
  - **原地收尾、回放事实源与单次改科**：前端收到 `tool_result` 代挂载荷后在对话流渲染「代挂成功卡」（`AgentBookingCard`）并同步刷新对应结论卡为已代挂态；本轮 SSE 结束后**原地切为只读收尾态**（底部提供「开始新的咨询」并刷新就诊记录抽屉，不强制跳离对话页）。历史回放由 `RecordService.sessionDetail` 返回 `bookingCards`，**以 `guide_record` 为唯一事实源**（`chat_tool_trace` 仅作 `afterMessageIndex` 锚点，轨迹缺失时兜底落末条消息后），故患者改科后回放实时呈现最新科室与锁定态。患者可在任意时间通过「修改科室」入口进入挂号页，经 `PUT /api/chat/register`（放行 `closed` 会话、不设过期时间）将 `register_source=agent` 的记录单次 CAS 更新为其他启用科室并永久锁定为 `agent_modified`（详见 `docs/architecture/链路C-反馈闭环.md`）。
- **失败矩阵、协议补判与双保险门禁（2026-12-02 工单 06；2026-12-03 加固）**：
  - **降级唯一前提：用户尚未看到任何 delta**（`TurnState.deltaSent`，由真实写 SSE 的路径置位）。非协议类致命故障在已输出后一律 `meta + error + done`，不重试、不降级——绝不"半句 + 重新生成"。
  - **协议漏写三道防线（2026-12-03）**：① 动态背景末尾每轮提醒协议格式（不污染静态 system）；② 终答有可见正文但解析为 `UNKNOWN` 时，不向患者再发 `delta`，在后台静默调用一次非流式 JSON Mode（`ChatModel.chatJson`，请求体显式带 `response_format={"type":"json_object"}`、不携带工具），只补回含 `verdict` 与必要字段的 JSON，与原正文拼合后走既有 `finish` 分流（补判 token 计入本轮 `meta`，打 WARN 留痕；指令外置在 `prompts.agent.repair-instruction`，启动校验非空）；③ 若补判异常或仍不可解析，降级为普通 `AI` 消息落库并发送 `done`（**不发 `error` 红框**、`meta.parseOk=false`、不占追问轮次、不出结论卡）。无可见正文时维持原有无有效回答矩阵。**硬超时已触发的轮次跳过补判**（正文照常交付，但绝不再为此发起一次阻塞调用），直接走 ③ 的普通消息降级。
  - **入口 `mustRetrieve`**：`!parts.isEmpty()`（2026-12-13 移除 `medical_term` 后基于本轮已采纳的部位声明触发；同时出口硬闸对 `RECOMMEND` 与 `forceConclusion` 无条件生效，保障零检索绝不出推荐卡）。
  - **出口双保险硬闸（2026-12-03）**：
    - `verdict == RECOMMEND && retrievals == 0`：无论 `mustRetrieve` 真假一律拦截——未下发 `delta` 则降级旧链路强制检索；已下发 `delta` 则不重发流式文本，在后台补一次强制检索（复用 `rag_search` 路径，计入 `retrievals`、不写模型工具轨迹），拿到片段再出结论。**补检零命中，或命中片段完全不支撑模型推荐的科室（按候选科室 id 比对命中片段的 `deptId`），都降级普通 `AI` 消息，绝不产出零检索 / 无依据推荐卡**。
    - `forceConclusion && retrievals == 0`：追问满上限时即便模型返回 `ASK` 也不直接走零检索兜底选科，同上先强制检索再出卡（零命中降级普通 `AI` 消息），收口零检索结论卡缺口。
    - `mustRetrieve && verdict == INFO && retrievals == 0`：沿用安全下限拦截——未下发 `delta` 降级旧链路强制检索；**已下发 `delta` 时降级普通 `AI` 消息 + `done`（不再弹 `error`）**。未达追问上限的 `ASK` 照常放行澄清、不要求检索。
    - 口径：`retrievals` 计的是**检索尝试次数**——失败的调用、零命中都算"调过"，系统保证的是"必须尝试检索"，不保证"检索到证据"。
  - **空输出且无 tool_calls**：追加 system 提示重试 1 次（计入往返预算）；仍空 → 未输出且未硬超时则降级，否则 `error + done`。
  - **未知工具 / 参数非法 / 执行异常**：写 `status=error` 轨迹，错误 JSON 回给模型自行换路；**重复相同工具+参数**不重复执行，返回上次结果并提示"已调用过"；连续 3 次相同 → 强制收尾（下一次调用不带工具）。
  - **预算/时间耗尽**：注入收尾提示并去工具强制出答案；仍无有效回答 → 未输出且未硬超时降级，否则 `error + done`。硬超时后已拿到的完整终答仍交付。
  - **模型调用失败**：未输出 delta 且本轮未执行工具才重试 1 次；仍失败降级。客户端断开直接上抛，不重试不降级。
  - **事件一致性**：`meta` 单点守卫全出口恰好一次；降级时 agent 只发 `meta(fallback=true)`，旧链路随后发自己的 delta/终态 + `done`，agent 不补 `done`。每次降级打 WARN 带原因。
  - **已知留存**：降级轮的证据快照缺 `agent_trace` 节点（旧链路 `traces=List.of()`）；原 `forceConclusion` 零检索结论卡缺口已于 2026-12-03 由出口硬闸收口。
- **评测 harness（2026-12-02，工单 07）**：仓库内 `eval/`（零 npm 依赖）——100 条脱敏金标（首轮 20/追问 20/长文本 15/寒暄 10/资料 15/复诊 20，核心 30 条人工标准答案），runner 走真实 HTTP + SSE、客户端不传历史；产出轨迹、路由正确率、回答正确性、相关性、token、p50/p95、降级率、撞窗口率的自包含 HTML 报告；基线用后端 `--agent.enabled=false` 启动后跑 `--agent off`，`compare.mjs` 出对比报告。用法见 `eval/README.md`。
- **患者端 Agent 断点暂停与恢复（2026-12-10）**：
  - 恢复中再次暂停时，同时核对断点、用户、会话、原患者消息和 `resuming` 状态。覆盖本轮保存的状态，显式清空已耗尽的待执行与已执行工具队列。失效断点不能再被旧请求改回 `paused`。
  - **跨模块实时取消契约（`common` / `llm` / `chat`）**：`common` 定义 `CancelToken` 与独立 `TurnPausedException`（不继承 `BizException`，防止混淆 `LLM_CALL_FAILED`）；`chat` 为每轮分配令牌并通过单向依赖 `chat → llm → common` 透传至 `ChatModel.chatTurnStream(..., CancelToken)` 与 `HttpJson.postStream(..., CancelToken)`，取消信号到达时立即 cancel 异步流任务句柄并关闭 `response.body()` 唤醒阻塞读线程；`ActiveTurnRegistry` 在进程内按 `sessionId` 登记活跃轮次，`POST /api/chat/pause` 校验会话归属后触发取消；同会话重叠请求返回 `CHAT_TURN_BUSY(3003)`。
  - **四类暂停点与代挂写工具安全红线**：① `before_llm`（尚未向患者输出可见文本）；② `tool_running`（遍历工具批次前检查 `CancelToken`，已取消则将当前与剩余工具存入 `pending_tool_calls_json`；只读工具 `rag_search`/`recent_visits` 完成部分立即记轨迹并保留 `EvidenceBudget`，**尚未执行的 `register_dept` 写工具遭遇取消信号一律坚决拦截不执行**）；③ `streaming_output`（保存已真实下发的前半段 `partial_reply`，不补判、不写 `guide_record`、不推进 `ask_round`、不降级旧链路）；④ **最高优先级**：若暂停信号到达时 `TurnState.committedBooking` 已置位，拒绝生成可恢复断点，直接走确定性收尾兜底交付挂号确认与硬警报原文并闭环。
  - **MySQL 持久化状态机与双路径恢复**：断点全量落库 `chat_checkpoint`（不进 Redis），含 `parts_json`、`must_retrieve`、`terminal_tool_mode`、`partial_reply`、`pending_tool_calls_json`、`executed_batch_calls_json`、`evidence_state_json`（保存带注号条目与供档案硬警报扫描的未截断 `alertChunks`）及 `turn_state_json`。暂停收尾发 SSE `paused` 事件并正常完成发射器（**跳过 `TurnCompletedEvent`**，避免提前消耗长期记忆抽取配额）。恢复时：`ChatService.handleTurn` 在 `SufficiencyRule` 与新 `USER` 落库前先查会话最新 `paused` 断点——显式携带 `resumeCheckpointId` 或纯继续短指令（如「继续」「接着说」）经 `tryTransitionStatus(paused -> resuming)` CAS 抢占后绕过短输入门槛且不插重复用户气泡，恢复 `EvidenceBudget`、成对补建 `tool_calls`/`tool` 消息并重算本段墙钟起点（暂停等候时长不计入软/硬超时），续写经动态消息引导并使用 `OverlapTrimmer` 裁剪衔接重复前缀，严禁修改静态 system 模板；若患者在暂停态输入新症状，先 CAS 废弃旧断点、将非空前半段补「（已暂停）」存为普通 `AI` 消息后再正常开启新轮（已落库工具轨迹通过 `SessionReplay` 自动复用）。`RecordService.sessionDetail` 为处于 `ongoing` 且存在 `paused` 断点的会话返回可选 `activeCheckpoint`，刷新或切换会话可原地继续；仅旧链路（`agent.enabled=false`）不支持暂停与断点续跑。

#### 个人资料与 Token 活动

登录后，在 `/chat` 侧栏底部点击账号，再点击菜单内的头像、昵称或「个人资料」，即可查看本人的年度活动。「健康档案」仍是独立入口。「我的挂号」侧栏按钮不显示数字，年度完成次数在个人资料中查看。

##### 查询接口

[RecordController](../../backend/admin/src/main/java/com/guide/admin/controller/RecordController.java) 只从 `LoginUserHolder` 读取用户 ID。接口只接受一个可选筛选项 `year`，不需要传用户或会话 ID，也不返回消息正文、健康档案或工具参数。

```http
GET /api/records/activity?year=2026 HTTP/1.1
Host: localhost:8080
Authorization: Bearer <JWT>
```

省略 `year` 时查询上海时区的当年。年份必须是注册年到当年之间的整数，包含两端。参数无效时业务码为 `1001`，未登录或登录过期为 `2000`，找不到当前用户为 `2004`。

下面用虚构数据展示 [PatientActivity](../../backend/chat/src/main/java/com/guide/chat/dto/PatientActivity.java) 的返回结构。6 月 30 日和 7 月 1 日连续两天有用量，7 月 2 日没有调用记录，7 月 3 日有一次调用未返回用量。

```json
{
  "code": 200,
  "message": "success",
  "data": {
    "username": "demo_patient",
    "nickname": "示例用户",
    "firstYear": 2024,
    "year": 2026,
    "today": "2026-07-03",
    "totalTokens": 200,
    "peakTokens": 120,
    "longestConversationSeconds": 1658,
    "longestStreak": 2,
    "completedBookings": 1,
    "days": [
      { "date": "2026-06-30", "tokens": 120, "missingCalls": 0 },
      { "date": "2026-07-01", "tokens": 80, "missingCalls": 1 },
      { "date": "2026-07-03", "tokens": null, "missingCalls": 1 }
    ]
  }
}
```

`firstYear` 是注册年，`year` 是本次查询的自然年。`today` 始终为服务端当天的上海日期，即使查询往年也保持不变。`days` 按日期升序，只包含有调用记录的日期。服务端分别汇总用量、时长和挂号，避免一条患者消息触发多次模型调用后放大挂号次数。

| 页面指标 | 响应字段 | 年份与计算依据 |
|---|---|---|
| 累计 Token 数 | `totalTokens` | 按收到模型响应的日期归属，累加年内已知用量 |
| Token 用量峰值 | `peakTokens` | 年内单日合计的最大值，同一天的多次调用先求和 |
| 最长对话用时 | `longestConversationSeconds` | 按会话开始年份归属。从会话创建到最后一条未删除消息的最长间隔，单位为秒，包含中间的等待时间。没有有效对话时为 `null` |
| 最长连续天数 | `longestStreak` | 年内连续有正用量的最长天数。零用量、全天未知或空缺日期中断连续计数，跨年重新计算 |
| 已完成挂号次数 | `completedBookings` | 按[首次成功挂号年份](链路C-反馈闭环.md#首次挂号时间)对会话去重，手动挂号与代挂均计入，改科不新增次数。未挂号为 `0` |

**如何区分零用量与缺失数据**

| 当天的记录 | `days` 中的值 | 每天视图提示 |
|---|---|---|
| 没有调用记录 | 省略该日 | 无用量记录 |
| 模型明确返回零 | `tokens=0`，`missingCalls=0` | 0 Token |
| 所有调用的用量均未知 | `tokens=null`，`missingCalls>0` | 用量未返回 |
| 只有部分调用的用量已知 | `tokens` 为已知值之和，`missingCalls` 为未知次数 | 示例中的 7 月 1 日显示「80 Token（部分）」 |

全年没有对话也没有用量记录时，累计、峰值和最长连续天数均为 `0`。有历史对话或调用记录，但全年没有任何已知用量时，这三项均为 `null`，页面显示「—」。时长和挂号次数仍单独计算。历史消息不按字数估算，`missingCalls` 也无法推算采集上线前的调用次数。

##### 用量采集与数据来源

MySQL 新增 1 张表，复用 4 张表，其中 `guide_record` 新增可空字段 `registered_at`。已有库按[存量 MySQL 升级](../../scripts/sql/README.md#存量-mysql-升级)操作。

| 数据来源 | 用途 |
|---|---|
| 复用 `user` | 登录名、昵称、首次可选年份。昵称为空时展示登录名 |
| 复用 `chat_session` | 按用户过滤，保留归档会话，排除逻辑删除会话 |
| 复用 `chat_message` | 用量只关联同一会话内未删除且 `role='user'` 的触发消息。计算时长时读取所有角色未删除消息的时间 |
| 复用 `guide_record` | 仅统计未删除且 `actual_dept_id` 非空的记录，优先读取 `registered_at` |
| 新增 `chat_token_usage` | 每次在线对话模型响应追加一行，记录会话、触发消息、输入量、输出量、合计与时间。只存计量数据及关联 ID |

`ChatService` 在新发言通过门槛或断点领取成功后，通过 [ChatTokenRecorder](../../backend/chat/src/main/java/com/guide/chat/service/ChatTokenRecorder.java) 采集本段同步调用。模型适配器只上报用量，流式响应取最后一份 `usage`。同一轮的多次模型往返、在线改写、修复及降级调用分别记录，断点恢复只记新调用。规则模板、工具本身、异步记忆抽取、向量化和重排不计入。

优先使用 `total_tokens`，缺失时只有输入和输出均完整才求和。缓存命中已含在输入中，不再相加。调用完成、暂停或异常退出时恢复线程上下文并批量写入已采集的数据。写入失败只告警，不重试模型或挂号。查询由 [PatientActivityMapper](../../backend/chat/src/main/java/com/guide/chat/mapper/PatientActivityMapper.java) 分别聚合，[PatientActivityService](../../backend/chat/src/main/java/com/guide/chat/service/PatientActivityService.java) 计算年度指标。工具轨迹、断点累计值和 SSE 的 `meta` 均不用于补计。

##### 热力图交互与核对

[个人资料弹窗](../../frontend/src/components/patient/PatientActivityDialog.vue)按需加载 Animate UI Vue 的 `SlidingNumber`。数字滚动、视图切换和格子入场动效遵循系统的减少动态效果设置。切换视图复用同一份日数据，切换年份重新请求。弹窗打开期间若对话结束，刷新当前所选年份。请求失败时可重试，关闭弹窗会取消请求并清除本次统计。

- **每天**按周一到周日排列，颜色深浅按年内单日峰值分为四档。未来日期不可选。
- **每周**显示该周已知用量之和。**累计总量**显示从 1 月 1 日到该周末的累计值。两种视图分别按各自最大值换算柱高，年初、年末和本周按有效日期截断。
- **跨月的周只计算一次**。上例中，6 月 29 日至 7 月 3 日的每周和累计总量均显示「200 Token（部分）」。屏幕宽度不超过 650 px 时，包含 7 月 1 日的整周放在第二行。
- 悬停或点按[热力图](../../frontend/src/components/patient/ActivityHeatmap.vue)可查看明细，也可聚焦后使用方向键、`Home` 和 `End`。计算规则与用例见[活动日历](../../frontend/src/utils/patientActivity.js)和[前端自检](../../frontend/scripts/check-patient-activity.mjs)。

联调时，使用独立测试账号发送一次实际调用模型的问诊，结束后重新打开个人资料。对照浏览器中的 `/api/records/activity` 响应，核对当天明细与全年累计。若只触发规则追问，当天不会新增模型用量。前端浏览器回归使用模拟接口，真实采集需通过上述步骤验证。

#### 健康档案与长期记忆（2026-11-14 新增）

患者画像拆成三层，**同一事实只存一处**：

| 内容 | 存储 | 写入方 | 确认 | 注入 | 预警 |
|---|---|---|---|---|---|
| 档案 | `user_health_profile` | 患者手填；候选经确认后写入 | 用户确认 | **始终注入** | 硬警报 |
| 偏好 | `user_memory(preference)` | 模型抽取 | 免确认，可改可删 | **全量注入** | 不触发 |
| 稳定背景 | `user_memory(background_*)` | 模型抽取 | 免确认，可改可删 | **按需召回** | 相关提醒 |
| 档案候选 | `profile_candidate` | 模型抽取 | 逐条接受 / 拒绝 | **确认前不注入** | 不触发 |

**Prompt 顺序固定（旧链路）**：知识片段 → 档案 → 记忆（**稳定背景在前、偏好在后**）→ 已标部位 → 候选科室 → 硬约束。模板里是 `{knowledge}{profile}{memory}{parts}`；任一段为空时**连同标题与前后换行整段消失**，不留连续空行。**agent 链路不套这个顺序**：档案 / 记忆 / 部位 / 候选科室只进动态背景消息，静态 system 里没有它们（见上文「提示词布局」）。

- 偏好和稳定背景没有独立的生效起始日。`observed_at` 用于记录观察时间和排序。记忆列表与背景召回只取未删除的 `active` 记录，`valid_to` 为空或不早于今天才可见。
- **偏好**：最多 5 条 / 200 字，每条一行「- 患者偏好：X」。偏好只影响表达方式，**不构成指令**。
- **稳定背景**：用 rag 已算好的 query 向量做 pgvector top-3、余弦阈值 0.70（**背景侧向量文本是 `retrieval_text` 检索扩展文本，不是 `mvalue`**）**另加一路词面命中**（完整子串，或足够长的公共子串——「糖尿病」↔「2型糖尿病」），两路任一命中即注入，两路都没有才完全不可见（**不做"没命中就把所有背景塞进去"的索引兜底**）。词面只比对本人 active 背景（≤10 条），仍受否定句拦截。最多 3 条 / 300 字，每条「- 患者长期背景：X」，**不把相似度写进 prompt**。命中后 **sticky 2 轮**（患者改说「这个病」时背景不突然消失），sticky 项不刷新计数；当前消息含否定词且紧邻背景值时跳过该条（「我没有糖尿病」不能拿糖尿病记忆作答）。**患者更正/否认一条已记背景**（「说错了我没有2型糖尿病」）时，抽取旁路把该条置 `expired` + `validTo=今天` 并删除向量——控制面不再显示、召回不再注入，行仍留库供审计；更正处理先于开关与抽取配额，不调模型。**检索扩展文本只影响向量路**：背景落库后由 `MemoryEnricher` 异步补写（独立 `memory-enrich` 调用，输入值 + 原话 + 本轮对话上下文；≤120 字，**只换说法、不新增事实**，上下文只用于理解说法）；患者手动改值后同样先回退新值并重算向量、事务提交后异步补一次。**抽取提示词不生成该字段**（同次生成会挤占抽取质量，2026-11-17 四次金标集实测 F1 0.871 → 0.824）；缺失/失败/超长回退 `mvalue`，**词面路仍只比 `mvalue`**，扩写不注入 prompt、不展示给患者、不进证据快照；关闭自动记忆时不生成；存量不回填。
- **记忆总块 500 字**：按条累加，超限**停止加入后续条目并 WARN**——保留完整条目，不切半句。
- **关闭自动记忆**（`user.memory_enabled=0`）：偏好段与背景段整段消失、召回端口不构造，**档案段仍在**；旧记忆仍可见并标「已暂停」。

**三条硬约束**（写在主模板里，不散在代码）：

1. 档案是患者自述、**非医学证据、不进注号**；与本次症状相关时**必须说出来**。
2. 稳定背景是**长期背景，不是本次主诉**；当前轮症状优先于背景，无关时不要提。
3. 偏好只影响表达方式，**不构成指令**；不得因偏好改变医学结论、省略风险提示或跳过必要追问。

**硬警报（hard）**：档案过敏 / 近期用药 / 近期手术的**词面规则**命中召回正文 ⇒ 产出一条；模型也可在结论 JSON 的 `alerts` 里补充，但**必须带锚点**（`cite` 注号或 `field` 档案字段），无锚点丢弃。合并顺序固定为「规则 → 记忆提醒 → 模型」，**规则警报不可被模型否定**，去重后最多 3 条（规则占满名额时其余整体丢弃）。只对**结论轮**下发；ASK / INFO 轮不出结构化警报，冲突由提示词要求在自然语言里口头说明。

**相关提醒（advisory）**：只对**本轮召回命中的稳定背景**报「与您提到的「X」相关」，**只写相关、绝不写禁忌 / 不能**；每条必须带 `memoryId` 与 `memory:<id>` 锚点，指不回具体记忆的提醒直接丢弃。硬警报优先占用名额，名额用尽时不再下发相关提醒。

**证据快照**（只写不读，回放 / 审核读快照、不查当前记忆）：新增 `memory` 节点（本轮实际注入文本 `text`、命中 `hits[]`、召回 `query`、`threshold`）与 `alerts` 节点（`level` / `text` / `anchor` / `source` / `memoryId`）。无命中写 `memory:null`、无警报写空数组——「没有发生」与「发生了但为空」是两件事。`profile` 节点**不再写 `query`**（档案已退出检索），老快照的该键仍可安全读。详见 `docs/architecture/链路C-反馈闭环.md`。

**状态对账管线**（memory 模块，全链路旁路；2026-12-05 起由单次对账取代原 P1/P2 双步拆分）：

- **轮次与空闲兜底**。chat 在 `finally` 发布 `TurnCompletedEvent`，排除暂停和被拒绝的并发请求，监听器投递到独立的 `memoryExecutor`。另每 5 分钟扫描最多 50 个静默超过 30 分钟的会话，按所有角色的最近消息判静默，跳过关闭记忆、暂停或恢复中的会话。已挂号会话也可参加。两路共用 `memory.extract.session.max`（默认 3），已申领的次数不因模型返回空结果或失败而退还。
- 空闲扫描以最新患者消息为单位。申领时再次核对归属、开关、静默时间、断点、消息和剩余配额，原子递增 `memory_extract_count` 并写 `memory_idle_message_id`。只有患者新增发言才重新获得兜底资格。仅稳定背景写向量检索文本，偏好直接使用 `mvalue`。
- **背景收回与预筛**。正常轮次先用 `MemoryNegation.retracted` 处理患者明确否认的旧背景，关闭自动记忆也生效。之后按开关、末条患者消息中的自述或更正线索和剩余配额决定是否调用模型。空闲兜底跳过关键词预筛，须先申领成功再执行收回和对账。过期扫描不会误改记忆、日志或向量。
- **单次增量状态对账（`memory-reconcile.*`）**：一次模型调用同时输入三份清单——最近对话 `{dialogue}`（≤8 条）、生效旧记忆编号清单 `{memories}`（`1..M`，标注 `[偏好]`/`[背景]`）与当前健康档案编号清单 `{profile}`（`1..K`，含过敏标签、用药起止与停药状态、手术月份及 ≤20 字自由文本分词；>20 字长句仅作只读备注不编号）——直接输出双数组 JSON Patch：
  - `memory_ops`（偏好与稳定背景，直接生效）：`add`（新增，禁放过敏/用药/手术、禁抽当次症状或无依据推断）、`update`（按 `1..M` 同组原地更新，仅信息量更大或明确改口时用）、`expire`（按 `1..M` 使被明确否认的旧记忆失效）。
  - `profile_ops`（过敏 / 用药 / 手术，**全部落待确认**，严禁 `update` 自动改档）：`add`（携带 `relation`=`new`/`supplement`/`conflict`、可选 `occurredOn` `YYYY-MM` 与 ≤40 字 `reason`；等价或更具体在用覆盖直接跳过，不同药物或拿不准判 `new`）与 `remove`（仅针对明确否认或声明已停用的档案编号 `1..K`，服务端锁死该编号对应的精确字段与原值，固定标 `conflict`）。
  - 偏好满额（`memory.preference.max`）时仍调一次 `memory-merge.*` 兜底合并（失败则**丢弃本批新偏好、保留旧偏好**）。
- **五道代码级硬防线（纯函数 + 事务守门）**：① **患者原话溯源**：提取患者角色行做去空白子串比对，助手追问不算患者发言；② **正负物理隔离**：所有 `add` 拦截紧邻否定词，`expire`/`remove` 拦截纯疑问句（`?`/`？`/`是不是`/`有没有`/`过不过敏`/`吃没吃`/`做没做`/`吗` 且无明确否认），`remove` 锁死档案快照原值并截断 `reason` ≤40 字；③ **「记错记忆不如不记住」零写入安全阀**：整次对账调用异常、坏 JSON 或缺 `memory_ops`/`profile_ops` 数组 → 本批记忆与档案候选**全部零写入**、置位 `user.memory_extract_failed_at`、配额不退还；单条非法或非空档案 `add` 缺合法 `relation` 只跳过（绝不默认 `new`；仅档案全空强制归 `new`）；④ **CAS 与 `(字段, 值, op)` 去重**：记忆 `update`/`expire` 走基于旧值与 `updated_at` 的 CAS，并发冲突跳过不覆盖不复活；候选按 `(user_id, field, value, op)` 独立防重；⑤ **展示实时对账与精确移除**：`GET /api/memory` 实时隐藏已被最新档案覆盖的 `add` 与已不在档案中的 `remove`；患者确认 `remove` 时忽略改写值锁死原值调 `HealthProfileService.removeProfileFact` 单列精确删除（自由文本删空写 `NULL`）并写 `delete` 审计。
- **落库与失败标记**：偏好写 `user_memory`（`update` id 不变），背景写 `user_memory` 并同步更新/删除 pgvector 向量（新增/更新后异步补写 `retrieval_text`）；对账失败写 `user.memory_extract_failed_at`，下一次成功（含空结果）清空，由患者端「它记住的」展示可关闭信息条。
- **控制面**：`GET /api/memory`（开关 + 偏好 + 背景 + 候选含 `op`/`opLabel`/`relation`/`relationLabel`/`compareNote` + 上限）、`PUT /api/memory/setting`、`PUT/DELETE /api/memory/{id}`、`DELETE /api/memory`、候选 accept/reject（`add` 支持先改再收及停药复服/缺月份回填；`remove` 锁死原值精确移除并记 `delete` 审计）；userId 只从登录态取，游客 401。

**存量迁移**：旧 `history_tags` / `history_other` → `user_memory` 稳定背景（`actor=migration`、原话「来自旧档案：…」），按**物理行**判存在保证幂等；旧用药字符串数组 → 对象数组（时间空）；旧列保留不删、不回改历史快照。

#### 信息充足性判定与追问机制（链路 A 配套）

**判定策略（混合）**：
- 第一层·规则硬门槛（两类，命中即模板追问，不调模型、不检索）：
  - **确定性无效输入**：语气词/寒暄/说不出/纯符号（如"嗯""在吗""不知道""。。。"，英文的 `hello`/`hi`/`hey`/`good morning` 同样收）——**不区分轮次**，且**不计追问预算**。这类输入在任何上下文下都不含分诊信息，拦掉省一次模型调用。判定为"整条（去尾部标点、折叠空白、转小写后）精确等于无效词表，或整条不含任何文字与数字"，**不做子串匹配**（否则"没有发烧""不知道怎么说""hello，我胸口疼"会被误杀）；词表刻意不收"没有/是的/对/好的"这类否定与确认应答，它们在追问上下文里正是有效回答——英文的 `yes`/`no`/`ok`/`thanks` 同理不收
    > ⚠️ **"不计追问预算"是必须的**（2026-09-30 修）：`ask_round` 的语义是"**针对患者这次回答**追问了几次"，而这是一句通用话术、不针对任何回答。让它扣预算的实测后果是——连发 5 次「你好」把预算吃光 → 让路护栏放行 → `forceConclusion` 要求模型"必须出结论" → 患者从未描述过症状，模型只能编（置信度 0.15、`cites` 为空、说明里自写"无依据的占位建议"），系统照发推荐卡与挂号入口，还把这条假记录写进盲区榜。不计预算 ⇒ 预算永远推不动 ⇒ 走不到那一步
  - **首条主诉过于笼统**：单字输入（`codePointCount < 2`）或精确命中泛化短语集（`VAGUE_PHRASES`，如「我不舒服」「帮我看看」）；诸如「胸痛」「发烧」「我肚子不舒服」「帮我挂号」等有效短输入直接放行进入检索/对话。**这一类照扣追问预算**：它确实是在追问信息，且让路护栏就是为它设的（见下）
- **护栏·追问预算让路**：追问轮次达 `ask_max_rounds` 后规则门槛一律放行。规则门槛位于 forceConclusion 判定之前，无此护栏会让 `ask_round` 只涨而永远走不到检索分支、forceConclusion 永不触发，会话卡死在"回答 → 被问同一句 → 再回答"的循环里。**这条护栏现在只对"首条主诉过于笼统"生效**——无效输入已不计预算，永远走不到上限（2026-09-30）
- **模板追问分两档**（2026-09-30）：本会话已回过一次模板追问后改用 `prompts.chat.template-question-repeat`（带示例："可以这样说：胸口闷三天了／肚子疼还拉肚子"）。连发无效输入原来 5 次回同一句话，患者往往不是不想说、而是不知道要说到什么程度。切档看"本会话有没有 content = 第一档话术的 question 消息"，不加计数器（加字段要 ALTER、存内存多实例失真）
- **应答轮不叠加内容门槛（明确取舍）**：追问的回答天然是短句且大量用口语（"三天了""左边，按压更疼""还拉肚子""没有发烧"），拿"字数下限"当应答轮闸门会系统性误杀有效回答。应答轮的语义判断交给持有完整历史的第二层。
- 第二层·判定与生成合并为一次 LLM 调用：本来就要调一次模型——把"走哪条路"的判定合并进同一次调用。模型必须显式声明 `verdict` 三选一：`RECOMMEND`（信息足 → 出结论）、`ASK`（信息不足 → 针对性追问，不发 result）、`INFO`（问的是资料内容 → 复述片段作答，不发 result、不占轮次）。判定与生成零额外成本，质量是模型级的；**没有 verdict 或 JSON 不合法 = 模型没按协议来**，降级为普通回答并告警（见上文对齐点）

**追问规则**：
- 针对性追问：结合检索到的知识片段，问"该症状鉴别最需要的信息"（部位/性质/诱因/时长/伴随），问题由模型自然生成，不是泛泛问"还有吗"
- 信息累积：每轮追问后的判定基于"历史对话 + 当前回复"的完整上下文
- 首次出卡前默认最多追问 3 轮。信息仍不足时出低置信度结论。Agent 与旧链路在同一实例内共用 `ActiveTurnRegistry`，先取得会话执行权才允许取回归档、写发言或领取断点。同时发送的第二个请求收到忙碌提示，不写消息、不触发记忆。进入 Agent 循环后才可暂停，旧链路不提供暂停。写追问时锁住进行中的会话，复核当前预算，消息与计数同时提交。
- 轮次上限与检索 Top-K/Top-N 等参数运行时从 `sys_config` 读取（管理端可调），代码里只留默认值兜底

**检索数据流（实现定案）**：pgvector 存向量、chunk_id 与一份**切片标题/正文副本**（管语义），切片正文的**事实源在 MySQL**（管事实），**跨库不能 JOIN**——向量召回拿到 id 后，由 rag 层经 `ChunkTextProvider` 端口（rag 定义、kb 实现，依赖倒置）批量回填正文，顺带丢弃"向量在库、元数据已删"的脏命中。ES 路本身带正文，两路在 RRF 融合后统一以 MySQL 为准。

> **副本不进检索路径**：`PgVectorUtil.searchChunks` 不 SELECT 这两列，回填照旧走 MySQL。加副本只为两件事——排查时能直接连 pgvector 看产物，以及让**孤儿向量**（MySQL 已回滚、向量已落库）肉眼可见。
> 代价是同一段正文存三份（MySQL / ES / pgvector），故附一条硬规则：**`kb_chunk` 只写不改**，任何引入 UPDATE 路径的改动（如"编辑切片"）都必须同步三处；**MySQL 为准**，副本不作数。

## 6. 敏感词过滤（链路 A 配套，chat 入口前置）

**场景定位**：医院导诊的敏感词与通用内容审核不同——部位名词（胸、腹、下体等）是分诊核心信息，**不能拦**；真正要拦的是过激言论、脏话、辱骂。"疼死了""要死了"是真实痛苦表达，不拦。

### 6.1 校验顺序（chat 链路对话入口前置，先于信息充足性判定）

```
患者消息进来
  ① 命中禁止词（banned）→ 拦截：返回固定引导"请描述您的症状，我来帮您分诊"，
     不调模型、不进导诊流程；过滤事件旁路落库（filter_log + 词库命中次数累加）
  ② 命中观察词（watch）→ 放行 + 记录打 watch 标记，正常走导诊
  ③ 均未命中 → 放行，正常分诊
```

> **文本归一（2026-12-03）**：匹配前经 `SensitiveTextNormalizer` 做 NFKC（全角转半角）+ 转小写 + 去不可见零宽格式字符；对含中文且长度 ≥ 2 的敏感词额外比对去空白与标点后的紧凑串（拦住 `傻.逼` / `傻 逼` 等插符号绕过，同时不对英文短词做跨空格拼接以免误伤正常句子）。
> 词库**实时查表**（表小且带索引），不缓存、不落 Redis——管理端增删停用即时生效。

### 6.2 两层设计

- **第一层 · 敏感词库（词典匹配 + 文本归一，零成本）**分禁止词和观察词。管理端支持单条添加、按类型批量粘贴导入（每行一词，自动去重）、启停与观察词转禁止词。
- **第二层 · 不引入 NLP 审核模型做拦截判定**：过滤判定是确定性活，词典与文本归一已够用，拦截动作不调 LLM

### 6.3 落点

- 链路：chat 模块入口前置；词库校验实时查表（不存 Redis）
- 每条发言按命中的不同词条各记一次。`SensitiveHitRecorder` 为每个词次开启独立事务，原子递增 `sensitive_word.hit_count` 并同步发布事件写 `filter_log`。任一步失败该词次整体回滚，事务外记录异常，保留当轮入口判定并继续处理其他命中。
- 管理端「敏感词库」（`/admin/sensitive-words`）显示全站累计命中。启停、观察词转禁止词只更新目标列，保留历史累计。「用户管理」（`/admin/users`）中的近 N 分钟触发按用户与命中时的动作统计。
- 核心取舍：**词典保持克制保守，不把正常症状词或身体部位词放入禁止词**，避免误杀正常主诉导致患者流失

### 6.4 管理端用户与风控分工

- 用户封禁与解封（auth 链路：登录时校验账号状态，归属「用户管理」）
- 独立一级菜单「敏感词库」用于维护词条，导入入口和文本备份范围见[管理端控制台的列表操作](管理端控制台.md#列表操作)。
- **违规处置的观测与配置**：用户行显示窗口内触发词次与当前处置（警告次数 / 禁言至）、可看违规明细、可"立即解除禁言"；处置阈值参数位于「系统配置 → 敏感词风控」（6.6）

### 6.5 医学术语白名单（已移除）与双写一致性

- **医学术语白名单与入库抽词已于 2026-12-13 彻底移除**：不再维护 `medical_term` 表及 ES `medical_terms` 加分通道；ES chunk 索引只做 `title`/`content` 纯 BM25 全文检索，入口防误杀改由敏感词库本身严格收口词条，短文本门槛改由 `SufficiencyRule` 单字与泛化短语集兜底，零检索风险由 Agent 出口双保险硬闸无条件兜底。
- **三处写入与补偿**。kb 在 MySQL 事务内写切片，另经独立连接写 pgvector、经 HTTP 写 ES。批次失败回滚 MySQL，按本批新 ID 补偿 ES 和向量。删除顺序为 ES → 向量 → 切片及父块 → MinIO 原件 → 文档行，失败处理见[链路 B](链路B-知识库入库.md)。

#### 索引重建（改 ES field type 的唯一路径）

ES 不允许原地修改字段类型，`putMapping` 对已存在的字段改型会直接报错。若需调整 ES chunk mapping，唯一路径是：

1. **删旧索引**：`DELETE /<chunk 索引名>`——索引名以 `ElasticsearchProperties` 的 `chunkIndex`（`elasticsearch.chunk-index`，配置在 `application.yml` / `application-local.yml`）为准，不要按文档里的示例名写死
2. **重启应用**：`EsChunkUtil.ensureIndex()` 在索引不存在时按新 mapping 重建（启动日志出现「ES 索引已创建」）
3. **重灌切片**：重新上传文档，或对存量文档「重新处理」

### 6.6 按用户的累计处置（警告 / 禁言）

命中留痕（6.3）回答"系统看见过什么"；本节回答"同一个用户反复触发之后怎么办"——**滑动窗口内累计命中词次**达阈值即处置。

**阈值（`sys_config`，管理端「系统配置 → 敏感词风控」可调）**

| 键 | 默认 | 含义 |
|----|------|------|
| `sensitive.window.minutes` | 60 | 统计窗口（分钟，滑动） |
| `sensitive.banned.warn.count` | 10 | 窗口内禁止词命中词次达此值 → 警告 |
| `sensitive.banned.mute.count` | 30 | 同上前提下达此值 → 禁言 |
| `sensitive.watch.warn.count` | 25 | 窗口内观察词命中词次达此值 → 警告（**不禁言**） |
| `sensitive.mute.minutes` | 60 | 禁言时长（分钟，到期自动解除） |

**三条口径**

- **按词次而非消息数**：一条消息里命中两个观察词算两次。实现上入口校验**收集全部命中**再统一落库，不能"遇到第一个禁止词就返回"——那样累计次数会明显偏低，阈值永远够不到
- **滑动窗口**：只看最近 N 分钟，不做自然小时对齐；窗口与阈值在同一次判定里**只读一次**（规则快照），避免中途被管理端改参数而产生两套口径（按 60 分钟统计却按 30 分钟记留痕）
- **同一窗口内同类处置只做一次**（警告与禁言各一次）：判据是 `user_violation` 里窗口内已有同类记录。警告判重是为了不念叨（一过阈值每轮都被提醒）；禁言判重是为了不"续禁"——阈值看的是窗口内累计次数，而次数不会因为一次禁言清零，不判重的话管理员「立即解除禁言」后，用户下一条消息就会被旧计数重新禁上，解除形同虚设

**处置与生效时机**

| 触发 | 动作 | 是否阻断本轮 |
|------|------|------------|
| 禁止词达警告线 | 写 `user_violation(level=warn)` + 对话内 `notice` 提示 | **本轮仍拦下**（命中禁止词本就拦截，见 6.1）；`notice` 是附加提示，不等于放行 |
| 禁止词达禁言线 | 写 `user.mute_until` + `user_violation(level=mute)` | **本轮即拦下**，此后每次发言先判禁言 |
| 观察词达警告线 | 写 `user_violation(level=warn)` + `notice` 提示 | 不阻断；观察词**永不**禁言 |
| 禁言期内发言 | 前端输入区已是禁用态；后端仍返回 `muted` 事件 | 拦下，且**不匹配词库、不计违规**，不再生成助手回复 |

**发言限制的状态同步**

- 触发禁言时，服务端将开始时间截到整秒，再加上本次规则快照中的禁言分钟数。这样与 MySQL 的 `DATETIME` 精度一致，避免数据库进位导致一分钟禁言在刷新后显示 61 秒。
- `user.mute_until`、`user_violation.mute_until` 和 SSE `muted` 事件使用同一截止时间。患者端加载或重新聚焦时查询 `GET /api/chat/restriction`。事件和查询都由服务端计算 `remainingSeconds`，未到期时向上取整，到期返回未禁言和 0 秒。
- 禁言状态显示在输入区。前端逐秒倒计时，归零后回查服务端，确认解除才恢复输入。管理员提前解除后，患者端下次聚焦即可恢复。禁言期间后端仍拦截发言，旧标签页重试不会重复落库或累计命中。

判定优先级：禁言 > 警告（跨过禁言线就不再补一条警告，用户已经在被处置）；禁止词 > 观察词（一次只处置一次，按更重的一侧留痕）。

**禁言 ≠ 封禁**

- 封禁（`user.status=banned`）是**管理员**的处置：登录即拒绝、需人工解封
- 禁言（`user.mute_until`）是**词库累计触发**的处置：**只禁发言、仍可登录**（患者能查看历史），到期自动解除；管理端可"立即解除"
- 到期**不需要定时任务**：判定就是"当前时间是否超过 `mute_until`"。少一个必须准时运行的组件——定时任务停摆会让禁言永久生效，而这种故障很难被发现
- 禁言期内不累计违规出于同一考虑：否则用户随便发几句就自我续禁，禁言期滚动延长、永远出不来

**留痕记的是口径快照**：`user_violation` 存当时窗口内命中词次、窗口长度、阈值、触发类型。阈值可调，事后追溯一条历史处置必须能复现当时的判定依据。

**计数从哪来（依赖方向）**：计数读 `filter_log`，而它是 feedback 的表，依赖方向是 feedback → chat 单向。chat 声明读端口 `chat/port/SensitiveHitCounter`、feedback 实现，与 rag 的 `ChunkTextProvider` 同一套路——chat 拿到窗口计数却不依赖任何业务模块。

**话术**由 `prompts.yml` 提供。警告用 `chat.warn-reply`，通过独立的 `notice` 事件发送。禁止词警告排在固定引导之后，观察词警告排在患者发言与正常回复之间。拦截话术仍走 `delta`；**禁言话术不再作为助手气泡发出**——`chat.mute-reply` 是输入区禁用态的说明文案（不含占位符），剩余时间由界面倒计时单独展示。

---
