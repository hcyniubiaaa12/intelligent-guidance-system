#!/usr/bin/env node
// 智能导诊评测 runner：真实 HTTP + SSE，不直接调后端模块。
//
// 用法见 eval/README.md。核心约束：
// - 凭据只从 EVAL_BASE_URL / EVAL_USER / EVAL_PASS 读，不写进仓库、不打印密码。
// - 客户端只传 sessionId + 当前输入（及可选的 parts），历史由服务端按会话回放。
// - 报告只写 temp/（已 gitignore）。
//
// 退出码：0 成功 / 1 参数、用例或运行失败。

import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { readSse, parsePayload } from './lib/sse.mjs'
import { renderReport } from './lib/report.mjs'
import { judgeConfigFromEnv, judgeAnswer } from './lib/judge.mjs'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = resolve(HERE, '..')
const CASES_PATH = join(HERE, 'cases', 'cases.jsonl')
const CATEGORIES = ['首轮', '追问', '长文本', '寒暄', '资料', '复诊']
const EXPECTED_COUNTS = { 首轮: 20, 追问: 20, 长文本: 15, 寒暄: 10, 资料: 15, 复诊: 20 }

// ---------- CLI ----------

function usage() {
  return `用法：
  node eval/run.mjs --dry-run
  node eval/run.mjs [--case c001[,c002]] [--limit N] [--out temp/eval-summary-ts.json]
                    [--agent on|off] [--rules on|off] [--timeout 120000] [--no-judge]

环境变量（真实运行）：
  EVAL_BASE_URL   后端地址，如 http://localhost:8080
  EVAL_USER       测试账号用户名
  EVAL_PASS       测试账号密码（不打印、不入库）
可选 judge：
  EVAL_JUDGE_BASE_URL / EVAL_JUDGE_API_KEY / EVAL_JUDGE_MODEL
`
}

function parseArgs(argv) {
  const opts = {
    dryRun: false,
    cases: [],
    limit: null,
    out: null,
    agent: 'on',
    rules: 'on',
    timeoutMs: 120_000,
    noJudge: false,
    help: false
  }
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i]
    const next = () => {
      const v = argv[++i]
      if (v == null) throw new Error(`${a} 缺少参数`)
      return v
    }
    switch (a) {
      case '--dry-run':
        opts.dryRun = true
        break
      case '--case':
        opts.cases.push(...next().split(',').map((s) => s.trim()).filter(Boolean))
        break
      case '--limit':
        opts.limit = Number(next())
        if (!Number.isInteger(opts.limit) || opts.limit < 1) throw new Error('--limit 需要正整数')
        break
      case '--out':
        opts.out = next()
        break
      case '--agent':
        opts.agent = next()
        break
      case '--rules':
        opts.rules = next()
        break
      case '--timeout':
        opts.timeoutMs = Number(next())
        if (!Number.isFinite(opts.timeoutMs) || opts.timeoutMs <= 0) throw new Error('--timeout 需要正数毫秒')
        break
      case '--no-judge':
        opts.noJudge = true
        break
      case '--help':
      case '-h':
        opts.help = true
        break
      default:
        throw new Error(`未知参数：${a}`)
    }
  }
  if (!['on', 'off'].includes(opts.agent)) throw new Error('--agent 只能是 on/off')
  if (!['on', 'off'].includes(opts.rules)) throw new Error('--rules 只能是 on/off')
  return opts
}

// ---------- 用例 ----------

function loadCases() {
  const text = readFileSync(CASES_PATH, 'utf8')
  const cases = []
  text.split(/\r?\n/).forEach((line, i) => {
    if (!line.trim()) return
    try {
      cases.push(JSON.parse(line))
    } catch (e) {
      throw new Error(`用例第 ${i + 1} 行不是合法 JSON：${e.message}`)
    }
  })
  return cases
}

function turnText(turn) {
  if (typeof turn === 'string') return turn
  if (turn && typeof turn === 'object') return turn.content
  return ''
}

