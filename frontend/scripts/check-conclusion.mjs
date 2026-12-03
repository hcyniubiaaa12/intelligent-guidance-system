// 分诊结论纯派生的自检（零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import { cardText, confText, isLow, rankedTop3 } from '../src/utils/conclusion.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('confText：合法小数转百分比，缺失或非数字返回破折号', () => {
  assert.equal(confText(0.824), '82%')
  assert.equal(confText(0), '0%')
  assert.equal(confText(null), '—')
  assert.equal(confText(undefined), '—')
  assert.equal(confText(Number.NaN), '—')
})

check('isLow：以后端 lowConfidence 为准，置信度缺失时兜底判低', () => {
  assert.equal(isLow({ confidence: 0.82, lowConfidence: false }), false)
  assert.equal(isLow({ confidence: 0.82, lowConfidence: true }), true)
  assert.equal(isLow({ confidence: null, lowConfidence: false }), true)
})

check('rankedTop3：结论主体钉首位，其余按 pct 降序、null 垫底', () => {
  const out = rankedTop3({
    dept: '心血管内科',
    top3: [
      { deptId: 'd2', name: '呼吸内科', pct: 35 },
      { deptId: 'd3', name: '消化内科', pct: null },
      { deptId: 'd1', name: '心血管内科', pct: 60 }
    ]
  })
  assert.deepEqual(out.map((x) => x.name), ['心血管内科', '呼吸内科', '消化内科'])
})

check('cardText：复制纯文本包含硬警报、相关提示、候选科室、依据与免责声明', () => {
  const text = cardText({
    dept: '心血管内科',
    confidence: 0.82,
    top3: [{ name: '心血管内科', pct: 82 }, { name: '呼吸内科', pct: 11 }],
    note: '活动后胸闷优先排查心脏来源',
    cites: [{ no: 1, title: '胸痛鉴别', content: '活动后胸闷需尽快就诊。' }],
    profileText: '男、1980 年出生、过敏：青霉素类',
    alerts: [
      { level: 'hard', text: '与您的过敏史「青霉素类」相关：知识片段提到青霉素，请务必向医生说明过敏史。' },
      { level: 'advisory', text: '与您提到的「2型糖尿病」相关' }
    ]
  })
  assert.equal(text.includes('重要提醒：与您的过敏史「青霉素类」相关'), true)
  assert.equal(text.includes('相关提示：与您提到的「2型糖尿病」相关'), true)
  assert.equal(text.includes('分诊结论：心血管内科（参考置信度 82%）'), true)
  assert.equal(text.includes('判断依据：'), true)
  assert.equal(text.includes('分诊建议，不能替代医生诊断'), true)
})

console.log(`\n✓ 分诊结论纯规则 ${count} 组断言全部通过`)
