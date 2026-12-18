<template>
  <div class="patient-root p-chat">
    <!-- 只播报一轮结束的摘要，逐字流式文本会让读屏反复打断患者。 -->
    <div class="p-sr-only" aria-live="polite" aria-atomic="true">{{ turnAnnouncement }}</div>
    <div class="p-chat__body">
      <!-- ---------- 左：我的就诊（透明空间导航坞，桌面常驻 / 64px 精简轨 / 手机抽屉） ---------- -->
      <SideRail
        ref="rail"
        :active-session-id="activeSessionId"
        :nickname="user.nickname"
        :mobile-open="sideOpen"
        :is-guest="user.isGuest"
        @select="openSession"
        @new="startNew"
        @close-mobile="sideOpen = false"
        @open-booked="openBooked"
        @open-profile="openProfile"
        @logout="onLogout"
        @archive-change="onArchiveChange"
        @login="goLogin"
      />

      <!-- ---------- 中：悬浮空间瓷白对话舞台 ---------- -->
      <div class="p-chat__stage">
        <!-- 手机端顶栏 -->
        <header class="p-topbar p-chat__topbar">
          <button class="p-chat__menubtn" @click="sideOpen = true">会话</button>
          <div class="p-topbar__title">智能导诊</div>
          <div v-if="user.isGuest" class="p-topbar__ops">
            <span class="p-topbar__who">未登录</span>
            <button class="p-topbar__logout p-topbar__logout--guest" title="登录后可查看就诊记录" @click="goLogin">去登录</button>
          </div>
          <div v-else class="p-topbar__ops">
            <button class="p-topbar__nick" title="看我的挂号历史" @click="openBooked">{{ user.nickname || '我的就诊' }}</button>
            <button class="p-topbar__logout" @click="onLogout">退出</button>
          </div>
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
          <span v-if="isReplay" class="p-chat__replaypill">
            <span>历史回放</span>
            <button type="button" class="p-chat__replaynew" @click="startNew">新咨询</button>
          </span>
        </nav>

        <!-- 对话区：空状态为 Bento 工作台 + 悬浮输入卡，对话后为流式消息与底部输入 -->
        <div class="p-chat__main" :class="{ 'is-empty': isEmpty }">
          <main ref="threadEl" class="p-thread p-chat__thread" @scroll.passive="onThreadScroll">
            <EmptyState
              v-if="isEmpty && !opening && !openFailure"
              :stage="partStage"
              :parts="parts"
              @change="onInlinePartsChange"
              @clear="rechooseParts"
              @open-detail="mapOpen = true"
              @focus-input="focusComposer"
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
                      :copied="copiedKey === m.id"
                      aria-label="复制这条主诉"
                      @copy="copyText(m.id, m.content)"
                    />
                  </div>
                </div>

                <div v-else-if="m.type === 'question'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M4 6h16v11H8l-4 4z"/><path d="M12 9v5M9.5 11.5h5"/></svg>
                  </span>
                  <div class="p-ai__bd">
                  <div class="p-ai__tag">导诊助手 · 追问</div>
                  <div class="p-ai__text p-ask">{{ m.content }}</div>
                  <CopyButton
                    v-if="m.content"
                    :copied="copiedKey === m.id"
                    aria-label="复制这条追问"
                    @copy="copyText(m.id, m.content)"
                  />
                  </div>
                </div>

                <div v-else-if="m.type === 'info'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M4 6h16v11H8l-4 4z"/><path d="M12 9v5M9.5 11.5h5"/></svg>
                  </span>
                  <div class="p-ai__bd">
                  <div class="p-ai__tag">导诊助手 · 资料</div>
                  <div class="p-ai__text">{{ m.content }}</div>
                  <CopyButton
                    v-if="m.content"
                    :copied="copiedKey === m.id"
                    aria-label="复制这条资料回答"
                    @copy="copyText(m.id, m.content)"
                  />
                  </div>
                </div>

                <!-- 本块必须单行书写：.p-ai__text 是 pre-wrap，换行缩进会被原样渲染 -->
                <div v-else-if="m.type === 'ai'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M4 6h16v11H8l-4 4z"/><path d="M12 9v5M9.5 11.5h5"/></svg>
                  </span>
                  <div class="p-ai__bd">
                  <div class="p-ai__tag" :class="{ 'p-ai__tag--paused': m.paused }">{{ m.paused ? '导诊助手 · 已暂停' : '导诊助手' }}</div>
                  <div v-if="m.content || (!isReplay && chat.streaming && i === shown.length - 1)" class="p-ai__text">{{ m.content }}<span v-if="!isReplay && chat.streaming && i === shown.length - 1 && !m.content" class="p-ai__wait" role="status"><span class="p-ai__dot" aria-hidden="true" />{{ turnStatus }}</span></div>
                  <p v-else-if="m.paused" class="p-ai__paused-note">{{ pausedPlaceholderText(m.stage) }}</p>
                  <CopyButton
                    v-if="m.content"
                    :copied="copiedKey === m.id"
                    aria-label="复制这条回复"
                    @copy="copyText(m.id, m.content)"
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
                  {{ m.message }}
                  <button class="p-error__retry" @click="retry(m)">重新发送</button>
                </div>
              </template>
            </template>
          </main>

          <div v-if="openFailure" class="p-chat__openfail">
            <div class="p-error" role="alert">
              {{ openFailure.message }}
              <button class="p-error__retry" @click="openSession(openFailure.id, openFailure.mode)">重新加载</button>
            </div>
          </div>

          <!-- 零阻断全能悬浮输入卡：任何时候都可直接输入描述或搭配人体图部位标签发送 -->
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

            <div v-else class="p-composer__box" :class="{ 'p-composer__box--ready': isEmpty && parts.locations.length > 0 }">
              <!-- 部位上下文附件条：仅在非流式多轮对话且尚有未发出部位时展示，首屏避免与引导卡重复 -->
              <div v-if="!isEmpty && !chat.streaming && parts.locations.length && !partsSubmitted" class="p-composer__ctx">
                <span class="p-composer__ctxbadge">
                  <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true">
                    <path d="M12 21s-6-5.2-6-10a6 6 0 1 1 12 0c0 4.8-6 10-6 10Z" />
                    <circle cx="12" cy="11" r="2.2" />
                  </svg>
                  已标部位
                </span>
                <span v-for="(loc, idx) in parts.locations" :key="`${loc}-${idx}`" class="p-composer__ctxchip">
                  <span>{{ loc }}</span>
                  <button
                    type="button"
                    class="p-composer__ctxdel"
                    :aria-label="`移除已选部位 ${loc}`"
                    @click="removeChipAt(idx)"
                  >×</button>
                </span>
                <button type="button" class="p-composer__ctxedit" @click="mapOpen = true">调整部位</button>
              </div>

              <textarea
                ref="inputEl"
                v-model="draft"
                class="p-composer__input"
                rows="1"
                :placeholder="composerPlaceholder"
                @input="autoGrow"
                @keydown.enter.exact="onEnter"
              />

              <div class="p-composer__bar">
                <button
                  v-if="!isEmpty"
                  type="button"
                  class="p-composer__map"
                  :disabled="chat.streaming"
                  @click="mapOpen = true"
                >
                  <svg width="17" height="17" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><ellipse cx="12" cy="4.6" rx="2.6" ry="2.9"/><path d="M8.2 8.6c1.1-.6 2.4-.9 3.8-.9s2.7.3 3.8.9c1 .5 1.5 1.5 1.5 2.6v4.2c0 .6-.5 1-1 1h-.6l-.5 5.6c-.1.6-.6 1-1.2 1h-4c-.6 0-1.1-.4-1.2-1l-.5-5.6h-.6c-.5 0-1-.4-1-1v-4.2c0-1.1.5-2.1 1.5-2.6z"/></svg>
                  人体图选部位
                </button>

                <span v-if="!user.isGuest" class="p-composer__hint">导诊建议，不能替代医生诊断</span>
                <button
                  v-else
                  ref="loginHintEl"
                  type="button"
                  class="p-composer__hint p-composer__hint--guest"
                  :class="{ 'is-nudged': loginNudged }"
                  @click="goLogin"
                >
                  登录后我才能给您导诊 · <span class="p-composer__hintlink">去登录</span>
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
                  :disabled="chat.streaming || !draft.trim()"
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
          </footer>

          <div v-else-if="!opening && isReplay" class="p-chat__lock">
            <span class="p-chat__locktxt">{{ lockText }}</span>
            <button class="p-chat__lockbtn" @click="startNew">开始新的咨询</button>
          </div>
        </div>
      </div>

      <!-- ---------- 右缘：问题导航（只在回放时） ---------- -->
      <nav
        v-if="isReplay && marks.length"
        class="p-chat__marks"
        :class="{ 'is-open': marksOpen }"
        aria-label="用户问题"
        @mouseenter="marksOpen = true"
        @mouseleave="marksOpen = false"
      >
        <button class="p-chat__marksgrip" aria-label="展开问题导航" @click="onGripClick" />
        <div class="p-chat__markspanel">
          <div class="p-chat__markshd">
            <span class="p-eyebrow">用户问题</span>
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
              :title="`问题 ${q.no} · ${hhmm(q.at)}`"
              :aria-label="`跳到问题 ${q.no}：${q.content}`"
              @click="jump(q.no)"
            >
              <span class="p-mark__x">{{ q.content }}</span>
              <span class="p-mark__bar" />
            </button>
          </div>
        </div>
      </nav>

      <HealthProfileOverlay v-model:open="profileOpen" />
      <BodyMapOverlay v-model:open="mapOpen" :initial="parts" @submit="onPartsSubmit" />
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { useChatStore } from '../../stores/chat'
import { logout as apiLogout } from '../../api/auth'
import { pauseTurn, getRestriction } from '../../api/chat'
import { sessionDetail } from '../../api/records'
import { streamChat } from '../../utils/sse'
import { copyToClipboard } from '../../utils/clipboard'
import {
  buildGuidedSentence,
  declarationLocations,
  replaceDeclaredSentence,
  stateFromLocations
} from '../../utils/bodyMap'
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
import '../../styles/patient.css'

