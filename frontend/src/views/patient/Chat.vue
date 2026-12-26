<template>
  <div ref="chatRootEl" class="patient-root p-chat">
    <!-- 只播报一轮结束的摘要，逐字流式文本会让读屏反复打断患者。 -->
    <div class="p-sr-only" aria-live="polite" aria-atomic="true">{{ turnAnnouncement }}</div>
    <div class="p-chat__body" @pointerdown.capture="onOutsideMarks">
      <!-- ---------- 左：我的就诊（透明空间导航坞，桌面常驻 / 64px 精简轨 / 手机抽屉） ---------- -->
      <SideRail
        ref="rail"
        :inert="profileOpen || mapOpen"
        :active-session-id="activeSessionId"
        :nickname="user.nickname"
        :mobile-open="sideOpen"
        :is-guest="user.isGuest"
        @select="openSession"
        @new="startNew"
        @close-mobile="closeSide"
        @open-booked="rail?.showBooked()"
        @open-profile="openProfile"
        @logout="onLogout"
        @archive-change="onArchiveChange"
        @login="goLogin"
      />

      <!-- ---------- 中：接诊与对话 ---------- -->
      <div class="p-chat__stage" :class="{ 'is-intake': isEmpty }" :inert="sideOpen || profileOpen || mapOpen">
        <!-- 手机端顶栏 -->
        <header class="p-topbar p-chat__topbar">
          <button ref="menuEl" class="p-chat__menubtn" aria-label="打开会话列表" aria-controls="patient-side" :aria-expanded="sideOpen" @click="sideOpen = true">
            <svg viewBox="0 0 24 24" width="23" height="23" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
              <path d="M3 5.5h18M3 12h18M3 18.5h18" />
            </svg>
          </button>
          <div class="p-topbar__title">智能导诊</div>
          <button v-if="user.isGuest" class="p-chat__login" @click="goLogin">登录</button>
          <button v-else class="p-chat__login" title="看我的挂号历史" @click="openBooked">{{ user.nickname || '我的就诊' }}</button>
        </header>

        <!-- 可交互就诊进度胶囊（支持步进后快速跳转定位） -->
        <nav class="p-steps p-steps--top" aria-label="就诊进度">
          <template v-for="(s, i) in steps" :key="s.n">
            <span
              v-if="i"
              class="p-steps__link"
              :class="{ 'p-steps__link--done': stepState(s.n - 1, stepOpts) === 'done' }"
              aria-hidden="true"
            />
            <button
              v-if="isStepClickable(s.n)"
              type="button"
              class="p-steps__item p-steps__item--btn"
              :class="{ 'p-steps__item--now': stepState(s.n, stepOpts) === 'now', 'p-steps__item--done': stepState(s.n, stepOpts) === 'done' }"
              :aria-current="stepState(s.n, stepOpts) === 'now' ? 'step' : undefined"
              @click="onStepClick(s.n)"
            ><span class="p-steps__no">{{ stepState(s.n, stepOpts) === 'done' ? '✓' : s.n }}</span>{{ s.label }}</button>
            <span
              v-else
              class="p-steps__item"
              :class="{ 'p-steps__item--now': stepState(s.n, stepOpts) === 'now', 'p-steps__item--done': stepState(s.n, stepOpts) === 'done' }"
              :aria-current="stepState(s.n, stepOpts) === 'now' ? 'step' : undefined"
            ><span class="p-steps__no">{{ stepState(s.n, stepOpts) === 'done' ? '✓' : s.n }}</span>{{ s.label }}</span>
          </template>
        </nav>

        <!-- 对话区：首屏选部位并补充描述，对话后为流式消息与底部输入 -->
        <div class="p-chat__main" :class="{ 'is-empty': isEmpty }">
          <main ref="threadEl" class="p-thread p-chat__thread" @scroll.passive="onThreadScroll">
            <EmptyState
              v-if="isEmpty && !opening && !openFailure"
              :parts="parts"
              @change="onInlinePartsChange"
              @clear="rechooseParts"
              @open-detail="mapOpen = true"
            />
            <p v-else-if="opening && isEmpty" class="p-empty" role="status">正在打开就诊记录…</p>

            <template v-else>
              <template v-for="(m, i) in shown" :key="m.id">
                <div
                  v-if="m.type === 'user'"
                  :ref="(el) => setQRef(el, m.qNo)"
                  class="p-q"
                  :class="{ 'is-active': m.qNo && m.qNo === activeQ }"
                >
                  <div class="p-q__col">
                    <div class="p-user">{{ m.content }}</div>
                    <CopyButton
                      :content="m.content"
                      aria-label="复制这条主诉"
                    />
                  </div>
                </div>

                <div v-else-if="m.type === 'question'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <img :src="guideAvatar" alt="" class="p-ai__avaimg" />
                  </span>
                  <div class="p-ai__bd">
                  <div class="p-ai__tag">导诊助手 · 追问</div>
                  <div class="p-ai__text p-ask">{{ m.content }}</div>
                  <CopyButton
                    v-if="m.content"
                    :content="m.content"
                    aria-label="复制这条追问"
                  />
                  </div>
                </div>

                <div v-else-if="m.type === 'info'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <img :src="guideAvatar" alt="" class="p-ai__avaimg" />
                  </span>
                  <div class="p-ai__bd">
                  <div class="p-ai__tag">导诊助手 · 资料</div>
                  <div class="p-ai__text">{{ m.content }}</div>
                  <CopyButton
                    v-if="m.content"
                    :content="m.content"
                    aria-label="复制这条资料回答"
                  />
                  </div>
                </div>

                <!-- 本块必须单行书写：.p-ai__text 是 pre-wrap，换行缩进会被原样渲染 -->
                <div v-else-if="m.type === 'ai'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <img :src="guideAvatar" alt="" class="p-ai__avaimg" />
                  </span>
                  <div class="p-ai__bd">
                  <div class="p-ai__tag" :class="{ 'p-ai__tag--paused': m.paused }">{{ m.paused ? '导诊助手 · 已暂停' : '导诊助手' }}</div>
                  <div v-if="m.content || (!isReplay && chat.streaming && i === shown.length - 1)" class="p-ai__text">{{ m.content }}<span v-if="!isReplay && chat.streaming && i === shown.length - 1 && !m.content" class="p-ai__wait" role="status"><span class="p-ai__dot" aria-hidden="true" />{{ turnStatus }}</span></div>
                  <p v-else-if="m.paused" class="p-ai__paused-note">{{ pausedPlaceholderText(m.stage) }}</p>
                  <CopyButton
                    v-if="m.content"
                    :content="m.content"
                    aria-label="复制这条回复"
                  />
                  <div
                    v-if="!isReplay && m.paused && !chat.streaming && chat.activeCheckpoint?.checkpointId === m.checkpointId"
                    class="p-ai__resume-bar"
                  >
                    <button
                      type="button"
                      class="p-ai__resume-btn"
                      @click="resumeFromCheckpoint(m.checkpointId)"
                    >
                      继续回答
                    </button>
                    <span class="p-ai__resume-hint">也可直接在下方补充新情况</span>
                  </div>
                  </div>
                </div>

                <div v-else-if="m.type === 'notice'" class="p-notice" role="status">
                  <span class="p-notice__icon" aria-hidden="true">
                    <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 3 4 6v5c0 5 3.5 8.2 8 10 4.5-1.8 8-5 8-10V6z" />
                      <path d="M12 8v4m0 3h.01" />
                    </svg>
                  </span>
                  <div class="p-notice__body">
                    <div class="p-notice__label">系统提示</div>
                    {{ m.content }}
                  </div>
                </div>

                <ConclusionCard
                  v-else-if="m.type === 'card'"
                  :entry="m"
                  :replay="isReplay"
                  :can-register="i === lastCardIndex && !opening && !openFailure"
                  @register="goRegister(m)"
                  @modify="goModifyRegister(m)"
                />

                <RecentVisitsCard
                  v-else-if="m.type === 'visits'"
                  :visits="m.visits"
                  :current-session-id="activeSessionId || ''"
                  @open-session="(sid) => openSession(sid)"
                />

                <AgentBookingCard
                  v-else-if="m.type === 'booking'"
                  :booking="m.booking"
                  @modify="goModifyRegister(m.booking)"
                />

                <div v-else-if="m.type === 'error'" class="p-error">
                  <span>{{ m.message }}</span>
                  <button class="p-error__retry" @click="retry(m)">重新发送</button>
                </div>
              </template>
            </template>
          </main>

          <div v-if="openFailure" class="p-chat__openfail">
            <div class="p-error" role="alert">
              <span>{{ openFailure.message }}</span>
              <button class="p-error__retry" @click="openSession(openFailure.id, openFailure.mode)">重新加载</button>
            </div>
          </div>

          <!-- 游客可先编辑，选择部位后解锁输入和发送。 -->
          <footer v-else-if="!opening && !isReplay" class="p-composer">
            <button v-if="hasNewReply && !followingBottom" type="button" class="p-composer__newreply" @click="scrollToBottom(true)">↓ 有新回复</button>

            <div v-if="mute" class="p-composer__box p-composer__box--muted">
              <span class="p-mute__icon" aria-hidden="true">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="4" y="10" width="16" height="10" rx="2" />
                  <path d="M8 10V7a4 4 0 0 1 8 0v3" />
                </svg>
              </span>
              <div class="p-mute__body" role="status">
                <div class="p-mute__head">
                  <span class="p-mute__title">暂时限制发言</span>
                  <span class="p-mute__time" aria-live="off" :aria-label="`剩余 ${muteText}`">{{ muteText }}</span>
                </div>
                <p class="p-mute__desc">{{ mute.message }}</p>
              </div>
            </div>

            <div
              v-else
              class="p-composer__box"
              :class="{
                'p-composer__box--reply': !isEmpty,
                'p-composer__box--ready': isEmpty && parts.locations.length > 0,
                'p-composer__box--awaiting': awaitingParts
              }"
            >
              <!-- 只读已选部位横幅：进入多轮对话后持续标识首轮所选部位，对话期间锁定不可再选 -->
              <div v-if="!isEmpty && parts.locations.length" class="p-composer__ctx">
                <span class="p-composer__ctxbadge">
                  <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true">
                    <path d="M12 21s-6-5.2-6-10a6 6 0 1 1 12 0c0 4.8-6 10-6 10Z" />
                    <circle cx="12" cy="11" r="2.2" />
                  </svg>
                  已选部位
                </span>
                <span v-for="(loc, idx) in parts.locations" :key="`${loc}-${idx}`" class="p-composer__ctxchip">
                  <span>{{ loc }}</span>
                </span>
                <span class="p-composer__ctxnote">本次咨询已锁定</span>
              </div>

              <textarea
                ref="inputEl"
                v-model="draft"
                class="p-composer__input"
                rows="1"
                aria-label="描述不适"
                enterkeyhint="send"
                :disabled="awaitingParts"
                :placeholder="composerPlaceholder"
                @input="autoGrow"
                @keydown.enter.exact="onEnter"
              />

              <div class="p-composer__bar">
                <span v-if="isEmpty && !user.isGuest" class="p-composer__hint">{{ awaitingParts ? '' : '发送前可以修改描述' }}</span>
                <button
                  v-if="user.isGuest"
                  ref="loginHintEl"
                  type="button"
                  class="p-composer__hint p-composer__hint--guest"
                  :class="{ 'is-nudged': loginNudged }"
                  @click="goLogin"
                >
                  登录后可发送<span class="p-composer__hintlink">去登录</span>
                </button>

                <button
                  v-if="chat.streaming && canPauseTurn"
                  type="button"
                  class="p-composer__send is-pause"
                  :disabled="pausing"
                  :aria-label="pausing ? '正在暂停' : '暂停回答'"
                  :title="pausing ? '正在暂停' : '暂停回答'"
                  @click="pauseCurrentTurn()"
                >
                  <svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
                    <rect x="3.5" y="3.5" width="9" height="9" rx="1.8" fill="currentColor" />
                  </svg>
                </button>
                <button
                  v-else
                  class="p-composer__send"
                  :disabled="chat.streaming || awaitingParts || !draft.trim()"
                  aria-label="发送"
                  title="发送"
                  @click="send()"
                >
                  <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
                    <path d="M8 13.5V3M3.2 7.8 8 3l4.8 4.8" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </button>
              </div>
            </div>
            <p v-if="!mute" class="p-composer__disclaimer">导诊建议仅供参考，不能替代医生诊断</p>
          </footer>

          <div v-else-if="!opening && isReplay" class="p-chat__lock">
            <nav
              v-if="marks.length"
              class="p-chat__marks"
              :class="{ 'is-open': marksOpen }"
              aria-label="历史问题导航"
              @keydown.esc.stop="closeMarks"
              @focusout="onMarksFocusOut"
            >
              <button
                ref="marksButton"
                type="button"
                class="p-chat__marksgrip"
                aria-controls="patient-questions"
                :aria-expanded="marksOpen"
                aria-label="问题列表"
                @click="toggleMarks"
              >
                <svg width="18" height="18" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true">
                  <path d="M7 5h10M7 10h10M7 15h10M3 5h.5M3 10h.5M3 15h.5" />
                </svg>
                <span>问题</span>
              </button>
              <div id="patient-questions" class="p-chat__markspanel" :inert="!marksOpen">
                <div class="p-chat__markshd">
                  <span class="p-eyebrow">我的提问</span>
                  <span class="p-chat__marksno">{{ activeQ ? `${activeQ} / ${marks.length}` : `${marks.length} 问` }}</span>
                </div>
                <div
                  ref="marksEl"
                  class="p-chat__markset"
                  :class="{ 'is-scroll': marksScroll }"
                  @wheel="onMarksWheel"
                >
                  <button
                    v-for="q in marks"
                    :key="q.no"
                    :ref="(el) => setMarkRef(el, q.no)"
                    class="p-mark"
                    :class="{ on: q.no === activeQ }"
                    :aria-current="q.no === activeQ ? 'true' : undefined"
                    :title="`问题 ${q.no} · ${hhmm(q.at)}`"
                    :aria-label="`跳到问题 ${q.no}：${q.content}`"
                    @click="jump(q.no)"
                  >
                    <span class="p-mark__number">{{ q.no }}</span>
                    <span class="p-mark__x">{{ q.content }}</span>
                  </button>
                </div>
              </div>
            </nav>
            <span class="p-chat__locktxt" role="status">{{ lockText }}</span>
            <button class="p-chat__lockbtn" @click="startNew">开始新的咨询</button>
          </div>
        </div>
      </div>

      <LoginDialog v-if="loginOpen" :has-draft="!!chat.guestDraft" @close="dismissLogin" @authenticated="finishLogin" />
      <HealthProfileOverlay :open="profileOpen" @update:open="closeProfile" />
      <BodyMapOverlay v-if="isEmpty" v-model:open="mapOpen" :initial="parts" @submit="onInlinePartsChange" />
    </div>
  </div>
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { useChatStore } from '../../stores/chat'
import { loginDestination } from '../../utils/loginForm'
import { logout as apiLogout } from '../../api/auth'
import { pauseTurn, getRestriction } from '../../api/chat'
import { sessionDetail } from '../../api/records'
import { streamChat } from '../../utils/sse'
import { replaceDeclaredSentence } from '../../utils/bodyMap'
import { guideStep, stepState, GUIDE_STEPS } from '../../utils/guideStage'
import { DEFAULT_WAIT_TEXT, formatAgentStatus } from '../../utils/agentStatus'
import { formatCountdown, MUTE_TICK_MS, normalizeRestriction } from '../../utils/muteState'
import {
  isResumeText,
  normalizeCheckpoint,
  pausedPlaceholderText,
  finalizePausedText,
  shouldShowDisconnectError,
  applyPausedBubble
} from '../../utils/agentCheckpoint'
import { extractRecentVisits, normalizeVisits } from '../../utils/recentVisits'
import {
  extractAgentBooking,
  normalizeBookingCard,
  applyBookingToEntries,
  reconcileDisconnect,
  buildBookingModifyQuery
} from '../../utils/agentBooking'
import SideRail from '../../components/patient/SideRail.vue'
import EmptyState from '../../components/patient/EmptyState.vue'
import ConclusionCard from '../../components/patient/ConclusionCard.vue'
import RecentVisitsCard from '../../components/patient/RecentVisitsCard.vue'
import AgentBookingCard from '../../components/patient/AgentBookingCard.vue'
import HealthProfileOverlay from '../../components/patient/HealthProfileOverlay.vue'
import BodyMapOverlay from '../../components/patient/BodyMapOverlay.vue'
import CopyButton from '../../components/patient/CopyButton.vue'
import guideAvatar from '../../assets/patient/guide-avatar.png'
import '../../styles/patient.css'

