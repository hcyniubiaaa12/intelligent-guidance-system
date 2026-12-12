// 发言限制（临时禁言）的纯规则。
// 只信服务端给的 remainingSeconds：倒计时从它起算，前端不解析说明文案、不自行比较截止时间
// （客户端时钟可能偏快/偏慢，提前放行会把「禁言中」误判成可发言）。
export const MUTE_TICK_MS = 1000

/**
 * 归一化发言限制载荷（GET /chat/restriction 或 SSE muted 事件）。
 * @returns {{active: boolean, seconds?: number, message?: string, muteUntil?: string}}
 *   active=true 时 seconds 为向上取整的剩余秒数；muted=false / 秒数非正数一律视为未禁言。
 */
export function normalizeRestriction(payload) {
  if (!payload || payload.muted === false) return { active: false }
  const seconds = Number(payload.remainingSeconds)
  if (!Number.isFinite(seconds) || seconds <= 0) return { active: false }
  return {
    active: true,
    seconds: Math.ceil(seconds),
    message: typeof payload.message === 'string' ? payload.message : '',
    muteUntil: typeof payload.muteUntil === 'string' ? payload.muteUntil : ''
  }
}

/** 秒数 → 倒计时文本（mm:ss；满一小时显示 h:mm:ss），负数按 00:00 处理。 */
export function formatCountdown(totalSeconds) {
  const total = Math.max(0, Math.ceil(Number(totalSeconds) || 0))
  const hours = Math.floor(total / 3600)
  const minutes = Math.floor((total % 3600) / 60)
  const seconds = total % 60
  const two = (n) => String(n).padStart(2, '0')
  return hours > 0 ? `${hours}:${two(minutes)}:${two(seconds)}` : `${two(minutes)}:${two(seconds)}`
}
