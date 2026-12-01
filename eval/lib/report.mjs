// 自包含 HTML 报告：内联 CSS/JS/JSON，无 CDN，可离线打开。
//
// 输入是 run.mjs 产出的 summary 对象（schema: guide-eval-summary/1）。
// 报告只读 summary，不重新请求后端；所有文本都经 escapeHtml。

export function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

export function pct(ratio) {
  if (ratio == null || Number.isNaN(ratio)) return '—'
  return `${(ratio * 100).toFixed(1)}%`
}

export function fmtNum(n) {
  if (n == null || Number.isNaN(n)) return '—'
  return Number(n).toLocaleString('zh-CN')
}

export function fmtMs(n) {
  if (n == null || Number.isNaN(n)) return '—'
  return `${Math.round(n)} ms`
}

function formatPoints(value) {
  return String(value || '')
    .split('|')
    .map((s) => s.trim())
    .filter(Boolean)
    .map((s) => escapeHtml(s))
    .join('<br>')
}

function badge(ok, yes = '通过', no = '未通过', unknown = '—') {
  if (ok == null) return `<span class="badge muted">${escapeHtml(unknown)}</span>`
  return ok
    ? `<span class="badge ok">${escapeHtml(yes)}</span>`
    : `<span class="badge bad">${escapeHtml(no)}</span>`
}

function eventChip(ev) {
  const t = ev.atMs != null ? ` @${ev.atMs}ms` : ''
  const cls = String(ev.event || 'message').replace(/[^a-z0-9_-]/gi, '')
  return `<span class="ev ev-${cls}">${escapeHtml(ev.event)}${escapeHtml(t)}</span>`
}

function renderEvents(turn) {
  const events = turn.events || []
  if (!events.length) return '<span class="muted">（无事件）</span>'
  return `<div class="events">${events.map(eventChip).join('')}</div>`
}

function renderToolTrace(turn) {
  const calls = turn.toolCalls || []
  const results = new Map((turn.toolResults || []).map((r) => [r.callId, r]))
  if (!calls.length) return '<span class="muted">未调用工具</span>'
  return `<ol class="trace">${calls
    .map((c) => {
      const r = results.get(c.callId)
      const status = r ? (r.ok ? 'ok' : 'error') : 'pending'
      const lat = r && r.latencyMs != null ? ` · ${r.latencyMs}ms` : ''
      return `<li><code>${escapeHtml(c.tool)}</code> <span class="badge ${status === 'ok' ? 'ok' : status === 'error' ? 'bad' : 'muted'}">${status}</span>${escapeHtml(lat)}</li>`
    })
    .join('')}</ol>`
}

function renderTurn(turn, index, total) {
  const input = turn.parts?.length
    ? `${turn.content} <span class="muted">（部位：${escapeHtml(turn.parts.join('、'))}）</span>`
    : turn.content
  const answer = turn.answerText || turn.info?.content || turn.question?.content || ''
  const errors = []
  if (turn.httpError) errors.push(`HTTP：${turn.httpError}`)
  if (turn.sseError) errors.push(`SSE：${turn.sseError}`)
  if (turn.error?.message) errors.push(`error：${turn.error.message}`)
  if (turn.timedOut) errors.push('超时')
  if (turn.windowHit) errors.push('疑似撞窗口')

  return `<div class="turn">
    <div class="turn-head"><b>第 ${index + 1}/${total} 轮</b>
      <span class="muted">${escapeHtml(turn.sessionId || '（未建会话）')} · ${fmtMs(turn.latencyMs)}</span>
      ${errors.length ? `<span class="badge bad">${escapeHtml(errors.join('；'))}</span>` : ''}
    </div>
    <div class="kv"><span>输入</span><div>${escapeHtml(input)}</div></div>
    <div class="kv"><span>回答</span><div class="answer">${answer ? escapeHtml(answer) : '<span class="muted">（无正文）</span>'}</div></div>
    <div class="kv"><span>事件</span><div>${renderEvents(turn)}</div></div>
    <div class="kv"><span>工具</span><div>${renderToolTrace(turn)}</div></div>
    <div class="kv"><span>meta</span><div>${turn.meta ? `<pre>${escapeHtml(JSON.stringify(turn.meta, null, 2))}</pre>` : '<span class="muted">（无 meta，基线下正常）</span>'}</div></div>
    <div class="kv"><span>result</span><div>${turn.result ? `<pre>${escapeHtml(JSON.stringify(turn.result, null, 2))}</pre>` : '<span class="muted">（无结论卡）</span>'}</div></div>
  </div>`
}

