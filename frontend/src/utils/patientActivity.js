import { daysInMonth, formatDate } from './datePicker.js'

const formatNumber = new Intl.NumberFormat('zh-CN').format

// 界面只接收自然日，不把服务端的日期字符串转成本地时区的时间戳。
export function activityCalendar({ year, today, days, peakTokens, totalTokens }) {
  const records = new Map(days.map(d => [d.date, d]))
  const hasTelemetry = totalTokens !== null
  const columns = []
  let row = (new Date(Date.UTC(year, 0, 1)).getUTCDay() + 6) % 7
  let total = null
  let missing = 0
  for (let m = 1; m <= 12; m++) {
    for (let d = 1; d <= daysInMonth(year, m); d++) {
      if (!row || !columns.length) {
        // 元旦不一定是周一。周标签使用实际周一，统计仍只遍历所选自然年。
        const monday = new Date(Date.UTC(year, m - 1, d - row))
        columns.push({
          start: monday.getUTCFullYear() + '年' + (monday.getUTCMonth() + 1) + '月' + monday.getUTCDate() + '日',
          cells: Array(7).fill(null), tokens: null, missing: 0
        })
      }
      const week = columns.at(-1)
      if (d === 1) week.month = m
      const date = formatDate(year, m, d)
      const label = m + '月' + d + '日'
      const record = records.get(date)
      const tokens = record ? (record.tokens ?? null) : (hasTelemetry ? 0 : null)
      const absent = record?.missingCalls || 0
      if (date <= today) {
        week.started = true
        // 无活动日的展示用零值不能作为周、累计已有真实计量的证据。
        if (record?.tokens != null) {
          week.tokens = (week.tokens ?? 0) + tokens
          total = (total ?? 0) + tokens
        }
        week.missing += absent
        missing += absent
        week.total = total
        week.totalMissing = missing
        week.cells[row] = {
          label: year + '年' + label,
          tokens, missing: absent, level: tokens && peakTokens ? Math.ceil(tokens * 4 / peakTokens) : 0
        }
      } else {
        week.cells[row] = { future: true }
      }
      row = (row + 1) % 7
    }
  }
  if (hasTelemetry) {
    for (const week of columns) {
      if (!week.started) continue
      if (!week.missing) week.tokens ??= 0
      if (!week.totalMissing) week.total ??= 0
    }
  }
  return columns
}

function formatTokenValue(tokens) {
  if (tokens >= 100000000) return Number((tokens / 100000000).toFixed(1)) + '亿个 Token'
  if (tokens >= 10000000) return Number((tokens / 10000).toFixed(1)) + '万个 Token'
  return formatNumber(tokens) + ' 个 Token'
}

// 以周一为首行。跨年只含所选年的天，跨上下半年的一周只画一次。
export function activityChart(columns, mode, compact) {
  const points = []
  function point(label, tokens, missing) {
    const value = tokens == null
      ? (missing ? '用量未返回' : '无用量记录')
      : formatTokenValue(tokens) + (missing ? '（部分）' : '')
    return points.push({ label, value }) - 1
  }
  const sum = mode === 'sum'
  const max = Math.max(...columns.map(c => (sum ? c.total : c.tokens) ?? 0))
  const weeks = columns.map(week => {
    const { month, cells, tokens, missing, total, totalMissing } = week
    if (mode === 'day') {
      return { month, cells: cells.map(cell => !cell || cell.future ? cell : {
        level: cell.level,
        index: point(cell.label, cell.tokens, cell.missing)
      }) }
    }
    if (!week.started) return { month, height: 0 }
    const value = sum ? total : tokens
    const label = (sum ? '累计至' : '') + week.start + '起的一周'
    return {
      month, height: value ? Math.max(1, Math.round(value * 7 / max)) : 0,
      index: point(label, value, sum ? totalMissing : missing)
    }
  })
  const july = weeks.findIndex(w => w.month === 7)
  const bands = compact ? [weeks.slice(0, july), weeks.slice(july)] : [weeks]
  return { bands, points }
}

function durationParts(seconds) {
  if (seconds == null) return []
  const hours = Math.floor(seconds / 3600)
  const minutes = Math.floor(seconds / 60) % 60
  if (hours >= 24) return [[Math.floor(hours / 24), '天'], [hours % 24, '时']]
  if (hours) return [[hours, '时'], [minutes, '分']]
  if (minutes) return [[minutes, '分'], [seconds % 60, '秒']]
  return [[seconds, '秒']]
}

function tokensParts(n) {
  if (n == null) return []
  if (n >= 100000000) return [[Number((n / 100000000).toFixed(2)), '亿', 2]]
  if (n >= 10000000) return [[Number((n / 10000).toFixed(2)), '万', 2]]
  return [[n]]
}

export function activityFigures(data) {
  const { totalTokens, peakTokens, longestConversationSeconds, longestStreak, completedBookings } = data
  const usage = n => n == null ? '未记录' : formatNumber(n) + ' Token'
  return [
    { label: '累计 Token 数', parts: tokensParts(totalTokens), title: usage(totalTokens) },
    { label: 'Token 用量峰值', parts: tokensParts(peakTokens), title: '单日最高用量 ' + usage(peakTokens) },
    { label: '最长对话用时', parts: durationParts(longestConversationSeconds),
      title: longestConversationSeconds == null ? '暂无对话' : formatNumber(longestConversationSeconds) + ' 秒' },
    { label: '最长连续天数', parts: longestStreak == null ? [] : [[longestStreak, '天']], title: '连续产生 Token 用量的天数' },
    { label: '已完成挂号次数', parts: [[completedBookings, '次']], title: '按首次挂号时间统计，改科不重复计数' }
  ]
}
