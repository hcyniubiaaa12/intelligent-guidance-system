<template>
  <aside
    id="patient-side"
    class="p-chat__side"
    :role="mobileOpen ? 'dialog' : undefined"
    :aria-modal="mobileOpen || undefined"
    aria-label="会话列表"
    @keydown.esc="mobileOpen && emit('close-mobile')"
    @keydown.tab="mobileOpen && trapDialogTab($event)"
    :class="{ 'is-open': mobileOpen, 'is-page': standalone }"
    @click.self="emit('close-mobile')"
  >
    <div class="p-chat__sidebox">
      <div v-if="!standalone" class="p-chat__hd">
        <GuideMark class="p-chat__logo" width="31" height="31" />
        <span class="p-chat__brand">智能导诊</span>
        <button ref="closeButton" type="button" class="p-chat__iconbtn p-chat__closebtn" title="关闭会话列表" aria-label="关闭会话列表" @click="emit('close-mobile')">
          <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M3.5 3.5 12.5 12.5M12.5 3.5 3.5 12.5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
          </svg>
        </button>
        <!-- 横屏时与品牌同排，给列表留出空间。 -->
        <button class="p-chat__new" @click="emit('new')">
          <svg width="18" height="18" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M8 3.2v9.6M3.2 8h9.6" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
          </svg>
          <span>新的咨询</span>
        </button>
      </div>

      <div class="p-chat__railbody">
        <!-- 我的就诊标题 + 视图切换 + 即时搜索过滤（仅已登录态显示） -->
        <div v-if="!isGuest" class="p-chat__sidehd">
          <div class="p-chat__lb">
            <h2 v-if="!standalone">就诊记录</h2>
            <span v-if="!loadError && !loading">{{ countText }}</span>
          </div>
          <div class="p-switch p-chat__tabs" role="group" aria-label="就诊记录筛选" :class="{ 'is-second': tab === 'booked' }">
            <button :aria-pressed="tab === 'all'" @click="tab = 'all'">全部对话</button>
            <button :aria-pressed="tab === 'booked'" @click="tab = 'booked'">挂号历史</button>
          </div>
          <div v-if="total >= 5 || archivedDays.length || searchQuery" class="p-chat__search">
            <svg class="p-chat__searchic" width="13" height="13" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <circle cx="7.2" cy="7.2" r="4.8" stroke="currentColor" stroke-width="1.4" />
              <path d="m11 11 3.2 3.2" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
            </svg>
            <input
              v-model="searchQuery"
              type="text" enterkeyhint="search" autocomplete="off"
              @keydown.enter="!$event.isComposing && $event.target.blur()"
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
                <span>{{ formatSessionDate(day.date) }}</span>
                <span v-if="shownDays.length > 1 || isCollapsed(day)" class="n">{{ day.sessions.length }} 次{{ isCollapsed(day) ? ' · 已折叠' : '' }}</span>
              </div>
              <SessionRow v-for="s in visibleSessions(day)" :key="s.id"
                :session="s" :active="s.id === activeSessionId" :disabled="archiving"
                @select="emit('select', $event)" @archive="setArchived" />
              <button v-if="isCollapsed(day)" class="p-fold" @click="expandDay(day.date)">
                展开该天全部 {{ day.sessions.length }} 次
              </button>
              <button v-else-if="!searchQuery.trim() && day.sessions.length > FOLD_OVER && expanded.has(day.date)" class="p-fold" @click="collapseDay(day.date)">
                收起该天
              </button>
            </template>

            <p v-if="!loading && !loadError && !shownDays.length && !(searchQuery.trim() && archivedTotal)" class="p-chat__nores">
              {{ searchQuery.trim() ? '没有匹配的就诊记录' : (archivedTotal ? '都收进归档了' : tab === 'booked' ? '还没有挂过号' : '还没有就诊记录') }}
            </p>

            <!-- 归档收纳区 -->
            <template v-if="archivedDaysShown.length">
              <p v-if="searchQuery.trim()" class="p-day">已归档 · {{ archivedTotal }} 次</p>
              <button v-else class="p-fold" :aria-expanded="archOpen" @click="archOpen = !archOpen">
                {{ archOpen ? '收起归档' : `已归档 · ${archivedTotal} 次` }}
              </button>
              <template v-if="archOpen || searchQuery.trim()">
                <template v-for="day in archivedDaysShown" :key="day.date">
                  <div class="p-day">
                    <span>{{ formatSessionDate(day.date) }}</span>
                    <span v-if="archivedDaysShown.length > 1" class="n">{{ day.sessions.length }} 次</span>
                  </div>
                  <SessionRow v-for="s in day.sessions" :key="s.id" archived
                    :session="s" :active="s.id === activeSessionId" :disabled="archiving"
                    @select="emit('select', $event)" @archive="setArchived" />
                </template>
              </template>
            </template>
          </template>
        </div>

        <RouterLink v-if="!standalone" class="p-chat__records" to="/records">查看全部记录 →</RouterLink>
        <button v-if="!standalone && isGuest" class="p-chat__user is-guest" @click="emit('login')">
          <svg width="23" height="23" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" aria-hidden="true">
            <circle cx="12" cy="8" r="4.25" /><path d="M4.5 21a7.5 7.5 0 0 1 15 0"/>
          </svg>
          登录或注册
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="m9 6 6 6-6 6" />
          </svg>
        </button>
        <div v-else-if="!standalone" class="p-chat__user">
          <span class="p-chat__uava" aria-hidden="true">{{ initial }}</span>
          <span class="p-chat__uinfo">
            <button class="p-chat__unick" title="看我的挂号历史" @click="emit('open-booked')">{{ name }}</button>
            <button class="p-chat__uprof" title="填写健康档案（选填）" @click="emit('open-profile')">健康档案</button>
          </span>
          <button class="p-chat__uout" aria-label="退出登录" title="退出登录" @click="emit('logout')">退出</button>
        </div>
      </div>
    </div>
  </aside>
