<template>
  <aside
    id="patient-side"
    class="p-chat__side"
    :role="mobileOpen ? 'dialog' : undefined"
    :aria-modal="mobileOpen || undefined"
    aria-label="会话列表"
    @keydown.esc="mobileOpen && emit('close-mobile')"
    @keydown.tab="onDrawerTab"
    :class="{ 'is-open': mobileOpen, 'is-collapsed': isDesktop && sideHidden }"
    @click.self="emit('close-mobile')"
  >
    <!-- 桌面端收起态：64px 精简垂直停靠轨（展开 / 新咨询 / 健康档案 / 登录） -->
    <div class="p-chat__rail">
      <button class="p-chat__railbrand" title="智能导诊（点击展开）" aria-label="智能导诊" @click="toggleSide">
        <img :src="guideAvatar" alt="" width="36" height="36" />
      </button>
      <span class="p-chat__railsep" aria-hidden="true" />
      <button class="p-chat__iconbtn" title="展开侧栏" aria-label="展开侧栏" @click="toggleSide">
        <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
          <rect x="1.5" y="2.5" width="13" height="11" rx="2" stroke="currentColor" stroke-width="1.3" />
          <path d="M5.8 2.5v11" stroke="currentColor" stroke-width="1.3" />
          <path d="M9.2 6.2 11 8l-1.8 1.8" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
      </button>
      <button class="p-chat__railnew" title="新的咨询" aria-label="新的咨询" @click="startNew">
        <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
          <path d="M8 3.2v9.6M3.2 8h9.6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
        </svg>
      </button>

      <div class="p-chat__railfoot">
        <button
          v-if="isGuest"
          class="p-chat__iconbtn"
          title="去登录"
          aria-label="去登录"
          @click="emit('login')"
        >
          <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <rect x="3.2" y="6.9" width="9.6" height="7.1" rx="2.2" stroke="currentColor" stroke-width="1.4" />
            <path d="M5.6 6.9V5.1a2.4 2.4 0 0 1 4.8 0v1.8" stroke="currentColor" stroke-width="1.4" />
          </svg>
        </button>
        <button
          v-else
          class="p-chat__iconbtn"
          title="健康档案"
          aria-label="健康档案"
          @click="emit('open-profile')"
        >
          <svg width="16" height="16" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <rect x="2.5" y="3.5" width="15" height="13" rx="2.2" />
            <circle cx="8" cy="8.4" r="1.8" />
            <path d="M4.9 14c.6-1.6 1.8-2.4 3.1-2.4s2.5.8 3.1 2.4M12.8 7.8h2.6M12.8 10.8h2.6" />
          </svg>
        </button>
      </div>
    </div>

    <div class="p-chat__sidebox">
      <!-- 侧栏品牌抬头 + 折叠按钮 -->
      <div class="p-chat__hd">
        <img class="p-chat__logo" :src="guideAvatar" alt="" width="36" height="36" />
        <span class="p-chat__brand">智能导诊</span>
        <button class="p-chat__iconbtn p-chat__foldbtn" title="收起侧栏" aria-label="收起侧栏" @click="toggleSide">
          <svg width="15" height="15" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <rect x="1.5" y="2.5" width="13" height="11" rx="2" stroke="currentColor" stroke-width="1.3" />
            <path d="M5.8 2.5v11" stroke="currentColor" stroke-width="1.3" />
            <path d="M10.8 6.2 9 8l1.8 1.8" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
        <button ref="closeButton" type="button" class="p-chat__iconbtn p-chat__closebtn" title="关闭会话列表" aria-label="关闭会话列表" @click="emit('close-mobile')">
          <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M3.5 3.5 12.5 12.5M12.5 3.5 3.5 12.5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
          </svg>
        </button>
      </div>

      <!-- 主操作：发起新的咨询 -->
      <button class="p-chat__new" @click="startNew">
        <svg width="18" height="18" viewBox="0 0 16 16" fill="none" aria-hidden="true">
          <path d="M8 3.2v9.6M3.2 8h9.6" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
        </svg>
        <span>新的咨询</span>
      </button>

      <!-- 我的就诊标题 + 视图切换 + 即时搜索过滤（仅已登录态显示） -->
      <div v-if="!isGuest" class="p-chat__sidehd">
        <div class="p-eyebrow p-chat__lb">
          就诊记录<b v-if="!loadError && !loading"> · {{ countText }}</b>
        </div>
        <div class="p-switch p-chat__tabs" role="group" aria-label="就诊记录筛选" :class="{ 'is-second': tab === 'booked' }">
          <button :aria-pressed="tab === 'all'" @click="tab = 'all'">全部对话</button>
          <button :aria-pressed="tab === 'booked'" @click="tab = 'booked'">挂号历史</button>
        </div>
        <div v-if="total >= 5 || archivedDays.length > 0" class="p-chat__search">
          <svg class="p-chat__searchic" width="13" height="13" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <circle cx="7.2" cy="7.2" r="4.8" stroke="currentColor" stroke-width="1.4" />
            <path d="m11 11 3.2 3.2" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
          </svg>
          <input
            v-model="searchQuery"
            type="text"
            class="p-chat__searchin"
            placeholder="搜索咨询内容…"
            aria-label="搜索咨询内容"
          />
          <button
            v-if="searchQuery"
            type="button"
            class="p-chat__searchclr"
            aria-label="清空搜索"
            @click="searchQuery = ''"
          >×</button>
        </div>
      </div>

      <div class="p-chat__list">
        <!-- 游客态互斥空态 -->
        <div v-if="isGuest" class="p-chat__guest-history">
          <h2>
            <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M3 4v5h5M3 9a9.3 9.3 0 1 1 .4 7M12 7v5l3 2"/>
            </svg>
            就诊记录
          </h2>
          <p>登录后可查看咨询和挂号记录。</p>
        </div>
        <template v-else>
          <p v-if="loading && !days.length && !archivedDays.length" role="status" class="p-chat__nores">正在加载就诊记录…</p>
          <div v-if="loadError" role="alert" class="p-chat__rail-error">
            就诊记录加载失败
            <button class="p-fold" @click="loadSessions">重新加载</button>
          </div>
          <p v-if="archiveError" role="alert" class="p-chat__rail-error">{{ archiveError }}</p>
          <template v-for="day in shownDays" :key="day.date">
            <div class="p-day">
              <span>{{ shortDate(day.date) }}</span>
              <span class="n">{{ day.sessions.length }} 次{{ isCollapsed(day) ? ' · 已折叠' : '' }}</span>
            </div>
            <div v-for="s in visibleSessions(day)" :key="s.id" class="p-irow">
              <button
                class="p-i"
                :class="{ on: s.id === activeSessionId, dim: !s.hasResult }"
                @click="openSession(s.id)"
              >
                <span class="p-i__x">{{ s.firstComplaint || '（无内容）' }}</span>
                <span class="p-i__q">{{ s.questionCount }} 问</span>
                <span class="p-i__d">{{ hhmm(s.startedAt) }}</span>
              </button>
              <button class="p-irow__act" :disabled="archiving" title="归档后可以随时取回" @click="setArchived(s, true)">归档</button>
            </div>
            <button v-if="isCollapsed(day)" class="p-fold" @click="expandDay(day.date)">
              展开该天全部 {{ day.sessions.length }} 次
            </button>
            <button v-else-if="expanded.has(day.date)" class="p-fold" @click="collapseDay(day.date)">
              收起该天
            </button>
          </template>

          <p v-if="!loading && !loadError && !shownDays.length" class="p-chat__nores">
            {{ searchQuery.trim() ? '没有匹配的就诊记录' : (archivedTotal ? '都收进归档了' : tab === 'booked' ? '还没有挂过号' : '还没有就诊记录') }}
          </p>

          <!-- 归档收纳区 -->
          <template v-if="archivedDaysShown.length">
            <button class="p-fold" @click="archOpen = !archOpen">
              {{ archOpen ? '收起归档' : `已归档 · ${archivedTotal} 次` }}
            </button>
            <template v-if="archOpen || searchQuery.trim()">
              <template v-for="day in archivedDaysShown" :key="day.date">
                <div class="p-day">
                  <span>{{ shortDate(day.date) }}</span>
                  <span class="n">{{ day.sessions.length }} 次</span>
                </div>
                <div v-for="s in day.sessions" :key="s.id" class="p-irow is-arch">
                  <button
                    class="p-i"
                    :class="{ on: s.id === activeSessionId, dim: !s.hasResult }"
                    @click="openSession(s.id)"
                  >
                    <span class="p-i__x">{{ s.firstComplaint || '（无内容）' }}</span>
                    <span class="p-i__q">{{ s.questionCount }} 问</span>
                    <span class="p-i__d">{{ hhmm(s.startedAt) }}</span>
                  </button>
                  <button class="p-irow__act" :disabled="archiving" title="取回主区" @click="setArchived(s, false)">取回</button>
                </div>
              </template>
            </template>
          </template>
        </template>
      </div>

      <button v-if="isGuest" class="p-chat__user is-guest" @click="emit('login')">
        <svg width="23" height="23" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" aria-hidden="true">
          <circle cx="12" cy="8" r="4.25" /><path d="M4.5 21a7.5 7.5 0 0 1 15 0"/>
        </svg>
        登录或注册
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="m9 6 6 6-6 6" />
        </svg>
      </button>
      <div v-else class="p-chat__user">
        <span class="p-chat__uava" aria-hidden="true">{{ initial }}</span>
        <span class="p-chat__uinfo">
          <button class="p-chat__unick" title="看我的挂号历史" @click="emit('open-booked')">{{ name }}</button>
          <button class="p-chat__uprof" title="填写健康档案（选填）" @click="emit('open-profile')">健康档案</button>
        </span>
        <button class="p-chat__uout" title="退出登录" @click="emit('logout')">退出</button>
      </div>
    </div>
  </aside>