const LoginDialog = defineAsyncComponent(() => import('../common/Login.vue'))
const props = defineProps({ loginOnOpen: Boolean })
const loginOpen = ref(props.loginOnOpen)
const router = useRouter()
const user = useUserStore()
const chat = useChatStore()

const draft = ref('')
const turnAnnouncement = ref('')
const turnStatus = ref(DEFAULT_WAIT_TEXT)
const chatRootEl = ref(null)
const threadEl = ref(null)
const inputEl = ref(null)
const rail = ref(null)
const menuEl = ref(null)
const sideOpen = ref(false)
const profileOpen = ref(false)
let mobileMQ = null
let vvRaf = 0

// 部分手机键盘只缩小 visualViewport。缩放时保留浏览器原生的平移和放大行为。
function syncSideOffset() {
  const vv = window.visualViewport
  const offset = vv && vv.scale <= 1.01 ? Math.round(vv.offsetTop) : 0
  chatRootEl.value?.style.setProperty('--vv-offset', offset + 'px')
}

function syncMobileViewport() {
  const root = chatRootEl.value
  const vv = window.visualViewport
  if (!root) return
  if (!mobileMQ?.matches) sideOpen.value = false
  syncSideOffset()
  if (!vv || vv.scale > 1.01) {
    root.style.removeProperty('--vv-height')
    return
  }
  root.style.setProperty('--vv-height', Math.round(vv.height) + 'px')
  cancelAnimationFrame(vvRaf)
  vvRaf = requestAnimationFrame(() => {
    const focused = document.activeElement
    // 横屏键盘下只滚动侧栏的中段，把搜索框和首条结果放在一起。
    if (focused?.matches('#patient-side input')) {
      focused.scrollIntoView({ block: 'start' })
      return
    }
    if (sideOpen.value || profileOpen.value || mapOpen.value) {
      if (focused?.matches('input,textarea') && focused.closest('[role="dialog"]')) {
        focused.scrollIntoView({ block: 'nearest' })
      }
      return
    }
    keepComposerInView()
  })
}