function renderCaseBody(c) {
  const turns = (c.turns || []).map((t, i) => renderTurn(t, i, c.turns.length)).join('')
  const expected = c.expect
  return `<div class="case-body">
      <div class="expect">
        <b>期望</b>：检索=${escapeHtml(expected?.retrieve)} · 澄清=${escapeHtml(expected?.clarify)} ·
        工具=${escapeHtml((expected?.tools || []).join(', ') || '无')} · 科室=${escapeHtml(expected?.dept || '无')} ·
        严重度=${escapeHtml(expected?.severity)}
        ${expected?.answer ? `<div class="gold"><b>人工标准答案：</b><br>${formatPoints(expected.answer)}</div>` : ''}
      </div>
      <div class="actual">
        <b>实际</b>：工具=${escapeHtml((c.eval?.tools || []).join(', ') || '无')} ·
        澄清=${escapeHtml(c.eval?.clarify)} · 检索=${escapeHtml(c.eval?.retrieve)} ·
        科室=${escapeHtml(c.eval?.dept || '无')}
        ${c.eval?.relevance?.applicable ? ` · Top1=${badge(c.eval.relevance.top1)} · Top3=${badge(c.eval.relevance.top3)}` : ''}
        ${c.eval?.answer?.reason ? `<div class="muted">判分：${escapeHtml(c.eval.answer.reason)}（${escapeHtml(c.eval.answer.method)}）</div>` : ''}
      </div>
      <div class="tokens-line">token：prompt=${fmtNum(c.eval?.tokens?.prompt)} · completion=${fmtNum(c.eval?.tokens?.completion)} · 来源=${escapeHtml(c.eval?.tokens?.source || '—')}</div>
      ${turns}
    </div>`
}

function renderCaseDetail(c) {
  return `<details class="case" id="case-${escapeHtml(c.id)}" data-case data-id="${escapeHtml(c.id)}" data-category="${escapeHtml(c.category)}" data-anomaly="${c.eval?.anomaly ? '1' : '0'}">
    <summary>
      <span class="cid">${escapeHtml(c.id)}</span>
      <span class="cat">${escapeHtml(c.category)}</span>
      ${c.core ? '<span class="badge core">核心</span>' : ''}
      <span class="summary-q">${escapeHtml((c.turns?.[c.turns.length - 1]?.content || '').slice(0, 60))}</span>
      ${badge(c.eval?.routeOverall, '路由正确', '路由偏差', '路由 n/a')}
      ${badge(c.eval?.answer?.pass, '回答通过', '回答未通过', 'unjudged')}
      ${c.eval?.window ? '<span class="badge bad">撞窗口</span>' : ''}
      ${c.eval?.fallback ? '<span class="badge warn">降级</span>' : ''}
    </summary>
    ${renderCaseBody(c)}
  </details>`
}

function summaryCards(m) {
  const cards = [
    ['用例', `${m.cases} 条 / ${m.turns} 轮`],
    ['路由正确率', pct(m.route?.overallRate)],
    ['澄清一致率', pct(m.route?.clarifyRate)],
    ['回答通过率', `${pct(m.answers?.rate)} <small>${escapeHtml(m.answers?.methodSummary || '')}</small>`],
    ['科室 Top1 / Top3', `${pct(m.relevance?.top1Rate)} / ${pct(m.relevance?.top3Rate)}`],
    ['Token 合计', `${fmtNum(m.tokens?.total)} <small>${escapeHtml(m.tokens?.source || '')}</small>`],
    ['延迟 p50 / p95', `${fmtMs(m.latency?.p50)} / ${fmtMs(m.latency?.p95)}`],
    ['降级率', pct(m.fallback?.caseRate)],
    ['撞窗口率', pct(m.window?.caseRate)],
    ['解析失败率', pct(m.parseFail?.turnRate)],
    ['HTTP/SSE/超时', `${m.errors?.http ?? 0} / ${m.errors?.sse ?? 0} / ${m.errors?.timeout ?? 0}`]
  ]
  return `<div class="cards">${cards
    .map(([k, v]) => `<div class="card"><div class="card-k">${escapeHtml(k)}</div><div class="card-v">${v}</div></div>`)
    .join('')}</div>`
}