</template>

<script setup>
import guideAvatar from '../../assets/patient/guide-avatar.png'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { listSessions, archiveSession } from '../../api/records'

/**
 * 左栏「我的就诊」：会话目录 + 即时搜索 + 64px 桌面垂直停靠轨 + 底部用户卡。
 */
const props = defineProps({
  activeSessionId: { type: [String, Number], default: null },
  nickname: { type: String, default: '' },
  mobileOpen: { type: Boolean, default: false },
  isGuest: { type: Boolean, default: false }
})
const emit = defineEmits([
  'select', 'new', 'close-mobile', 'open-profile', 'open-booked', 'logout', 'archive-change', 'login'
])

const FOLD_OVER = 10
const FOLD_SHOW = 2
const SIDE_HIDDEN_KEY = 'p-chat-side-hidden'
const closeButton = ref(null)
const loading = ref(false)
const loadError = ref(false)
const archiving = ref(false)
const archiveError = ref('')
let requestId = 0

const days = ref([])
const archivedDays = ref([])
const total = ref(0)
const booked = ref(0)
const tab = ref('all')
const searchQuery = ref('')
const expanded = ref(new Set())
const archOpen = ref(false)

const savedSide = localStorage.getItem(SIDE_HIDDEN_KEY)
const sideHidden = ref(savedSide === null ? window.matchMedia('(max-width: 1023px)').matches : savedSide === '1')
const isDesktop = ref(window.matchMedia('(min-width: 768px)').matches)