function keepComposerInView() {
  if (isEmpty.value && document.activeElement === inputEl.value) {
    inputEl.value?.closest('.p-composer__box')?.scrollIntoView({ block: 'nearest' })
  } else if (!isEmpty.value && followingBottom.value && threadEl.value) {
    revealLatest(threadEl.value)
  }
}

function closeSide() {
  sideOpen.value = false
  nextTick(() => menuEl.value?.focus({ preventScroll: true }))
}

const loginHintEl = ref(null)
const loginNudged = ref(false)
let loginNudgeTimer = null

function nudgeLogin() {
  loginNudged.value = true
  clearTimeout(loginNudgeTimer)
  loginNudgeTimer = setTimeout(() => { loginNudged.value = false }, 1500)
  nextTick(() => loginHintEl.value?.focus())
}

const parts = ref(emptyParts())
const partStage = ref('awaiting') // 'awaiting' | 'locked'
const mapOpen = ref(false)
const partsSubmitted = ref(false)

const mute = ref(null)
const muteLeft = ref(0)
const muteText = computed(() => formatCountdown(muteLeft.value))
let muteDeadline = 0
let muteTimer = null
let muteRetryTimer = null
let muteSeq = 0

function clearMuteTimers() {
  if (muteTimer) {
    clearInterval(muteTimer)
    muteTimer = null
  }
  if (muteRetryTimer) {
    clearTimeout(muteRetryTimer)
    muteRetryTimer = null
  }
}

function stopMute() {
  clearMuteTimers()
  mute.value = null
  muteLeft.value = 0
}

function startMuteCountdown(seconds, message) {
  clearMuteTimers()
  mute.value = { message: message || '' }
  muteLeft.value = Math.max(1, Math.ceil(seconds))
  muteDeadline = Date.now() + muteLeft.value * 1000
  muteTimer = setInterval(() => {
    const left = Math.max(0, Math.ceil((muteDeadline - Date.now()) / 1000))
    muteLeft.value = left
    if (left > 0) return
    clearInterval(muteTimer)
    muteTimer = null
    refreshRestriction(true)
  }, MUTE_TICK_MS)
}

function applyRestriction(payload) {
  const next = normalizeRestriction(payload)
  if (!next.active) {
    stopMute()
    return
  }
  startMuteCountdown(next.seconds, next.message)
}

async function refreshRestriction(retry = false) {
  if (user.isGuest) return
  const seq = ++muteSeq
  try {
    const data = await getRestriction()
    if (seq !== muteSeq) return
    applyRestriction(data)
  } catch {
    if (seq !== muteSeq) return
    if (retry) muteRetryTimer = setTimeout(() => refreshRestriction(true), 5000)
  }
}

function onWindowFocus() {
  refreshRestriction()
}

function emptyParts() {
  return { locations: [], sentence: '', feelings: [], duration: '' }
}

const awaitingParts = computed(() => isEmpty.value && parts.value.locations.length === 0)

const composerPlaceholder = computed(() => {
  if (chat.activeCheckpoint) return '输入「继续」接着回答，或补充新情况…'
  if (awaitingParts.value) return '选好部位后，在这里补充不适的感受…'
  if (isEmpty.value) return '可以补充什么时候开始、有什么感受…'
  return '还有什么想补充的，慢慢说…'
})

function onInlinePartsChange(result) {
  const previous = parts.value
  const nextLocations = Array.isArray(result?.locations) ? result.locations : []
  const nextSentence = typeof result?.sentence === 'string' ? result.sentence : ''
  parts.value = {
    locations: nextLocations,
    sentence: nextSentence,
    feelings: Array.isArray(result?.feelings) ? result.feelings : [],
    duration: typeof result?.duration === 'string' ? result.duration : ''
  }
  partStage.value = nextLocations.length > 0 ? 'locked' : 'awaiting'
  partsSubmitted.value = false
  const nextDraft = replaceDeclaredSentence(draft.value, previous.sentence, nextSentence)
  if (nextDraft !== draft.value) {
    draft.value = nextDraft
    nextTick(autoGrow)
  }
}

function rechooseParts() {
  const nextDraft = replaceDeclaredSentence(draft.value, parts.value.sentence, '')
  parts.value = emptyParts()
  partStage.value = 'awaiting'
  partsSubmitted.value = false
  draft.value = nextDraft
  nextTick(autoGrow)
}

function autoGrow() {
  const el = inputEl.value
  if (!el) return
  const before = el.offsetHeight
  el.style.height = 'auto'
  el.style.height = `${Math.min(el.scrollHeight, 128)}px`
  // 软键盘已弹出后输入多行文字，视口不再触发 resize，发送键仍需可见。
  if (el.offsetHeight !== before && document.activeElement === el) keepComposerInView()
}

function onEnter(e) {
  if (e.isComposing || e.keyCode === 229) return
  e.preventDefault()
  send()
}

let turnAbort = null
const pausing = ref(false)
const canPauseTurn = ref(true)
let pauseFallbackTimer = null
let currentTurnCtl = null

function clearPauseTimer() {
  if (pauseFallbackTimer) {
    clearTimeout(pauseFallbackTimer)
    pauseFallbackTimer = null
  }
}

// ---------------------------------------------------------------- 回放

const replay = ref(null)
const activeQ = ref(null)
const qRefs = ref({})

const lockText = computed(() => {
  if (!replay.value?.justBooked) return '历史记录 · 只读'
  const dept = replay.value.session?.actualDept
  return dept ? `已挂号 · ${dept}` : '已保存挂号记录'
})

const isReplay = computed(() => !!replay.value)
const isEmpty = computed(() => !replay.value && chat.entries.length === 0)
const shown = computed(() => (replay.value ? replay.value.entries : chat.entries))
const marks = computed(() => replay.value?.questions || [])
const activeSessionId = computed(() => replay.value?.session?.id || chat.sessionId || null)

function toReplayEntries(d) {
  const prefix = `r-${d.session?.id || activeSessionId.value || 'replay'}`
  const out = (d.messages || []).map((m, i) => ({
    id: `${prefix}-${i}`,
    type: ['user', 'question', 'info', 'notice'].includes(m.role) ? m.role : 'ai',
    content: m.content,
    qNo: m.role === 'user' ? m.questionNo : undefined
  }))
  const lastIndex = Math.max(0, out.length - 1)
  const byAnchor = new Map()
  for (const vc of d.visitCards || []) {
    const visits = normalizeVisits(vc.visits)
    if (!visits.length) continue
    const at = Math.min(Math.max(Number(vc.afterMessageIndex) || 0, 0), lastIndex)
    byAnchor.set(at, [
      ...(byAnchor.get(at) || []),
      { id: `${prefix}-visits-${vc.traceId || at}`, type: 'visits', visits }
    ])
  }
  for (const c of d.cards || []) {
    const at = Math.min(Math.max(Number(c.afterMessageIndex) || 0, 0), lastIndex)
    const { afterMessageIndex, ...card } = c
    byAnchor.set(at, [
      ...(byAnchor.get(at) || []),
      { id: `${prefix}-card-${c.recordId}`, type: 'card', recordId: c.recordId, card }
    ])
  }
  for (const bc of d.bookingCards || []) {
    const booking = normalizeBookingCard(bc)
    if (!booking) continue
    const at = Math.min(Math.max(Number(bc.afterMessageIndex) || 0, 0), lastIndex)
    byAnchor.set(at, [
      ...(byAnchor.get(at) || []),
      { id: `${prefix}-booking-${booking.recordId}`, type: 'booking', recordId: booking.recordId, booking }
    ])
  }
  for (const at of [...byAnchor.keys()].sort((a, b) => b - a)) {
    out.splice(at + 1, 0, ...byAnchor.get(at))
  }
  return out
}

