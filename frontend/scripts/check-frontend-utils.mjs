// 管理端公共纯规则工具自检（证据回放保真、分页重置、参数人话与约束；零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import {
  parseEvidence,
  evidenceHint,
  isCited,
  fmtScore,
  prettySnapshot
} from '../src/utils/evidenceReplay.js'
import {
  PAGE_SIZES,
  PAGE_LAYOUT,
  PAGE_LAYOUT_NO_TOTAL,
  applySizeChange
} from '../src/utils/pager.js'
import {
  paramTip,
  paramConstraint
} from '../src/utils/adminParamHelp.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('parseEvidence：空串、非对象、坏 JSON 均如实降级 ok=false 且保留原始文本', () => {
  for (const bad of ['', '   ', null, undefined, '[]', '{bad json']) {
    const res = parseEvidence(bad)
    assert.equal(res.ok, false)
    assert.deepEqual(res.retrieved, [])
  }
  const rawBad = '{bad json'
  assert.equal(parseEvidence(rawBad).raw, rawBad)
})

check('parseEvidence：严格信息保真——缺 rank 不合成序号，score 为 null/空串不转 0', () => {
  const raw = JSON.stringify({
    retrieved_query: '胸闷三天',
    retrieved: [
      { rank: 1, score: 0.91, title: '冠心病', chunk_id: 'c1', content: '正文1' },
      { rank: null, score: null, title: '老片段', chunk_id: 'c2', content: '正文2' },
      { score: '', title: '空分片段', chunk_id: 'c3', content: '正文3' }
    ],
    model_cited: [1],
    profile: { text: '男，青霉素过敏' },
    model_output_raw: '建议心血管内科。{"verdict":"RECOMMEND","dept":"心血管内科","confidence":0.85,"note":"结合症状"}'
  })

  const parsed = parseEvidence(raw)
  assert.equal(parsed.ok, true)
  assert.equal(parsed.retrievedQuery, '胸闷三天')
  assert.equal(parsed.retrieved.length, 3)
  assert.equal(parsed.retrieved[0].rank, 1)
  assert.equal(parsed.retrieved[0].score, 0.91)
  assert.equal(parsed.retrieved[1].rank, null, '缺 rank 不得合成为 2')
  assert.equal(parsed.retrieved[1].score, null, 'null 不得转成 0')
  assert.equal(parsed.retrieved[2].rank, null)
  assert.equal(parsed.retrieved[2].score, null, '空串不得转成 0')
  assert.equal(parsed.profile.text, '男，青霉素过敏')
  assert.equal(parsed.model.verdict, 'RECOMMEND')
  assert.equal(parsed.model.dept, '心血管内科')
  assert.equal(parsed.model.confidence, 0.85)
})

check('evidenceHint / isCited：缺 rank 不报且不认引用；未引最相关注1 文案克制', () => {
  const missingRank = parseEvidence(JSON.stringify({
    retrieved: [{ title: '老片', chunk_id: 'c1', content: 'x' }],
    model_cited: [1]
  }))
  assert.equal(evidenceHint(missingRank), null)
  assert.equal(isCited(missingRank, missingRank.retrieved[0]), false)

  const uncited = parseEvidence(JSON.stringify({
    retrieved: [{ rank: 1, score: 0.8, title: 't', chunk_id: 'c1', content: 'x' }],
    model_cited: []
  }))
  const uncitedHint = evidenceHint(uncited)
  assert.equal(uncitedHint.level, 'info')
  assert.ok(uncitedHint.text.includes('值得看一眼'))
  assert.equal(uncitedHint.text.includes('错误'), false)

  const skippedTop1 = parseEvidence(JSON.stringify({
    retrieved: [
      { rank: 1, score: 0.92, title: 't1', chunk_id: 'c1', content: 'x' },
      { rank: 2, score: 0.65, title: 't2', chunk_id: 'c2', content: 'y' }
    ],
    model_cited: [2]
  }))
  const warnHint = evidenceHint(skippedTop1)
  assert.equal(warnHint.level, 'warn')
  assert.ok(warnHint.text.includes('注1（0.92）'))
  assert.ok(warnHint.text.includes('注2'))
  assert.ok(warnHint.text.includes('值得看一眼'))
  assert.equal(warnHint.text.includes('错误'), false)

  const normal = parseEvidence(JSON.stringify({
    retrieved: [{ rank: 1, score: 0.9, title: 't', chunk_id: 'c1', content: 'x' }],
    model_cited: [1]
  }))
  assert.equal(evidenceHint(normal), null)
  assert.equal(isCited(normal, normal.retrieved[0]), true)
  assert.equal(fmtScore(null), '—')
  assert.equal(fmtScore(0.8), '0.80')
  assert.equal(prettySnapshot(parseEvidence('invalid')), 'invalid')
})

check('pager：分页常量统一且 applySizeChange 先复位第 1 页再触发加载', () => {
  assert.deepEqual(PAGE_SIZES, [10, 20, 50, 100])
  assert.equal(PAGE_LAYOUT, 'total, sizes, prev, pager, next')
  assert.equal(PAGE_LAYOUT_NO_TOTAL, 'sizes, prev, pager, next')

  const page = { current: 4, size: 10 }
  let observed = null
  applySizeChange(page, 50, () => {
    observed = { current: page.current, size: page.size }
  })
  assert.deepEqual(observed, { current: 1, size: 50 }, '必须在调用 reload 前先把 current 置为 1')
})

check('adminParamHelp：人话提示映射受管键、未登记键回落 remark，范围与默认值拼接准确', () => {
  assert.equal(paramTip(null), '')
  assert.notEqual(paramTip({ key: 'retrieve.top.k', remark: 'raw' }), 'raw')
  assert.notEqual(paramTip({ key: 'guide.low.confidence', remark: 'raw' }), 'raw')
  assert.equal(paramTip({ key: 'unknown.key', remark: '兜底说明' }), '兜底说明')

  assert.equal(paramConstraint(null), '')
  assert.equal(paramConstraint({ range: '1–50', defaultValue: '10' }), '范围 1–50 · 默认 10')
  assert.equal(paramConstraint({ range: '', defaultValue: 'true' }), '默认 true')
})

console.log(`\n✓ 管理端纯规则工具 ${count} 组断言全部通过`)
