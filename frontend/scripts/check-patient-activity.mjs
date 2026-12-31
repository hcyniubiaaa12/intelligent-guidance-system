import assert from 'node:assert/strict'
import { activityCalendar, activityChart, activityFigures } from '../src/utils/patientActivity.js'

const data = {
  year: 2024, today: '2024-07-03', peakTokens: 120, totalTokens: 220, longestStreak: 2,
  longestConversationSeconds: 1658, completedBookings: 3,
  days: [
    { date: '2024-01-01', tokens: 0, missingCalls: 0 },
    { date: '2024-02-29', tokens: 120, missingCalls: 0 },
    { date: '2024-03-01', tokens: 50, missingCalls: 1 },
    { date: '2024-03-09', tokens: null, missingCalls: 1 },
    { date: '2024-07-03', tokens: 50, missingCalls: 0 }
  ]
}
const calendar = activityCalendar(data)
const daily = activityChart(calendar, 'day', false)
assert.equal(daily.bands.length, 1)
assert.equal(daily.points.length, 185)
assert.equal(daily.points[0].value, '0 Token')
assert.equal(daily.points[1].value, '无用量记录')
assert.deepEqual(daily.points[59], { label: '2024年2月29日 · 周四', value: '120 Token' })
assert.equal(daily.points[60].value, '50 Token（部分）')
assert.equal(daily.points[68].value, '用量未返回')
assert.equal(daily.bands[0][8].cells[3].level, 4)
assert.ok(daily.bands[0].at(-1).cells.some(c => c?.future))
const weekly = activityChart(calendar, 'week', true)
assert.equal(weekly.bands.length, 2)
assert.equal(weekly.bands[1][0].month, 7)
assert.deepEqual(weekly.points[8], { label: '2024年2月26日至3月3日', value: '170 Token（部分）' })
assert.equal(weekly.points.at(-1).label, '2024年7月1日至7月3日')
assert.equal(weekly.bands[0][8].height, 7)
const sum = activityChart(calendar, 'sum', true)
assert.equal(sum.points[9].value, '170 Token（部分）')
assert.deepEqual(sum.points.at(-1), { label: '累计至 2024年7月3日', value: '220 Token（部分）' })
assert.equal(sum.bands[1][0].height, 7)
assert.equal(sum.bands[1][1].height, 0)

for (const [year, count, weeks] of [[2012, 366, 54], [2025, 365, 53], [2026, 365, 53]]) {
  const full = activityCalendar({ year, today: year + '-12-31', days: [], peakTokens: 0 })
  assert.equal(full.length, weeks)
  const days = activityChart(full, 'day', true)
  assert.equal(days.points.length, count)
  assert.equal(days.bands.flat().filter(w => w.month).length, 12)
  const bars = activityChart(full, 'week', true)
  assert.equal(bars.points.length, weeks)
  assert.ok(bars.bands.flat().every(w => w.height === 0))
  assert.equal(bars.points.at(-1).label.endsWith('12月31日'), true)
}
const figures = activityFigures(data)
assert.deepEqual(figures.map(f => f.label), ['累计 Token 数', 'Token 用量峰值', '最长对话用时', '最长连续天数', '已完成挂号次数'])
assert.deepEqual(figures[2].parts, [[27, '分'], [38, '秒']])
assert.deepEqual(figures[4].parts, [[3, '次']])
assert.deepEqual(activityFigures({ ...data, totalTokens: null })[0].parts, [])
assert.match(activityFigures({ ...data, totalTokens: 5_000_000_000 })[0].title, /^5,000,000,000 Token$/)
console.log('✓ 患者个人资料、每日/每周/累计 Token、闰年、跨月、未知值与半年度分栏')