function enterInPlaceBookedReplay({ session, entries, questions, justBooked = true }) {
  replay.value = {
    session,
    entries,
    questions,
    justBooked
  }
  chat.reset()
  parts.value = emptyParts()
  partStage.value = 'awaiting'
  partsSubmitted.value = false
  hasNewReply.value = false
  activeQ.value = null
  qRefs.value = {}
  markRefs.value = {}
  marksOpen.value = false
  nextTick(() => watchMarks())
}

function snapshotLiveEntriesWithQuestions(entries) {
  const questions = []
  let no = 0
  const patched = entries.map((entry) => {
    if (entry.type !== 'user') return entry
    const qNo = ++no
    questions.push({ no: qNo, content: entry.content, at: null })
    return entry.qNo === qNo ? entry : { ...entry, qNo }
  })
  return { entries: patched, questions }
}

const opening = ref(false)
const openFailure = ref(null)
let openSeq = 0

async function openSession(id, mode = 'select') {
  sideOpen.value = false
  if (chat.streaming && id === chat.sessionId) return
  const seq = ++openSeq
  opening.value = true
  openFailure.value = null
  clearPauseTimer()
  pausing.value = false
  turnAbort?.abort()
  try {
    const d = await sessionDetail(id)
    if (seq !== openSeq || user.isGuest) return
    const live = d.session.status === 'ongoing' && mode !== 'booked'
    if (!live && mode === 'restore') {
      startNew()
      return
    }
    const entries = toReplayEntries(d)
    if (id !== chat.sessionId) draft.value = ''
    mapOpen.value = false
    if (live) {
      replay.value = null
      const cp = normalizeCheckpoint(d.activeCheckpoint)
      chat.restoreSession(id, cp ? applyPausedBubble(entries, cp) : entries)
      if (cp) chat.setCheckpoint(cp)
      const started = d.messages.some(m => m.role === 'user') || Boolean(cp)
      const savedParts = started ? chat.loadSessionParts(id) : []
      parts.value = savedParts.length
        ? { locations: savedParts, sentence: '', feelings: [], duration: '' }
        : emptyParts()
      partStage.value = started || savedParts.length ? 'locked' : 'awaiting'
      partsSubmitted.value = started
    } else {
      parts.value = emptyParts()
      chat.reset()
      replay.value = { session: d.session, entries, questions: d.questions || [], justBooked: mode === 'booked' }
    }
    opening.value = false
    hasNewReply.value = false
    followingBottom.value = live
    activeQ.value = null
    qRefs.value = {}
    markRefs.value = {}
    marksOpen.value = false
    await nextTick()
    if (seq !== openSeq) return
    if (live) scrollToBottom(true)
    else {
      if (mode === 'booked') showBookedDept()
      else if (threadEl.value) threadEl.value.scrollTop = 0
      watchMarks()
    }
  } catch (e) {
    if (seq !== openSeq || user.isGuest) return
    if (mode === 'restore' && e.code === 6000) startNew()
    else openFailure.value = { id, mode, message: e.message || '会话加载失败' }
  } finally {
    if (seq === openSeq) opening.value = false
  }
}

function startNew() {
  ++openSeq
  opening.value = false
  openFailure.value = null
  clearPauseTimer()
  pausing.value = false
  turnAbort?.abort()
  replay.value = null
  activeQ.value = null
  marksOpen.value = false
  marksRO?.disconnect()
  qRefs.value = {}
  markRefs.value = {}
  sideOpen.value = false
  chat.reset()
  followingBottom.value = true
  hasNewReply.value = false
  parts.value = emptyParts()
  partStage.value = 'awaiting'
  partsSubmitted.value = false
  draft.value = ''
  nextTick(() => {
    autoGrow()
    threadEl.value?.parentElement?.scrollTo(0, 0)
    threadEl.value?.querySelector('h1')?.focus({ preventScroll: true })
  })
}

function onArchiveChange({ session, archived }) {
  if (!archived) return
  if (activeSessionId.value === session.id) startNew()
}

function openBooked() {
  rail.value?.showBooked()
  sideOpen.value = Boolean(mobileMQ?.matches)
}

let profileOpener = null
function openProfile() {
  profileOpener = sideOpen.value ? menuEl.value : document.activeElement
  profileOpen.value = true
  sideOpen.value = false
}

function closeProfile() {
  profileOpen.value = false
  nextTick(() => {
    const target = profileOpener?.getClientRects().length ? profileOpener : menuEl.value
    target?.focus({ preventScroll: true })
    profileOpener = null
  })
}

// ---------------------------------------------------------------- 书签

const marksButton = ref(null)
const marksEl = ref(null)
const markRefs = ref({})
const marksScroll = ref(false)
const marksOpen = ref(false)

function setQRef(el, no) {
  if (el && no) qRefs.value[no] = el
}

function setMarkRef(el, no) {
  if (el && no) markRefs.value[no] = el
}

function toggleMarks() {
  marksOpen.value = !marksOpen.value
  marksButton.value?.focus({ preventScroll: true })
  if (marksOpen.value && activeQ.value) nextTick(() => revealMark(activeQ.value))
}

function closeMarks() {
  marksOpen.value = false
  marksButton.value?.focus({ preventScroll: true })
}

function onOutsideMarks(event) {
  if (marksOpen.value && !event.target.closest('.p-chat__marks')) marksOpen.value = false
}

function onMarksFocusOut(event) {
  if (event.relatedTarget && !event.currentTarget.contains(event.relatedTarget)) marksOpen.value = false
}

function syncMarksScroll() {
  const el = marksEl.value
  marksScroll.value = !!el && el.scrollHeight > el.clientHeight + 1
}

let marksRO = null
function watchMarks() {
  const el = marksEl.value
  if (!el || !marksRO) return
  marksRO.disconnect()
  marksRO.observe(el)
  syncMarksScroll()
}

function onMarksWheel(e) {
  const el = marksEl.value
  if (!el) return
  if (marksScroll.value) {
    const atTop = el.scrollTop <= 0 && e.deltaY < 0
    const atBottom = el.scrollTop + el.clientHeight >= el.scrollHeight - 1 && e.deltaY > 0
    if (!atTop && !atBottom) return
  }
  e.preventDefault()
  if (threadEl.value) threadEl.value.scrollTop += e.deltaY
}

function revealMark(no) {
  const box = marksEl.value
  const el = markRefs.value[no]
  if (!box || !el || !marksScroll.value) return
  const top = el.offsetTop
  const bottom = top + el.offsetHeight
  if (top < box.scrollTop) box.scrollTop = top - 6
  else if (bottom > box.scrollTop + box.clientHeight) box.scrollTop = bottom - box.clientHeight + 6
}

function jump(no) {
  activeQ.value = no
  closeMarks()
  const el = qRefs.value[no]
  if (!el) return
  const reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  el.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'center' })
}

// ---------------------------------------------------------------- 进度条交互与对话

const lastCardIndex = computed(() => {
  for (let i = shown.value.length - 1; i >= 0; i--) {
    if (shown.value[i].type === 'card') return i
  }
  return -1
})
const hasConclusion = computed(() => lastCardIndex.value >= 0)
const isBooked = computed(() =>
  Boolean(
    replay.value?.session?.booked ||
    shown.value.some((e) => e.type === 'booking' || (e.type === 'card' && e.card?.booked))
  )
)
const stepOpts = computed(() => ({
  current: guideStep({ hasConclusion: hasConclusion.value, isBooked: isBooked.value }),
  complete: isBooked.value
}))
const steps = GUIDE_STEPS

function isStepClickable(n) {
  if (n === 2) return hasConclusion.value
  if (n === 3) return (hasConclusion.value && !isReplay.value && !isBooked.value) || isBooked.value
  return false
}

function onStepClick(n) {
  const reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  const behavior = reduced ? 'auto' : 'smooth'
  if (n === 2 && hasConclusion.value) {
    const cards = threadEl.value?.querySelectorAll('.p-card')
    cards?.[cards.length - 1]?.scrollIntoView({ behavior, block: 'start' })
    return
  }
  if (n === 3) {
    if (hasConclusion.value && !isReplay.value && !isBooked.value) {
      goRegister(shown.value[lastCardIndex.value])
      return
    }
    if (isBooked.value) showBookedDept(behavior)
  }
}

