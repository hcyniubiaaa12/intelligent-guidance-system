const COMPANION_TIPS = Object.freeze({
  reply: '助手已回复，点击查看对话。',
  booking: '已为您完成挂号，可在「我的挂号」查看详情与院区路线。',
  card: '导诊建议已生成，可查看科室位置或前往挂号。',
  followup: '补充一下症状细节，建议会更准确哦。'
})

// 纯规则：依据通知偏好与页面聚焦态决定是否响铃、弹系统通知及同步伙伴气泡文案。
export function resolveTurnNotification(kind, settingsState, isPageFocused) {
  const s = settingsState || {}
  const empty = { shouldSound: false, shouldDesktop: false, companionTip: '' }
  if (kind === 'followup' && s.notifyFollowup === false) return empty
  if (kind === 'booking' && s.notifyBookingConfirm === false) return empty

  const mode = s.turnDoneNotify || 'unfocused'
  const shouldDesktop = mode === 'always' || (mode === 'unfocused' && !isPageFocused)
  const shouldSound = shouldDesktop && s.notifySound !== 'mute'

  const companionTip = mode !== 'off' && s.companionVisible && s.notifyCompanion
    ? (COMPANION_TIPS[kind] || '')
    : ''

  return { shouldSound, shouldDesktop, companionTip }
}

// 代挂同时完成对话和挂号。对话的开关和聚焦规则优先，不能被默认开启的诊前提醒绕开。
export function resolvePatientNotice(kind, state, focused) {
  const turn = COMPANION_TIPS[kind] ? resolveTurnNotification(kind, state, focused) : null
  const booked = kind === 'booking' && state.notifyBookingConfirm && state.turnDoneNotify !== 'off'
  const visit = (kind === 'visit' || booked) && state.notifyVisitCare !== 'off'
  const candidate = kind === 'candidate' && state.notifyProfileCandidate !== 'off'
  const test = kind === 'test'
  const carePush = (kind === 'visit' && state.notifyVisitCare === 'push_and_app') ||
    (candidate && state.notifyProfileCandidate === 'push')
  return {
    kind: visit ? 'visit' : kind,
    desktop: test || carePush || !!turn?.shouldDesktop,
    inApp: visit || (candidate && !carePush),
    sound: (test || carePush || !!turn?.shouldSound) && state.notifySound !== 'mute',
    companionTip: turn?.companionTip || ''
  }
}
