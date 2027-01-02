import { defineStore } from 'pinia'
import { computed, onScopeDispose, ref, watch } from 'vue'
import { getUserSettings, saveUserSettings } from '../api/settings'
import {
  DEFAULT_SETTINGS,
  getCompanionMeta,
  normalizeSettings,
  resolveEffectiveTheme,
  resolveFontStack
} from '../utils/patientSettings'

const STORAGE_PREFIX = 'patient_settings_v1:'
const SAVE_DEBOUNCE_MS = 150

function storageKey(username) {
  return STORAGE_PREFIX + (username || 'default')
}

function readCache(username) {
  try {
    const raw = localStorage.getItem(storageKey(username))
    return raw ? normalizeSettings(JSON.parse(raw)) : { ...DEFAULT_SETTINGS }
  } catch {
    return { ...DEFAULT_SETTINGS }
  }
}

function writeCache(username, data) {
  try {
    localStorage.setItem(storageKey(username), JSON.stringify(data))
  } catch {
    // 隐私模式或存储满时不阻塞界面交互。
  }
}

// 患者端设置 store：localStorage 仅作首屏零闪烁缓存，登录后以服务端 user_settings 为事实源。
export const useSettingsStore = defineStore('settings', () => {
  const owner = ref('')
  const loadedOwner = ref('')
  const authenticated = ref(false)
  const state = ref({ ...DEFAULT_SETTINGS })
  const companionCards = ref([])
  const syncError = ref('')

  let loadController = null
  let saveTimer = null
  let saving = null
  let pending = {}
  let workspaceActive = false

  const media = typeof window !== 'undefined' && window.matchMedia
    ? window.matchMedia('(prefers-color-scheme: dark)')
    : null
  const prefersDark = ref(Boolean(media?.matches))

  if (media) {
    const onSchemeChange = (e) => { prefersDark.value = e.matches }
    if (media.addEventListener) media.addEventListener('change', onSchemeChange)
    else if (media.addListener) media.addListener(onSchemeChange)
  }

  const effectiveTheme = computed(() => resolveEffectiveTheme(state.value.colorMode, prefersDark.value))
  const ready = computed(() => authenticated.value && !!owner.value && loadedOwner.value === owner.value)
  const fontStack = computed(() => resolveFontStack(state.value.fontFamily))
  const companion = computed(() => getCompanionMeta(state.value.companionId, state.value))

  // 本地编辑、首次读取和服务器合并结果走同一清理路径。
  watch(state, s => {
    if (!s.companionVisible || !s.notifyCompanion || s.turnDoneNotify === 'off') {
      companionCards.value = []
      return
    }
    companionCards.value = companionCards.value.filter(card =>
      (card.kind !== 'booking' || s.notifyBookingConfirm) && (card.kind !== 'followup' || s.notifyFollowup))
  }, { flush: 'sync' })

  // 其他标签页只在服务器确认后写缓存。收到变化时重新读取，不能直接信任缓存里的通知开关。
  function refreshAfterExternalSave(event) {
    if (workspaceActive && ready.value && !saving && event.key === storageKey(owner.value) && event.newValue) {
      void loadFromServer(owner.value)
    }
  }
  if (typeof window !== 'undefined') {
    window.addEventListener('storage', refreshAfterExternalSave)
    onScopeDispose(() => window.removeEventListener('storage', refreshAfterExternalSave))
  }

  function clearTimers() {
    if (saveTimer != null) {
      clearTimeout(saveTimer)
      saveTimer = null
    }
    loadController?.abort()
    loadController = null
    saving?.abort()
    saving = null
    pending = {}
    syncError.value = ''
  }

  async function loadFromServer(username) {
    loadController?.abort()
    const controller = new AbortController()
    loadController = controller
    try {
      const remote = await getUserSettings(controller.signal)
      if (controller.signal.aborted || !authenticated.value || owner.value !== username) return
      syncError.value = ''
      // 慢 GET 期间只覆盖用户真正编辑的字段，避免用默认值写掉其他设备的设置。
      state.value = normalizeSettings({ ...remote, ...pending })
      loadedOwner.value = username
      writeCache(username, normalizeSettings(remote))
      if (Object.keys(pending).length) scheduleSave()
    } catch {
      if (!controller.signal.aborted) syncError.value = '设置同步失败，当前更改仅在本页生效'
    } finally {
      if (loadController === controller) loadController = null
    }
  }

  function syncSession({ username, isGuest, isAdmin, workspace }) {
    workspaceActive = workspace
    if (isGuest || isAdmin || !username) {
      clearTimers()
      authenticated.value = false
      loadedOwner.value = ''
      owner.value = ''
      companionCards.value = []
      state.value = { ...DEFAULT_SETTINGS }
      return
    }
    const ownerChanged = username !== owner.value
    authenticated.value = true
    if (ownerChanged) {
      clearTimers()
      loadedOwner.value = ''
      owner.value = username
      companionCards.value = []
      state.value = readCache(username)
    }
    if (workspace && loadedOwner.value !== username && !loadController) {
      void loadFromServer(username)
    }
  }

  function syncOwner(username) {
    syncSession({ username, isGuest: !username, isAdmin: false, workspace: Boolean(username) })
  }

  async function flushSave() {
    if (saveTimer != null) {
      clearTimeout(saveTimer)
      saveTimer = null
    }
    if (!authenticated.value || !owner.value || saving || loadController) return
    if (loadedOwner.value !== owner.value) return loadFromServer(owner.value)
    if (!Object.keys(pending).length) return
    const targetOwner = owner.value
    const request = new AbortController()
    saving = request
    const changed = pending
    pending = {}
    try {
      const saved = await saveUserSettings(changed, request.signal)
      if (request.signal.aborted) return
      syncError.value = ''
      // 锁内合并后的完整快照包含其他设备的更新，同时保留请求期间的滑杆输入。
      state.value = normalizeSettings({ ...saved, ...pending })
      writeCache(targetOwner, normalizeSettings(saved))
    } catch {
      if (request.signal.aborted) return
      syncError.value = '设置保存失败，当前更改仅在本页生效'
      pending = { ...changed, ...pending }
    } finally {
      if (saving === request) {
        saving = null
        // 滑杆连拖只排一次最新变更，禁止并行写入乱序覆盖。
        if (!syncError.value && Object.keys(pending).length) scheduleSave()
      }
    }
  }

  function scheduleSave() {
    if (!authenticated.value || !owner.value) return
    if (saveTimer != null) clearTimeout(saveTimer)
    saveTimer = setTimeout(() => {
      saveTimer = null
      void flushSave()
    }, SAVE_DEBOUNCE_MS)
  }

  function update(patch) {
    const merged = normalizeSettings({ ...state.value, ...patch })
    for (const key of Object.keys(patch)) pending[key] = merged[key]
    state.value = merged
    scheduleSave()
  }

  function toggleCompanion(force) {
    const next = typeof force === 'boolean' ? force : !state.value.companionVisible
    update({ companionVisible: next })
  }

  // 仅在当前登录会话内展示最新几次回复，不将对话摘要写进设置缓存。
  function addCompanionCard(sessionId, kind, summary) {
    if (!sessionId || !state.value.companionVisible || !state.value.notifyCompanion || state.value.turnDoneNotify === 'off') return
    dismissCompanionCard(sessionId)
    companionCards.value = [{ sessionId, kind, summary }, ...companionCards.value].slice(0, 5)
  }

  function dismissCompanionCard(sessionId) {
    companionCards.value = companionCards.value.filter(card => card.sessionId !== sessionId)
  }

  function reset() {
    clearTimers()
    authenticated.value = false
    loadedOwner.value = ''
    owner.value = ''
    companionCards.value = []
    state.value = { ...DEFAULT_SETTINGS }
  }

  return {
    state,
    ready,
    syncError,
    companionCards,
    effectiveTheme,
    fontStack,
    companion,
    syncSession,
    syncOwner,
    update,
    flushSave,
    toggleCompanion,
    addCompanionCard,
    dismissCompanionCard,
    reset
  }
})