// 挂号后返回时定位到实际登记的科室。若原卡有提醒，先从提醒读起，底栏保留实际科室。
function showBookedDept(behavior = 'auto') {
  const el = threadEl.value
  if (!el) return
  const bookings = el.querySelectorAll('.p-booking, .p-conc__visit')
  const target = bookings[bookings.length - 1]
  if (!target) {
    revealLatest(el)
    return
  }
  const card = target.closest('.p-card')
  const start = card?.querySelector('.p-card__alerts') ? card : target
  start.scrollIntoView({ behavior, block: start === target && card ? 'center' : 'start' })
}

const followingBottom = ref(true)
const hasNewReply = ref(false)
let scrollScheduled = false
let forceScrollPending = false
function onThreadScroll() {
  const el = threadEl.value
  if (!el) return
  followingBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight < 80
  if (followingBottom.value) hasNewReply.value = false
}
// 长结论和代挂卡先展示开头的提醒，普通消息仍然跟随到末尾。
function revealLatest(el) {
  const last = el.lastElementChild
  if (last?.matches('.p-card, .p-booking')) {
    el.scrollTop += last.getBoundingClientRect().top - el.getBoundingClientRect().top - 10
  } else {
    el.scrollTop = el.scrollHeight
  }
}

function scrollToBottom(force = false) {
  if (force) {
    forceScrollPending = true
    followingBottom.value = true
    hasNewReply.value = false
  } else if (!followingBottom.value) {
    hasNewReply.value = true
    return
  }
  if (scrollScheduled) return
  scrollScheduled = true
  nextTick(() => {
    scrollScheduled = false
    const el = threadEl.value
    if (el && (forceScrollPending || followingBottom.value)) revealLatest(el)
    forceScrollPending = false
  })
}

function send(text) {
  const input = (typeof text === 'string' ? text : draft.value).trim()
  // 自动填入的末尾逗号方便继续书写，直接发送时才收句。用户自己编辑的内容照原样发送。
  const content = isEmpty.value && input === parts.value.sentence ? input.replace(/，$/, '。') : input
  if (!content || chat.streaming || awaitingParts.value || mute.value) return
  if (user.isGuest) {
    nudgeLogin()
    return
  }
  mapOpen.value = false
  draft.value = ''
  nextTick(autoGrow)

  if (chat.activeCheckpoint) {
    if (isResumeText(content)) {
      resumeFromCheckpoint(chat.activeCheckpoint.checkpointId, content)
      return
    }
    const oldCpId = chat.activeCheckpoint.checkpointId
    const pausedBubble = chat.entries.find((e) => e.type === 'ai' && e.checkpointId === oldCpId)
    if (pausedBubble) {
      const savedVisits = Array.isArray(pausedBubble.pendingVisits) ? pausedBubble.pendingVisits : []
      delete pausedBubble.pendingVisits
      const archivedText = finalizePausedText(pausedBubble.content)
      if (archivedText) {
        pausedBubble.content = archivedText
        pausedBubble.paused = false
        if (savedVisits.length) {
          chat.pushEntry({ type: 'visits', visits: savedVisits })
        }
      } else {
        chat.removeEntry(pausedBubble)
      }
    }
    chat.clearCheckpoint()
  }

  chat.pushEntry({ type: 'user', content })
  runTurn(content)
}

function resumeFromCheckpoint(checkpointId = chat.activeCheckpoint?.checkpointId, resumeText = '') {
  if (!checkpointId || chat.streaming || user.isGuest || mute.value) return
  const targetId = String(checkpointId)
  let bubble = chat.entries.find((e) => e.type === 'ai' && e.checkpointId === targetId)
  if (!bubble) {
    bubble = chat.pushEntry({
      type: 'ai',
      content: chat.activeCheckpoint?.checkpointId === targetId ? (chat.activeCheckpoint.partialReply || '') : ''
    })
  }
  bubble.paused = false
  bubble.checkpointId = targetId
  runTurn(resumeText, { resumeCheckpointId: targetId, reuseBubble: bubble })
}

async function pauseCurrentTurn() {
  if (!chat.streaming || pausing.value) return
  pausing.value = true
  turnStatus.value = '正在暂停…'
  const seqSnapshot = turnSeq
  const ctl = currentTurnCtl && currentTurnCtl.seq === seqSnapshot ? currentTurnCtl : null
  if (ctl) ctl.userInitiatedPause = true
  const sid = chat.sessionId
  if (!sid) {
    clearPauseTimer()
    pausing.value = false
    turnAbort?.abort()
    const last = chat.entries[chat.entries.length - 1]
    if (last?.type === 'ai' && !last.content) chat.removeEntry(last)
    chat.streaming = false
    turnStatus.value = DEFAULT_WAIT_TEXT
    return
  }
  clearPauseTimer()
  pauseFallbackTimer = setTimeout(() => {
    pauseFallbackTimer = null
    if (!chat.streaming || !currentTurnCtl || currentTurnCtl.seq !== seqSnapshot) return
    currentTurnCtl.pauseTimedOut = true
    turnAbort?.abort()
  }, 4000)
  try {
    const res = await pauseTurn(sid)
    if (res && res.paused === false && chat.streaming && currentTurnCtl === ctl && !ctl?.paused) {
      clearPauseTimer()
      pausing.value = false
      canPauseTurn.value = false
      if (ctl) ctl.userInitiatedPause = false
      turnStatus.value = DEFAULT_WAIT_TEXT
    }
  } catch (e) {
    console.warn('[chat] 暂停请求异常，等待流收敛或对账', e)
  }
}