const name = computed(() => props.nickname || '我的就诊')
const initial = computed(() => (props.nickname || '我').slice(0, 1))
const countText = computed(() => (tab.value === 'all' ? `${total.value} 次` : `${booked.value} 次挂号`))

const shownDays = computed(() => filterSessions(days.value))
const archivedDaysShown = computed(() => filterSessions(archivedDays.value))
const archivedTotal = computed(() => archivedDaysShown.value.reduce((sum, d) => sum + d.sessions.length, 0))

function filterSessions(list) {
  const q = searchQuery.value.trim().toLowerCase()
  if (tab.value === 'all' && !q) return list
  return list
    .map((d) => ({
      ...d,
      sessions: d.sessions.filter((s) => {
        if (tab.value === 'booked' && !s.booked) return false
        if (q && !(s.firstComplaint || '').toLowerCase().includes(q)) return false
        return true
      })
    }))
    .filter((d) => d.sessions.length > 0)
}

watch(() => props.isGuest, (g) => {
  if (!g) return
  requestId++
  loading.value = false
  loadError.value = false
  archiveError.value = ''
  tab.value = 'all'
  days.value = []
  archivedDays.value = []
  total.value = 0
  booked.value = 0
  searchQuery.value = ''
  archOpen.value = false
  expanded.value = new Set()
}, { immediate: true })

