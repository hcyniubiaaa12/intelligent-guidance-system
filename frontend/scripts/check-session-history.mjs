import assert from 'node:assert/strict'
import { countSessions, filterSessionDays, formatSessionDate } from '../src/utils/sessionHistory.js'

const recent = { id: '1', firstComplaint: '头胀痛，持续三天。', booked: false }
const booked = { id: '2', firstComplaint: '头痛，带了 CT 报告', booked: true }
const empty = { id: '3', firstComplaint: null, booked: true }
const days = [
  { date: '2026-01-02', total: 2, sessions: [recent, booked] },
  { date: '2025-12-31', total: 1, sessions: [empty] }
]
const archived = [{ date: '2025-12-30', sessions: [{ ...recent, id: '4' }] }]
const filter = (tab, query) => filterSessionDays(days, tab, query)

assert.equal(filter('all', '   '), days)
assert.deepEqual(filter('booked', '').flatMap(day => day.sessions), [booked, empty])
assert.deepEqual(filter('all', '  ct  ').map(day => day.sessions), [[booked]])
assert.deepEqual(filter('booked', '三天'), [])
assert.equal(countSessions(filter('all', '头')), 2)
assert.equal(countSessions(filter('booked', '头')), 1)
assert.equal(countSessions(filterSessionDays(archived, 'all', '三天')), 1)
assert.equal(countSessions(filterSessionDays(archived, 'booked', '三天')), 0)
assert.equal(countSessions(days), 3)
assert.equal(formatSessionDate(days[0].date, 2026), '1月2日')
assert.equal(formatSessionDate(days[1].date, 2026), '2025年12月31日')
console.log('就诊记录、归档筛选、搜索计数和跨年日期检查通过')