let turnSeq = 0
async function runTurn(content, { resumeCheckpointId = null, reuseBubble = null } = {}) {
  if (chat.streaming) return
  const seq = ++turnSeq
  const turnCtl = { seq, userInitiatedPause: false, pauseTimedOut: false, paused: false }
  currentTurnCtl = turnCtl
  clearPauseTimer()
  pausing.value = false
  canPauseTurn.value = true
  chat.streaming = true
  turnAnnouncement.value = ''
  turnStatus.value = resumeCheckpointId
    ? (reuseBubble?.content ? '正在接着回答…' : '正在继续整理…')
    : DEFAULT_WAIT_TEXT
  let announced = false
  let turnErrored = false
  let turnPaused = false
  let turnMuted = false
  let bubble = reuseBubble || chat.pushEntry({ type: 'ai', content: '' })
  bubble.paused = false
  scrollToBottom(true)

  const endTurn = (announcement = '') => {
    if (seq !== turnSeq) return
    clearPauseTimer()
    pausing.value = false
    if (announcement && !announced) {
      turnAnnouncement.value = announcement
      announced = true
    }
    chat.streaming = false
    turnStatus.value = DEFAULT_WAIT_TEXT
    scrollToBottom()
  }

  const partsToSend = !resumeCheckpointId && !partsSubmitted.value && parts.value.locations.length
    ? parts.value.locations
    : []
  let partsDelivered = false
  const markPartsDelivered = () => {
    if (partsDelivered || !partsToSend.length || turnErrored) return
    partsDelivered = true
    partsSubmitted.value = true
  }

  let pendingVisits = Array.isArray(reuseBubble?.pendingVisits) ? [...reuseBubble.pendingVisits] : []
  if (reuseBubble && reuseBubble.pendingVisits) delete reuseBubble.pendingVisits
  let pendingBooking = null
  let turnBooking = null
  let errorMessage = ''
  const flushPendingTools = () => {
    if (turnErrored || turnPaused) return
    let pushed = false
    if (pendingVisits.length) {
      chat.pushEntry({ type: 'visits', visits: pendingVisits })
      pendingVisits = []
      pushed = true
    }
    if (pendingBooking) {
      chat.pushEntry({ type: 'booking', recordId: pendingBooking.recordId, booking: pendingBooking })
      pendingBooking = null
      pushed = true
    }
    if (pushed) scrollToBottom()
  }

  const abortController = new AbortController()
  turnAbort = abortController
  try {
    await streamChat(
      { sessionId: chat.sessionId, content, parts: partsToSend, resumeCheckpointId },
      {
        onSession: ({ sessionId, firstTurn }) => {
          chat.setSession(sessionId)
          if (parts.value.locations.length) chat.saveSessionParts(sessionId, parts.value.locations)
          if (firstTurn && !resumeCheckpointId && !parts.value.locations.length) partStage.value = 'awaiting'
        },

        onStatus: (payload) => {
          if (seq === turnSeq && !pausing.value) turnStatus.value = formatAgentStatus(payload)
        },

        onToolResult: (payload) => {
          const visits = extractRecentVisits(payload)
          if (visits.length) pendingVisits = visits
          const booking = extractAgentBooking(payload)
          if (booking) {
            pendingBooking = booking
            turnBooking = booking
            chat.entries = applyBookingToEntries(chat.entries, booking)
          }
        },

        onDelta: ({ text }) => {
          bubble.content += text
          scrollToBottom()
        },

        onNotice: ({ content: text }) => {
          if (!bubble.content) chat.removeEntry(bubble)
          chat.pushEntry({ type: 'notice', content: text })
          bubble = chat.pushEntry({ type: 'ai', content: '' })
          scrollToBottom()
        },

        onMuted: (payload) => {
          turnMuted = true
          ++muteSeq
          applyRestriction(payload)
          scrollToBottom()
        },

        onPaused: (payload) => {
          turnPaused = true
          turnCtl.paused = true
          clearPauseTimer()
          pausing.value = false
          if (!partsDelivered && partsToSend.length) {
            partsDelivered = true
            partsSubmitted.value = true
          }
          if (pendingVisits.length) {
            bubble.pendingVisits = [...pendingVisits]
          }
          const cp = normalizeCheckpoint(payload)
          if (cp) {
            chat.setCheckpoint(cp)
            bubble.content = cp.partialReply || bubble.content
            bubble.paused = true
            bubble.checkpointId = cp.checkpointId
            bubble.stage = cp.stage
          } else {
            bubble.paused = true
          }
          endTurn('已暂停回答，您可以随时继续或补充情况')
        },

        onQuestion: ({ content: full }) => {
          chat.clearCheckpoint()
          bubble.paused = false
          markPartsDelivered()
          bubble.type = 'question'
          bubble.content = full
          flushPendingTools()
          endTurn(`助手在追问：${String(full || '').slice(0, 40)}`)
        },

        onInfo: ({ content: full }) => {
          chat.clearCheckpoint()
          bubble.paused = false
          markPartsDelivered()
          bubble.type = 'info'
          bubble.content = full
          flushPendingTools()
          endTurn(`助手已回复：${String(full || '').slice(0, 40)}`)
        },

        onResult: (data) => {
          chat.clearCheckpoint()
          bubble.paused = false
          markPartsDelivered()
          if (!bubble.content) chat.removeEntry(bubble)
          flushPendingTools()
          chat.pushEntry({
            type: 'card',
            recordId: data.recordId,
            card: {
              deptId: data.deptId,
              dept: data.dept,
              confidence: data.confidence,
              top3: data.top3 || [],
              note: data.note,
              cites: data.cites || [],
              lowConfidence: data.lowConfidence,
              profileText: data.profileText || '',
              alerts: data.alerts || []
            }
          })
          endTurn(`已给出导诊结论：建议就诊 ${data.dept || '所推荐科室'}`)
        },

        onDone: () => {
          if (turnErrored || turnPaused) return
          if (bubble.type === 'ai' && !bubble.content) chat.removeEntry(bubble)
          chat.clearCheckpoint()
          bubble.paused = false
          if (!turnMuted) markPartsDelivered()
          flushPendingTools()
          if (!announced) endTurn(bubble.content ? `助手已回复：${bubble.content.slice(0, 40)}` : '')
        },

        onError: ({ message }) => {
          if (turnPaused) return
          turnErrored = true
          errorMessage = message || '网络中断，请检查连接后重试'
        }
      },
      abortController.signal
    )

    if (seq === turnSeq && !user.isGuest) {
      if (turnPaused) {
        // 已在 onPaused 完成收敛
      } else if (turnCtl.userInitiatedPause && (turnCtl.pauseTimedOut || turnErrored || abortController.signal.aborted)) {
        const currentSessionId = chat.sessionId
        let detail = null
        if (currentSessionId) {
          turnStatus.value = '正在同步当前进度…'
          try {
            detail = await sessionDetail(currentSessionId)
          } catch {
            detail = null
          }
        }
        if (seq !== turnSeq || user.isGuest) return
        const cp = normalizeCheckpoint(detail?.activeCheckpoint)
        const recon = reconcileDisconnect(detail)
        if (cp) {
          markPartsDelivered()
          chat.setCheckpoint(cp)
          bubble.content = cp.partialReply || bubble.content
          bubble.paused = true
          bubble.checkpointId = cp.checkpointId
          bubble.stage = cp.stage
          endTurn('已暂停回答，您可以随时继续或补充情况')
        } else if (recon.recovered) {
          chat.clearCheckpoint()
          enterInPlaceBookedReplay({
            session: detail.session,
            entries: toReplayEntries(detail),
            questions: detail.questions || [],
            justBooked: recon.justBooked
          })
          const deptName = recon.booking?.deptName || detail.session?.actualDept || ''
          endTurn(deptName ? `已为您完成挂号：${deptName}` : '本次挂号已完成')
          nextTick(() => scrollToBottom(true))
        } else if (detail && Array.isArray(detail.messages)) {
          const restored = toReplayEntries(detail)
          const nonPlaceholderCount = chat.entries.filter((e) => e !== bubble).length
          if (restored.length > nonPlaceholderCount) {
            markPartsDelivered()
            chat.clearCheckpoint()
            chat.restoreSession(currentSessionId, restored)
            endTurn()
          } else {
            if (!bubble.content) chat.removeEntry(bubble)
            endTurn()
          }
        } else {
          if (!bubble.content) chat.removeEntry(bubble)
          endTurn()
        }
      } else if (!abortController.signal.aborted && shouldShowDisconnectError({
        turnErrored,
        turnPaused,
        userInitiatedPause: turnCtl.userInitiatedPause
      })) {
        let reconciled = false
        const currentSessionId = chat.sessionId
        if (currentSessionId) {
          turnStatus.value = '正在核对挂号结果…'
          let detail = null
          try {
            detail = await sessionDetail(currentSessionId)
          } catch {
            detail = null
          }
          if (seq !== turnSeq || abortController.signal.aborted || user.isGuest) return
          const recon = reconcileDisconnect(detail)
          if (recon.recovered) {
            reconciled = true
            chat.clearCheckpoint()
            enterInPlaceBookedReplay({
              session: detail.session,
              entries: toReplayEntries(detail),
              questions: detail.questions || [],
              justBooked: recon.justBooked
            })
            const deptName = recon.booking?.deptName || detail.session?.actualDept || ''
            endTurn(deptName ? `已为您完成挂号：${deptName}` : '本次挂号已完成')
            nextTick(() => scrollToBottom(true))
          }
        }
        if (!reconciled && turnBooking) {
          reconciled = true
          chat.clearCheckpoint()
          if (!bubble.content) chat.removeEntry(bubble)
          if (pendingBooking) {
            chat.pushEntry({ type: 'booking', recordId: pendingBooking.recordId, booking: pendingBooking })
            pendingBooking = null
          }
          const { entries, questions } = snapshotLiveEntriesWithQuestions(chat.entries)
          enterInPlaceBookedReplay({
            session: {
              id: currentSessionId,
              status: 'closed',
              booked: true,
              actualDept: turnBooking.deptName
            },
            entries,
            questions,
            justBooked: true
          })
          endTurn(`已为您完成挂号：${turnBooking.deptName}`)
          nextTick(() => scrollToBottom(true))
        }
        if (!reconciled) {
          if (!bubble.content) chat.removeEntry(bubble)
          chat.pushEntry({
            type: 'error',
            message: errorMessage || '网络中断，请检查连接后重试',
            text: content,
            resumeCheckpointId
          })
          endTurn(errorMessage || '网络中断，请检查连接后重试')
        }
      } else if (!abortController.signal.aborted && turnBooking) {
        chat.clearCheckpoint()
        flushPendingTools()
        if (!bubble.content) chat.removeEntry(bubble)
        const bookedSessionId = chat.sessionId
        const { entries, questions } = snapshotLiveEntriesWithQuestions(chat.entries)
        enterInPlaceBookedReplay({
          session: {
            id: bookedSessionId,
            status: 'closed',
            booked: true,
            actualDept: turnBooking.deptName
          },
          entries,
          questions,
          justBooked: true
        })
        endTurn(`已为您完成挂号：${turnBooking.deptName}`)
      }
    }
  } catch (e) {
    console.error('[chat] 对话流异常', e)
  } finally {
    if (seq === turnSeq) {
      clearPauseTimer()
      pausing.value = false
      turnAbort = null
      if (currentTurnCtl === turnCtl) currentTurnCtl = null
      chat.streaming = false
      turnStatus.value = DEFAULT_WAIT_TEXT
    }
    rail.value?.reload()
  }
}

function retry(entry) {
  if (chat.streaming) return
  const text = entry.text
  const cpId = entry.resumeCheckpointId || null
  chat.removeEntry(entry)
  if (cpId) resumeFromCheckpoint(cpId, text)
  else runTurn(text)
}

