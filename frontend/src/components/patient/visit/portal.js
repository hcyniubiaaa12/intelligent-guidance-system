import { computed, inject, provide, reactive, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '../../../stores/user'
import { useChatStore } from '../../../stores/chat'
import { logout } from '../../../api/auth'
import { listDepts } from '../../../api/chat'
import { visitDraft, directoryRows, findDepartment, guideFor } from '../../../utils/visitIndex.js'

const key = Symbol.for('guide.patient.visit')
export const useVisit = () => inject(key)

// 只在患者布局的生命周期内保留选择和草稿。用户主动退出、登录失效时同步清除。
export function provideVisit(go) {
  const router = useRouter()
  const user = useUserStore()
  const chat = useChatStore()
  const state = reactive({
    area: '',
    selection: null,
    incoming: null,
    draft: null,
    record: null,
    hospital: null,
    directory: null,
    loading: false,
    failed: false
  })
  const rows = computed(() => directoryRows(state.directory))
  let generation = 0
  function clear() {
    chat.clearSessionParts()
    chat.clearGuestDraft()
    chat.consumeReplay()
    state.area = ''
    state.selection = state.incoming = state.draft = state.record = null
    state.hospital = null
    state.directory = null
    state.loading = state.failed = false
    generation++
  }
  watch(
    () => user.isGuest,
    (guest) => {
      if (guest) clear()
    },
    { flush: 'sync' }
  )
  async function load() {
    if (user.isGuest || state.loading) return
    const request = ++generation
    state.loading = true
    state.failed = false
    try {
      const data = await listDepts()
      if (request !== generation) return
      if (!Array.isArray(data)) throw new Error('Invalid department list')
      state.directory = data
    } catch {
      if (request === generation) {
        state.failed = true
        state.directory = null
      }
    } finally {
      if (request === generation) state.loading = false
    }
  }
  function department(name) {
    return findDepartment(rows.value, name)
  }
  function locate(row, peers = []) {
    if (!row) return router.push('/departments')
    state.hospital = guideFor(row, peers, state.directory)
  }
  function map(name, peers = []) {
    if (!name) return openTour()
    locate(department(name), peers.map(department))
  }
  function openTour() {
    const { path, query } = router.currentRoute.value
    router.push({ path, query, hash: '#hospital', state: { fromVisit: true } })
  }
  function book(department = '', sample = '', area = '') {
    state.incoming = department || sample || area ? visitDraft({ department, sample, area }) : null
    return router.push('/chat')
  }
  function openRecord(id) {
    state.record = id
    return router.push('/chat')
  }
  async function signOut() {
    try {
      await logout()
    } catch (error) {
      console.warn('[patient] 登出请求失败，清除本机登录信息', error)
    } finally {
      chat.reset()
      user.logout()
      router.replace('/')
    }
  }
  const visit = { go, signOut, state, rows, department, load, locate, map, book, openRecord, openTour }
  provide(key, visit)
  return visit
}