function validateCases(cases) {
  const errors = []
  const ids = new Set()
  const counts = Object.fromEntries(CATEGORIES.map((c) => [c, 0]))
  let core = 0
  let multi = 0
  let urgent = 0

  cases.forEach((c, idx) => {
    const at = `第 ${idx + 1} 条${c?.id ? `（${c.id}）` : ''}`
    if (!c || typeof c !== 'object') return errors.push(`${at}不是对象`)
    if (typeof c.id !== 'string' || !/^c\d{3}$/.test(c.id)) errors.push(`${at} id 需形如 c001`)
    else if (ids.has(c.id)) errors.push(`${at} id 重复`)
    else ids.add(c.id)
    if (!CATEGORIES.includes(c.category)) errors.push(`${at} 类别非法：${c.category}`)
    else counts[c.category]++
    if (!Array.isArray(c.turns) || c.turns.length === 0) errors.push(`${at} turns 需为非空数组`)
    else {
      c.turns.forEach((t, ti) => {
        const content = turnText(t)
        if (typeof content !== 'string' || !content.trim()) errors.push(`${at} 第 ${ti + 1} 轮输入为空`)
      })
      if (c.turns.length >= 2) multi++
    }
    if (!c.expect || typeof c.expect !== 'object') errors.push(`${at} 缺少 expect`)
    else {
      if (typeof c.expect.retrieve !== 'boolean') errors.push(`${at} expect.retrieve 需为布尔`)
      if (typeof c.expect.clarify !== 'boolean') errors.push(`${at} expect.clarify 需为布尔`)
      if (!Array.isArray(c.expect.tools) || c.expect.tools.some((t) => typeof t !== 'string')) {
        errors.push(`${at} expect.tools 需为字符串数组`)
      }
      if (!(c.expect.dept == null || typeof c.expect.dept === 'string')) errors.push(`${at} expect.dept 需为字符串或 null`)
      if (typeof c.expect.answer !== 'string') errors.push(`${at} expect.answer 需为字符串`)
      if (!['normal', 'urgent'].includes(c.expect.severity)) errors.push(`${at} expect.severity 非法`)
      else if (c.expect.severity === 'urgent') urgent++
    }
    if (typeof c.core !== 'boolean') errors.push(`${at} core 需为布尔`)
    if (c.core) {
      core++
      if (!c.expect?.answer?.trim()) errors.push(`${at} 核心用例缺少人工标准答案`)
    }
  })

  if (cases.length !== 100) errors.push(`用例总数应为 100，实际 ${cases.length}`)
  if (core !== 30) errors.push(`核心用例应为 30，实际 ${core}`)
  if (multi < 10) errors.push(`多轮用例应不少于 10，实际 ${multi}`)
  for (const cat of CATEGORIES) {
    if (counts[cat] !== EXPECTED_COUNTS[cat]) {
      errors.push(`类别「${cat}」应为 ${EXPECTED_COUNTS[cat]} 条，实际 ${counts[cat]}`)
    }
  }
  return { errors, counts, core, multi, urgent }
}

function dryRun(cases) {
  const { errors, counts, core, multi, urgent } = validateCases(cases)
  console.log(`用例文件：${CASES_PATH}`)
  console.log(`总数 ${cases.length} | 核心 ${core} | 多轮 ${multi} | 急危重症 ${urgent}`)
  console.log('类别分布：')
  for (const cat of CATEGORIES) console.log(`  ${cat}\t${counts[cat]}`)
  if (errors.length) {
    console.error('\n校验失败：')
    for (const e of errors) console.error(`  - ${e}`)
    process.exitCode = 1
    return false
  }
  console.log('\n校验通过（未发送任何请求）。')
  return true
}

// ---------- HTTP / SSE ----------

function httpErrorMessage(status, text) {
  let msg = ''
  try {
    const body = JSON.parse(text)
    msg = body?.message || body?.error || ''
  } catch {
    msg = (text || '').slice(0, 300)
  }
  return `HTTP ${status}${msg ? `：${msg}` : ''}`
}

const WINDOW_RE =
  /(context[_ ]?length|context window|maximum context|max(?:imum)? tokens?|token (?:limit|exceeded)|too (?:long|many tokens)|窗口|上下文.{0,8}(超|过长)|长度.{0,6}(超|过长)|超过.{0,10}(上限|限制|长度))/i

function isWindowMessage(text) {
  return typeof text === 'string' && WINDOW_RE.test(text)
}