function categoryTable(categories = []) {
  const head = `<tr><th>类别</th><th>用例</th><th>路由</th><th>澄清</th><th>回答</th><th>Top1</th><th>Top3</th><th>降级</th><th>撞窗</th><th>平均延迟</th><th>Token</th></tr>`
  const rows = categories
    .map(
      (c) => `<tr><td>${escapeHtml(c.category)}</td><td>${c.cases}</td><td>${pct(c.routeRate)}</td><td>${pct(c.clarifyRate)}</td><td>${pct(c.answerRate)}</td><td>${pct(c.top1Rate)}</td><td>${pct(c.top3Rate)}</td><td>${pct(c.fallbackRate)}</td><td>${pct(c.windowRate)}</td><td>${fmtMs(c.avgLatencyMs)}</td><td>${fmtNum(c.tokens)}</td></tr>`
    )
    .join('')
  return `<table>${head}${rows}</table>`
}

function coreSection(cases = []) {
  const core = cases.filter((c) => c.core)
  if (!core.length) return '<p class="muted">没有核心用例。</p>'
  return core
    .map((c) => {
      const actual = lastAnswer(c)
      return `<div class="core-case" data-case data-id="${escapeHtml(c.id)}" data-category="${escapeHtml(c.category)}" data-anomaly="${c.eval?.anomaly ? '1' : '0'}">
        <div class="core-head"><span class="cid">${escapeHtml(c.id)}</span> <span class="cat">${escapeHtml(c.category)}</span>
          ${badge(c.eval?.answer?.pass, '通过', '未通过', 'unjudged')}
          <span class="muted">${escapeHtml(c.eval?.answer?.method || '')}</span></div>
        <div class="core-q">${escapeHtml((c.turns || []).map((t) => t.content).join(' ／ '))}</div>
        <div class="side">
          <div><div class="side-k">人工标准答案</div><div class="gold">${formatPoints(c.expect?.answer || '')}</div></div>
          <div><div class="side-k">系统实际回答</div><div class="answer">${actual ? escapeHtml(actual) : '<span class="muted">（无正文）</span>'}</div></div>
        </div>
      </div>`
    })
    .join('')
}

function lastAnswer(c) {
  const turns = c.turns || []
  const t = turns[turns.length - 1]
  if (!t) return ''
  return t.answerText || t.info?.content || t.question?.content || ''
}

function anomalySection(anomalies = [], caseById = new Map()) {
  if (!anomalies.length) return '<p class="muted">没有异常样本。</p>'
  const label = {
    window: '撞窗口',
    fallback: '降级',
    parseFail: '解析失败',
    http: 'HTTP 异常',
    sse: 'SSE 异常',
    timeout: '超时',
    error: 'error 事件'
  }
  return anomalies
    .map(
      (a) => `<details class="anomaly" data-case data-id="${escapeHtml(a.id)}" data-category="${escapeHtml(a.category)}" data-anomaly="1">
        <summary class="anomaly-head"><span class="cid">${escapeHtml(a.id)}</span> <span class="cat">${escapeHtml(a.category)}</span>
          ${(a.kinds || []).map((k) => `<span class="badge bad">${escapeHtml(label[k] || k)}</span>`).join('')}
          <span class="muted">${escapeHtml(a.detail || '')}</span>
        </summary>
        ${caseById.has(a.id) ? renderCaseBody(caseById.get(a.id)) : ''}
      </details>`
    )
    .join('')
}

function reviewSection(sample = []) {
  if (!sample.length) return '<p class="muted">没有抽样。</p>'
  return `<table><tr><th>#</th><th>用例</th><th>类别</th><th>核心</th><th>输入</th><th>期望科室</th><th>实际科室</th><th>判分</th></tr>${sample
    .map(
      (s, i) => `<tr><td>${i + 1}</td><td>${escapeHtml(s.id)}</td><td>${escapeHtml(s.category)}</td><td>${s.core ? '是' : ''}</td><td>${escapeHtml((s.input || '').slice(0, 80))}</td><td>${escapeHtml(s.expectedDept || '—')}</td><td>${escapeHtml(s.actualDept || '—')}</td><td>${escapeHtml(s.answerMethod || 'unjudged')}${s.answerPass == null ? '' : s.answerPass ? '/通过' : '/未通过'}</td></tr>`
    )
    .join('')}</table>`
}

