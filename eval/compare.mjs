#!/usr/bin/env node
// 基线 vs 新链路对比：读两份 run.mjs 产出的 summary JSON，输出自包含 HTML 与关键差值。
//
// 典型用法：
//   # 基线：后端以 --agent.enabled=false 启动后跑
//   node eval/run.mjs --agent off --rules on --out temp/eval-summary-baseline.json
//   # 新链路：后端默认 agent.enabled=true 时跑
//   node eval/run.mjs --agent on --rules on --out temp/eval-summary-agent.json
//   node eval/compare.mjs temp/eval-summary-baseline.json temp/eval-summary-agent.json
//
// 退出码：0 成功 / 1 参数或读取失败。

import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { escapeHtml, pct, fmtNum, fmtMs } from './lib/report.mjs'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = resolve(HERE, '..')

function timestamp(d = new Date()) {
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}`
}

function usage() {
  return `用法：node eval/compare.mjs <baseline.json> <new.json> [--out temp/eval-compare-ts.html]`
}

function parseArgs(argv) {
  const positional = []
  let out = null
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--out') {
      out = argv[++i]
      if (!out) throw new Error('--out 缺少参数')
    } else if (argv[i] === '--help' || argv[i] === '-h') {
      return { help: true }
    } else {
      positional.push(argv[i])
    }
  }
  if (positional.length !== 2) throw new Error('需要两个 summary JSON')
  return { baseline: positional[0], next: positional[1], out }
}

function readSummary(file) {
  const body = JSON.parse(readFileSync(file, 'utf8'))
  if (!body || !body.metrics) throw new Error(`${file} 不是有效 summary（缺少 metrics）`)
  return body
}

const get = (obj, path) => path.split('.').reduce((o, k) => (o == null ? null : o[k]), obj)

function valueText(value, kind) {
  if (value == null) return '—'
  if (kind === 'pct') return pct(value)
  if (kind === 'ms') return fmtMs(value)
  if (kind === 'num') return fmtNum(value)
  return String(value)
}

function deltaText(base, next, kind) {
  if (base == null || next == null) return '—'
  const d = next - base
  if (kind === 'pct') return `${d >= 0 ? '+' : ''}${(d * 100).toFixed(1)} pt`
  if (kind === 'ms') return `${d >= 0 ? '+' : ''}${Math.round(d)} ms`
  if (kind === 'num') return `${d >= 0 ? '+' : ''}${fmtNum(d)}`
  return `${d >= 0 ? '+' : ''}${d}`
}

function deltaClass(base, next, kind, lowerIsBetter) {
  if (base == null || next == null) return 'flat'
  const d = next - base
  if (Math.abs(d) < 1e-9) return 'flat'
  const better = lowerIsBetter ? d < 0 : d > 0
  return better ? 'good' : 'bad'
}

const ROWS = [
  { label: '用例数', path: 'metrics.cases', kind: 'num' },
  { label: '轮数', path: 'metrics.turns', kind: 'num' },
  { label: '路由正确率', path: 'metrics.route.overallRate', kind: 'pct' },
  { label: '工具集合命中率', path: 'metrics.route.toolsSetRate', kind: 'pct' },
  { label: '澄清一致率', path: 'metrics.route.clarifyRate', kind: 'pct' },
  { label: '回答通过率', path: 'metrics.answers.rate', kind: 'pct' },
  { label: '科室 Top1 命中率', path: 'metrics.relevance.top1Rate', kind: 'pct' },
  { label: '科室 Top3 命中率', path: 'metrics.relevance.top3Rate', kind: 'pct' },
  { label: 'Token 合计', path: 'metrics.tokens.total', kind: 'num', lowerIsBetter: true },
  { label: 'Prompt Token', path: 'metrics.tokens.prompt', kind: 'num', lowerIsBetter: true },
  { label: 'Completion Token', path: 'metrics.tokens.completion', kind: 'num', lowerIsBetter: true },
  { label: '延迟 p50', path: 'metrics.latency.p50', kind: 'ms', lowerIsBetter: true },
  { label: '延迟 p95', path: 'metrics.latency.p95', kind: 'ms', lowerIsBetter: true },
  { label: '降级率', path: 'metrics.fallback.caseRate', kind: 'pct', lowerIsBetter: true },
  { label: '撞窗口率', path: 'metrics.window.rate', kind: 'pct', lowerIsBetter: true },
  { label: '解析失败率', path: 'metrics.parseFail.turnRate', kind: 'pct', lowerIsBetter: true },
  { label: 'HTTP 异常轮次', path: 'metrics.errors.http', kind: 'num', lowerIsBetter: true },
  { label: 'SSE 异常轮次', path: 'metrics.errors.sse', kind: 'num', lowerIsBetter: true },
  { label: '超时轮次', path: 'metrics.errors.timeout', kind: 'num', lowerIsBetter: true }
]

function titleOf(summary, fallback) {
  const m = summary.meta || {}
  return `${m.agent === 'off' ? '基线（agent off）' : '新链路（agent on）'} · ${m.ts || ''} · ${fallback}`
}

function renderComparison(baseline, next) {
  const baselineTitle = titleOf(baseline, 'baseline')
  const nextTitle = titleOf(next, 'new')

  const rows = ROWS.map((row) => {
    const b = get(baseline, row.path)
    const n = get(next, row.path)
    const cls = deltaClass(b, n, row.kind, Boolean(row.lowerIsBetter))
    return `<tr>
      <td>${escapeHtml(row.label)}</td>
      <td class="num">${escapeHtml(valueText(b, row.kind))}</td>
      <td class="num">${escapeHtml(valueText(n, row.kind))}</td>
      <td class="num ${cls}">${escapeHtml(deltaText(b, n, row.kind))}</td>
    </tr>`
  }).join('')

  const cats = [...new Set([...(baseline.categories || []), ...(next.categories || [])].map((c) => c.category))]
  const catRows = cats
    .map((cat) => {
      const b = (baseline.categories || []).find((c) => c.category === cat) || {}
      const n = (next.categories || []).find((c) => c.category === cat) || {}
      const cell = (field, kind) => {
        const bv = b[field] ?? null
        const nv = n[field] ?? null
        const cls = deltaClass(bv, nv, kind, ['avgLatencyMs', 'tokens', 'fallbackRate', 'windowRate'].includes(field))
        return `<td class="num">${escapeHtml(valueText(bv, kind))}</td><td class="num">${escapeHtml(valueText(nv, kind))}</td><td class="num ${cls}">${escapeHtml(deltaText(bv, nv, kind))}</td>`
      }
      return `<tr>
        <td>${escapeHtml(cat)}</td>
        <td class="num">${escapeHtml(String(b.cases ?? '—'))}</td>
        ${cell('routeRate', 'pct')}
        ${cell('clarifyRate', 'pct')}
        ${cell('answerRate', 'pct')}
        ${cell('top1Rate', 'pct')}
        ${cell('avgLatencyMs', 'ms')}
        ${cell('tokens', 'num')}
        ${cell('fallbackRate', 'pct')}
      </tr>`
    })
    .join('')

  const meta = (s) => `<div class="muted">agent=${escapeHtml(s.meta?.agent)} · rules=${escapeHtml(s.meta?.rules)} · judge=${s.meta?.judge?.enabled ? 'on' : 'off'} · 用例 ${escapeHtml(String(s.meta?.selectedCount ?? s.metrics?.cases ?? '—'))}</div>`

  return `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>评测对比 ${escapeHtml(next.meta?.ts || '')}</title>