async function loadSessions() {
  if (props.isGuest) return
  const current = ++requestId
  loading.value = true
  loadError.value = false
  try {
    const data = await listSessions()
    if (current !== requestId) return
    days.value = data.days || []
    archivedDays.value = data.archivedDays || []
    total.value = data.totalSessions || 0
    booked.value = data.totalBooked || 0
  } catch {
    if (current === requestId) loadError.value = true
  } finally {
    if (current === requestId) loading.value = false
  }
}

async function setArchived(session, next) {
  if (archiving.value || props.isGuest) return
  archiveError.value = ''
  archiving.value = true
  try {
    await archiveSession(session.id, next)
    if (props.isGuest) return
    if (next) archOpen.value = true
    else if (archivedTotal.value <= 1) archOpen.value = false
    emit('archive-change', { session, archived: next })
    await loadSessions()
  } catch {
    archiveError.value = next ? '归档失败，请重试。' : '取回失败，请重试。'
  } finally {
    archiving.value = false
  }
}

watch(() => props.mobileOpen, async open => {
  if (!open) return
  await nextTick()
  closeButton.value?.focus({ preventScroll: true })
})

function onDrawerTab(event) {
  if (!props.mobileOpen) return
  const buttons = [...event.currentTarget.querySelectorAll('button:enabled, input:enabled')]
    .filter(el => el.getClientRects().length)
  const from = event.shiftKey ? buttons[0] : buttons.at(-1)
  if (!from || event.target !== from) return
  event.preventDefault()
  const to = event.shiftKey ? buttons.at(-1) : buttons[0]
  to.focus()
}

function openSession(id) {
  emit('select', id)
}

function startNew() {
  emit('new')
}

function toggleSide() {
  sideHidden.value = !sideHidden.value
  localStorage.setItem(SIDE_HIDDEN_KEY, sideHidden.value ? '1' : '0')
}

function isCollapsed(day) {
  if (searchQuery.value.trim()) return false
  return day.sessions.length > FOLD_OVER && !expanded.value.has(day.date)
}

function visibleSessions(day) {
  return isCollapsed(day) ? day.sessions.slice(0, FOLD_SHOW) : day.sessions
}

function expandDay(date) {
  expanded.value = new Set([...expanded.value, date])
}

function collapseDay(date) {
  const next = new Set(expanded.value)
  next.delete(date)
  expanded.value = next
}

function hhmm(at) {
  return at ? String(at).slice(11, 16) : ''
}

function shortDate(date) {
  return String(date).slice(5)
}

let desktopMQ = null
const onDesktopChange = (e) => { isDesktop.value = e.matches }

onMounted(() => {
  desktopMQ = window.matchMedia('(min-width: 768px)')
  desktopMQ.addEventListener?.('change', onDesktopChange)
  loadSessions()
})
onBeforeUnmount(() => desktopMQ?.removeEventListener?.('change', onDesktopChange))

defineExpose({ reload: loadSessions, showBooked: () => { tab.value = 'booked' } })
</script>

