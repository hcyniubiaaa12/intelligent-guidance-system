<template>
  <aside
    id="patient-side"
    class="rail" :class="{ 'is-small': small, 'is-open': mobileOpen }"
    @keydown.tab="mobileOpen && trapDialogTab($event)"
    @keydown.esc="escape"
    @scroll.self="account = false"
    aria-label="导诊工具"
    :inert="blocked || (phone && !mobileOpen)"
    :role="mobileOpen ? 'dialog' : undefined"
    :aria-modal="mobileOpen || undefined"
  >
    <div class="rail-head">
      <div v-if="!small" class="rail-title identity">
        <span class="identity-mark"><BrandMark /></span>
        <span class="identity-word">
          <b>医<span>向导</span></b
          ><small>CARE GUIDE</small>
        </span>
      </div>
      <button
        ref="closeButton"
        class="square"
        :aria-label="phone ? '关闭侧栏' : small ? '展开侧栏' : '收起侧栏'"
        @click="phone ? emit('close-mobile') : emit('fold')"
      >
        <Icon :name="phone ? 'X' : small ? 'PanelLeftOpen' : 'PanelLeftClose'" :size="20" />
      </button>
    </div>
    <button class="rail-new" aria-label="新建对话" title="新建对话" @click="emit('new')">
      <Icon :name="small ? 'SquarePen' : 'Plus'" :size="21" /><span>新建对话</span>
    </button>
    <div class="rail-actions">
      <button @click="showHistory('all')" aria-label="历史对话" title="历史对话">
        <Icon name="History" /><span>历史对话</span>
      </button>
      <button @click="showHistory('booked')" aria-label="我的挂号" title="我的挂号">
        <Icon name="CalendarCheck" /><span>我的挂号</span>
      </button>
      <button @click="emit('open-profile')" aria-label="健康档案" title="健康档案">
        <Icon name="FileHeart" /><span>健康档案</span>
      </button>
    </div>
    <section class="recent" v-if="!small">
      <div class="recent-heading">
        <h2>最近对话</h2>
        <button class="square" aria-label="搜索对话" @click="showHistory('all')">
          <Icon name="Search" :size="16" />
        </button>
      </div>
      <div class="recent-items">
        <button v-for="draft in drafts" :key="'draft-' + draft.id" @click="emit('restore', draft.id)">
          <span>{{ draft.text || draft.preferred }}</span><time>草稿</time>
        </button>
        <button
          v-for="item in recent"
          :key="item.id"
          :aria-current="activeSessionId === item.id ? 'true' : undefined"
          @click="select(item.id)"
        >
          <span>{{ item.firstComplaint || '未命名对话' }}</span
          ><time :datetime="item.startedAt">{{ item.startedAt?.slice(5, 10) }}</time>
        </button>
        <button v-if="loadError" class="reload" @click="loadSessions">加载失败，点击重试</button>
        <p v-else-if="!recent.length && !drafts.length" role="status">{{ loading ? '正在加载…' : '暂无对话' }}</p>
      </div>
    </section>
    <button class="rail-map" aria-label="3D 医院导览" title="3D 医院导览" @click="emit('tour')">
      <span class="rail-map-image"></span>
      <span class="rail-map-link"><Icon name="Box" :size="19" /><b>3D 医院导览</b><Icon name="ArrowUpRight" :size="17" /></span>
    </button>
    <div class="rail-profile" ref="profile" @focusout="leaveProfile">
      <button
        ref="who"
        class="rail-who"
        :aria-expanded="account"
        :aria-controls="account ? 'patient-account' : undefined"
        aria-label="账户菜单"
        title="账户菜单"
        @click="toggleAccount"
        @keydown.down.prevent="focusAccount"
      >
        <b>{{ initial }}</b>
        <span>{{ name }}<small>患者账号</small></span
        ><Icon name="MoreHorizontal" :size="20" />
      </button>
      <div v-if="account" id="patient-account" class="user-menu" ref="accountMenu" @keydown="moveAccount">
        <button class="account-name" aria-haspopup="dialog" @click="showActivity">
          <b>{{ initial }}</b>
          <span>{{ name }}<small>{{ username ? '@' + username : '患者账号' }}</small></span>
        </button>
        <hr />
        <button class="account-item" @click="toggleCompanion">
          <Icon name="Sparkles" :size="17" />{{ settings.state.companionVisible ? '隐藏智能伙伴' : '显示智能伙伴' }}
          <span class="account-shortcut" aria-hidden="true">Alt+Shift+P</span>
        </button>
        <button class="account-item" aria-haspopup="dialog" @click="showActivity">
          <Icon name="CircleUserRound" :size="18" />个人资料<Icon name="ChevronRight" :size="15" />
        </button>
        <button class="account-item" @click="openSettings">
          <Icon name="Settings" :size="17" />设置
        </button>
        <hr />
        <button class="account-item" @click="emit('logout')"><Icon name="LogOut" :size="17" />退出登录</button>
      </div>
    </div>
  </aside>
  <PatientActivityDialog v-if="activityOpen && !isGuest" ref="activity" @close="activityOpen = false" />
  <dialog ref="history" class="consult-history" aria-labelledby="history-title" @click.self="history.close()">
    <section>
      <header>
        <h2 id="history-title">{{ tab === 'booked' ? '我的挂号' : '历史对话' }}</h2>
        <span v-if="!loadError && !loading">{{ countText }}</span>
        <button aria-label="关闭记录" class="square" autofocus @click="history.close()"><Icon name="X" /></button>
      </header>
      <div class="p-switch p-chat__tabs" role="group" aria-label="就诊记录筛选" :class="{ 'is-second': tab === 'booked' }">
        <button :aria-pressed="tab === 'all'" @click="tab = 'all'">全部对话</button>
        <button :aria-pressed="tab === 'booked'" @click="tab = 'booked'">挂号历史</button>
      </div>
      <div class="p-chat__search">
        <Icon class="p-chat__searchic" name="Search" size="16" />
        <input ref="search" v-model="searchQuery" type="search" enterkeyhint="search" autocomplete="off"
          @keydown.enter="!$event.isComposing && $event.target.blur()"
          class="p-chat__searchin" placeholder="搜索咨询内容…" aria-label="搜索咨询内容" />
      </div>
      <div class="p-chat__list">
        <template v-if="localDrafts.length">
          <p class="p-day">当前页面的草稿</p>
          <button v-for="draft in localDrafts" :key="draft.id" class="draft-row" @click="restore(draft.id)">
            {{ draft.text || draft.preferred }}
          </button>
        </template>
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
            @select="select($event)" @archive="setArchived" />
          <button v-if="isCollapsed(day)" class="p-fold" @click="expandDay(day.date)">
            展开该天全部 {{ day.sessions.length }} 次
          </button>
          <button v-else-if="!searchQuery.trim() && day.sessions.length > FOLD_OVER && expanded.has(day.date)" class="p-fold" @click="collapseDay(day.date)">
            收起该天
          </button>
        </template>

        <p v-if="!loading && !loadError && !shownDays.length && !localDrafts.length && !(searchQuery.trim() && archivedTotal)" class="p-chat__nores">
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
                @select="select($event)" @archive="setArchived" />
            </template>
          </template>
        </template>
      </div>
    </section>
  </dialog>