<style>
:root{--bg:#f6f7f9;--panel:#fff;--ink:#1f2933;--muted:#69707a;--line:#e4e7eb;--good:#197a4b;--bad:#b42318}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:14px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif}
header{padding:24px 28px;background:var(--panel);border-bottom:1px solid var(--line)}
h1{margin:0 0 10px;font-size:22px}h2{margin:28px 28px 10px;font-size:17px}
.wrap{padding:0 28px 48px}.muted{color:var(--muted)}
.legend{display:flex;gap:20px;margin-top:8px;flex-wrap:wrap}
table{width:100%;border-collapse:collapse;background:var(--panel);border:1px solid var(--line);border-radius:10px;overflow:hidden}
th,td{padding:8px 10px;border-bottom:1px solid var(--line);text-align:left;font-size:13px}
th{background:#f1f3f7;font-weight:650}.num{text-align:right;font-variant-numeric:tabular-nums}
.good{color:var(--good);font-weight:650}.bad{color:var(--bad);font-weight:650}.flat{color:var(--muted)}
tr:last-child td{border-bottom:0}
@media(max-width:760px){.wrap,header{padding-left:14px;padding-right:14px}h2{margin-left:14px;margin-right:14px}}
</style>
</head>
<body>
<header>
  <h1>评测对比：基线 vs 新链路</h1>
  <div class="legend">
    <div><b>基线</b>${meta(baseline)}</div>
    <div><b>新链路</b>${meta(next)}</div>
  </div>
  <div class="muted">差值列：准确率类越高越好，Token/延迟/异常率越低越好；绿色 = 改善，红色 = 变差。</div>
</header>
<div class="wrap">
  <h2>关键指标</h2>
  <table>
    <tr><th>指标</th><th class="num">${escapeHtml(baselineTitle)}</th><th class="num">${escapeHtml(nextTitle)}</th><th class="num">差值</th></tr>
    ${rows}
  </table>
  <h2>分类对比</h2>
  <table>
    <tr><th rowspan="2">类别</th><th rowspan="2" class="num">用例</th><th colspan="3" class="num">路由</th><th colspan="3" class="num">澄清</th><th colspan="3" class="num">回答</th><th colspan="3" class="num">Top1</th><th colspan="3" class="num">平均延迟</th><th colspan="3" class="num">Token</th><th colspan="3" class="num">降级率</th></tr>
    <tr><th class="num">基线</th><th class="num">新</th><th class="num">差值</th><th class="num">基线</th><th class="num">新</th><th class="num">差值</th><th class="num">基线</th><th class="num">新</th><th class="num">差值</th><th class="num">基线</th><th class="num">新</th><th class="num">差值</th><th class="num">基线</th><th class="num">新</th><th class="num">差值</th><th class="num">基线</th><th class="num">新</th><th class="num">差值</th><th class="num">基线</th><th class="num">新</th><th class="num">差值</th></tr>
    ${catRows}
  </table>
  <p class="muted">工具/检索类指标只在 agent=on 的 summary 里有值；agent=off 基线的对应单元格为「—」。</p>
</div>
</body>
</html>`
}

function main() {
  let args
  try {
    args = parseArgs(process.argv.slice(2))
  } catch (e) {
    console.error(e.message)
    console.error(usage())
    process.exitCode = 1
    return
  }
  if (args.help) {
    console.log(usage())
    return
  }
  let baseline
  let next
  try {
    baseline = readSummary(args.baseline)
    next = readSummary(args.next)
  } catch (e) {
    console.error(`读取 summary 失败：${e.message}`)
    process.exitCode = 1
    return
  }

  const out = args.out || join(REPO_ROOT, 'temp', `eval-compare-${timestamp()}.html`)
  mkdirSync(dirname(resolve(out)), { recursive: true })
  writeFileSync(out, renderComparison(baseline, next), 'utf8')

  console.log('关键差值：')
  for (const row of ROWS) {
    const b = get(baseline, row.path)
    const n = get(next, row.path)
    console.log(`  ${row.label}: ${valueText(b, row.kind)} → ${valueText(n, row.kind)} (${deltaText(b, n, row.kind)})`)
  }
  console.log(`\n对比报告：${out}`)
}

main()