const router = useRouter()
const user = useUserStore()
const chat = useChatStore()

const draft = ref('')
const turnAnnouncement = ref('')
const turnStatus = ref(DEFAULT_WAIT_TEXT)
const threadEl = ref(null)
const inputEl = ref(null)
const rail = ref(null)
const sideOpen = ref(false)
const profileOpen = ref(false)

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

function focusComposer() {
  nextTick(() => inputEl.value?.focus())
}

const composerPlaceholder = computed(() => {
  if (chat.activeCheckpoint) return '输入「继续」接着回答，或补充新情况…'
  if (isEmpty.value) {
    return parts.value.locations.length
      ? '补充疼痛性质、诱因或伴随症状，按 Enter 发送…'
      : '描述哪里不舒服、持续多久，可直接发送…'
  }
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

function onPartsSubmit(result) {
  const previous = parts.value
  parts.value = { locations: result.locations, sentence: result.sentence, feelings: result.feelings || [], duration: '' }
  partStage.value = 'locked'
  partsSubmitted.value = false
  const nextDraft = replaceDeclaredSentence(draft.value, previous.sentence, result.sentence)
  if (nextDraft !== draft.value) {
    draft.value = nextDraft
    nextTick(autoGrow)
  }
}

function removeChipAt(idx) {
  const previous = parts.value
  const nextLocations = previous.locations.filter((_, i) => i !== idx)
  if (!nextLocations.length) {
    rechooseParts()
    return
  }
  const restored = stateFromLocations(nextLocations, [])
  const nextSentence = buildGuidedSentence(restored.picked, previous.feelings, restored.sides, previous.duration)
  parts.value = {
    locations: declarationLocations(restored.picked, restored.sides),
    sentence: nextSentence,
    feelings: [...previous.feelings],
    duration: previous.duration
  }
  partStage.value = 'locked'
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
  nextTick(() => {
    autoGrow()
    inputEl.value?.focus()
  })
}

function autoGrow() {
  const el = inputEl.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = `${Math.min(el.scrollHeight, 128)}px`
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

const lockText = computed(() =>
  replay.value?.justBooked ? '本次挂号已结束 · 记录在左侧，随时可回看' : '历史记录 · 只读')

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
    parts.value = emptyParts()
    mapOpen.value = false
    if (live) {
      replay.value = null
      const cp = normalizeCheckpoint(d.activeCheckpoint)
      chat.restoreSession(id, cp ? applyPausedBubble(entries, cp) : entries)
      if (cp) chat.setCheckpoint(cp)
      const started = d.messages.some(m => m.role === 'user') || Boolean(cp)
      partStage.value = started ? 'locked' : 'awaiting'
      partsSubmitted.value = started
    } else {
      chat.reset()
      replay.value = { session: d.session, entries, questions: d.questions || [], justBooked: mode === 'booked' }
    }
    opening.value = false
    hasNewReply.value = false
    followingBottom.value = live
    clearCopied()
    activeQ.value = null
    qRefs.value = {}
    markRefs.value = {}
    marksOpen.value = false
    await nextTick()
    if (seq !== openSeq) return
    if (live) scrollToBottom(true)
    else {
      if (threadEl.value) threadEl.value.scrollTop = 0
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
  sideOpen.value = false
  chat.reset()
  followingBottom.value = true
  hasNewReply.value = false
  clearCopied()
  parts.value = emptyParts()
  partStage.value = 'awaiting'
  partsSubmitted.value = false
  draft.value = ''
  nextTick(() => inputEl.value?.focus())
}

function onArchiveChange({ session, archived }) {
  if (!archived) return
  if (activeSessionId.value === session.id) startNew()
}

function openBooked() {
  rail.value?.showBooked()
  sideOpen.value = true
}

function openProfile() {
  profileOpen.value = true
  sideOpen.value = false
}

// ---------------------------------------------------------------- 书签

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

function onGripClick() {
  if (window.matchMedia?.('(hover: none)').matches) marksOpen.value = !marksOpen.value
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
  revealMark(no)
  const el = qRefs.value[no]
  if (!el) return
  const reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  el.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'center' })
}

// ---------------------------------------------------------------- 一键复制

const copiedKey = ref('')
let copiedTimer = null
function clearCopied() {
  clearTimeout(copiedTimer)
  copiedKey.value = ''
}
async function copyText(key, text) {
  await copyToClipboard(text)
  copiedKey.value = key
  clearTimeout(copiedTimer)
  copiedTimer = setTimeout(() => { copiedKey.value = '' }, 1500)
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
    cards?.[cards.length - 1]?.scrollIntoView({ behavior, block: 'center' })
    return
  }
  if (n === 3) {
    if (hasConclusion.value && !isReplay.value && !isBooked.value) {
      goRegister(shown.value[lastCardIndex.value])
      return
    }
    if (isBooked.value) {
      const bookings = threadEl.value?.querySelectorAll('.p-booking, .p-card')
      bookings?.[bookings.length - 1]?.scrollIntoView({ behavior, block: 'center' })
    }
  }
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
    if (el && (forceScrollPending || followingBottom.value)) el.scrollTop = el.scrollHeight
    forceScrollPending = false
  })
}