</template>

<script setup>
import { Icon } from './visit/Icon'
import BrandMark from '../../views/common/BrandMark.vue'
import SessionRow from './SessionRow.vue'
import { computed, defineAsyncComponent, nextTick, onMounted, onBeforeUnmount, onUpdated, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useSettingsStore } from '../../stores/settings'
import { trapDialogTab } from '../../utils/dialogFocus'
import { countSessions, filterSessionDays, formatSessionDate } from '../../utils/sessionHistory'
import { listSessions, archiveSession } from '../../api/records'

// 只在查看个人资料时才加载热力图和滚动数字。
const PatientActivityDialog = defineAsyncComponent(() => import('./PatientActivityDialog.vue'))

const props = defineProps({
  blocked: Boolean,
  drafts: { type: Array, default: () => [] },
  small: Boolean,
  phone: Boolean,
  activeSessionId: { type: [String, Number], default: null },
  nickname: { type: String, default: '' },
  username: { type: String, default: '' },
  mobileOpen: { type: Boolean, default: false },
  isGuest: { type: Boolean, default: false }
})
const emit = defineEmits([
  'select', 'new', 'close-mobile', 'open-profile', 'tour', 'logout', 'archive-change', 'fold', 'restore'
])

const FOLD_OVER = 10
const FOLD_SHOW = 2
const router = useRouter()
const settings = useSettingsStore()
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

