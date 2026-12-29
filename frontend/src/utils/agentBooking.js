/**
 * 患者端对话内代挂与 SSE 断连对账纯函数（零框架/DOM 依赖，可供 Node 自检脚本直接运行）。
 *
 * 职责：
 *  1. 校验并归一化 `register_dept` 工具结果与回放 `BookingCardVO`；
 *  2. 不可变地同步更新消息流中对应结论卡的已代挂 / 可修改状态；
 *  3. SSE 异常中断/超时后，按后端 `GET /api/records/{sessionId}` 事实判定是否静默收敛为已收尾态；
 *  4. 统一构造跳转 `/register` 改科/挂号页的路由 query（避免备选科室错覆盖推荐 Top1）。
 */
import { rankedTop3 } from './conclusion.js'

function trimStr(value) {
  return typeof value === 'string' ? value.trim() : ''
}

/**
 * 归一化硬警报文本数组：
 * - 实时 SSE `tool_result` 载荷下发的是 `string[]`；
 * - 会话回放 `BookingCardVO.alerts` 下发的是 `AlertVO[]`（`{ level, text, ... }`）。
 * 统一滤掉空白与非 hard 级别提醒，返回纯文本数组。
 */
export function normalizeBookingAlerts(alerts) {
  if (!Array.isArray(alerts) || !alerts.length) return []
  const out = []
  for (const item of alerts) {
    if (typeof item === 'string') {
      const text = item.trim()
      if (text) out.push(text)
      continue
    }
    if (item && typeof item === 'object') {
      if (item.level && String(item.level).trim().toLowerCase() !== 'hard') continue
      const text = trimStr(item.text)
      if (text) out.push(text)
    }
  }
  return out
}

/** 校验并归一化代挂成功卡数据（实时载荷与回放 BookingCardVO 共用） */
export function normalizeBookingCard(raw) {
  if (!raw || typeof raw !== 'object') return null
  const recordId = trimStr(raw.recordId)
  const deptId = trimStr(raw.deptId)
  const deptName = trimStr(raw.deptName)
  if (!recordId || !deptId || !deptName) return null
  const registerSource = trimStr(raw.registerSource) || null
  const modifiable =
    typeof raw.modifiable === 'boolean' ? raw.modifiable : registerSource === 'agent'
  return {
    recordId,
    deptId,
    deptName,
    location: trimStr(raw.location),
    registerSource,
    modifiable,
    isTop1: Boolean(raw.isTop1),
    alerts: normalizeBookingAlerts(raw.alerts)
  }
}

/** 从 SSE `tool_result` 事件中提取 `register_dept` 代挂成功载荷；失败或非代挂事件返回 null */
export function extractAgentBooking(toolResultEvent) {
  if (!toolResultEvent || toolResultEvent.tool !== 'register_dept' || toolResultEvent.ok !== true) {
    return null
  }
  return normalizeBookingCard(toolResultEvent.payload)
}

/**
 * 不可变地把代挂结果同步到消息流中对应的结论卡条目上。
 * 未命中的条目保持原对象引用不变（流式 delta 正在写入的占位气泡不受影响）。
 */
export function applyBookingToEntries(entries, booking) {
  if (!Array.isArray(entries)) return []
  if (!booking?.recordId) return entries.slice()
  return entries.map((entry) => {
    if (!entry || entry.type !== 'card' || entry.recordId !== booking.recordId) {
      return entry
    }
    const prev = entry.card && typeof entry.card === 'object' ? entry.card : {}
    return {
      ...entry,
      card: {
        ...prev,
        booked: true,
        actualDeptId: booking.deptId || prev.actualDeptId || '',
        actualDept: booking.deptName || prev.actualDept || '',
        actualDeptLocation: booking.location || prev.actualDeptLocation || '',
        registerSource: booking.registerSource ?? prev.registerSource ?? null,
        modifiable: Boolean(booking.modifiable)
      }
    }
  })
}

/**
 * SSE 异常中断/超时后的会话状态对账收敛判定：
 * - 服务端 `session.status === 'closed'` 且存在已挂号记录（优先取 `bookingCards`，其次已挂号 `cards`，再兜底 `session.booked`）
 *   → `{ recovered: true, justBooked: true, booking }`，前端静默收敛为只读收尾态，不误报错误；
 * - 服务端仍 `ongoing`、未挂号或拉取失败（`null`）→ `{ recovered: false, justBooked: false, booking: null }`，保留错误重试态。
 */
