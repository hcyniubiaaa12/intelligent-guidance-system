// 发言限制（禁言）输入区状态的纯规则自检（零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import { formatCountdown, normalizeRestriction } from '../src/utils/muteState.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('未禁言 / 空载荷 / 非正秒数一律视为可发言', () => {
  assert.deepEqual(normalizeRestriction(null), { active: false })
  assert.deepEqual(normalizeRestriction({}), { active: false })
  assert.deepEqual(normalizeRestriction({ muted: false, remainingSeconds: 30 }), { active: false })
  assert.deepEqual(normalizeRestriction({ remainingSeconds: 0 }), { active: false })
  assert.deepEqual(normalizeRestriction({ remainingSeconds: -3 }), { active: false })
  assert.deepEqual(normalizeRestriction({ remainingSeconds: 'abc' }), { active: false })
})

check('剩余秒数向上的取整，文案原样透传', () => {
  assert.deepEqual(
    normalizeRestriction({ remainingSeconds: 299.2, message: '暂时无法发言。', muteUntil: '2026-12-12T17:05:00' }),
    { active: true, seconds: 300, message: '暂时无法发言。', muteUntil: '2026-12-12T17:05:00' }
  )
  assert.deepEqual(
    normalizeRestriction({ remainingSeconds: 1, message: 123 }),
    { active: true, seconds: 1, message: '', muteUntil: '' }
  )
  assert.deepEqual(normalizeRestriction({ remainingSeconds: 60 }).active, true)
})

check('是否禁言只认服务端剩余秒数，不拿截止时间自行比较时钟', () => {
  // 截止时间已过去，但服务端仍说还有 60 秒：以服务端为准
  assert.equal(normalizeRestriction({
    remainingSeconds: 60,
    muteUntil: '2020-01-01T00:00:00'
  }).active, true)
  // 截止时间在未来，但服务端说已无剩余：以服务端为准
  assert.equal(normalizeRestriction({
    remainingSeconds: 0,
    muteUntil: '2099-01-01T00:00:00'
  }).active, false)
})

check('倒计时文本：mm:ss，满一小时显示 h:mm:ss，负数归零', () => {
  assert.equal(formatCountdown(0), '00:00')
  assert.equal(formatCountdown(-5), '00:00')
  assert.equal(formatCountdown(null), '00:00')
  assert.equal(formatCountdown(1), '00:01')
  assert.equal(formatCountdown(59), '00:59')
  assert.equal(formatCountdown(60), '01:00')
  assert.equal(formatCountdown(299), '04:59')
  assert.equal(formatCountdown(3599), '59:59')
  assert.equal(formatCountdown(3600), '1:00:00')
  assert.equal(formatCountdown(86399), '23:59:59')
  assert.equal(formatCountdown(86400), '24:00:00')
  assert.equal(formatCountdown(59.2), '01:00')
})

console.log(`\n✓ 发言限制纯规则 ${count} 组断言全部通过`)