const account = ref(false)
const profile = ref(null)
const who = ref(null)
const accountMenu = ref(null)
const activity = ref(null)
const activityOpen = ref(false)
const history = ref(null)
const search = ref(null)
const recent = computed(() => days.value.flatMap(day => day.sessions).slice(0, 12))
const name = computed(() => props.nickname || '我的就诊')
const initial = computed(() => Array.from(props.nickname?.trim() || '我')[0])
const shownDays = computed(() => filterSessionDays(days.value, tab.value, searchQuery.value))
const archivedDaysShown = computed(() => filterSessionDays(archivedDays.value, tab.value, searchQuery.value))
const archivedTotal = computed(() => countSessions(archivedDaysShown.value))
const localDrafts = computed(() => tab.value === 'booked' ? [] :
  props.drafts.filter(d => (d.text || d.preferred).toLowerCase().includes(searchQuery.value.trim().toLowerCase())))
const countText = computed(() => {
  if (localDrafts.value.length) return ''
  if (searchQuery.value.trim()) return `找到 ${countSessions(shownDays.value) + archivedTotal.value} 次`
  return tab.value === 'all' ? `共 ${total.value} 次` : `${booked.value} 次挂号`
})

watch(() => props.isGuest, (g) => {
  if (!g) return
  account.value = false
  activityOpen.value = false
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

async function showHistory(which = 'all') {
  tab.value = which
  searchQuery.value = ''
  archOpen.value = false
  if (props.mobileOpen) emit('close-mobile')
  await nextTick()
  if (!history.value || props.isGuest) return
  history.value.showModal()
  if (!props.phone) search.value?.focus()
  // 其他标签页可能刚挂号或归档。复用进行中的加载，保留当前搜索、筛选和本地草稿。
  if (!loading.value && !archiving.value) void loadSessions()
}
function restore(id) {
  history.value?.close()
  emit('restore', id)
}
function select(id) {
  history.value?.close()
  emit('select', id)
}
// 折叠侧栏和矮屏会单独滚动，菜单用视口定位，避免被窄栏裁掉。
function positionAccount() {
  const menu = accountMenu.value
  if (!menu) return
  const rect = who.value.getBoundingClientRect()
  menu.style.width = Math.max(252, rect.width, 158 + 6.5 * settings.state.uiFontSize) + 'px'
  menu.style.left = Math.max(10, Math.min(rect.left, innerWidth - menu.offsetWidth - 10)) + 'px'
  menu.style.top = Math.max(10, rect.top - menu.offsetHeight - 9) + 'px'
}
function toggleAccount() {
  if (props.isGuest) return
  account.value = !account.value
  if (account.value) nextTick(positionAccount)
}
async function focusAccount() {
  if (!account.value) toggleAccount()
  await nextTick()
  accountMenu.value?.querySelector('button')?.focus()
}
function moveAccount(e) {
  if (!['ArrowUp', 'ArrowDown'].includes(e.key)) return
  e.preventDefault()
  const items = [...accountMenu.value.querySelectorAll('button')]
  const offset = e.key === 'ArrowDown' ? 1 : -1
  items[(items.indexOf(e.target) + offset + items.length) % items.length].focus()
}
function showActivity() {
  account.value = false
  who.value.focus({ preventScroll: true })
  activityOpen.value = true
}
function toggleCompanion() {
  account.value = false
  if (props.mobileOpen) emit('close-mobile')
  settings.toggleCompanion()
}
function openSettings() {
  account.value = false
  if (props.mobileOpen) emit('close-mobile')
  router.push('/settings/appearance')
}
function clickAway(e) {
  if (!profile.value?.contains(e.target)) account.value = false
}
function leaveProfile(e) {
  if (e.relatedTarget && !profile.value.contains(e.relatedTarget)) account.value = false
}
function escape() {
  if (!account.value) {
    if (props.mobileOpen) emit('close-mobile')
    return
  }
  account.value = false
  who.value?.focus()
}
watch(() => [props.mobileOpen, props.small, props.phone], () => { account.value = false })
onMounted(() => {
  document.addEventListener('pointerdown', clickAway)
  window.addEventListener('resize', positionAccount)
  loadSessions()
})
onBeforeUnmount(() => {
  ++requestId
  document.removeEventListener('pointerdown', clickAway)
  window.removeEventListener('resize', positionAccount)
  history.value?.close()
})
function reload() {
  activity.value?.refresh()
  return loadSessions()
}
defineExpose({ reload, showHistory })
</script>

<style scoped>
.rail {
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--settings-rail);
  color: var(--ink);
  border-right: 1px solid var(--settings-border);
  position: relative;
  padding: 0 17px;
  z-index: 4;
}
.rail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 34px 4px 35px 12px;
  flex: none;
}
.rail .rail-title {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-right: 0;
  padding: 0;
}
.rail .rail-title .identity-mark {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  background: var(--white);
  box-shadow: var(--settings-shadow);
}
.rail .rail-title .identity-word {
  gap: 5px;
}
.rail .rail-title b {
  font-size: 22px;
  line-height: 1.08;
  letter-spacing: 0.17em;
}
.rail .rail-title small {
  font-size: 9px;
  letter-spacing: 0.28em;
}
.rail .square {
  color: var(--ink-2);
}
.rail .square:hover,
.rail-actions button:hover,
.recent-items button:hover,
.rail-who:hover {
  background: var(--settings-rail-hover);
  color: var(--ink);
}
.rail-new {
  flex: none;
  background: var(--rail-action);
  color: var(--rail-action-text);
  border-radius: 14px;
  min-height: 47px;
  font-size: calc(var(--patient-ui-size) + 1px);
  letter-spacing: 0.03em;
  gap: 8px;
  font-weight: 530;
}
.rail-new:hover {
  background: var(--rail-action-hover);
}
.rail-actions {
  margin: 19px 0 0;
  display: grid;
  gap: 3px;
}
.rail-actions button,
.recent-items button {
  justify-content: flex-start;
  min-width: 0;
  text-align: left;
  border-radius: 10px;
  gap: 14px;
  height: 44px;
  font-weight: 390;
  padding: 0 15px;
  white-space: nowrap;
}
.rail-actions svg {
  color: var(--ink-2);
}
.recent {
  display: flex;
  flex: 1;
  min-height: 0;
  flex-direction: column;
  margin-top: 19px;
}
.recent-heading {
  border-top: 1px solid var(--settings-border);
  margin: 0 5px;
  padding: 16px 0 7px 10px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex: none;
}
.recent-heading h2 {
  font-size: 12px;
  letter-spacing: 0.1em;
  font-weight: 410;
  color: var(--ink-3);
}
.recent-items {
  overflow: auto;
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-height: 0;
}
.recent-items button {
  color: var(--ink-2);
  width: 100%;
  flex: none;
  justify-content: space-between;
  font-size: var(--patient-ui-size);
  gap: 8px;
  min-height: 39px;
  height: auto;
  padding-block: 6px;
}
.recent-items button[aria-current] {
  background: var(--settings-rail-active);
  color: var(--ink);
  box-shadow: var(--settings-shadow);
}
.recent-items span,
.rail-who span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.recent-items time {
  font-size: 11.5px;
  color: var(--ink-3);
}
.recent-items p {
  font-size: 13px;
  color: var(--ink-3);
  padding: 12px 14px;
}
.rail-map {
  position: relative;
  z-index: 0;
  display: block;
  color: var(--white);
  margin-top: auto;
  min-height: 108px;
  height: clamp(108px, 17svh, 168px);
  flex: none;
  border-radius: 15px;
  overflow: hidden;
  border: 1px solid var(--settings-border);
  isolation: isolate;
  text-align: left;
}
.rail-map-image {
  position: absolute;
  inset: 0;
  z-index: -1;
  background:
    linear-gradient(180deg, transparent 24%, color-mix(in srgb, var(--navy) 15%, transparent) 48%, color-mix(in srgb, var(--night) 92%, transparent) 100%),
    url('../../assets/patient/visit/waterCare.webp') 49% 47% / cover;
  transition: transform 0.7s var(--ease);
}
.rail-map:hover .rail-map-image {
  transform: scale(1.055);
}
.rail-map-link {
  position: absolute;
  bottom: 14px;
  left: 14px;
  right: 14px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.rail-map-link b {
  font-size: 14.5px;
  font-weight: 480;
  letter-spacing: 0.025em;
}
.rail-map-link svg:last-child {
  margin-left: auto;
}
.rail-profile {
  position: relative;
  margin: 19px 0 0;
  padding: 12px 0 max(14px, env(safe-area-inset-bottom));
  border-top: 1px solid var(--settings-border);
}
.rail-who {
  width: 100%;
  display: flex;
  text-align: left;
  justify-content: flex-start;
  gap: 12px;
  padding: 8px;
  border-radius: 12px;
}
.rail-who b, .account-name b {
  display: grid;
  place-items: center;
  border-radius: 50%;
  width: 38px;
  height: 38px;
  background: var(--paper);
  color: var(--copper);
  box-shadow: 0 0 0 1px var(--settings-border);
  font-size: 16px;
  font-weight: 520;
  flex: none;
}
.rail-who span, .account-name span, .account-name small {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.rail-who span {
  font-size: var(--patient-ui-size);
  letter-spacing: 0.03em;
  color: var(--ink);
}
.rail-who small {
  display: block;
  font-size: 11.5px;
  letter-spacing: 0.02em;
  color: var(--ink-3);
}
.rail-who svg {
  margin-left: auto;
  color: var(--ink-2);
}
.rail-who[aria-expanded=true] {
  background: var(--settings-rail-hover);
}
.user-menu {
  position: fixed;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  z-index: 25;
  max-width: calc(100vw - 20px);
  max-height: calc(100dvh - 20px);
  overflow: auto;
  background: var(--settings-dropdown);
  color: var(--ink);
  box-shadow: var(--settings-pop-shadow);
  border: 1px solid var(--settings-border);
  border-radius: 17px;
  padding: 7px;
  transform-origin: bottom left;
  animation: account-in .23s var(--ease);
}
@keyframes account-in {
  from { opacity: 0; transform: translateY(6px) scale(.975); }
}
.user-menu button {
  font-size: var(--patient-ui-size);
  border-radius: 10px;
  text-align: left;
  justify-content: flex-start;
  gap: 11px;
  letter-spacing: .015em;
}
.user-menu button:is(:hover,:focus-visible) {
  background: var(--settings-rail-hover);
}
.user-menu hr {
  height: 1px;
  border: none;
  background: var(--settings-border);
  margin: 5px 8px;
}
.account-name { padding: 9px 10px; line-height: 1.45; font-weight: 510; }
.account-name b { width: 34px; height: 34px; font-size: 15px; }
.account-name small {
  display: block;
  margin-top: 1px;
  font-size: 12px;
  font-weight: 410;
  color: var(--ink-3);
}
.account-item { min-height: 42px; padding: 6px 12px; color: var(--ink); }
.account-item svg + svg {
  margin-left: auto;
  color: var(--ink-3);
  transition: transform .24s var(--ease);
}
.account-item:hover svg + svg { transform: translateX(2px); }
.account-shortcut {
  margin-left: auto;
  font-size: 11.5px;
  color: var(--ink-3);
  white-space: nowrap;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
}
.rail.is-small {
  padding-inline: 15px;
}
.rail.is-small .rail-head {
  padding: 26px 0;
  justify-content: center;
}
.rail.is-small :is(.rail-new, .rail-actions button, .rail-who) {
  justify-content: center;
  padding-inline: 0;
}
.rail.is-small :is(
    .rail-new span,
    .rail-actions span,
    .rail-map-image,
    .rail-map-link b,
    .rail-map-link svg:last-child,
    .rail-who span,
    .rail-who svg
  ) {
  display: none;
}
.rail.is-small .rail-map {
  height: 44px;
  min-height: 44px;
  color: var(--ink);
  background: var(--settings-rail-hover);
  border: 0;
}
.rail.is-small .rail-map-link {
  inset: 0;
  justify-content: center;
}
.rail.is-small .rail-map:hover {
  background: var(--settings-rail-active);
}
@media (max-height: 745px) {
  .rail-head {
    padding-block: 21px 24px;
  }
  .rail-actions {
    margin-top: 14px;
    gap: 1px;
  }
  .recent {
    margin-top: 12px;
  }
  .recent-heading {
    padding-block: 9px 4px;
  }
  .rail-profile {
    margin-top: 13px;
    padding-block: 7px;
  }
  .rail-map {
    height: 105px;
    min-height: 96px;
  }
}
@media (max-width: 1150px) and (min-width: 801px) {
  .rail:not(.is-small) { padding-inline: 14px; }
}
@media (max-width: 800px) {
  .rail {
    position: absolute;
    inset: var(--vv-offset) auto auto 0;
    height: var(--vv-height);
    width: min(302px, 85vw);
    z-index: 20;
    visibility: hidden;
    transform: translateX(-101%);
    transition:
      visibility 0.29s,
      transform 0.3s var(--ease);
  }
  .rail.is-open {
    visibility: visible;
    transform: none;
  }
}
@media (max-height: 650px) {
  .rail { overflow-y: auto; }
  .rail-head { padding-block: 12px; }
  .rail-profile { margin-top: 8px; }
  .recent { min-height: 95px; }
  .rail-map { background: var(--leaf-wash); min-height: 48px; height: 48px; }
  .rail-map-link { inset: 0 14px; }
  .rail-map-image { filter: brightness(.6); }
}

.consult-history .draft-row {
  display: block;
  text-align: left;
  width: 100%;
  border-radius: 10px;
  padding: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.draft-row:hover { background: var(--surface-soft); }
.consult-history {
  margin: auto;
  width: min(535px, 92vw);
  max-height: none;
  border: none;
  background: var(--surface);
  color: var(--ink);
  border-radius: 24px;
  box-shadow: var(--login-shadow);
}
.consult-history::backdrop { background: var(--login-mask); backdrop-filter: blur(5px); }
.consult-history section {
  display: flex;
  flex-direction: column;
  height: min(626px, var(--vv-height) - 38px);
  padding: clamp(16px, 4vw, 30px);
  overflow-y: auto;
}
.consult-history header { display: flex; align-items: center; gap: 12px; }
.consult-history h2 { font-size: 22px; font-weight: 540; }
.consult-history header span { color: var(--ink-3); font-size: 13px; }
.consult-history .square { margin-left: auto; }
.consult-history .p-chat__tabs { margin-top: 15px; flex: none; }
.consult-history .p-chat__searchin { height: 42px; font-size: 16px; padding-left: 36px; }
.consult-history .p-chat__list { padding: 4px 0 10px; min-height: 120px; }
.p-chat__rail-error { padding: 12px; font-size: 14px; text-align: center; color: var(--alert); }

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
</style>