function send(text) {
  const content = (typeof text === 'string' ? text : draft.value).trim()
  if (!content || chat.streaming || mute.value) return
  if (user.isGuest) {
    nudgeLogin()
    return
  }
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
    parts.value = emptyParts()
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
    if (pushed) scrollToBottom(true)
  }

  const abortController = new AbortController()
  turnAbort = abortController
  try {
    await streamChat(
      { sessionId: chat.sessionId, content, parts: partsToSend, resumeCheckpointId },
      {
        onSession: ({ sessionId, firstTurn }) => {
          chat.setSession(sessionId)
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
            parts.value = emptyParts()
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
          scrollToBottom(true)
          endTurn(`已给出导诊结论：建议就诊 ${data.dept || '所推荐科室'}`)
        },

        onDone: () => {
          if (turnErrored || turnPaused) return
          if (bubble.type === 'ai' && !bubble.content) chat.removeEntry(bubble)
          chat.clearCheckpoint()
          bubble.paused = false
          if (!turnMuted) markPartsDelivered()
          flushPendingTools()
          endTurn(bubble.content ? `助手已回复：${bubble.content.slice(0, 40)}` : '')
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
    user.logout()
    if (router.currentRoute.value.path !== '/') router.push('/')
  }
}

function goLogin() {
  if (user.isGuest) chat.saveGuestDraft({ draft: draft.value, parts: parts.value.locations, partStage: partStage.value })
  sideOpen.value = false
  router.push({ path: '/login', query: { redirect: '/' } })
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
    parts.value = { locations: saved.parts, sentence: '', feelings: [], duration: '' }
    partStage.value = saved.partStage
    nextTick(autoGrow)
  }

  if (!user.isGuest) refreshRestriction()
  window.addEventListener('focus', onWindowFocus)
})

