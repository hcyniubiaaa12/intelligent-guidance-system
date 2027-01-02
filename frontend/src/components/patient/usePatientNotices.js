import { inject, onBeforeUnmount, provide, ref, watch } from 'vue'
import { useSettingsStore } from '../../stores/settings'
import { getPendingCandidateIds } from '../../api/memory'
import { resolvePatientNotice } from '../../utils/turnNotify'
import { playNotifySound } from '../../utils/notifySound'

// 与工作区入口采用同一约定，开发时父布局和懒加载页面热更新后仍使用同一个键。
const noticesKey = Symbol.for('guide.patient.notices')
export const usePatientNotices = () => inject(noticesKey)

function desktopPermission() {
  return typeof Notification === 'undefined' ? 'unsupported' : Notification.permission
}

// 只在已登录的患者工作区存活，通知和待确认项标识都不写入浏览器存储。
export function providePatientNotices(owner, openTarget) {
  const settings = useSettingsStore()
  const messages = ref([])
  const permission = ref(desktopPermission())
  const receipt = ref('')
  const desktop = new Map()
  const deferred = new Map()
  let sequence = 0
  let latestDesktop = 0
  let previousCandidates = null
  let scheduleCandidateCheck = () => {}

  function refreshPermission() {
    const current = desktopPermission()
    if (permission.value !== current) receipt.value = ''
    permission.value = current
  }

  async function requestPermission() {
    if (desktopPermission() === 'default') {
      try {
        await Notification.requestPermission()
      } catch {
        // 仍使用浏览器的实际状态，无法授权时退回站内。
      }
    }
    refreshPermission()
  }

  function expire(id) {
    messages.value = messages.value.filter(item => item.id !== id)
  }

  function dismiss(id) {
    expire(id)
    for (const [item, { message }] of desktop) {
      if (message.id === id) release(item, true)
    }
  }

  function release(item, close = false) {
    const record = desktop.get(item)
    if (!record) return false
    desktop.delete(item)
    clearTimeout(record.timer)
    if (record.timer != null && latestDesktop === record.message.id) receipt.value = ''
    item.onclick = item.onerror = item.onclose = item.onshow = null
    if (close) {
      try { item.close() } catch { /* 系统已回收通知时仍要完成会话清理。 */ }
    }
    return true
  }

  function clear() {
    deferred.clear()
    messages.value = []
    receipt.value = ''
    for (const item of desktop.keys()) release(item, true)
  }

  // 撤销同一事件的全部渠道，包括尚在等待系统回执的补发计时器。
  function clearKind(kind) {
    messages.value = messages.value.filter(item => item.kind !== kind)
    for (const [item, { message }] of desktop) {
      if (message.kind !== kind) continue
      if (latestDesktop === message.id) receipt.value = ''
      release(item, true)
    }
  }

  function candidatesSeen(ids) {
    if (!owner.value || !settings.ready || settings.state.notifyProfileCandidate === 'off') return
    previousCandidates = new Set(ids)
    clearKind('candidate')
  }

  function notify(kind, summary = '', sessionId = '', target = null) {
    if (!owner.value) return
    // 首屏缓存只用于外观。等待本人设置确认后再决定是否提醒，授权测试仍可主动触发。
    if (kind !== 'test' && !settings.ready) {
      if (!settings.syncError) deferred.set(kind, { summary, sessionId, target })
      return
    }
    const state = settings.state
    const focused = !document.hidden && document.hasFocus()
    const plan = resolvePatientNotice(kind, state, focused)
    if (plan.companionTip) settings.addCompanionCard(sessionId, kind, summary || plan.companionTip)
    if (plan.sound) playNotifySound(state.notifySound)
    if (!plan.inApp && !plan.desktop) return
    const message = { id: ++sequence, kind: plan.kind, source: kind, sessionId, target }
    // 每类只保留最新提醒，旧回执不能覆盖新提醒或在切换账号后重新弹出。
    clearKind(message.kind)
    function showInApp() {
      if (messages.value.some(item => item.id === message.id)) return
      messages.value = [...messages.value, message].slice(-2)
    }
    if (plan.inApp) showInApp()
    if (!plan.desktop) return
    latestDesktop = message.id
    refreshPermission()
    const fallback = reason => {
      if (latestDesktop === message.id) receipt.value = reason || ''
      if (!plan.inApp) showInApp()
    }
    if (permission.value !== 'granted') return fallback()
    receipt.value = '已请求桌面通知，正在等待浏览器确认。'
    // 锁屏上只显示通用提示。摘要、科室、候选内容、会话标识都不能传给系统。
    try {
      const item = new Notification('医向导', {
        body: kind === 'test' ? '这是一条测试通知。' : '您有一条新提醒，打开医向导查看。',
        silent: true
      })
      const record = { message, timer: setTimeout(() => {
        if (release(item, true)) fallback('未收到桌面通知回执，已使用站内提醒。')
      }, 4000) }
      desktop.set(item, record)
      item.onshow = () => {
        if (!desktop.has(item)) return
        clearTimeout(record.timer)
        record.timer = null
        if (latestDesktop === message.id) {
          const time = new Date().toLocaleTimeString('zh-CN', { hour12: false })
          receipt.value = time + (kind === 'test' ? ' 浏览器已确认显示测试通知。' : ' 浏览器已确认显示桌面通知。')
        }
      }
      item.onclose = () => {
        if (release(item) && record.timer != null) fallback('桌面通知未显示，已使用站内提醒。')
      }
      item.onerror = () => {
        if (release(item)) fallback('桌面通知发送失败，已使用站内提醒。')
      }
      item.onclick = () => {
        if (!release(item, true)) return
        window.focus()
        if (kind === 'test') return
        // 目标打开后统一由布局移除。弹层、未发草稿暂时挡住跳转时，保留可再次点击的入口。
        showInApp()
        void openTarget(message)
      }
    } catch {
      fallback('此设备无法显示桌面通知，已使用站内提醒。')
    }
  }

  watch(() => [settings.ready, settings.syncError], ([ready, error]) => {
    if (error) deferred.clear()
    if (!ready) return
    for (const [kind, { summary, sessionId, target }] of deferred) notify(kind, summary, sessionId, target)
    deferred.clear()
  })

  watch(() => settings.state, state => {
    messages.value = messages.value.filter(message => {
      const plan = resolvePatientNotice(message.source, state, false)
      return plan.kind === message.kind && (plan.inApp || plan.desktop)
    })
    for (const [item, { message }] of desktop) {
      const plan = resolvePatientNotice(message.source, state, false)
      if (plan.kind !== message.kind || !plan.desktop) {
        if (latestDesktop === message.id) receipt.value = ''
        release(item, true)
      }
    }
  })

  // 首次成功读取只建立基线。抽取异步完成，按标识检测新增，不能把重排、移除或失败当成新增。
  watch(() => owner.value && settings.ready && settings.state.notifyProfileCandidate !== 'off'
    ? owner.value : '', (username, _, cleanup) => {
    if (!username) return
    const controller = new AbortController()
    let reading = false
    let followUpTimers = []
    function clearFollowUp() {
      for (const id of followUpTimers) window.clearTimeout(id)
      followUpTimers = []
    }
    async function checkCandidates() {
      if (reading || controller.signal.aborted) return
      if (document.hidden && !(permission.value === 'granted' && settings.state.notifyProfileCandidate === 'push')) return
      reading = true
      const baseline = previousCandidates
      try {
        const ids = await getPendingCandidateIds(controller.signal)
        if (controller.signal.aborted || !Array.isArray(ids) || owner.value !== username) return
        // 轮询期间患者可能已在档案页查看或处理了这些项，迟到的快照不能覆盖已读状态。
        if (baseline !== previousCandidates) return
        if (baseline && ids.some(id => !baseline.has(id))) {
          clearFollowUp()
          notify('candidate')
        }
        if (!ids.length && baseline?.size) clearKind('candidate')
        previousCandidates = new Set(ids)
      } catch {
        // 保留上次成功的快照，下一次聚焦或定时检查再试。
      } finally {
        reading = false
      }
    }
    function onVisibilityChange() {
      if (!document.hidden) void checkCandidates()
    }
    // 对话结束后后端异步抽取候选，短间隔补查可更快提醒，命中新增或清理时立即取消后续重试。
    scheduleCandidateCheck = () => {
      clearFollowUp()
      for (const delay of [3000, 8000, 15000]) {
        followUpTimers.push(window.setTimeout(() => {
          void checkCandidates()
        }, delay))
      }
    }
    void checkCandidates()
    const timer = window.setInterval(checkCandidates, 60000)
    window.addEventListener('focus', checkCandidates)
    document.addEventListener('visibilitychange', onVisibilityChange)
    cleanup(() => {
      controller.abort()
      clearFollowUp()
      scheduleCandidateCheck = () => {}
      previousCandidates = null
      window.clearInterval(timer)
      window.removeEventListener('focus', checkCandidates)
      document.removeEventListener('visibilitychange', onVisibilityChange)
    })
  }, { immediate: true })

  watch(owner, clear, { flush: 'sync' })
  window.addEventListener('focus', refreshPermission)
  onBeforeUnmount(() => {
    clear()
    window.removeEventListener('focus', refreshPermission)
  })
  provide(noticesKey, { permission, receipt, requestPermission, notify, candidatesSeen, scheduleCandidateCheck: () => scheduleCandidateCheck() })
  return { messages, dismiss, expire }
}