function metaLine(meta = {}) {
  const parts = [
    `生成时间：${escapeHtml(meta.ts || '')}`,
    `后端：${escapeHtml(meta.baseUrl || '')}`,
    `agent=${escapeHtml(meta.agent)}`,
    `rules=${escapeHtml(meta.rules)}`,
    `judge=${meta.judge?.enabled ? `on（${escapeHtml(meta.judge.model || '')}）` : 'off'}`,
    `用例：${meta.selectedCount ?? meta.caseCount ?? '—'}`
  ]
  return parts.join(' · ')
}

/**
 * @param {object} summary run.mjs 产出的汇总
 * @returns {string} 完整 HTML
 */
export function renderReport(summary) {
  const m = summary.metrics || {}
  const categories = summary.categories || []
  const cases = summary.cases || []
  const anomalies = summary.anomalies || []
  const sample = summary.reviewSample || []
  const caseById = new Map(cases.map((c) => [c.id, c]))
  const data = JSON.stringify(summary).replace(/</g, '\\u003c')

  const categoryOptions = ['', ...new Set(cases.map((c) => c.category))]
    .map((c) => `<option value="${escapeHtml(c)}">${escapeHtml(c || '全部类别')}</option>`)
    .join('')

  return `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>智能导诊评测报告 ${escapeHtml(summary.meta?.ts || '')}</title>
<style>
:root{--bg:#f6f7f9;--panel:#fff;--ink:#1f2933;--muted:#69707a;--line:#e4e7eb;--brand:#3f5bd9;--ok:#197a4b;--bad:#b42318;--warn:#b25d00}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:14px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif}
header{padding:24px 28px;background:var(--panel);border-bottom:1px solid var(--line)}
h1{margin:0 0 6px;font-size:22px}h2{margin:28px 28px 10px;font-size:17px}
.meta{color:var(--muted);font-size:12px}
.wrap{padding:0 28px 48px}
.cards{display:grid;grid-template-columns:repeat(auto-fill,minmax(170px,1fr));gap:10px;margin:18px 0}
.card{background:var(--panel);border:1px solid var(--line);border-radius:10px;padding:12px 14px}
.card-k{color:var(--muted);font-size:12px}.card-v{font-size:20px;font-weight:650;margin-top:4px}
.card-v small{font-size:11px;font-weight:400;color:var(--muted)}
table{width:100%;border-collapse:collapse;background:var(--panel);border:1px solid var(--line);border-radius:10px;overflow:hidden;margin:0 0 12px}
th,td{padding:8px 10px;border-bottom:1px solid var(--line);text-align:left;vertical-align:top;font-size:13px}
th{background:#f1f3f7;font-weight:650;white-space:nowrap}tr:last-child td{border-bottom:0}
.badge{display:inline-block;border-radius:999px;padding:1px 8px;font-size:11px;line-height:18px;white-space:nowrap}
.badge.ok{background:#e7f5ee;color:var(--ok)}.badge.bad{background:#fdecea;color:var(--bad)}
.badge.warn{background:#fff4e5;color:var(--warn)}.badge.muted{background:#eef0f3;color:var(--muted)}
.badge.core{background:#e8ecff;color:var(--brand)}
details.case,.core-case,.anomaly{background:var(--panel);border:1px solid var(--line);border-radius:10px;margin-bottom:10px;padding:10px 14px}
details.case summary{cursor:pointer;display:flex;flex-wrap:wrap;gap:8px;align-items:center;list-style:none}
details.case summary::-webkit-details-marker{display:none}
.cid{font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-weight:700}
.cat{color:var(--muted);font-size:12px}.summary-q{color:var(--muted);flex:1;min-width:160px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.case-body{margin-top:10px;border-top:1px dashed var(--line);padding-top:10px}
.turn{border-top:1px dashed var(--line);padding:10px 0}.turn:first-of-type{border-top:0}
.turn-head{display:flex;gap:10px;align-items:center;margin-bottom:6px}
.kv{display:grid;grid-template-columns:64px 1fr;gap:8px;margin:4px 0}
.kv>span{color:var(--muted);font-size:12px;padding-top:1px}
.answer{white-space:pre-wrap;word-break:break-word}
.gold{white-space:pre-wrap;background:#f7f9ff;border-left:3px solid var(--brand);padding:6px 10px;border-radius:4px}
pre{margin:0;white-space:pre-wrap;word-break:break-word;font-size:12px;background:#f7f8fa;border-radius:6px;padding:8px}
.events{display:flex;flex-wrap:wrap;gap:4px}
.ev{font:11px/18px ui-monospace,Consolas,monospace;background:#eef0f3;border-radius:4px;padding:0 6px}
.ev-tool_call,.ev-tool_result{background:#e8ecff;color:var(--brand)}.ev-error{background:#fdecea;color:var(--bad)}
.ev-meta{background:#fff4e5;color:var(--warn)}.ev-done{background:#e7f5ee;color:var(--ok)}
.trace{margin:0;padding-left:20px}.trace code{font-family:ui-monospace,Consolas,monospace}
.expect,.actual{margin:6px 0}.tokens-line{color:var(--muted);font-size:12px;margin:6px 0}
.core-head{display:flex;gap:10px;align-items:center;margin-bottom:6px}.core-q{color:var(--muted);margin-bottom:8px}
.side{display:grid;grid-template-columns:1fr 1fr;gap:12px}
.side-k{color:var(--muted);font-size:12px;margin-bottom:4px}
details.anomaly summary{cursor:pointer;list-style:none}details.anomaly summary::-webkit-details-marker{display:none}
.anomaly-head{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.filters{display:flex;gap:10px;align-items:center;margin:0 0 12px}
.filters select,.filters input{padding:6px 9px;border:1px solid var(--line);border-radius:8px;background:#fff;font:inherit}
.muted{color:var(--muted)}code{font-family:ui-monospace,Consolas,monospace}
@media(max-width:760px){.side{grid-template-columns:1fr}.wrap,header{padding-left:14px;padding-right:14px}h2{margin-left:14px;margin-right:14px}}
</style>
</head>
<body>
<header>
  <h1>智能导诊评测报告</h1>
  <div class="meta">${metaLine(summary.meta)}</div>
</header>
<div class="wrap">
  ${summaryCards(m)}
  <h2>分类指标</h2>
  ${categoryTable(categories)}
  <h2>核心 30 条：人工标准答案 vs 实际回答</h2>
  ${coreSection(cases)}
  <h2>异常样本（撞窗口 / 降级 / 解析失败 / HTTP·SSE 异常）</h2>
  ${anomalySection(anomalies, caseById)}
  <h2>20% 人工复核清单（确定性抽样）</h2>
  ${reviewSection(sample)}
  <h2>全部用例（可展开）</h2>
  <div class="filters">
    <select id="f-cat">${categoryOptions}</select>
    <label><input type="checkbox" id="f-anom"> 只看异常</label>
    <input id="f-q" placeholder="按 id 或输入搜索">
    <span class="muted" id="f-count"></span>
  </div>
  ${cases.map(renderCaseDetail).join('')}
</div>
<script type="application/json" id="eval-data">${data}</script>
<script>
(function(){
  var cat=document.getElementById('f-cat'),anom=document.getElementById('f-anom'),
      q=document.getElementById('f-q'),count=document.getElementById('f-count');
  function apply(){
    var c=cat.value,a=anom.checked,t=q.value.trim().toLowerCase(),seen={};
    document.querySelectorAll('[data-case]').forEach(function(el){
      var ok=(!c||el.dataset.category===c)&&(!a||el.dataset.anomaly==='1')&&(!t||(el.dataset.id+' '+el.textContent).toLowerCase().indexOf(t)>=0);
      el.style.display=ok?'':'none'; if(ok)seen[el.dataset.id]=1;
    });
    count.textContent=Object.keys(seen).length+' 条';
  }
  cat.addEventListener('change',apply);anom.addEventListener('change',apply);q.addEventListener('input',apply);apply();
})();
</script>
</body>
</html>`
}
