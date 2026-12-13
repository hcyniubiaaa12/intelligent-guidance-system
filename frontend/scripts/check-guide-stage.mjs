/**
 * 整页进度步号纯规则自检 —— `npm run check`
 *
 * 钉住 utils/guideStage.js 的外部行为：给定会话事实 → 第几步。
 * 只断"给什么状态得到什么步号"，不断渲染细节。
 *
 * 用法：node scripts/check-guide-stage.mjs
 */
import { guideStep, stepState, GUIDE_STEPS } from '../src/utils/guideStage.js'

let passed = 0
const failures = []
function eq(actual, expected, what) {
  const a = JSON.stringify(actual), e = JSON.stringify(expected)
  if (a === e) { passed++; return }
  failures.push(`${what}\n      期望 ${e}\n      实际 ${a}`)
}

eq(guideStep({}), 1, '空会话：第 1 步（描述情况）')
eq(guideStep({ hasConclusion: false, isBooked: false }), 1, '已声明未出结论：仍是第 1 步')
eq(guideStep({ hasConclusion: true }), 2, '出结论未挂号：第 2 步（看建议）')
eq(guideStep({ hasConclusion: true, isBooked: true }), 3, '已挂号：第 3 步（去挂号完成）')
eq(guideStep({ hasConclusion: false, isBooked: true }), 3, '★ 挂号优先：即便没结论也算走到第 3 步')
eq(guideStep(undefined), 1, '缺省参数不抛，回落第 1 步')

// 单调性：状态只进不退时步号不回退
const seq = [{}, { hasConclusion: true }, { hasConclusion: true, isBooked: true }].map(guideStep)
eq(seq, [1, 2, 3], '描述→出结论→挂号 步号单调递增')

eq(GUIDE_STEPS.map(s => s.n), [1, 2, 3], '三步且编号连续')
eq(GUIDE_STEPS.every(s => !/分诊|陪诊|模拟挂号/.test(s.label)), true, '步名只用权威称谓')

// stepState：某一步该渲染成 done / now / todo。钉住"走完最后一步也要转 ✓"。
const opt = (current, complete = false) => ({ current, complete })
eq(stepState(1, opt(1)), 'now', '当前=1 时第 1 步是当前')
eq(stepState(2, opt(1)), 'todo', '当前=1 时第 2 步未开始')
eq(stepState(1, opt(2)), 'done', '当前=2 时第 1 步已完成')
eq(stepState(3, opt(2)), 'todo', '当前=2 时第 3 步未开始')
// ★ 关键回归：走到第 3 步但未走完时它是 now（不该提前 ✓）
eq(stepState(3, opt(3)), 'now', '当前=3 未走完时「去挂号」是当前步')
// complete=true ⇒ 三步全 done，没有"当前步"（挂号成功后「去挂号」必须转 ✓）
eq([1, 2, 3].map(n => stepState(n, opt(3, true))), ['done', 'done', 'done'], '走完：三步全部 done（末步也转 ✓）')
eq([1, 2, 3].map(n => stepState(n, opt(2, true))), ['done', 'done', 'done'], 'complete 优先于 current：任意 current 走完都全 done')

if (failures.length) {
  console.error(`\n✗ ${failures.length} 条失败（${passed} 条通过）：\n`)
  for (const f of failures) console.error(`  ✗ ${f}\n`)
  process.exit(1)
}
console.log(`\n✓ 导诊进度步号纯规则 ${passed} 条断言全部通过`)
