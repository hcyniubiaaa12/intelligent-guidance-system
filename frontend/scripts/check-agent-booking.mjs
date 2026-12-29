// 患者端对话内代挂与 SSE 断连对账纯规则自检（零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import {
  extractAgentBooking,
  normalizeBookingCard,
  applyBookingToEntries,
  reconcileDisconnect,
  buildBookingModifyQuery
} from '../src/utils/agentBooking.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('extractAgentBooking：仅采纳 register_dept 且 ok=true 且载荷完整的事件', () => {
  assert.equal(extractAgentBooking(null), null)
  assert.equal(extractAgentBooking({ tool: 'recent_visits', ok: true, payload: { recordId: 'r1', deptId: 'd1', deptName: '骨科' } }), null)
  assert.equal(extractAgentBooking({ tool: 'register_dept', ok: false, payload: { recordId: 'r1', deptId: 'd1', deptName: '骨科' } }), null)
  assert.equal(extractAgentBooking({ tool: 'register_dept', ok: true, payload: null }), null)
  assert.equal(extractAgentBooking({ tool: 'register_dept', ok: true, payload: { recordId: 'r1', deptId: 'd1' } }), null)

  const booking = extractAgentBooking({
    tool: 'register_dept',
    ok: true,
    payload: {
      recordId: 'r100',
      deptId: 'd-neuro',
      deptName: '神经内科',
      location: '门诊楼 4 层 A 区',
      registerSource: 'agent',
      modifiable: true,
      isTop1: true,
      alerts: ['与您的过敏史「青霉素类」相关', '  ']
    }
  })

  assert.deepEqual(booking, {
    recordId: 'r100',
    deptId: 'd-neuro',
    deptName: '神经内科',
    location: '门诊楼 4 层 A 区',
    registerSource: 'agent',
    modifiable: true,
    isTop1: true,
    alerts: ['与您的过敏史「青霉素类」相关']
  })
})

check('normalizeBookingCard：兼容回放 AlertVO 对象数组且仅保留硬警报', () => {
  const card = normalizeBookingCard({
    recordId: 'r101',
    deptId: 'd-digest',
    deptName: '消化内科',
    location: '门诊楼 3 层 A 区',
    registerSource: 'agent_modified',
    modifiable: false,
    isTop1: false,
    alerts: [
      { level: 'hard', text: '与您的过敏史「阿司匹林」相关' },
      { level: 'advisory', text: '与您提到的「胃炎」相关' },
      { level: 'hard', text: '   ' }
    ]
  })

  assert.equal(card.registerSource, 'agent_modified')
  assert.equal(card.modifiable, false)
  assert.equal(card.isTop1, false)
  assert.deepEqual(card.alerts, ['与您的过敏史「阿司匹林」相关'])
})

check('applyBookingToEntries：不可变地同步更新匹配结论卡并保持其余条目引用不变', () => {
  const aiBubble = { id: 'e-1', type: 'ai', content: '正在为您办理' }
  const oldCard = {
    id: 'e-2',
    type: 'card',
    recordId: 'r-old',
    card: { deptId: 'd-old', dept: '骨科', booked: false }
  }
  const targetCard = {
    id: 'e-3',
    type: 'card',
    recordId: 'r-target',
    card: { deptId: 'd-neuro', dept: '神经内科', booked: false }
  }
  const entries = [aiBubble, oldCard, targetCard]

  const updated = applyBookingToEntries(entries, {
    recordId: 'r-target',
    deptId: 'd-neuro',
    deptName: '神经内科',
    location: '门诊楼 4 层 A 区',
    registerSource: 'agent',
    modifiable: true
  })

  assert.notEqual(updated, entries)
  assert.equal(updated[0], aiBubble, '非目标消息气泡保持原引用，流式 delta 不受影响')
  assert.equal(updated[1], oldCard, '不匹配的旧结论卡保持不变')
  assert.notEqual(updated[2], targetCard, '匹配结论卡产出新对象，不直接变异原对象')
  assert.equal(targetCard.card.booked, false, '原条目未被原地变异')
  assert.equal(updated[2].card.booked, true)
  assert.equal(updated[2].card.actualDeptId, 'd-neuro')
  assert.equal(updated[2].card.actualDept, '神经内科')
  assert.equal(updated[2].card.actualDeptLocation, '门诊楼 4 层 A 区')
  assert.equal(updated[2].card.registerSource, 'agent')
  assert.equal(updated[2].card.modifiable, true)
})