export function reconcileDisconnect(sessionDetail) {
  if (!sessionDetail || typeof sessionDetail !== 'object') {
    return { recovered: false, justBooked: false, booking: null }
  }
  const session = sessionDetail.session
  if (!session || session.status !== 'closed') {
    return { recovered: false, justBooked: false, booking: null }
  }

  if (Array.isArray(sessionDetail.bookingCards)) {
    for (const raw of sessionDetail.bookingCards) {
      const normalized = normalizeBookingCard(raw)
      if (normalized) {
        return { recovered: true, justBooked: true, booking: normalized }
      }
    }
  }

  if (Array.isArray(sessionDetail.cards)) {
    const bookedCard =
      sessionDetail.cards.find(
        (c) => c?.booked && (c.registerSource === 'agent' || c.registerSource === 'agent_modified')
      ) || sessionDetail.cards.find((c) => c?.booked)
    if (bookedCard) {
      const registerSource = trimStr(bookedCard.registerSource) || null
      return {
        recovered: true,
        justBooked: true,
        booking: {
          recordId: trimStr(bookedCard.recordId),
          deptId: trimStr(bookedCard.actualDeptId || bookedCard.deptId),
          deptName: trimStr(bookedCard.actualDept || bookedCard.dept),
          location: trimStr(bookedCard.actualDeptLocation),
          registerSource,
          modifiable:
            typeof bookedCard.modifiable === 'boolean'
              ? bookedCard.modifiable
              : registerSource === 'agent',
          isTop1: Boolean(bookedCard.actualDept && bookedCard.actualDept === bookedCard.dept),
          alerts: normalizeBookingAlerts(bookedCard.alerts)
        }
      }
    }
  }

  if (session.booked === true) {
    return { recovered: true, justBooked: true, booking: null }
  }

  return { recovered: false, justBooked: false, booking: null }
}

/**
 * 构造跳转 `/register` 的路由 query（`{ recordId, deptId?, rec? }`）。
 *
 * 注意：`SimRegister.vue` 将 `query.deptId` 视作「原推荐 Top1 科室 id」。
 * 因此当输入为挂了备选 Top2/3 的代挂卡（`isTop1 === false`）且无关联结论卡时，
 * 刻意不把 `booking.deptId` 填进 `query.deptId`，让挂号页从 `register-status` 的 `recDeptId/recTop3` 回落。
 */
export function buildBookingModifyQuery(bookingOrCard, fallbackCardEntry = null) {
  if (!bookingOrCard || typeof bookingOrCard !== 'object') return {}
  const recordId = trimStr(bookingOrCard.recordId)
  if (!recordId) return {}

  const card =
    (bookingOrCard.card && typeof bookingOrCard.card === 'object' ? bookingOrCard.card : null) ||
    (fallbackCardEntry?.card && typeof fallbackCardEntry.card === 'object' ? fallbackCardEntry.card : null)

  let deptId = ''
  if (card) {
    deptId = trimStr(card.deptId)
  } else if (trimStr(bookingOrCard.recDeptId)) {
    deptId = trimStr(bookingOrCard.recDeptId)
  } else if (bookingOrCard.isTop1 !== false) {
    deptId = trimStr(bookingOrCard.deptId)
  }

  let recList = []
  if (card && Array.isArray(card.top3)) {
    recList = rankedTop3(card).map((c) => trimStr(c?.deptId)).filter(Boolean)
  } else if (Array.isArray(bookingOrCard.top3)) {
    recList = rankedTop3(bookingOrCard).map((c) => trimStr(c?.deptId)).filter(Boolean)
  } else if (Array.isArray(bookingOrCard.rec)) {
    recList = bookingOrCard.rec.map((id) => trimStr(id)).filter(Boolean)
  } else if (typeof bookingOrCard.rec === 'string') {
    recList = bookingOrCard.rec.split(',').map((id) => id.trim()).filter(Boolean)
  }

  const query = { recordId }
  if (deptId) query.deptId = deptId
  if (recList.length) query.rec = [...new Set(recList)].join(',')
  return query
}