function goRegister(cardEntry) {
  const query = buildBookingModifyQuery(cardEntry)
  if (!query.recordId) return
  router.push({ path: '/register', query })
}

function goModifyRegister(bookingOrCardEntry) {
  const fallbackCard =
    bookingOrCardEntry && !bookingOrCardEntry.card && bookingOrCardEntry.recordId
      ? shown.value.find((e) => e.type === 'card' && e.recordId === bookingOrCardEntry.recordId) || null
      : null
  const query = buildBookingModifyQuery(bookingOrCardEntry, fallbackCard)
  if (!query.recordId) return
  router.push({ path: '/register', query })
}

async function onLogout() {
  turnAbort?.abort()
  try {
    await apiLogout()
  } catch (e) {
    console.warn('[chat] 登出接口失败，本地照常清态', e)
  } finally {
    startNew()
    chat.clearGuestDraft()
    chat.clearSessionParts()
    user.logout()
    if (router.currentRoute.value.path !== '/') router.push('/')
  }
}

function goLogin() {
  if (!user.isGuest || loginOpen.value) return
  const { locations, sentence, feelings, duration } = parts.value
  chat.saveGuestDraft({ draft: draft.value, parts: locations, partStage: partStage.value, sentence, feelings, duration })
  if (sideOpen.value) closeSide()
  loginOpen.value = true
}

function dismissLogin() {
  chat.clearGuestDraft()
  loginOpen.value = false
  if (props.loginOnOpen) router.replace('/')
}

async function finishLogin(account) {
  const redirect = props.loginOnOpen ? router.currentRoute.value.query.redirect : null
  user.setLogin(account)
  chat.clearGuestDraft()
  if (props.loginOnOpen || user.isAdmin) {
    await router.replace(loginDestination(account.role, redirect))
    return
  }

  // 首页原地登录保留患者的选项、文字和滚动位置。只补取游客态跳过的个人信息。
  loginOpen.value = false
  await nextTick()
  rail.value?.reload()
  refreshRestriction()
}

function hhmm(at) {
  return at ? String(at).slice(11, 16) : ''
}

onMounted(() => {
  if (typeof ResizeObserver !== 'undefined') marksRO = new ResizeObserver(syncMarksScroll)
  const pending = chat.consumeReplay()
  if (!user.isGuest) {
    if (pending) openSession(pending.sessionId, 'booked')
    else {
      const active = chat.rememberedSession()
      if (active) openSession(active, 'restore')
    }
  }

  const saved = chat.consumeGuestDraft()
  if (saved) {
    draft.value = saved.draft
    parts.value = {
      locations: saved.parts, sentence: saved.sentence || '',
      feelings: saved.feelings || [], duration: saved.duration || ''
    }
    partStage.value = saved.partStage
    nextTick(autoGrow)
  }

  if (!user.isGuest) refreshRestriction()
  window.addEventListener('focus', onWindowFocus)
  mobileMQ = window.matchMedia('(max-width: 767px)')
  syncMobileViewport()
  mobileMQ.addEventListener?.('change', syncMobileViewport)
  window.visualViewport?.addEventListener('resize', syncMobileViewport)
  window.visualViewport?.addEventListener('scroll', syncSideOffset)
})

onBeforeUnmount(() => {
  ++openSeq
  ++muteSeq
  clearPauseTimer()
  clearMuteTimers()
  turnAbort?.abort()
  marksRO?.disconnect()
  clearTimeout(loginNudgeTimer)
  cancelAnimationFrame(vvRaf)
  window.removeEventListener('focus', onWindowFocus)
  mobileMQ?.removeEventListener?.('change', syncMobileViewport)
  window.visualViewport?.removeEventListener('resize', syncMobileViewport)
  window.visualViewport?.removeEventListener('scroll', syncSideOffset)
})
</script>

<style scoped>
/* ============================================================
   对话页 —— 空间悬浮瓷白舞台布局（全部颜色走 .patient-root 令牌）
   ============================================================ */

.patient-root.p-chat {
  min-height: 0;
  height: 100vh;
  height: var(--vv-height);
  background: var(--rail);
}

@supports (height: 100dvh) {
  .patient-root.p-chat { --vv-height: 100dvh; }
}
.p-chat__body { position: relative; display: flex; height: 100%; }
.p-chat__stage {
  container: chat-stage / size;
  position: relative;
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--stage);
}
.p-chat__stage.is-intake {
  background: var(--stage-aura), var(--stage);
}
.p-chat__main {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.p-chat__thread {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding-bottom: 24px;
}

.p-composer { position: relative; }
.p-composer__newreply {
  position: absolute;
  bottom: calc(100% + 8px);
  left: 50%;
  transform: translateX(-50%);
  min-height: 36px;
  padding: 6px 16px;
  border: 1px solid var(--leaf-line);
  border-radius: var(--r-full);
  background: var(--surface-glass-strong);
  backdrop-filter: blur(10px);
  -webkit-backdrop-filter: blur(10px);
  color: var(--leaf-deep);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  box-shadow: var(--sh-raised);
  z-index: 2;
}

/* 流式等待胶囊 */
.p-ai__wait {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 12px;
  border-radius: var(--r-full);
  background: var(--surface-soft);
  border: 1px solid var(--border-subtle);
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  letter-spacing: .04em;
  color: var(--ink-2);
}
.p-ai__dot {
  flex: none;
  width: 10px;
  height: 10px;
  border-radius: var(--r-full);
  background: radial-gradient(circle at 30% 24%, var(--leaf-line), var(--leaf) 54%, var(--leaf-deep));
  animation: p-wait-pulse 1.65s ease-in-out infinite;
}
@keyframes p-wait-pulse {
  0%, 100% { transform: scale(.85); box-shadow: 0 0 0 0 var(--leaf-glow); }
  50% { transform: scale(1); box-shadow: 0 0 0 5px var(--leaf-glow); }
}
@media (prefers-reduced-motion: reduce) {
  .p-ai__dot { animation: none; opacity: .7; }
}
.p-chat__openfail {
  flex: none;
  padding: 12px 16px 16px;
}

.p-chat__thread::-webkit-scrollbar,
.p-chat__main::-webkit-scrollbar { width: 12px; }
.p-chat__thread::-webkit-scrollbar-thumb,
.p-chat__main::-webkit-scrollbar-thumb {
  border: 3px solid transparent;
}

/* 空态整页一处滚动，进入对话后只有消息列表滚动。 */
.p-chat__main.is-empty {
  overflow-y: auto;
  overscroll-behavior: contain;
}
.p-chat__main.is-empty .p-chat__thread {
  flex: 0 0 auto;
  overflow: visible;
  margin-top: auto;
  padding-block: 12px 0;
}
.p-chat__main.is-empty .p-composer {
  background: none;
  padding-top: clamp(20px, 4dvh, 44px);
  padding-bottom: 24px;
  margin-bottom: auto;
}
.p-chat__main.is-empty .p-composer__box {
  width: 100%;
  max-width: var(--studio-width);
  margin: 0 auto;
}
.p-chat__main.is-empty .p-composer__hint {
  flex: 0 1 auto;
  text-align: left;
  justify-content: flex-start;
  margin: 0;
  padding-inline: 4px;
}
@media (max-width: 767px) {
  .p-chat__stage.is-intake { background: var(--stage-mobile-aura), var(--stage); }
  .p-chat__main.is-empty .p-chat__thread {
    flex-grow: 1;
    margin-top: 0;
    padding-top: clamp(10px, 2.4dvh, 27px);
  }
  .p-chat__main.is-empty .p-composer {
    position: static;
    padding: clamp(12px, 2.6dvh, 26px) max(14px, env(safe-area-inset-right)) max(12px, env(safe-area-inset-bottom)) max(14px, env(safe-area-inset-left));
    margin-bottom: 0;
  }
  @container chat-stage (min-height: 760px) {
    .p-composer__box--ready .p-composer__input { min-height: 72px; }
  }
  @container chat-stage (max-height: 675px) {
    .p-chat__main.is-empty .p-chat__thread { padding-top: 8px; }
    .p-chat__main.is-empty .p-composer { padding-block: 10px max(8px, env(safe-area-inset-bottom)); }
  }
}

/* ---------- 回放只读条 ---------- */
.p-chat__lock {
  flex: none;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px max(12px, env(safe-area-inset-bottom));
  background: var(--surface-glass-strong);
  backdrop-filter: blur(12px);
  -webkit-backdrop-filter: blur(12px);
  border-top: 1px solid var(--border-subtle);
}
.p-chat__locktxt {
  min-width: 0;
  overflow-wrap: anywhere;
  line-height: 1.5;
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ink-2);
}
.p-chat__lockbtn {
  flex: none;
  margin-left: auto;
  min-height: 40px;
  padding: 0 18px;
  border: 0;
  border-radius: var(--r-full);
  background: var(--leaf-grad);
  color: var(--on-accent);
  box-shadow: var(--sh-primary);
  cursor: pointer;
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 600;
  transition: background .18s ease, transform .18s var(--ease-out);
}
.p-chat__lockbtn:hover {
  background: var(--leaf-grad-hover);
  transform: var(--hover-lift);
}
@media (hover: none) {
  .p-chat__lockbtn { min-height: 44px; }
}