<style scoped>
/* ---------- 就诊记录与可收起侧栏 ---------- */
.p-chat__side { display: none; }
.p-chat__sidebox {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: transparent;
}
.p-chat__hd {
  flex: none;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 22px 16px 22px 20px;
}
.p-chat__brand {
  font-size: 19px;
  font-weight: 700;
  color: var(--ink);
}
.p-chat__new {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  margin: 4px 16px 24px;
  min-height: 46px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-sm);
  background: var(--surface);
  color: var(--ink);
  cursor: pointer;
  font-family: var(--sans);
  font-size: 15px;
  font-weight: 600;
  letter-spacing: .03em;
  box-shadow: var(--sh-rest);
  transition: background .18s ease, border-color .18s ease, color .18s ease, transform .18s var(--ease-out);
}
.p-chat__new:hover {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  transform: translateY(-1px);
}
.p-chat__new:active { transform: scale(.98); }
.p-chat__guest-history {
  padding: 12px 10px;
  color: var(--ink-3);
  font-size: 13px;
  line-height: 1.7;
}
.p-chat__guest-history h2 {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink-2);
  margin: 0 0 9px;
}
.p-chat__guest-history p { margin: 0; }
.p-chat__rail-error { padding: 12px; font-size: 14px; text-align: center; color: var(--alert); }

.p-chat__sidehd {
  padding: 6px 14px 10px;
}
.p-chat__lb b {
  color: var(--leaf-deep);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.p-chat__tabs { margin-top: 10px; }
.p-chat__tabs button { font-size: 13px; }

/* 即时主诉搜索条 */
.p-chat__search {
  position: relative;
  display: flex;
  align-items: center;
  margin-top: 10px;
}
.p-chat__searchic {
  position: absolute;
  left: 11px;
  color: var(--ink-3);
  pointer-events: none;
}
.p-chat__searchin {
  width: 100%;
  height: 34px;
  padding: 0 28px 0 30px;
  border: 1px solid var(--line);
  border-radius: var(--r-full);
  background: var(--surface-glass);
  font-family: var(--sans);
  font-size: 12px;
  color: var(--ink);
  transition: border-color .18s ease, background .18s ease, box-shadow .18s ease;
}
.p-chat__searchin::placeholder { color: var(--ink-3); }
.p-chat__searchin:focus {
  outline: none;
  background: var(--surface);
  border-color: var(--leaf);
  box-shadow: 0 0 0 3px var(--leaf-glow);
}
.p-chat__searchclr {
  position: absolute;
  right: 4px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: var(--r-full);
  background: transparent;
  color: var(--ink-3);
  font-size: 15px;
  cursor: pointer;
}
.p-chat__searchclr:hover {
  background: var(--hover-soft);
  color: var(--ink);
}

.p-chat__list { flex: 1; min-height: 0; overflow-y: auto; padding: 0 10px; }
.p-chat__nores {
  padding: 44px 12px;
  font-size: 12px;
  color: var(--ink-3);
  text-align: center;
}

/* ---------- 用户入口 ---------- */
.p-chat__user {
  flex: none;
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 8px 12px 14px;
  padding: 11px 13px;
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  background: var(--surface);
  box-shadow: var(--sh-rest);
}
.p-chat__uava {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 10px;
  background: var(--apricot-soft);
  border: 1px solid var(--apricot-line);
  color: var(--apricot-deep);
  font-size: 13px;
  font-weight: 700;
}
.p-chat__uinfo {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 3px;
}
.p-chat__unick,
.p-chat__uprof,
.p-chat__uout {
  max-width: 100%;
  min-height: 0;
  padding: 0;
  border: none;
  background: none;
  cursor: pointer;
  font-family: var(--sans);
  line-height: 1.3;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  transition: color .18s ease;
}
@media (hover: none) {
  .p-chat__unick,
  .p-chat__uprof,
  .p-chat__uout { min-height: 44px; }
  .p-chat__user { padding-block: 4px; }
}
.p-chat__unick {
  font-size: 13px;
  font-weight: 700;
  color: var(--ink);
}
.p-chat__unick:hover { color: var(--leaf-deep); text-decoration: underline; text-underline-offset: 3px; }
.p-chat__uprof { font-size: 13px; font-weight: 500; color: var(--ink-3); }
.p-chat__uprof:hover { color: var(--leaf-deep); }
.p-chat__uout {
  flex: none;
  padding: 4px 8px;
  border-radius: var(--r-full);
  font-size: 11.5px;
  color: var(--ink-3);
}
.p-chat__uout:hover {
  color: var(--alert);
  background: var(--alert-soft);
}

.p-chat__user.is-guest {
  gap: 12px;
  margin: 0 16px;
  padding: 23px 6px;
  border: 0;
  border-radius: 0;
  border-top: 1px solid var(--line-2);
  background: transparent;
  box-shadow: none;
  cursor: pointer;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
  transition: color .2s;
}
.p-chat__user.is-guest svg:last-child {
  margin-left: auto;
  transition: transform .2s var(--ease-out);
}
.p-chat__user.is-guest:hover { color: var(--leaf-deep); }
.p-chat__user.is-guest:hover svg:last-child { transform: translateX(3px); }

/* ---------- 目录条目 ---------- */
.p-day {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 12px 10px 4px;
  font-family: var(--sans);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: .04em;
  color: var(--ink-3);
}
.p-day .n { font-variant-numeric: tabular-nums; }
.p-i {
  position: relative;
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid transparent;
  border-radius: var(--r-sm);
  background: none;
  cursor: pointer;
  text-align: left;
  transition: background .16s ease, box-shadow .16s ease, border-color .16s ease;
}
.p-i:hover { background: var(--hover-rail); }
.p-i.on {
  background: var(--surface);
  border-color: var(--border-subtle);
  box-shadow: var(--sh-rest);
}
.p-i.on::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 9px;
  bottom: 9px;
  width: 3px;
  border-radius: var(--r-full);
  background: var(--leaf);
}
.p-i__x {
  flex: 1;
  min-width: 0;
  padding-left: 4px;
  font-size: 12.5px;
  color: var(--ink);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.p-i.dim .p-i__x { color: var(--ink-2); }
.p-i.on .p-i__x { color: var(--leaf-deep); font-weight: 700; }
.p-i__q,
.p-i__d {
  flex: none;
  font-family: var(--sans);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--ink-3);
}
.p-i__q {
  padding: 1px 7px;
  border-radius: var(--r-full);
  background: var(--rail-pill);
}
.p-fold {
  width: 100%;
  min-height: 40px;
  padding: 8px 12px;
  border: none;
  border-radius: var(--r-sm);
  background: none;
  cursor: pointer;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 600;
  color: var(--leaf-deep);
}
.p-fold:hover { text-decoration: underline; }

