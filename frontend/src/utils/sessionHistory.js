// 主区和归档区使用同一个筛选条件。保留服务端顺序，计数取自筛选后的实际条目。
export function filterSessionDays(days, tab, query) {
  const keyword = query.trim().toLowerCase()
  if (tab === 'all' && !keyword) return days
  return days.map(day => ({
    ...day,
    sessions: day.sessions.filter(session =>
      (tab !== 'booked' || session.booked) &&
      (!keyword || (session.firstComplaint || '').toLowerCase().includes(keyword))
    )
  })).filter(day => day.sessions.length)
}

export function countSessions(days) {
  return days.reduce((total, day) => total + day.sessions.length, 0)
}

// 按后端分组的就诊日展示，避免把日期当成 UTC 时间再换算成本地日期。
export function formatSessionDate(date, currentYear = new Date().getFullYear()) {
  const [year, month, day] = String(date).split('-')
  if (!day) return date
  const prefix = Number(year) === currentYear ? '' : year + '年'
  return `${prefix}${Number(month)}月${Number(day)}日`
}