.p-q__col {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  max-width: 68%;
}
.p-q__col .p-user { max-width: 100%; }
.p-q:hover .p-act__btn,
.p-ai:hover .p-act__btn { opacity: 1; }
.p-q { position: relative; display: flex; justify-content: flex-end; }
.p-q.is-active::before {
  content: '';
  position: absolute;
  left: -8px;
  top: 2px;
  bottom: 2px;
  width: 3px;
  border-radius: var(--r-full);
  background: var(--leaf);
}

/* 回放的问题列表固定在底部工具栏，避免覆盖消息、顶栏和操作按钮。 */
.p-chat__marks {
  position: relative;
  flex: none;
}
.p-chat__marksgrip {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 44px;
  min-height: 44px;
  padding: 0 12px;
  font-size: 14px;
  color: var(--leaf-deep);
  border: 1px solid var(--line-2);
  border-radius: var(--r-full);
  background: var(--surface);
  cursor: pointer;
  transition: background .18s ease;
}
.p-chat__marksgrip:hover, .p-chat__marksgrip[aria-expanded="true"] {
  background: var(--leaf-soft);
  border-color: var(--leaf-line);
}
.p-chat__markspanel {
  position: absolute;
  left: 0;
  bottom: calc(100% + 10px);
  width: min(292px, calc(100vw - 32px));
  max-height: min(58vh, 360px);
  max-height: min(58cqh, 360px);
  display: flex;
  flex-direction: column;
  background: var(--surface);
  border: 1px solid var(--line-2);
  border-radius: var(--r-lg);
  box-shadow: var(--sh-overlay);
  transform: translateY(6px);
  visibility: hidden;
  opacity: 0;
  pointer-events: none;
  transition: opacity .18s ease, transform .18s var(--ease-out), visibility 0s .18s;
}
.p-chat__marks.is-open .p-chat__markspanel {
  visibility: visible;
  opacity: 1;
  pointer-events: auto;
  transform: none;
  transition-delay: 0s;
}
.p-chat__markshd {
  flex: none;
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 14px;
  border-bottom: 1px solid var(--border-subtle);
}
.p-chat__marksno {
  font-family: var(--sans);
  font-size: 11.5px;
  font-variant-numeric: tabular-nums;
  color: var(--ink-3);
}
.p-chat__markset {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 4px 0;
}
.p-chat__markset::-webkit-scrollbar { display: none; }
@supports not selector(::-webkit-scrollbar) {
  .p-chat__markset { scrollbar-width: none; }
}
.p-chat__markset.is-scroll {
  -webkit-mask-image: linear-gradient(to bottom, transparent 0, var(--surface) 10px, var(--surface) calc(100% - 10px), transparent 100%);
  mask-image: linear-gradient(to bottom, transparent 0, var(--surface) 10px, var(--surface) calc(100% - 10px), transparent 100%);
}
.p-mark {
  width: 100%;
  min-height: 44px;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 14px;
  border: none;
  background: none;
  cursor: pointer;
  text-align: left;
  transition: background .16s ease;
}
.p-mark:hover { background: var(--hover-soft); }
.p-mark__x {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  line-height: 1.5;
  color: var(--ink-2);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.p-mark__number {
  flex: none;
  min-width: 20px;
  color: var(--ink-3);
  font-variant-numeric: tabular-nums;
  font-size: 12px;
}
.p-mark.on { background: var(--leaf-soft); }
.p-mark.on .p-mark__x, .p-mark.on .p-mark__number { color: var(--leaf-deep); font-weight: 600; }

@media (max-width: 359px) {
  .p-chat__marksgrip { padding: 0; }
  .p-chat__marksgrip span { display: none; }
}

@media (min-width: 768px) {
  /* 手机旋转后也可能进入双栏布局，左右两端都要避开屏幕开孔。 */
  .p-chat__body { padding: env(safe-area-inset-top) env(safe-area-inset-right) 0 env(safe-area-inset-left); }
  .p-chat__stage { overflow: hidden; }
  .p-chat .p-chat__topbar { display: none; }
  .p-chat .p-thread,
  .p-chat .p-composer,
  .p-chat .p-chat__lock,
  .p-chat .p-chat__openfail {
    width: 100%;
    max-width: none;
    padding-inline: max(28px, calc((100% - 780px) / 2));
  }
  .p-chat .is-empty .p-thread,
  .p-chat .is-empty .p-composer {
    padding-inline: max(28px, calc((100% - var(--studio-width)) / 2));
  }
}

@media (max-width: 767px) {
  .p-chat__thread { overscroll-behavior: contain; }
  .p-q__col { max-width: 90%; }
  .p-chat .p-chat__topbar {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
    flex: none;
    padding: max(3px, env(safe-area-inset-top)) max(12px, env(safe-area-inset-right)) 3px max(12px, env(safe-area-inset-left));
    border-bottom: 0;
    background: transparent;
  }
  .p-chat__menubtn, .p-chat__login {
    min-width: 44px;
    min-height: 44px;
    border: 0;
    background: none;
    border-radius: var(--r-sm);
    cursor: pointer;
    font-size: 15px;
    font-weight: 600;
    color: var(--leaf);
  }
  .p-chat__menubtn { display: grid; place-items: center; justify-self: start; margin-left: -6px; color: var(--ink); }
  .p-chat__login { justify-self: end; max-width: 100%; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .p-chat__menubtn:hover, .p-chat__login:hover { background: var(--hover-soft); }
  .p-chat__lock {
    gap: 8px;
    padding: 12px 14px max(12px, env(safe-area-inset-bottom));
  }
}
/* 横屏和虚拟键盘都可能让实际可用高度变小。主区按真实高度收紧。 */
@container chat-stage (max-height: 500px) {
  .p-chat .p-steps { padding-block: 0; min-height: 44px; }
  .p-chat .p-composer { padding-block: 4px max(4px, env(safe-area-inset-bottom)); }
  .p-chat .p-composer__input { max-height: min(90px, 18cqh); }
  .p-chat .p-composer__ctx { padding-block: 4px; flex-wrap: nowrap; overflow-x: auto; }
  .p-chat .p-composer__ctx > * { flex: none; }
  .p-chat .p-composer__disclaimer { margin-top: 4px; font-size: 12px; }
  .p-chat .p-chat__thread { padding-bottom: 10px; }
}
@media (max-width: 767px) {
  @container chat-stage (min-width: 560px) and (max-height: 500px) {
    .p-chat .p-chat__topbar {
      grid-template-columns: 1fr 1fr;
      padding-block: 0;
      z-index: 2;
      backdrop-filter: none;
      -webkit-backdrop-filter: none;
    }
    .p-chat__topbar .p-topbar__title { display: none; }
    .p-chat__topbar .p-chat__login { max-width: 76px; }
    .p-chat .p-steps { align-self: center; margin-top: -44px; }
  }
}
/* 手机横屏输入时，可见区可能只够放两行内容。键盘收起后恢复完整导航。 */
@media (min-height: 420px) {
  @container chat-stage (max-height: 360px) and (max-width: 559px) {
    .p-chat__stage:has(.p-composer__input) .p-steps { display: none; }
  }
}
@media (min-height: 280px) {
  @container chat-stage (max-height: 269px) {
    .p-chat .p-chat__stage:has(.p-composer__input) .p-chat__topbar,
    .p-chat .p-chat__stage:has(.p-composer__input) .p-steps { display: none; }
    .p-chat .p-chat__thread { padding-block: 4px; }
    .p-chat .p-composer { padding-block: 3px; }
    .p-chat .p-composer__box--reply .p-composer__bar { padding-block: 2px; }
  }
  @container chat-stage (min-width: 440px) and (max-height: 269px) {
    .p-chat .p-composer__box--reply:has(.p-composer__ctx) {
      grid-template-columns: auto minmax(0, 1fr) auto;
    }
    .p-chat .p-composer__ctx {
      grid-column: auto;
      max-width: 34cqw;
      padding-inline: 10px;
      border: 0;
      background: none;
    }
    .p-chat .p-composer__ctxnote { display: none; }
  }
}
</style>