.p-irow { position: relative; }
.p-irow__act {
  position: absolute;
  right: 10px;
  top: 50%;
  transform: translateY(-50%);
  padding: 4px 10px;
  border: 1px solid var(--leaf-line);
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  cursor: pointer;
  font-family: var(--sans);
  font-size: 11px;
  font-weight: 600;
  color: var(--leaf-deep);
  opacity: 0;
  transition: opacity .16s ease;
}
.p-irow:hover .p-irow__act,
.p-irow__act:focus-visible { opacity: 1; }
.p-i__d { transition: opacity .16s ease; }
.p-irow:hover .p-i__d { opacity: 0; }
@media (hover: none) {
  .p-irow .p-i { padding-right: 65px; min-height: 48px; }
  .p-irow__act { opacity: 1; min-height: 44px; padding: 0 12px; right: 4px; }
  .p-irow .p-i__d { display: none; }
  .p-fold { min-height: 44px; }
  .p-chat__uout { min-width: 44px; }
}
.p-irow.is-arch .p-i__x { color: var(--ink-2); }

/* ---------- 桌面 64px 精简垂直停靠轨 ---------- */
.p-chat__iconbtn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border: 1px solid transparent;
  border-radius: 10px;
  background: none;
  padding: 0;
  cursor: pointer;
  color: var(--ink-2);
  transition: color .18s ease, background .18s ease, border-color .18s ease;
}
.p-chat__iconbtn:hover {
  color: var(--leaf-deep);
  background: var(--surface);
  border-color: var(--border-subtle);
  box-shadow: var(--sh-rest);
}
.p-chat__foldbtn { display: none; }
.p-chat__closebtn { display: none; }
.p-chat__rail { display: none; }
@media (min-width: 768px) {
  .p-chat__side {
    display: block;
    flex: none;
    overflow: hidden;
    width: 244px;
    border-right: 1px solid var(--line);
    transition: width .24s var(--ease-out);
  }
  .p-chat__sidebox { width: 243px; }
  .p-chat__foldbtn { display: inline-flex; margin-left: auto; }
  .p-chat__side.is-collapsed {
    width: 64px;
    min-width: 64px;
  }
  .p-chat__side.is-collapsed .p-chat__sidebox { display: none; }
  .p-chat__side.is-collapsed .p-chat__rail {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 10px;
    height: 100%;
    padding: 18px 0 16px;
  }
  .p-chat__railbrand {
    flex: none;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 36px;
    height: 36px;
    border: none;
    border-radius: 11px;
    background: transparent;
    padding: 0;
    cursor: pointer;
    color: var(--on-accent);
    transition: transform .18s var(--ease-out);
  }
  .p-chat__railbrand:hover { transform: translateY(-1px); }
  .p-chat__railsep {
    flex: none;
    width: 24px;
    height: 1px;
    background: var(--line);
  }
  .p-chat__railnew {
    flex: none;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 36px;
    height: 36px;
    border: 1px solid var(--line-2);
    border-radius: 11px;
    background: var(--surface);
    color: var(--ink);
    box-shadow: var(--sh-rest);
    cursor: pointer;
    transition: background .18s ease, border-color .18s ease, color .18s ease, transform .18s var(--ease-out);
  }
  .p-chat__railnew:hover {
    background: var(--leaf-soft);
    border-color: var(--leaf);
    color: var(--leaf-deep);
    transform: translateY(-1px);
  }
  .p-chat__railfoot {
    margin-top: auto;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8px;
  }
}

