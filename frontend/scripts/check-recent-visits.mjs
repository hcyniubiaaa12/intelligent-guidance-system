// 近期就诊速览卡纯规则自检（零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import { extractRecentVisits, normalizeVisits, visitBadge } from '../src/utils/recentVisits.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('extractRecentVisits：仅采纳 recent_visits 且 ok=true 且非空的载荷', () => {
  assert.deepEqual(extractRecentVisits(null), [])
  assert.deepEqual(extractRecentVisits({ tool: 'rag_search', ok: true, payload: { visits: [{ actualDept: '骨科' }] } }), [])
  assert.deepEqual(extractRecentVisits({ tool: 'recent_visits', ok: false, payload: { visits: [{ actualDept: '骨科' }] } }), [])
  assert.deepEqual(extractRecentVisits({ tool: 'recent_visits', ok: true, payload: { visits: [] } }), [])

  const rows = extractRecentVisits({
    tool: 'recent_visits',
    ok: true,
    payload: {
      visits: [
        { sessionId: 's-1', time: '2026-11-28 09:12', recommendedDept: '心血管内科', actualDept: '心血管内科', followedRecommendation: true },
        { sessionId: 's-2', time: '2026-11-10 14:30', recommendedDept: '呼吸内科', actualDept: '消化内科', followedRecommendation: false }
      ]
    }
  })
  assert.equal(rows.length, 2)
  assert.equal(rows[0].sessionId, 's-1')
  assert.equal(rows[0].actualDept, '心血管内科')
  assert.equal(rows[1].followedRecommendation, false)
})

check('normalizeVisits：过滤无科室空项并容忍老轨迹缺失 sessionId', () => {
  const rows = normalizeVisits([
    { time: '2026-10-01 08:00', actualDept: '', recommendedDept: '' },
    { time: '2026-10-02 09:00', actualDept: '皮肤科', recommendedDept: '皮肤科', followedRecommendation: true }
  ])
  assert.equal(rows.length, 1)
  assert.equal(rows[0].sessionId, '')
  assert.equal(rows[0].actualDept, '皮肤科')
})

check('visitBadge：按采纳/改挂给出克制副标', () => {
  assert.deepEqual(
    visitBadge({ actualDept: '骨科', recommendedDept: '骨科', followedRecommendation: true }),
    { kind: 'followed', text: '按推荐挂号' }
  )
  assert.deepEqual(
    visitBadge({ actualDept: '消化内科', recommendedDept: '呼吸内科', followedRecommendation: false }),
    { kind: 'switched', text: '原推荐 呼吸内科' }
  )
  assert.equal(
    visitBadge({ actualDept: '骨科', recommendedDept: '骨科', followedRecommendation: false }),
    null
  )
})

console.log(`\n✓ 近期就诊速览卡纯规则 ${count} 组断言全部通过`)