onBeforeUnmount(() => {
  ++openSeq
  ++muteSeq
  clearPauseTimer()
  clearMuteTimers()
  turnAbort?.abort()
  marksRO?.disconnect()
  clearTimeout(copiedTimer)
  clearTimeout(loginNudgeTimer)
  window.removeEventListener('focus', onWindowFocus)
})
</script>

<style scoped>
/* ============================================================
   对话页 —— 空间悬浮瓷白舞台布局（全部颜色走 .patient-root 令牌）
   ============================================================ */

.p-chat { height: 100vh; height: 100dvh; background: var(--bg); }

.p-chat__body { position: relative; display: flex; height: 100%; }
.p-chat__stage {
  position: relative;
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--stage);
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

.p-chat__replaypill {
  margin-left: 14px;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 2px 4px 2px 10px;
  border-radius: var(--r-full);
  background: var(--surface-soft);
  border: 1px solid var(--line);
  font-size: 11px;
  font-weight: 600;
  color: var(--ink-2);
}
.p-chat__replaynew {
  padding: 2px 9px;
  border: 0;
  border-radius: var(--r-full);
  background: var(--leaf);
  color: var(--on-accent);
  font-family: var(--sans);
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
  transition: background .15s ease;
}
.p-chat__replaynew:hover { background: var(--leaf-deep); }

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
  width: 7px;
  height: 7px;
  border-radius: var(--r-full);
  background: var(--leaf);
  animation: p-wait-pulse 1.4s ease-in-out infinite;
}
@keyframes p-wait-pulse {
  0%, 100% { opacity: .35; transform: scale(.85); }
  50% { opacity: 1; transform: scale(1); }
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

/* 空状态：Bento 导诊工作台 + 悬浮全能输入卡一起居中 */
.p-chat__main.is-empty {
  overflow-y: auto;
  background: var(--stage-aura), var(--stage);
}
.p-chat__main.is-empty .p-chat__thread {
  flex: 0 0 auto;
  overflow-y: visible;
  margin-top: auto;
  padding-bottom: 0;
}
.p-chat__main.is-empty .p-composer {
  border-top: none;
  background: none;
  padding-top: 16px;
  margin-bottom: auto;
}
@media (max-width: 767px) {
  .p-chat__main.is-empty .p-chat__thread {
    margin-top: 0;
    padding-bottom: 8px;
  }
  .p-chat__main.is-empty .p-composer {
    position: static;
    background: none;
    padding-top: 8px;
    padding-bottom: max(16px, env(safe-area-inset-bottom));
    margin-bottom: 0;
  }
}
.p-chat__main.is-empty .p-composer__box {
  width: 100%;
  max-width: 740px;
  margin: 0 auto;
}
.p-chat__main.is-empty .p-composer__hint {
  text-align: left;
  justify-content: flex-start;
  margin-left: 0;
}

/* ---------- 回放只读条 ---------- */
.p-chat__lock {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  background: var(--surface-glass-strong);
  backdrop-filter: blur(12px);
  -webkit-backdrop-filter: blur(12px);
  border-top: 1px solid var(--border-subtle);
}
.p-chat__locktxt {
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ink-2);
}
.p-chat__lockbtn {
  flex: none;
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
  transform: translateY(-1px);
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

/* ---------- 右缘：问题导航悬浮面板 ---------- */
.p-chat__marks {
  position: absolute;
  right: 16px;
  top: 0;
  bottom: 0;
  width: 22px;
  z-index: 6;
  display: flex;
  align-items: center;
  justify-content: center;
}
.p-chat__marksgrip {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  background: none;
  padding: 0;
  cursor: pointer;
}
.p-chat__marksgrip::before {
  content: '';
  width: 3px;
  height: 48px;
  border-radius: var(--r-full);
  background: var(--leaf-line);
  transition: background .18s ease, height .18s ease;
}
.p-chat__marks:hover .p-chat__marksgrip::before { background: var(--leaf); height: 64px; }
.p-chat__marks.is-open .p-chat__marksgrip::before { background: var(--leaf); }

.p-chat__markspanel {
  position: absolute;
  right: 100%;
  top: 50%;
  width: 230px;
  max-height: min(56vh, 330px);
  display: flex;
  flex-direction: column;
  background: var(--surface-glass-strong);
  backdrop-filter: blur(16px);
  -webkit-backdrop-filter: blur(16px);
  border: 1px solid var(--line-2);
  border-radius: var(--r-lg);
  box-shadow: var(--sh-overlay);
  transform: translate(12px, -50%);
  opacity: 0;
  pointer-events: none;
  transition: opacity .18s ease, transform .18s var(--ease-out);
}
.p-chat__marks.is-open .p-chat__markspanel {
  opacity: 1;
  pointer-events: auto;
  transform: translate(0, -50%);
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
  font-size: 12.5px;
  line-height: 1.5;
  color: var(--ink-2);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.p-mark__bar {
  flex: none;
  width: 12px;
  height: 2px;
  border-radius: var(--r-full);
  background: var(--ink-3);
  transition: width .18s ease, height .18s ease, background .18s ease;
}
.p-mark.on .p-mark__x { color: var(--leaf-deep); font-weight: 600; }
.p-mark.on .p-mark__bar {
  width: 20px;
  height: 4px;
  background: var(--leaf);
}

/* ---------- 桌面 ≥768px：悬浮圆角瓷白舞台岛 ---------- */
@media (min-width: 768px) {
  .p-chat__body { max-width: none; margin: 0; border: none; }
  .p-chat__stage {
    margin: 10px 10px 10px 0;
    border-radius: var(--r-xl);
    box-shadow: var(--sh-stage);
    overflow: hidden;
  }
  .p-chat .p-chat__topbar { display: none; }
  .p-chat__main { width: 100%; max-width: none; margin: 0; }
  .p-chat .p-thread,
  .p-chat .p-steps,
  .p-chat .p-composer,
  .p-chat .p-chat__lock,
  .p-chat .p-chat__openfail {
    width: 100%;
    max-width: none;
    margin: 0;
    border-left: none;
    border-right: none;
    padding-left: max(28px, calc((100% - 760px) / 2));
    padding-right: max(28px, calc((100% - 760px) / 2));
  }
  .p-chat__menubtn { display: none; }
}

@media (max-width: 767px) {
  .p-chat__marks { width: 34px; right: 4px; }
  .p-chat__markspanel { width: 186px; }
  .p-chat__replaypill { display: none; }
  .p-chat__menubtn {
    flex: none;
    margin-right: 8px;
    min-height: 40px;
    border: 1px solid var(--line);
    border-radius: var(--r-full);
    background: var(--surface);
    padding: 0 14px;
    cursor: pointer;
    font-family: var(--sans);
    font-size: 12px;
    font-weight: 600;
    color: var(--ink-2);
    transition: border-color .18s ease, color .18s ease;
  }
  .p-chat__menubtn:hover { border-color: var(--leaf); color: var(--leaf-deep); }
  .p-chat .p-topbar__title { flex: 1; }
}
</style>