/* ---------- 手机端滑出抽屉 ---------- */
@media (max-width: 767px) {
  .p-chat__closebtn {
    display: inline-flex;
    margin-left: auto;
    width: 44px;
    height: 44px;
  }
  .p-chat__side {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 30;
    overscroll-behavior: contain;
    background: var(--mask);
    opacity: 0;
    visibility: hidden;
    pointer-events: none;
    transition: opacity .2s ease, visibility .2s ease;
  }
  .p-chat__side.is-open {
    opacity: 1;
    visibility: visible;
    pointer-events: auto;
    backdrop-filter: blur(4px);
    -webkit-backdrop-filter: blur(4px);
  }
  .p-chat__sidebox {
    width: 84%;
    max-width: 320px;
    padding-top: env(safe-area-inset-top);
    padding-left: env(safe-area-inset-left);
    padding-bottom: env(safe-area-inset-bottom);
    background: var(--rail);
    border-radius: 0 var(--r-xl) var(--r-xl) 0;
    box-shadow: var(--sh-overlay);
    transform: translateX(-100%);
    transition: transform .28s var(--ease-out);
  }
  .p-chat__side.is-open .p-chat__sidebox { transform: none; }
  .p-chat__list {
    overscroll-behavior: contain;
  }
  .p-chat__searchin {
    height: 44px;
    padding: 0 40px 0 34px;
    font-size: 16px;
  }
  .p-chat__searchic {
    left: 13px;
  }
  .p-chat__searchclr {
    width: 38px;
    height: 38px;
  }
  .p-i {
    min-height: 46px;
  }
}
@media (max-height: 575px) {
  .p-chat__hd { padding-block: 6px; }
  .p-chat__new { margin-block: 0 6px; }
  .p-chat__sidehd { padding-block: 0 4px; }
  .p-chat__tabs, .p-chat__search { margin-top: 4px; }
  .p-chat__user, .p-chat__user.is-guest { padding-block: 4px; min-height: 48px; margin-block: 4px; }
  .p-chat__uinfo { flex-direction: row; align-items: center; gap: 12px; }
  .p-chat__uprof { flex: none; }
  .p-chat__sidebox { overflow-y: auto; }
  .p-chat__list { flex-shrink: 0; min-height: 90px; }
}
</style>
