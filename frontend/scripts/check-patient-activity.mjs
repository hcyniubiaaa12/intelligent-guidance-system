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
assert.equal(daily.points[0].value, '0 个 Token')
assert.equal(daily.points[1].value, '0 个 Token')
assert.deepEqual(daily.points[59], { label: '2024年2月29日', value: '120 个 Token' })
assert.equal(daily.points[60].value, '50 个 Token（部分）')
assert.equal(daily.points[68].value, '用量未返回')
assert.equal(daily.bands[0][8].cells[3].level, 4)
assert.ok(daily.bands[0].at(-1).cells.some(c => c?.future))
const preMigration = activityChart(activityCalendar({ year: 2024, today: '2024-01-05', days: [], peakTokens: null, totalTokens: null }), 'day', false)
assert.equal(preMigration.points[0].value, '无用量记录')
const weekly = activityChart(calendar, 'week', true)
assert.equal(weekly.bands.length, 2)
assert.equal(weekly.bands[1][0].month, 7)
assert.deepEqual(weekly.points[8], { label: '2024年2月26日起的一周', value: '170 个 Token（部分）' })
assert.equal(weekly.points[9].value, '用量未返回')
assert.equal(weekly.points[10].value, '0 个 Token')
const firstMissing = activityCalendar({
  year: 2024, today: '2024-01-22', peakTokens: 1, totalTokens: 1,
  days: [
    { date: '2024-01-10', tokens: null, missingCalls: 1 },
    { date: '2024-01-15', tokens: 0, missingCalls: 1 },
    { date: '2024-01-22', tokens: 1, missingCalls: 0 }
  ]
})
assert.deepEqual(activityChart(firstMissing, 'sum', false).points.map(p => p.value),
  ['0 个 Token', '用量未返回', '0 个 Token（部分）', '1 个 Token（部分）'])
assert.equal(weekly.points.at(-1).label, '2024年7月1日起的一周')
assert.equal(weekly.bands[0][8].height, 7)
const sum = activityChart(calendar, 'sum', true)
assert.equal(sum.points[9].value, '170 个 Token（部分）')
assert.deepEqual(sum.points.at(-1), { label: '累计至2024年7月1日起的一周', value: '220 个 Token（部分）' })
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
  assert.equal(bars.points.at(-1).label.endsWith('起的一周'), true)
}
const figures = activityFigures(data)
assert.deepEqual(figures.map(f => f.label), ['累计 Token 数', 'Token 用量峰值', '最长对话用时', '最长连续天数', '已完成挂号次数'])
assert.deepEqual(figures[2].parts, [[27, '分'], [38, '秒']])
assert.deepEqual(figures[4].parts, [[3, '次']])
assert.deepEqual(activityFigures({ ...data, totalTokens: null })[0].parts, [])
assert.match(activityFigures({ ...data, totalTokens: 5_000_000_000 })[0].title, /^5,000,000,000 Token$/)
const large = activityChart(activityCalendar({
  year: 2026, today: '2026-06-21', peakTokens: 1_090_000_000,
  days: [{ date: '2026-06-15', tokens: 1_090_000_000, missingCalls: 0 }]
}), 'week', false)
assert.deepEqual(large.points.at(-1), { label: '2026年6月15日起的一周', value: '10.9亿个 Token' })
const varied = activityCalendar({
  year: 2026, today: '2026-01-26', peakTokens: 840_000_000, totalTokens: 1_000_000_000,
  days: [
    { date: '2026-01-01', tokens: 10_000_000 },
    { date: '2026-01-08', tokens: 50_000_000 },
    { date: '2026-01-11', tokens: 100_000_000 },
    { date: '2026-01-19', tokens: 840_000_000 }
  ]
})
const byWeek = activityChart(varied, 'week', false)
assert.deepEqual(byWeek.points[0], { label: '2025年12月29日起的一周', value: '1000万个 Token' })
assert.deepEqual(byWeek.points[1], { label: '2026年1月5日起的一周', value: '1.5亿个 Token' })
assert.equal(byWeek.points[2].value, '0 个 Token')
assert.equal(byWeek.points.length, 5)
assert.deepEqual(byWeek.bands[0].slice(0, 6).map(w => w.height), [1, 1, 0, 7, 0, 0])
const cumulative = activityChart(varied, 'sum', false)
assert.deepEqual(cumulative.bands[0].slice(0, 6).map(w => w.height), [1, 1, 1, 7, 7, 0])
assert.equal(cumulative.points.at(-1).value, '10亿个 Token')
assert.equal(activityChart(varied, 'day', false).points[18].value, '8.4亿个 Token')
console.log('✓ 患者个人资料、每日/每周/累计 Token、闰年、跨月、未知值与半年度分栏')