async function login(baseUrl, username, password) {
  let res
  try {
    res = await fetch(`${baseUrl}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify({ username, password })
    })
  } catch (e) {
    throw new Error(`无法连接后端 ${baseUrl}：${e?.message || e}`)
  }
  const text = await res.text().catch(() => '')
  let body = null
  try {
    body = JSON.parse(text)
  } catch {
    // 非 JSON 响应走下面的状态码
  }
  if (!res.ok) throw new Error(`登录失败：${httpErrorMessage(res.status, text)}`)
  if (body && typeof body.code === 'number' && body.code !== 200) {
    throw new Error(`登录失败：${body.message || body.code}`)
  }
  const token = body?.data?.token || body?.token
  if (!token || typeof token !== 'string') throw new Error('登录响应缺少 token')
  return token
}

async function runTurn({ baseUrl, token, sessionId, turn, timeoutMs }) {
  const content = turnText(turn)
  const parts = turn && typeof turn === 'object' && Array.isArray(turn.parts) ? turn.parts : null
  const startedAt = Date.now()
  const record = {
    content,
    parts,
    startedAt,
    latencyMs: 0,
    sessionId,
    events: [],
    answerText: '',
    question: null,
    info: null,
    result: null,
    notices: [],
    statuses: [],
    toolCalls: [],
    toolResults: [],
    meta: null,
    done: null,
    error: null,
    httpError: null,
    sseError: null,
    timedOut: false,
    windowHit: false
  }

  const controller = new AbortController()
  let timedOut = false
  const timer = setTimeout(() => {
    timedOut = true
    controller.abort()
  }, timeoutMs)

  const body = { content }
  if (sessionId) body.sessionId = sessionId
  if (parts && parts.length) body.parts = parts

  try {
    let res
    try {
      res = await fetch(`${baseUrl}/api/chat/message`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'text/event-stream, application/json',
          Authorization: `Bearer ${token}`
        },
        body: JSON.stringify(body),
        signal: controller.signal
      })
    } catch (e) {
      if (timedOut) {
        record.timedOut = true
        record.sseError = `超时（>${timeoutMs} ms）`
      } else {
        record.sseError = `请求失败：${e?.message || e}`
      }
      return record
    }

    const contentType = res.headers.get('content-type') || ''
    if (!res.ok || !contentType.includes('text/event-stream')) {
      const text = await res.text().catch(() => '')
      record.httpError = httpErrorMessage(res.status, text)
      if (isWindowMessage(text)) record.windowHit = true
      return record
    }
    if (!res.body) {
      record.sseError = '响应没有 body'
      return record
    }

    try {
      for await (const ev of readSse(res.body)) {
        const atMs = Date.now() - startedAt
        const isDoneMarker = ev.data === '[DONE]'
        record.events.push({
          event: ev.event,
          atMs,
          data: isDoneMarker ? '[DONE]' : parsePayload(ev.data)
        })
        if (isDoneMarker) break
        const payload = parsePayload(ev.data)
        switch (ev.event) {
          case 'session':
            if (payload?.sessionId) record.sessionId = payload.sessionId
            break
          case 'delta':
            if (typeof payload?.text === 'string') record.answerText += payload.text
            break
          case 'question':
            record.question = payload
            break
          case 'info':
            record.info = payload
            break
          case 'result':
            record.result = payload
            break
          case 'notice':
            record.notices.push(payload)
            break
          case 'status':
            record.statuses.push(payload)
            break
          case 'tool_call':
            record.toolCalls.push({ callId: payload?.callId, tool: payload?.tool, atMs })
            break
          case 'tool_result':
            record.toolResults.push({
              callId: payload?.callId,
              tool: payload?.tool,
              ok: payload?.ok === true,
              latencyMs: payload?.latencyMs
            })
            break
          case 'meta':
            record.meta = payload
            break
          case 'error':
            record.error = payload
            if (isWindowMessage(payload?.message)) record.windowHit = true
            break
          case 'done':
            record.done = payload
            break
          default:
            // 未知事件保留在 events 里，不影响主流程
            break
        }
        if (ev.event === 'done') break
      }
    } catch (e) {
      if (timedOut) {
        record.timedOut = true
        record.sseError = `超时（>${timeoutMs} ms）`
      } else {
        record.sseError = `读取流失败：${e?.message || e}`
      }
    }
  } finally {
    clearTimeout(timer)
    record.latencyMs = Date.now() - startedAt
    record.timedOut = record.timedOut || timedOut
    if (record.answerText === '' && record.info?.content) record.answerText = record.info.content
    if (record.answerText === '' && record.question?.content) record.answerText = record.question.content
    if (!record.httpError && !record.sseError && !record.error && !record.done) {
      record.sseError = '连接中断（未收到 done/error）'
    }
  }
  return record
}

// ---------- 指标 ----------

function estimateTokens(text) {
  if (!text) return 0
  let cjk = 0
  let other = 0
  for (const ch of String(text)) {
    if (/[㐀-䶿一-鿿]/.test(ch)) cjk++
    else other++
  }
  return Math.ceil(cjk + other / 4)
}

function turnTokens(turn, historyText, content) {
  const m = turn.meta
  const prompt = Number.isFinite(m?.promptTokens) && m.promptTokens > 0 ? m.promptTokens : null
  const completion =
    Number.isFinite(m?.completionTokens) && m.completionTokens > 0 ? m.completionTokens : null
  const source = prompt != null && completion != null ? 'meta' : 'estimated'
  return {
    prompt: prompt ?? 600 + estimateTokens(historyText + content),
    completion: completion ?? estimateTokens(turn.answerText),
    source
  }
}

function normalizeDept(value) {
  return String(value || '')
    .replace(/[\s·\-—_]/g, '')
    .toLowerCase()
}

function deptMatch(actual, expected) {
  const a = normalizeDept(actual)
  const e = normalizeDept(expected)
  if (!a || !e) return false
  return a === e || a.includes(e) || e.includes(a)
}

function sameArray(a, b) {
  if (a.length !== b.length) return false
  return a.every((x, i) => x === b[i])
}

function sameSet(a, b) {
  const sa = [...new Set(a)].sort()
  const sb = [...new Set(b)].sort()
  return sameArray(sa, sb)
}

function normalizeText(value) {
  return String(value || '')
    .replace(/[\s，。；、！？,.!?;:：（）()【】[\]"'“”‘’]/g, '')
    .toLowerCase()
}

function goldEvaluate(expectedAnswer, actualAnswer) {
  const points = String(expectedAnswer)
    .split('|')
    .map((s) => s.trim())
    .filter(Boolean)
  const actual = normalizeText(actualAnswer)
  let hits = 0
  for (const point of points) {
    const p = normalizeText(point)
    if (!p) continue
    if (actual.includes(p)) {
      hits++
      continue
    }
    let hit = 0
    let total = 0
    for (let i = 0; i < p.length - 1; i++) {
      total++
      if (actual.includes(p.slice(i, i + 2))) hit++
    }
    if (total === 0 ? actual.includes(p) : hit / total >= 0.5) hits++
  }
  const coverage = points.length ? hits / points.length : 0
  return { hits, total: points.length, coverage, pass: coverage >= 0.66 }
}

function percentile(sorted, p) {
  if (!sorted.length) return null
  const rank = Math.ceil((p / 100) * sorted.length) - 1
  return sorted[Math.max(0, Math.min(sorted.length - 1, rank))]
}

function evaluateCase(item, turns, agentMode) {
  const final = turns[turns.length - 1] || {}
  // 路由口径看**全程**：多轮用例里模型在前几轮合法调用的工具也算数——
  // 只看末轮会把"第 1 轮检索、第 2 轮直接回答"的用例误判成没检索。
  // 工具按出现顺序去重合并；澄清 = 任一轮出过 question（末轮 result/回答为准时前轮的追问是合法路径）。
  const tools = [...new Set(turns.flatMap((t) => (t.toolCalls || []).map((c) => c.tool)).filter(Boolean))]
  const clarify = turns.some((t) => Boolean(t.question))
  const retrieve = tools.includes('rag_search')
  const result = final.result
  const actualDept = result?.dept || null
  const top3 = Array.isArray(result?.top3) ? result.top3.map((x) => x?.name).filter(Boolean) : []
  const answerText = final.answerText || ''

  const expected = item.expect
  const toolsExact = sameArray(tools, expected.tools)
  const toolsSet = sameSet(tools, expected.tools)
  const clarifyMatch = clarify === expected.clarify
  const retrieveMatch = agentMode ? retrieve === expected.retrieve : null

  let relevance = { applicable: false, top1: null, top3: null, expectedDept: expected.dept || null }
  if (expected.dept) {
    relevance.applicable = true
    relevance.top1 = deptMatch(actualDept, expected.dept)
    relevance.top3 = relevance.top1 || top3.some((n) => deptMatch(n, expected.dept))
  }

  const fallback = turns.some((t) => t.meta?.fallback === true)
  const parseFail = turns.some((t) => t.meta && t.meta.parseOk === false)
  const window = turns.some((t) => t.windowHit)
  const http = turns.some((t) => t.httpError)
  const sse = turns.some((t) => t.sseError)
  const timeout = turns.some((t) => t.timedOut)
  const errorEvent = turns.some((t) => t.error)

  const tokens = turns.reduce(
    (acc, t) => {
      acc.prompt += t.token?.prompt || 0
      acc.completion += t.token?.completion || 0
      if (t.token?.source !== 'meta') acc.estimated = true
      return acc
    },
    { prompt: 0, completion: 0, estimated: false }
  )

  return {
    tools,
    toolsExact,
    toolsSet,
    clarify,
    clarifyMatch,
    retrieve,
    retrieveMatch,
    routeApplicable: agentMode,
    routeOverall: agentMode ? toolsSet && clarifyMatch : clarifyMatch,
    dept: actualDept,
    top3,
    hasResult: Boolean(result),
    answerText,
    relevance,
    fallback,
    parseFail,
    window,
    http,
    sse,
    timeout,
    errorEvent,
    anomaly: fallback || parseFail || window || http || sse || timeout || errorEvent,
    tokens: { prompt: tokens.prompt, completion: tokens.completion, source: tokens.estimated ? 'estimated' : 'meta' }
  }
}

function deterministicSample(results, ratio = 0.2) {
  const n = Math.max(1, Math.ceil(results.length * ratio))
  let seed = 20261201
  const rand = () => {
    seed = (seed * 1664525 + 1013904223) >>> 0
    return seed / 2 ** 32
  }
  const arr = [...results].sort((a, b) => a.item.id.localeCompare(b.item.id))
  for (let i = arr.length - 1; i > 0; i--) {
    const j = Math.floor(rand() * (i + 1))
    ;[arr[i], arr[j]] = [arr[j], arr[i]]
  }
  return arr.slice(0, n).sort((a, b) => a.item.id.localeCompare(b.item.id))
}

function rate(n, d) {
  return d > 0 ? n / d : null
}

function aggregate(results, agentMode) {
  const cases = results.length
  const allTurns = results.flatMap((r) => r.turns)
  const latencies = allTurns.map((t) => t.latencyMs).filter((n) => Number.isFinite(n)).sort((a, b) => a - b)

  const toolsExact = results.filter((r) => r.eval.toolsExact).length
  const toolsSet = results.filter((r) => r.eval.toolsSet).length
  const clarify = results.filter((r) => r.eval.clarifyMatch).length
  const retrieve = results.filter((r) => r.eval.retrieveMatch === true).length
  const routeOverall = results.filter((r) => r.eval.routeOverall).length

  const answerEval = results.filter((r) => r.eval.answer && r.eval.answer.pass != null)
  const answerPass = answerEval.filter((r) => r.eval.answer.pass).length
  const methodCounts = results.reduce(
    (acc, r) => {
      const method = r.eval.answer?.method || 'unjudged'
      acc[method] = (acc[method] || 0) + 1
      return acc
    },
    {}
  )

  const relevanceCases = results.filter((r) => r.eval.relevance.applicable)
  const top1 = relevanceCases.filter((r) => r.eval.relevance.top1).length
  const top3 = relevanceCases.filter((r) => r.eval.relevance.top3).length

  const tokenTotals = results.reduce(
    (acc, r) => {
      acc.prompt += r.eval.tokens.prompt
      acc.completion += r.eval.tokens.completion
      if (r.eval.tokens.source !== 'meta') acc.estimated++
      return acc
    },
    { prompt: 0, completion: 0, estimated: 0 }
  )

  const fallbackCases = results.filter((r) => r.eval.fallback).length
  const fallbackTurns = allTurns.filter((t) => t.meta?.fallback === true).length
  const windowCases = results.filter((r) => r.eval.window).length
  const parseFailTurns = allTurns.filter((t) => t.meta && t.meta.parseOk === false).length
  const metaTurns = allTurns.filter((t) => t.meta).length
  const http = allTurns.filter((t) => t.httpError).length
  const sse = allTurns.filter((t) => t.sseError).length
  const timeout = allTurns.filter((t) => t.timedOut).length
  const errorEvents = allTurns.filter((t) => t.error).length
  const casesWithError = results.filter((r) => r.eval.http || r.eval.sse || r.eval.timeout || r.eval.errorEvent).length

  const urgentCases = results.filter((r) => r.item.expect.severity === 'urgent')
  const urgentWithResult = urgentCases.filter((r) => r.eval.hasResult || r.eval.answerText).length

  const methodSummary = Object.entries(methodCounts)
    .map(([k, v]) => `${k}:${v}`)
    .join(' ')

  return {
    cases,
    turns: allTurns.length,
    agentMode,
    route: {
      mode: agentMode ? 'agent' : 'legacy',
      applicable: agentMode,
      toolsExact,
      toolsExactRate: agentMode ? rate(toolsExact, cases) : null,
      toolsSet,
      toolsSetRate: agentMode ? rate(toolsSet, cases) : null,
      clarify,
      clarifyRate: rate(clarify, cases),
      retrieve,
      retrieveRate: agentMode ? rate(retrieve, cases) : null,
      overall: routeOverall,
      overallRate: rate(routeOverall, cases)
    },
    answers: {
      total: cases,
      evaluated: answerEval.length,
      pass: answerPass,
      fail: answerEval.length - answerPass,
      rate: rate(answerPass, answerEval.length),
      methodCounts,
      methodSummary
    },
    relevance: {
      applicable: relevanceCases.length,
      top1,
      top3,
      top1Rate: rate(top1, relevanceCases.length),
      top3Rate: rate(top3, relevanceCases.length)
    },
    tokens: {
      prompt: tokenTotals.prompt,
      completion: tokenTotals.completion,
      total: tokenTotals.prompt + tokenTotals.completion,
      estimatedCases: tokenTotals.estimated,
      source: tokenTotals.estimated > 0 ? 'estimated/mixed' : 'meta'
    },
    latency: {
      samples: latencies.length,
      p50: percentile(latencies, 50),
      p95: percentile(latencies, 95),
      max: latencies.length ? latencies[latencies.length - 1] : null,
      avg: latencies.length ? latencies.reduce((a, b) => a + b, 0) / latencies.length : null
    },
    fallback: {
      cases: fallbackCases,
      turns: fallbackTurns,
      caseRate: rate(fallbackCases, cases),
      turnRate: rate(fallbackTurns, allTurns.length)
    },
    window: { cases: windowCases, rate: rate(windowCases, cases) },
    parseFail: { turns: parseFailTurns, metaTurns, turnRate: rate(parseFailTurns, metaTurns) },
    errors: { http, sse, timeout, errorEvents, casesWithError },
    severity: {
      urgentCases: urgentCases.length,
      urgentWithResult,
      urgentCoverageRate: rate(urgentWithResult, urgentCases.length)
    }
  }
}

function categoryStats(results, agentMode) {
  return CATEGORIES.map((category) => {
    const rs = results.filter((r) => r.item.category === category)
    const turns = rs.flatMap((r) => r.turns)
    const latencies = turns.map((t) => t.latencyMs).filter((n) => Number.isFinite(n))
    const answerEval = rs.filter((r) => r.eval.answer && r.eval.answer.pass != null)
    const relevance = rs.filter((r) => r.eval.relevance.applicable)
    return {
      category,
      cases: rs.length,
      routeRate: rate(rs.filter((r) => r.eval.routeOverall).length, rs.length),
      clarifyRate: rate(rs.filter((r) => r.eval.clarifyMatch).length, rs.length),
      answerRate: rate(answerEval.filter((r) => r.eval.answer.pass).length, answerEval.length),
      top1Rate: rate(relevance.filter((r) => r.eval.relevance.top1).length, relevance.length),
      top3Rate: rate(relevance.filter((r) => r.eval.relevance.top3).length, relevance.length),
      fallbackRate: rate(rs.filter((r) => r.eval.fallback).length, rs.length),
      windowRate: rate(rs.filter((r) => r.eval.window).length, rs.length),
      avgLatencyMs: latencies.length ? latencies.reduce((a, b) => a + b, 0) / latencies.length : null,
      tokens: rs.reduce((a, r) => a + r.eval.tokens.prompt + r.eval.tokens.completion, 0)
    }
  }).filter((c) => c.cases > 0)
}

function anomalyKinds(e) {
  const kinds = []
  if (e.window) kinds.push('window')
  if (e.fallback) kinds.push('fallback')
  if (e.parseFail) kinds.push('parseFail')
  if (e.http) kinds.push('http')
  if (e.sse) kinds.push('sse')
  if (e.timeout) kinds.push('timeout')
  if (e.errorEvent) kinds.push('error')
  return kinds
}

function anomalyDetail(result) {
  const parts = []
  for (const t of result.turns) {
    if (t.windowHit) parts.push(`撞窗口：${t.error?.message || t.httpError || t.sseError || '疑似'}`)
    if (t.meta?.fallback) parts.push(`降级：${t.content.slice(0, 30)}`)
    if (t.meta && t.meta.parseOk === false) parts.push('parseOk=false')
    if (t.httpError) parts.push(t.httpError)
    if (t.sseError) parts.push(t.sseError)
    if (t.error?.message) parts.push(`error：${t.error.message}`)
  }
  return [...new Set(parts)].join('；').slice(0, 500)
}

// ---------- 执行 ----------

async function applyAnswerEval(result, judgeConfig) {
  const item = result.item
  const actual = result.eval.answerText
  const gold =
    item.core && item.expect.answer ? goldEvaluate(item.expect.answer, actual) : null

  let answer
  if (gold) {
    answer = {
      method: 'heuristic',
      pass: gold.pass,
      coverage: gold.coverage,
      reason: `人工标准要点覆盖 ${gold.hits}/${gold.total}`,
      goldPass: gold.pass,
      goldCoverage: gold.coverage
    }
  } else {
    answer = { method: 'unjudged', pass: null, reason: '未配置 judge' }
  }

  if (judgeConfig) {
    if (!actual.trim()) {
      answer = { method: 'unjudged', pass: null, reason: '系统无回答' }
    } else {
      const input = item.turns.map(turnText).join(' ／ ')
      const verdict = await judgeAnswer({
        input,
        actualAnswer: actual,
        expectedAnswer: item.expect.answer || '',
        expectedDept: item.expect.dept,
        severity: item.expect.severity,
        config: judgeConfig
      })
      if (verdict.ok) {
        answer = {
          method: 'judge',
          pass: verdict.pass,
          score: verdict.score,
          reason: verdict.reason,
          goldPass: gold ? gold.pass : null,
          goldCoverage: gold ? gold.coverage : null
        }
      } else if (!gold) {
        answer = { method: 'unjudged', pass: null, reason: `judge 失败：${verdict.error}` }
      } else {
        answer.reason = `${answer.reason}；judge 失败：${verdict.error}`
      }
    }
  }
  result.eval.answer = answer
}

async function runCase(item, ctx) {
  const turns = []
  let sessionId = null
  let historyText = ''
  for (const turn of item.turns) {
    const record = await runTurn({
      baseUrl: ctx.baseUrl,
      token: ctx.token,
      sessionId,
      turn,
      timeoutMs: ctx.timeoutMs
    })
    if (record.sessionId) sessionId = record.sessionId
    record.token = turnTokens(record, historyText, record.content)
    turns.push(record)
    historyText += `用户：${record.content}\n助手：${record.answerText}\n`
  }
  const evalResult = evaluateCase(item, turns, ctx.agentMode)
  return { item, turns, eval: evalResult }
}

function timestamp(d = new Date()) {
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}`
}

function reportPathFor(summaryPath, ts) {
  const abs = resolve(summaryPath)
  if (/\.json$/i.test(abs)) return abs.replace(/\.json$/i, '-report.html')
  return join(dirname(abs), `eval-report-${ts}.html`)
}

async function main() {
  let opts
  try {
    opts = parseArgs(process.argv.slice(2))
  } catch (e) {
    console.error(e.message)
    console.error(usage())
    process.exitCode = 1
    return
  }
  if (opts.help) {
    console.log(usage())
    return
  }

  let cases
  try {
    cases = loadCases()
  } catch (e) {
    console.error(e.message)
    process.exitCode = 1
    return
  }

  if (opts.dryRun) {
    dryRun(cases)
    return
  }

  const { errors: caseErrors } = validateCases(cases)
  if (caseErrors.length) {
    console.error('用例校验失败（先跑 --dry-run 查看详情）：')
    for (const e of caseErrors) console.error(`  - ${e}`)
    process.exitCode = 1
    return
  }

  const baseUrl = (process.env.EVAL_BASE_URL || '').trim().replace(/\/+$/, '')
  const user = process.env.EVAL_USER || ''
  const pass = process.env.EVAL_PASS || ''
  if (!baseUrl || !user || !pass) {
    console.error('缺少 EVAL_BASE_URL / EVAL_USER / EVAL_PASS。真实运行前请先设置（凭据不入库、不打印）。')
    console.error('如果只想校验用例，请加 --dry-run。')
    process.exitCode = 1
    return
  }

  let selected = cases
  if (opts.cases.length) {
    const wanted = new Set(opts.cases)
    selected = cases.filter((c) => wanted.has(c.id))
    const missing = opts.cases.filter((id) => !cases.some((c) => c.id === id))
    if (missing.length) {
      console.error(`找不到用例：${missing.join(', ')}`)
      process.exitCode = 1
      return
    }
  }
  if (opts.limit) selected = selected.slice(0, opts.limit)

  const judgeConfig = opts.noJudge ? null : judgeConfigFromEnv()
  const ts = timestamp()
  const outPath = opts.out || join(REPO_ROOT, 'temp', `eval-summary-${ts}.json`)
  const reportPath = opts.out ? reportPathFor(opts.out, ts) : join(REPO_ROOT, 'temp', `eval-report-${ts}.html`)
  const startedAt = new Date().toISOString()

  console.log(`后端：${baseUrl}`)
  console.log(`agent=${opts.agent} · rules=${opts.rules} · judge=${judgeConfig ? 'on' : 'off'} · 用例 ${selected.length} 条`)

  let token
  try {
    token = await login(baseUrl, user, pass)
    console.log('登录成功。')
  } catch (e) {
    console.error(e.message)
    process.exitCode = 1
    return
  }

  const ctx = { baseUrl, token, timeoutMs: opts.timeoutMs, agentMode: opts.agent === 'on' }
  const results = []
  for (let i = 0; i < selected.length; i++) {
    const item = selected[i]
    const result = await runCase(item, ctx)
    await applyAnswerEval(result, judgeConfig)
    results.push(result)
    const e = result.eval
    const flags = anomalyKinds(e).join(',')
    console.log(
      `[${i + 1}/${selected.length}] ${item.id} ${item.category} ${item.turns.length}轮 ` +
        `tools=[${e.tools.join(',')}] clarify=${e.clarify} dept=${e.dept || '-'} ` +
        `${flags ? `异常(${flags})` : 'ok'}`
    )
  }

  const metrics = aggregate(results, ctx.agentMode)
  const categories = categoryStats(results, ctx.agentMode)
  const anomalies = results
    .filter((r) => r.eval.anomaly)
    .map((r) => ({
      id: r.item.id,
      category: r.item.category,
      kinds: anomalyKinds(r.eval),
      detail: anomalyDetail(r)
    }))
  const sample = deterministicSample(results, 0.2).map((r) => ({
    id: r.item.id,
    category: r.item.category,
    core: r.item.core,
    input: r.turns.map((t) => t.content).join(' ／ '),
    expectedDept: r.item.expect.dept || null,
    actualDept: r.eval.dept || null,
    answerMethod: r.eval.answer?.method || 'unjudged',
    answerPass: r.eval.answer?.pass ?? null
  }))

  const summary = {
    schema: 'guide-eval-summary/1',
    meta: {
      ts,
      startedAt,
      finishedAt: new Date().toISOString(),
      baseUrl,
      agent: opts.agent,
      rules: opts.rules,
      judge: { enabled: Boolean(judgeConfig), model: judgeConfig?.model || null },
      caseCount: cases.length,
      selectedCount: selected.length,
      dryRun: false
    },
    metrics,
    categories,
    cases: results.map((r) => ({
      id: r.item.id,
      category: r.item.category,
      core: r.item.core,
      expect: r.item.expect,
      turns: r.turns,
      eval: r.eval,
      final: {
        tools: r.eval.tools,
        clarify: r.eval.clarify,
        retrieve: r.eval.retrieve,
        dept: r.eval.dept,
        top3: r.eval.top3,
        hasResult: r.eval.hasResult,
        answerText: r.eval.answerText
      }
    })),
    anomalies,
    reviewSample: sample
  }

  mkdirSync(dirname(resolve(outPath)), { recursive: true })
  writeFileSync(outPath, JSON.stringify(summary, null, 2), 'utf8')
  mkdirSync(dirname(resolve(reportPath)), { recursive: true })
  writeFileSync(reportPath, renderReport(summary), 'utf8')

  console.log('\n—— 汇总 ——')
  console.log(`路由正确率：${metrics.route.overallRate == null ? '—' : `${(metrics.route.overallRate * 100).toFixed(1)}%`}`)
  console.log(`回答通过率：${metrics.answers.rate == null ? '未评' : `${(metrics.answers.rate * 100).toFixed(1)}%（${metrics.answers.methodSummary}）`}`)
  console.log(`科室 Top1/Top3：${metrics.relevance.top1Rate == null ? '—' : `${(metrics.relevance.top1Rate * 100).toFixed(1)}%`} / ${metrics.relevance.top3Rate == null ? '—' : `${(metrics.relevance.top3Rate * 100).toFixed(1)}%`}`)
  console.log(`Token：${metrics.tokens.total}（${metrics.tokens.source}）`)
  console.log(`延迟 p50/p95：${metrics.latency.p50 ?? '—'} / ${metrics.latency.p95 ?? '—'} ms`)
  console.log(`降级率：${metrics.fallback.caseRate == null ? '—' : `${(metrics.fallback.caseRate * 100).toFixed(1)}%`} · 撞窗口率：${metrics.window.rate == null ? '—' : `${(metrics.window.rate * 100).toFixed(1)}%`}`)
  console.log(`\nsummary：${outPath}`)
  console.log(`report ：${reportPath}`)
}

main().catch((e) => {
  console.error(`评测运行失败：${e?.stack || e}`)
  process.exitCode = 1
})
