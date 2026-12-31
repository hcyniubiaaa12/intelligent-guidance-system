# eval —— 智能导诊评测 harness

零依赖（Node 18+，用全局 `fetch`）的可重复评测工具：100 条脱敏金标用例，按真实 HTTP + SSE 调后端，产出轨迹、路由正确率、回答正确性、相关性、token、延迟、降级率、撞窗口率的自包含 HTML 报告，并支持基线与新链路对比。

> 约束：不新增 npm 依赖；不发请求的 `--dry-run` 可离线跑；报告只写 `temp/`（已 gitignore）；凭据只走环境变量。

## 目录

```
eval/
  cases/cases.jsonl   100 条金标（一行一条）
  run.mjs             runner
  compare.mjs         基线 vs 新链路对比报告
  lib/sse.mjs         SSE 解析（CRLF / 多行 data / 注释 / [DONE]）
  lib/report.mjs      自包含 HTML 报告
  lib/judge.mjs       可选 LLM-as-judge（OpenAI 兼容）
  README.md
```

## 前置：后端与账号

1. 启中间件（MySQL / PostgreSQL+pgvector / Redis / ES / MinIO）并启动后端 `backend/admin`。
2. 准备一个可登录的独立测试账号（患者角色即可）。评测会向真实后端发起问诊，产生的会话和模型用量将计入该账号的[个人资料](../docs/architecture/链路A-导诊对话.md#个人资料与-token-活动)。
3. 凭据只放在环境变量里：

```bash
export EVAL_BASE_URL=http://localhost:8080
export EVAL_USER=<测试账号>
export EVAL_PASS=<测试密码>
```

Windows PowerShell：

```powershell
$env:EVAL_BASE_URL="http://localhost:8080"
$env:EVAL_USER="<测试账号>"
$env:EVAL_PASS="<测试密码>"
```

runner 只调用：

- `POST /api/auth/login`（`{"username","password"}` → `Result.data.token`）
- `POST /api/chat/message`（`{"sessionId"?,"content","parts"?}`，`Accept: text/event-stream`）

**不要把账号密码写进脚本、命令行参数或报告**；runner 不回显密码，summary 里只有 `baseUrl`。

## 快速校验（不发请求）

```bash
node eval/run.mjs --dry-run
```

校验：100 条、id 唯一、类别分布（首轮 20 / 追问 20 / 长文本 15 / 寒暄 10 / 资料 15 / 复诊 20）、核心 30 条有标准答案、多轮 ≥10、字段类型合法。

## 真跑

```bash
# 新链路（后端默认 agent.enabled=true）
node eval/run.mjs --agent on --rules on

# 只跑几条
node eval/run.mjs --case c001,c026 --limit 2

# 指定输出（summary 与 report 都写 temp/，不入库）
node eval/run.mjs --agent on --out temp/eval-summary-agent.json
```

默认输出：

- `temp/eval-summary-<ts>.json`
- `temp/eval-report-<ts>.html`

`--out foo.json` 时报告写到 `foo-report.html`。

### 基线（agent 关闭）

runner **不连库、不切配置**；链路切换靠后端启动参数：

```bash
cd backend
mvn -o install -DskipTests                 # 多模块 jar 先进本地仓库
mvn -o -pl admin spring-boot:run -Dspring-boot.run.arguments="--agent.enabled=false"
```

或改 `application-local.yml` 的 `agent.enabled: false` 后重启。然后在同一台机器上：

```bash
node eval/run.mjs --agent off --rules on --out temp/eval-summary-baseline.json
```

再以默认 `agent.enabled=true` 启动后端，跑新链路：

```bash
node eval/run.mjs --agent on --rules on --out temp/eval-summary-agent.json
node eval/compare.mjs temp/eval-summary-baseline.json temp/eval-summary-agent.json
```

`--agent on|off` 只是**报告标签**（并决定工具/检索指标是否可观测），不会远程切换后端。

### “有规则 / 无规则”对比入口

```bash
node eval/run.mjs --rules on|off ...
```

目前**后端没有关闭规则门槛的启动开关**（`SufficientRule` 的无效输入/首条过短门槛始终生效），所以 `--rules` 只写进报告标题与 summary，供以后对比使用；要真正无规则运行，得先给后端加开关（如启动参数或 `sys_config`），本工单不改后端。

## 用例字段

```json
{
  "id": "c001",
  "category": "首轮",
  "turns": ["最近三天上腹隐痛，饭后加重，还有点反酸"],
  "expect": {
    "retrieve": true,
    "clarify": false,
    "tools": ["rag_search"],
    "dept": "消化内科",
    "answer": "建议前往消化内科就诊|就诊前清淡饮食…",
    "severity": "normal"
  },
  "core": true
}
```

- `turns[]`：**同一会话按顺序发送**的多轮用户输入；元素是字符串，或 `{"content": "...", "parts": ["左腹部"]}`（`parts` 仅首轮有意义，后端会丢弃非首轮的声明）。
- `expect`：对本次用例（产出最终结果的会话）的期望——科室/回答对最后一轮，工具/澄清对全程。
- `tools`：模型应调用的工具名序列（目前为 `rag_search`、`recent_visits`），与**全程合并去重后**的实际工具序列比对。报告同时给“严格顺序命中”和“集合命中”。
- `answer`：核心 30 条的人工标准答案；用 `|` 分隔要点，报告按要点覆盖率做启发式判分。其余用例留空，由可选 judge 评。
- `core`：是否核心用例（人工标准答案 + 报告并排展示）。
- `severity`：`normal` / `urgent`，用于标注急危重症场景。

### 为什么客户端不传历史

历史由服务端按 `sessionId` 回放（全量上下文回放是本功能的一部分）。runner 只发 `sessionId + 当前输入`，这样评测走的是线上同一条链路；如果客户端自带历史，测到的就不是真实服务端行为。

## 指标口径

- **轨迹**：`tool_call` / `tool_result` 事件顺序与次数；失败/预算拒绝也算。
- **路由正确率**（仅 agent on）：工具集合与 `expect.tools` 一致 **且** 澄清判定一致；另有严格顺序命中率、检索命中率。
- **澄清**：**任一轮**出现 `question` 事件 = 澄清（多轮用例前几轮的追问是合法路径）；`expect.clarify` 为期望。
- **回答正确性**：
  - 核心 30 条：默认对人工标准答案做要点覆盖启发式（要点命中 ≥ 2/3 算通过），报告并排展示标准答案与实际回答；
  - 非核心：配置 judge 后逐条打分，未配置则标 `unjudged`（不计入通过率分母）；
  - 配置 judge 时核心用例也走 judge，同时保留人工要点覆盖率。
- **相关性**：`result` 顶层 `dept` 命中 `expect.dept` 记 Top1；`top3` 中任一命中记 Top3；`expect.dept=null` 的用例跳过。
- **Token** 优先取 `meta.promptTokens` 和 `meta.completionTokens` 的正数值。缺失或非正的分项按字符估算（中文 1 字约 1 Token，其他 4 字符约 1 Token，输入另加 600）。有估算项的用例标为 `estimated`，包含此类用例的汇总标为 `estimated/mixed`。
- **延迟**：每轮墙钟，跨用例取 p50/p95（nearest-rank）。
- **降级率**：任一轮 `meta.fallback=true` 的用例占比。
- **解析失败率**：`meta.parseOk=false` 的轮次 / 有 `meta` 的轮次。
- **撞窗口率**：`error` 文案或 HTTP 错误体命中 context/length/token/window/上下文/超长等关键词的用例占比。

### 已知口径限制

- 用例期望的**科室/回答**按**最后一轮**判定；**工具与澄清**按**全程**合并判定（多轮里任一轮调用过的工具、出过的追问都计入）。
- agent off 基线没有工具事件，`tools*/retrieve` 指标记为 `—`。比较 Token 时先核对报告中的来源标记。患者端只汇总 `chat_token_usage` 中的已知用量，缺失时保留未知，不能直接用含估算值的评测报告核对个人资料。
- 核心用例的要点覆盖是启发式，**不替代人工**；报告末尾给出确定性抽样的 20% 人工复核清单。

## 可选 LLM-as-judge

```bash
export EVAL_JUDGE_BASE_URL=https://api.example.com   # 可带或不带 /v1
export EVAL_JUDGE_API_KEY=<key>
export EVAL_JUDGE_MODEL=<model>
node eval/run.mjs --agent on
```

- 走 OpenAI 兼容 `POST /v1/chat/completions`；
- 没有 key 就跳过并标 `unjudged`，**不会让报告失败**；
- `--no-judge` 可强制关闭；
- 密钥不落盘、不打印。

## 报告字段

单文件 HTML，内联 CSS/JS/JSON，无 CDN，可离线打开：

- 顶部汇总卡：路由、澄清、回答、Top1/Top3、token、p50/p95、降级率、撞窗口率、解析失败率、HTTP/SSE/超时；
- 分类表：按首轮/追问/长文本/寒暄/资料/复诊拆分；
- 核心 30 条：人工标准答案与实际回答并排；
- 异常样本：撞窗口、降级、`parseOk=false`、HTTP/SSE 异常、超时、`error` 事件；
- 20% 人工复核清单（固定种子抽样，可复现）；
- 全部用例可展开：每轮输入、回答、SSE 事件序列、工具轨迹、`meta`、`result`、期望 vs 实际、token/延迟；
- 过滤：类别下拉、只看异常、按 id/输入搜索。

## 数据脱敏

用例全部是**虚构症状描述**，不含真实姓名、身份证、手机号、住址、病历号；科室名使用系统常见科室。不要往 `cases.jsonl` 里粘贴真实患者信息或聊天记录。报告只落 `temp/`，不提交。

## 对比报告

`compare.mjs` 读两份 summary，输出并排 HTML 与关键差值（准确率越高越好，token/延迟/异常率越低越好）。基线请用 `--agent off` 标签跑，新链路用 `--agent on`；否则报告里的“工具/检索”指标会一边为空。

## 常见问题

- **登录失败**：确认 `EVAL_BASE_URL` 不带尾斜杠、账号未被封禁；runner 不会打印密码。
- **全部 HTTP 401**：token 过期或账号角色不对；换一个可登录患者账号。
- **全部 SSE 异常**：确认后端返回 `Content-Type: text/event-stream`；Spring 的参数校验失败会返回 `Result` JSON（runner 会把它记为 HTTP 异常）。
- **报告很大**：完整事件序列会全量保留，方便复盘；需要精简可在 `--case`/`--limit` 小范围跑。
- **Windows 路径**：命令里的 `temp/...` 相对仓库根，Git Bash / PowerShell 均可。