</template>

<script setup>
import GuideMark from './GuideMark.vue'
import SessionRow from './SessionRow.vue'
import { computed, nextTick, onMounted, onUpdated, ref, watch } from 'vue'
import { trapDialogTab } from '../../utils/dialogFocus'
import { countSessions, filterSessionDays, formatSessionDate } from '../../utils/sessionHistory'
import { listSessions, archiveSession } from '../../api/records'

const props = defineProps({
  standalone: Boolean,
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


const name = computed(() => props.nickname || '我的就诊')
const initial = computed(() => Array.from(props.nickname?.trim() || '我')[0])
const shownDays = computed(() => filterSessionDays(days.value, tab.value, searchQuery.value))
const archivedDaysShown = computed(() => filterSessionDays(archivedDays.value, tab.value, searchQuery.value))
const archivedTotal = computed(() => countSessions(archivedDaysShown.value))
const countText = computed(() => {
  if (searchQuery.value.trim()) return `找到 ${countSessions(shownDays.value) + archivedTotal.value} 次`
  return tab.value === 'all' ? `共 ${total.value} 次` : `${booked.value} 次挂号`
})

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

// 归档、清空搜索或折叠日期会移除当前按钮。焦点不能留在抽屉之外的 body 上。
onUpdated(() => {
  if (props.mobileOpen && document.activeElement === document.body) {
    closeButton.value?.focus({ preventScroll: true })
  }
})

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

onMounted(loadSessions)

defineExpose({ reload: loadSessions, showBooked: () => { tab.value = 'booked' } })
</script>

<style scoped>
/* ---------- 就诊记录与会话抽屉 ---------- */
.p-chat__records {
  display: block;
  flex: none;
  color: var(--ink);
  padding: 10px 16px;
  text-align: center;
  font-size: 14px;
  text-decoration: none;
}
.p-chat__records:hover { text-decoration: underline; }
.p-chat__side { display: none; }
.p-chat__sidebox {
  container: rail / size;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: transparent;
}
.p-chat__railbody {
  display: flex;
  flex-direction: column;
  min-height: 0;
  flex: 1;
}
.p-chat__hd {
  flex: none;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 22px 9px;
  padding: 22px 16px 24px;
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
  width: 100%;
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
  transform: var(--hover-lift);
}
@media (prefers-reduced-motion: no-preference) {
  .p-chat__new:active { transform: scale(.98); }
}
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
  flex: none;
  padding: 0 14px 8px;
}
.p-chat__lb {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px;
  color: var(--ink-3);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.p-chat__lb h2 { color: var(--ink); font-size: 15px; font-weight: 650; }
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
  scroll-margin-top: 5px;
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

.p-chat__list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 0 10px 8px;
}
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
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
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
.p-chat__user.is-guest:hover svg:last-child { transform: var(--hover-nudge); }

/* ---------- 目录条目 ---------- */
.p-day {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 10px 4px 5px;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  color: var(--ink-3);
}
.p-day .n { font-variant-numeric: tabular-nums; }
.p-fold {
  width: 100%;
  min-height: 44px;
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

/* ---------- 关闭会话列表 ---------- */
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
/* 宽屏对话同样按需打开列表，给输入和阅读留出空间。 */
@media (min-width: 768px) {
  .p-chat__side {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 30;
    background: var(--mask);
    opacity: 0;
    visibility: hidden;
    pointer-events: none;
    transition: opacity .2s, visibility .2s;
  }
  .p-chat__side.is-open { opacity: 1; visibility: visible; pointer-events: auto; backdrop-filter: blur(4px); }
  .p-chat__sidebox {
    width: min(430px, 80vw);
    background: var(--ivory);
    box-shadow: var(--sh-overlay);
    transform: translateX(-100%);
    transition: transform .32s var(--ease);
    padding: 16px;
  }
  .p-chat__side.is-open .p-chat__sidebox { transform: none; }
  .p-chat__closebtn { margin-left: auto; width: 44px; height: 44px; }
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
    inset: var(--vv-offset) 0 auto;
    height: var(--vv-height);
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
    width: min(calc(100% - 44px), 344px);
    padding: env(safe-area-inset-top) 0 env(safe-area-inset-bottom) env(safe-area-inset-left);
    background: linear-gradient(158deg, var(--stage), var(--rail) 74%);
    border-radius: 0 var(--r-xl) var(--r-xl) 0;
    box-shadow: var(--sh-overlay);
    transform: translateX(-100%);
    transition: transform .28s var(--ease-out);
  }
  .p-chat__side.is-open .p-chat__sidebox { transform: none; }
  .p-chat__hd { padding: 14px 16px 24px; row-gap: 14px; }
  .p-chat__closebtn { margin-right: -8px; }
  .p-chat__new {
    border-color: transparent;
    background: var(--leaf-grad);
    color: var(--on-accent);
    box-shadow: var(--sh-primary);
  }
  .p-chat__new:hover { background: var(--leaf-grad-hover); }
  .p-chat__sidehd { padding-inline: 16px; }
  .p-chat__lb h2 { font-size: 16px; }
  .p-chat__tabs {
    border-radius: var(--r-sm);
    box-shadow: none;
    background: var(--bg-subtle);
  }
  .p-chat__tabs::before {
    background: var(--surface);
    border-radius: 10px;
    box-shadow: var(--sh-rest);
  }
  .p-chat__tabs button { font-size: 14px; }
  .p-chat__tabs button[aria-pressed="true"] { color: var(--leaf-deep); font-weight: 650; }
  .p-chat__list { padding-inline: 16px; }
  .p-chat__guest-history { padding-inline: 4px; }
  .p-chat__user.is-guest { min-height: 64px; padding: 10px 2px; }
}
@media (hover: none), (max-width: 767px) {
  .p-chat__iconbtn { min-width: 44px; min-height: 44px; }
  .p-chat__searchin { height: 44px; padding: 0 44px 0 34px; font-size: 16px; }
  .p-chat__searchic { left: 13px; }
  .p-chat__searchclr { width: 44px; height: 44px; right: 0; font-size: 20px; }
  .p-chat__unick, .p-chat__uprof, .p-chat__uout { min-height: 44px; min-width: 44px; }
  .p-chat__user {
    padding: 7px 4px 7px 11px;
    gap: 9px;
    margin: 8px 16px 12px;
  }
  .p-chat__uinfo { flex-direction: row; align-items: center; gap: 6px; }
  .p-chat__unick { text-align: left; font-size: 14px; }
  .p-chat__uprof { margin-left: auto; flex: none; color: var(--leaf-deep); }
  .p-chat__uout { font-size: 13px; }
}
@container rail (max-width: 264px) {
  .p-chat__user { margin-inline: 10px; gap: 6px; }
  .p-chat__uava { width: 28px; height: 28px; }
}
@container rail (max-height: 580px) {
  .p-chat__hd { padding-block: 8px 14px; row-gap: 8px; }
  .p-chat__sidehd { padding-bottom: 2px; }
  .p-chat__tabs, .p-chat__search { margin-top: 6px; }
  .p-chat__user, .p-chat__user.is-guest { margin-block: 4px; padding-block: 2px; min-height: 48px; }
}
@container rail (max-height: 450px) {
  .p-chat__hd { padding: 4px 12px; gap: 6px; }
  .p-chat__brand { font-size: 16px; }
  .p-chat__logo { width: 26px; height: 26px; }
  .p-chat__new { margin-left: auto; width: auto; min-height: 44px; padding: 0 9px; font-size: 13px; gap: 4px; }
  .p-chat__closebtn { order: 1; margin-left: 0; }
  .p-chat__lb { display: none; }
  .p-day { padding-block: 4px 2px; }
}
@container rail (max-height: 450px) and (max-width: 284px) {
  .p-chat__logo { display: none; }
}
@container rail (max-height: 300px) {
  /* 横屏键盘只留一两行时，搜索、记录和账号共用一个滚动区。 */
  .p-chat__railbody { overflow-y: auto; overscroll-behavior: contain; }
  .p-chat__list { flex: 1 0 auto; overflow: visible; }
}

/* 独立记录页沿用抽屉的分页、归档和筛选逻辑。 */
.p-chat__side.is-page {
  display: block;
  position: static;
  height: auto;
  visibility: visible;
  opacity: 1;
  pointer-events: auto;
  background: none;
}
.is-page .p-chat__sidebox {
  container: none;
  width: 100%;
  background: none;
  box-shadow: none;
  transform: none;
  padding: 0;
  height: auto;
}
.is-page .p-chat__sidehd {
  display: flex;
  align-items: center;
  gap: 12px 24px;
  flex-wrap: wrap;
  padding: 0 0 26px;
  border-bottom: 1px solid var(--line);
}
.is-page .p-chat__tabs { order: -1; width: min(100%, 320px); margin: 0; padding: 4px; border-radius: 40px; border: 1px solid var(--wire); background: none; box-shadow: none; }
.is-page .p-chat__tabs::before { background: var(--navy); border-radius: 40px; box-shadow: none; }
.is-page .p-chat__tabs button { min-height: 38px; font-size: 15px; }
.is-page .p-chat__tabs button[aria-pressed="true"] { color: var(--ivory); font-weight: 500; }
.is-page .p-chat__lb { color: var(--ink-2); font-size: 14px; }
.is-page .p-chat__search { margin: 0 0 0 auto; width: min(100%, 320px); }
.is-page .p-chat__searchin { min-height: 46px; background: var(--ivory); border-radius: 23px; }
.is-page .p-chat__list { overflow: visible; padding: 0; }
.is-page .p-day { padding: 30px 0 12px; font-size: 16px; letter-spacing: .04em; color: var(--ink); }
.is-page .p-chat__nores { margin: 8vh 0; font-weight: 350; font-size: clamp(18px, 1.7vw, 28px); text-align: center; letter-spacing: .06em; }
.is-page :deep(.p-irow) { padding: 10px; border-radius: 0; border-bottom: 1px solid var(--line); }
.is-page :deep(.p-i__x) { font-size: 16px; font-weight: 450; line-height: 1.6; }
.is-page :deep(.p-i__meta) { font-size: 14px; }
.is-page :deep(.p-irow__act) { opacity: 1; font-size: 14px; }
@media (max-width: 860px) {
  .is-page .p-chat__sidehd { gap: 14px; }
  .is-page .p-chat__search { width: 100%; }
  .is-page .p-chat__tabs { flex: 1 0 210px; max-width: 310px; }
  .is-page :deep(.p-irow) { padding-inline: 0; }
}
</style>