check('reconcileDisconnect：服务端已 closed 且存在代挂成功卡时收敛为 recovered + justBooked', () => {
  const result = reconcileDisconnect({
    session: { id: 's1', status: 'closed', booked: true, actualDept: '神经内科' },
    cards: [
      { recordId: 'r1', deptId: 'd-neuro', dept: '神经内科', booked: true, actualDept: '神经内科', registerSource: 'agent', modifiable: true }
    ],
    bookingCards: [
      {
        recordId: 'r1',
        afterMessageIndex: 3,
        deptId: 'd-neuro',
        deptName: '神经内科',
        location: '门诊楼 4 层 A 区',
        registerSource: 'agent',
        modifiable: true,
        isTop1: true,
        alerts: []
      }
    ]
  })

  assert.equal(result.recovered, true)
  assert.equal(result.justBooked, true)
  assert.equal(result.booking.recordId, 'r1')
  assert.equal(result.booking.deptName, '神经内科')
  assert.equal(result.booking.modifiable, true)
})

check('reconcileDisconnect：服务端已 closed 且仅有已挂号结论卡（如 manual 或缺 bookingCards）同样收敛', () => {
  const result = reconcileDisconnect({
    session: { id: 's2', status: 'closed', booked: true, actualDept: '消化内科' },
    cards: [
      {
        recordId: 'r2',
        deptId: 'd-neuro',
        dept: '神经内科',
        booked: true,
        actualDept: '消化内科',
        actualDeptLocation: '门诊楼 3 层 A 区',
        registerSource: 'manual',
        modifiable: false
      }
    ],
    bookingCards: []
  })

  assert.equal(result.recovered, true)
  assert.equal(result.justBooked, true)
  assert.equal(result.booking.recordId, 'r2')
  assert.equal(result.booking.deptName, '消化内科')
  assert.equal(result.booking.registerSource, 'manual')
  assert.equal(result.booking.modifiable, false)
})

check('reconcileDisconnect：会话仍 ongoing 或拉取失败（null）不收敛，保持错误重试态', () => {
  assert.deepEqual(reconcileDisconnect(null), { recovered: false, justBooked: false, booking: null })
  assert.deepEqual(reconcileDisconnect(undefined), { recovered: false, justBooked: false, booking: null })
  assert.deepEqual(
    reconcileDisconnect({
      session: { id: 's1', status: 'ongoing', booked: false },
      cards: [{ recordId: 'r1', booked: false }],
      bookingCards: []
    }),
    { recovered: false, justBooked: false, booking: null }
  )
  assert.deepEqual(
    reconcileDisconnect({
      session: { id: 's1', status: 'closed', booked: false },
      cards: [],
      bookingCards: []
    }),
    { recovered: false, justBooked: false, booking: null }
  )
})

check('buildBookingModifyQuery：从结论卡条目或代挂卡正确构造 /register query', () => {
  const fromCardEntry = buildBookingModifyQuery({
    recordId: 'r10',
    card: {
      deptId: 'd-neuro',
      dept: '神经内科',
      top3: [
        { deptId: 'd-digest', name: '消化内科', pct: 20 },
        { deptId: 'd-neuro', name: '神经内科', pct: 75 }
      ]
    }
  })
  assert.deepEqual(fromCardEntry, {
    recordId: 'r10',
    deptId: 'd-neuro',
    rec: 'd-neuro,d-digest'
  })

  // 代挂卡挂了备选 Top2（isTop1=false）且没有关联 card 时，不把实际科室错当推荐 Top1 塞进 deptId
  const fromTop2Booking = buildBookingModifyQuery({
    recordId: 'r11',
    deptId: 'd-digest',
    isTop1: false
  })
  assert.deepEqual(fromTop2Booking, { recordId: 'r11' })

  // 代挂卡挂了备选 Top2 但传入了对应的结论卡条目时，带上原推荐 Top1 与 Top3 顺序
  const fromTop2WithCard = buildBookingModifyQuery(
    { recordId: 'r11', deptId: 'd-digest', isTop1: false },
    {
      recordId: 'r11',
      card: {
        deptId: 'd-neuro',
        dept: '神经内科',
        top3: [
          { deptId: 'd-neuro', name: '神经内科', pct: 70 },
          { deptId: 'd-digest', name: '消化内科', pct: 25 }
        ]
      }
    }
  )
  assert.deepEqual(fromTop2WithCard, {
    recordId: 'r11',
    deptId: 'd-neuro',
    rec: 'd-neuro,d-digest'
  })

  // 代挂卡挂了 Top1 且无关联卡时，携带 Top1 deptId
  const fromTop1Booking = buildBookingModifyQuery({
    recordId: 'r12',
    deptId: 'd-neuro',
    isTop1: true
  })
  assert.deepEqual(fromTop1Booking, { recordId: 'r12', deptId: 'd-neuro' })
})

console.log(`\n✓ 对话内代挂与断连对账纯规则 ${count} 组断言全部通过`)
