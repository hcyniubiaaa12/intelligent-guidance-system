<template>
  <div ref="chatRootEl" class="p-chat desk" :class="{ folded: small }" @pointerdown.capture="onOutsideMarks">
    <div class="p-sr-only" aria-live="polite" aria-atomic="true">{{ turnAnnouncement }}</div>
    <span class="p-chat__progress p-sr-only" role="status">{{ progressLabel }}</span>
    <button v-if="sideOpen && !onboardingOpen" class="shade-rail" aria-label="关闭抽屉" tabindex="-1" @click="closeSide" />
    <SideRail
      ref="rail"
      :blocked="profileOpen || mapOpen"
      :active-session-id="activeSessionId"
      :drafts="drafts"
      :nickname="user.nickname"
      :username="user.username"
      :mobile-open="sideOpen"
      :phone="phone"
      :small="small"
      :is-guest="user.isGuest"
      @select="openSession"
      @restore="restoreDraft"
      @new="startNew"
      @fold="folded = !folded"
      @close-mobile="closeSide"
      @open-profile="openProfile"
      @tour="tour"
      @logout="onLogout"
      @archive-change="onArchiveChange"
    />
    <div class="desk-work" :inert="sideOpen || profileOpen || mapOpen">
      <div v-if="phone" class="desk-corners">
        <button ref="menuEl" class="square" aria-label="打开侧栏" aria-controls="patient-side"
          :aria-expanded="sideOpen" @click="sideOpen = true">
          <Icon name="Menu" size="22" />
        </button>
        <span class="corner-identity"><ConsultMark class="corner-identity__mark" />医<strong>向导</strong></span>
        <button class="square" aria-label="新建对话" @click="startNew"><Icon name="SquarePen" size="20" /></button>
      </div>
      <div class="p-chat__main" :class="{ 'is-empty start-frame': starting }">
        <div v-show="!starting" role="region" aria-label="导诊消息" ref="threadEl" class="p-thread p-chat__thread" @scroll.passive="onThreadScroll">
          <p v-if="opening && isEmpty" class="p-empty" role="status">正在打开就诊记录…</p>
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
                    text=""
                  />
                </div>
              </div>

              <div v-else-if="replyLabels[m.type]" class="p-ai" role="group" :aria-label="`导诊助手的${replyLabels[m.type]}`">
                <ConsultMark class="p-ai__ava" />
                <div class="p-ai__bd">
                  <div v-if="m.paused && m.content" class="p-ai__paused-note">已暂停</div>
                  <div v-if="m.content" class="p-ai__text">{{ m.content }}</div>
                  <span v-else-if="!isReplay && chat.streaming && i === shown.length - 1" class="p-ai__wait" role="status">
                    <span class="p-ai__dot" aria-hidden="true" />{{ turnStatus }}
                  </span>
                  <p v-else-if="m.paused" class="p-ai__paused-note">{{ pausedPlaceholderText(m.stage) }}</p>
                  <CopyButton
                    v-if="m.content && (isReplay || !chat.streaming || i !== shown.length - 1)"
                    :content="m.content"
                    :aria-label="`复制这条${replyLabels[m.type]}`"
                    text=""
                  />
                  <div
                    v-if="!isReplay && m.paused && !chat.streaming && chat.activeCheckpoint?.checkpointId === m.checkpointId"
                    class="p-ai__resume-bar"
                  >
                    <button type="button" class="p-ai__resume-btn" @click="resumeFromCheckpoint(m.checkpointId)">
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
                :directory="i === lastCardIndex ? candidateDirectory : null"
                @locate="visit.state.hospital = $event"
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
                @locate="visit.state.hospital = $event"
                @modify="goModifyRegister(m.booking)"
              />

              <div v-else-if="m.type === 'error'" class="p-error">
                <span>{{ m.message }}</span>
                <button class="p-error__retry" @click="retry(m)">重新发送</button>
              </div>
            </template>
          </template>
        </div>

        <div v-if="openFailure" class="p-chat__openfail">
          <div class="p-error" role="alert">
            <span>{{ openFailure.message }}</span>
            <button class="p-error__retry" @click="openSession(openFailure.id, openFailure.mode)">重新加载</button>
          </div>
        </div>

        <footer v-else-if="!opening && !isReplay" class="p-composer" :class="{ 'center-start first-act': isEmpty }">
          <div v-if="isEmpty && !mute" class="guide-entry">
            <button type="button" class="guide-entry__btn" @click="startOnboarding">
              <span class="guide-entry__tag">新手引导</span>
              <span class="guide-entry__txt">1 分钟带您体验选部位、问诊与 3D 认路</span>
              <Icon name="ArrowRight" size="15" />
            </button>
          </div>
          <div v-if="isEmpty" class="opening" aria-live="polite">
            <ConsultMark />
            <h1 v-if="places.length">{{ sample }}时，<strong>哪里不舒服？</strong></h1>
            <h1 v-else-if="showFeelings">{{ selectedLocation }}<strong>有什么感觉？</strong></h1>
            <h1 v-else-if="selectedLocation">还想<strong>补充些什么？</strong></h1>
            <h1 v-else-if="needsLocation && draft.trim()">请先<strong>选择不适部位</strong></h1>
            <h1 v-else-if="preferred">您<strong>哪里不舒服？</strong></h1>
            <h1 v-else>您好，<strong>今天哪里不舒服？</strong></h1>
          </div>

          <div v-if="isEmpty && !mute && (needsLocation || showFeelings)" ref="quickList" class="quick-list"
            :key="quickLabel + batch + parts.locations.join()" role="group" :aria-label="quickLabel">
            <button v-for="place of places" :key="place.name" class="sym-quick" @click="choosePlace(place)">
              {{ place.name }}
            </button>
            <template v-if="!places.length">
              <button v-for="opt in options" :key="opt" class="sym-quick"
                :aria-pressed="showFeelings ? parts.feelings.includes(opt) : undefined" @click="choose(opt)">
                <QuickSymptom v-if="!showFeelings" :name="opt" />{{ opt }}
              </button>
            </template>
            <button v-if="inlineChoice" class="batch other-location" aria-haspopup="dialog" @click="mapOpen = true">
              <Icon name="PersonStanding" size="18" />其他部位
            </button>
            <button v-else-if="!showFeelings" class="batch" @click="batch = !batch">
              <Icon name="RefreshCw" size="15" />换一批
            </button>
          </div>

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

          <div v-else class="p-composer__box write" :class="{ 'p-composer__box--reply compact': !isEmpty }">
            <div v-if="isEmpty && (preferred || selectedLocation)" class="write-context" aria-live="polite">
              <div v-if="preferred" class="write-preferred">
                <button class="choice-map" @click="visit.map(preferred)" title="查看 3D 位置">
                  <Icon name="MapPin" size="15" />关注科室 · {{ preferred }}<Icon name="ArrowUpRight" size="14" />
                </button>
                <button aria-label="移除关注科室" @click="preferred = ''"><Icon name="X" size="14" /></button>
              </div>
              <button v-if="selectedLocation" ref="locationButton" :key="selectedLocation" class="write-location"
                aria-label="修改部位" aria-describedby="selected-location" aria-haspopup="dialog" @click="mapOpen = true">
                <Icon name="Check" size="16" />
                <span id="selected-location">已选{{ selectedLocation }}</span>
                <span class="modify">修改部位</span>
              </button>
            </div>
            <!-- 只读已选部位横幅：进入多轮对话后持续标识首轮所选部位，对话期间锁定不可再选 -->
            <div v-if="!isEmpty && parts.locations.length" class="p-composer__ctx">
              <span class="p-composer__ctxbadge">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true">
                  <path d="M12 21s-6-5.2-6-10a6 6 0 1 1 12 0c0 4.8-6 10-6 10Z" />
                  <circle cx="12" cy="11" r="2.2" />
                </svg>
                已选部位
              </span>
              <span v-for="loc in labels" :key="loc" class="p-composer__ctxchip">
                <span>{{ loc }}</span>
              </span>
              <span class="p-composer__ctxnote">{{ phone ? '已锁定' : '本次咨询已锁定' }}</span>
            </div>

            <textarea
              ref="inputEl"
              v-model="draft"
              class="p-composer__input"
              rows="1"
              aria-label="导诊内容"
              enterkeyhint="send"
              maxlength="500"
              :placeholder="composerPlaceholder"
              @input="onEdit"
              @focus="keepComposerInView()"
              @keydown.enter.exact="onEnter"
            />

            <div class="p-composer__bar write-bottom">
              <template v-if="isEmpty">
                <button v-if="needsLocation && !inlineChoice" class="writer-tool" :class="{ highlighted: draft.trim() }"
                  @click="mapOpen = true" aria-haspopup="dialog">
                  <Icon name="PersonStanding" size="19" />点选人体图
                </button>
                <button v-else-if="sample || parts.source" class="writer-tool" @click="resetSymptom">
                  <Icon name="RotateCcw" size="16" />重选症状
                </button>
                <DurationPicker v-model="parts.duration" />
              </template>
              <span v-if="draft.length > 440" class="char-count">{{ draft.length }}/500</span>
              <button
                v-if="chat.streaming && canPauseTurn"
                type="button"
                class="p-composer__send send is-pause"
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
                class="p-composer__send send"
                :class="{ ready: canSend }"
                :disabled="!canSend"
                aria-label="发送"
                :title="needsLocation ? '请先选择不适部位' : '发送'"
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
      <p class="desk-foot">导诊建议仅供参考，不能替代医生诊断</p>
    </div>
    <HealthProfileOverlay :open="profileOpen" :initial-tab="profileTab" @update:open="closeProfile"
      @candidates-seen="candidatesSeen" />
    <BodyMapOverlay v-if="isEmpty" v-model:open="mapOpen" :initial="parts"
      :describe="describeChoice" @submit="onInlinePartsChange" />
    <PatientOnboardingTour
      :open="onboardingOpen"
      :suspended="profileOpen || mapOpen || Boolean(visit.state.hospital)"
      :has-location="!needsLocation"
      :phone="phone"
      :step="onboardingStep"
      @update:step="onOnboardingStep"
      @try-sample="tryOnboardingSample"
      @try-profile="openProfile"
      @try-hospital="tour"
      @skip="endOnboarding"
      @finish="endOnboarding"
    />
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter, onBeforeRouteLeave } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { useChatStore } from '../../stores/chat'
import { usePatientNotices } from '../../components/patient/usePatientNotices'
import { useVisit } from '../../components/patient/visit/portal'
import { Icon } from '../../components/patient/visit/Icon'
import { pauseTurn, getRestriction, listDepts } from '../../api/chat'
import { sessionDetail } from '../../api/records'
import { streamChat } from '../../utils/sse'
import { suggestedFeelingsFor } from '../../utils/bodyMap'
import { changeChoice, editedParts, emptyParts, locationLabels, messageWithDuration, quickSymptoms, selectQuick } from '../../utils/consultDraft'
import { symptoms, symptomsForDepartment } from '../../utils/visitIndex'
import { guideStep, GUIDE_STEPS } from '../../utils/guideStage'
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
import QuickSymptom from '../../components/patient/QuickSymptom.vue'
import ConsultMark from '../../components/patient/ConsultMark.vue'
import DurationPicker from '../../components/patient/DurationPicker.vue'
import ConclusionCard from '../../components/patient/ConclusionCard.vue'
import RecentVisitsCard from '../../components/patient/RecentVisitsCard.vue'
import AgentBookingCard from '../../components/patient/AgentBookingCard.vue'
import HealthProfileOverlay from '../../components/patient/HealthProfileOverlay.vue'
import BodyMapOverlay from '../../components/patient/BodyMapOverlay.vue'
import CopyButton from '../../components/patient/CopyButton.vue'
import PatientOnboardingTour from '../../components/patient/PatientOnboardingTour.vue'

const router = useRouter()
const user = useUserStore()
const chat = useChatStore()

const visit = useVisit()
const preferred = ref('')
const sample = ref('')

// 流式正文、追问和资料回答共用同一布局。消息类型仍用于读屏和复制。
const replyLabels = { ai: '回复', question: '追问', info: '资料回答' }
const draft = ref('')
const turnAnnouncement = ref('')
const turnStatus = ref(DEFAULT_WAIT_TEXT)
const chatRootEl = ref(null)
const threadEl = ref(null)
const inputEl = ref(null)
const rail = ref(null)
const menuEl = ref(null)
const sideOpen = ref(false)
const narrow = matchMedia('(max-width: 800px)')
const phone = ref(narrow.matches)
const folded = ref(false)
const small = computed(() => !phone.value && folded.value)
function resizeRail() {
  phone.value = narrow.matches
  sideOpen.value = false
}
function tour() {
  sideOpen.value = false
  visit.openTour()
}
const profileOpen = ref(false)
const profileTab = ref('profile')
const { notify, candidatesSeen, scheduleCandidateCheck } = usePatientNotices()
const onboardingOpen = ref(false)
const onboardingStep = ref(0)
let preOnboardingSnapshot = null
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
  syncSideOffset()
  if (!vv || vv.scale > 1.01) {
    root.style.removeProperty('--vv-height')
    return
  }
  // 键盘引起的重排也会触发 scroll。按重排前的阅读位置决定是否跟随最后一行。
  const wasFollowing = followingBottom.value
  root.style.setProperty('--vv-height', Math.round(vv.height) + 'px')
  cancelAnimationFrame(vvRaf)
  vvRaf = requestAnimationFrame(() => {
    const focused = document.activeElement
    // 横屏键盘下只滚动侧栏的中段，把搜索框和首条结果放在一起。
    if (focused?.matches('.consult-history input')) {
      focused.scrollIntoView({ block: 'start' })
      return
    }
    if (sideOpen.value || profileOpen.value || mapOpen.value) {
      if (focused?.matches('input,textarea') && focused.closest('[role="dialog"]')) {
        focused.scrollIntoView({ block: 'nearest' })
      }
      return
    }
    keepComposerInView(wasFollowing)
  })
}

function keepComposerInView(follow = followingBottom.value) {
  if (isEmpty.value && document.activeElement === inputEl.value) {
    inputEl.value?.closest('.p-composer__box')?.scrollIntoView({ block: 'nearest' })
  } else if (!isEmpty.value && follow && threadEl.value) {
    revealLatest(threadEl.value)
  }
}

function closeSide() {
  sideOpen.value = false
  nextTick(() => menuEl.value?.focus({ preventScroll: true }))
}

const parts = ref(emptyParts())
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

const batch = ref(false)
const quickList = ref(null)
const locationButton = ref(null)
const labels = computed(() => locationLabels(parts.value))
const selectedLocation = computed(() => labels.value.join('、'))
// 只有从人体图起步才需要再推荐感受。症状草稿与手写内容均可直接补充或发送。
const showFeelings = computed(() =>
  !!selectedLocation.value && !sample.value && !parts.value.source && !!parts.value.sentence
)
const places = computed(() => needsLocation.value ? symptoms[sample.value]?.places || [] : [])
const related = computed(() => symptomsForDepartment(preferred.value))
const inlineChoice = computed(() => needsLocation.value && !!(places.value.length || preferred.value))
const quickLabel = computed(() => {
  if (places.value.length) return '选择不适部位'
  if (showFeelings.value) return '常见感受'
  return related.value.length ? preferred.value + '相关症状' : '常见症状'
})
const options = computed(() => {
  if (showFeelings.value) return suggestedFeelingsFor(parts.value.locations).slice(0, 4)
  if (related.value.length) return quickSymptoms.filter(name => related.value.includes(name))
  return quickSymptoms.slice(batch.value ? 4 : 0, batch.value ? 8 : 4)
})
const composerPlaceholder = computed(() => {
  if (chat.activeCheckpoint) return '输入「继续」或补充新情况…'
  if (isEmpty.value && preferred.value) return '请描述您的不适…'
  return isEmpty.value ? '请选择不适部位，再补充您的症状…' : '继续补充您的情况…'
})

function putChoice(next) {
  parts.value = next.parts
  sample.value = next.sample
  draft.value = next.text
  partsSubmitted.value = false
  nextTick(autoGrow)
}
function draftWithChoice(result) {
  return changeChoice(draft.value, parts.value, result, sample.value)
}
function describeChoice(result) {
  return messageWithDuration(draftWithChoice(result).text, result.duration)
}
function onInlinePartsChange(result) {
  putChoice(draftWithChoice(result))
}
function focusChoices() {
  nextTick(() => quickList.value?.querySelector('button')?.focus())
}
function resetSymptom() {
  const current = sample.value || parts.value.source
  putChoice(selectQuick(draft.value, parts.value, current, current))
  focusChoices()
}
function focusSelection() {
  // 手机选完不强制弹出键盘，保留时长和发送按钮的可见性。
  nextTick(() => {
    const target = phone.value ? locationButton.value : inputEl.value
    target?.focus({ preventScroll: true })
  })
}
function choosePlace(place) {
  // 点选的是部位，不额外替患者描述感受。
  parts.value.locations = [...place.words]
  focusSelection()
}
function choose(name) {
  if (!showFeelings.value) {
    putChoice(selectQuick(draft.value, parts.value, sample.value, name))
    if (places.value.length) focusChoices()
    else focusSelection()
    return
  }
  const feelings = parts.value.feelings.includes(name)
    ? parts.value.feelings.filter(value => value !== name)
    : [...parts.value.feelings, name]
  onInlinePartsChange({ ...parts.value, feelings })
}
function onEdit(event) {
  if (isEmpty.value && !event.isComposing) {
    const text = event.target.value
    const next = editedParts(text, parts.value, sample.value)
    if (next !== parts.value) {
      parts.value = next
      if (!text.includes(sample.value)) sample.value = ''
    }
  }
  autoGrow()
}

// 旋转屏幕或折叠侧栏也会让草稿重新换行。仅在可用宽度变化时重新量取高度。
watch(inputEl, (el, _, onCleanup) => {
  if (!el || typeof ResizeObserver === 'undefined') return
  let width = 0
  let frame
  const observer = new ResizeObserver(([entry]) => {
    if (width === entry.contentRect.width) return
    width = entry.contentRect.width
    cancelAnimationFrame(frame)
    if (el.value) frame = requestAnimationFrame(autoGrow)
  })
  observer.observe(el)
  onCleanup(() => {
    observer.disconnect()
    cancelAnimationFrame(frame)
  })
})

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
// 带有明确部位的快捷症状也算选定。自由文本、时长和关注科室不能替代部位。
const needsLocation = computed(() => isEmpty.value && !parts.value.locations.length)
const canSend = computed(() => !chat.streaming && !needsLocation.value && !!draft.value.trim())
const starting = computed(() => isEmpty.value && !opening.value && !openFailure.value)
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
  onboardingOpen.value = false
  preOnboardingSnapshot = null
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
    if (mode !== 'restore') saveDraft()
    preferred.value = ''
    sample.value = ''
    const entries = toReplayEntries(d)
    if (mode !== 'restore' && id !== chat.sessionId) draft.value = ''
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

// 未发送的新咨询只保留在本次页面内。恢复后从侧栏移除，退出或刷新即清空。
const drafts = ref([])
let draftId = 0
function saveDraft() {
  if (!isEmpty.value || (!draft.value.trim() && !preferred.value)) return
  drafts.value.unshift({
    id: ++draftId, text: draft.value, preferred: preferred.value,
    sample: sample.value, parts: { ...parts.value }
  })
}
function restoreDraft(id) {
  const index = drafts.value.findIndex(item => item.id === id)
  if (index === -1) return
  const [item] = drafts.value.splice(index, 1)
  startNew()
  preferred.value = item.preferred
  putChoice(item)
}
function startNew() {
  onboardingOpen.value = false
  preOnboardingSnapshot = null
  saveDraft()
  batch.value = false
  sample.value = ''
  preferred.value = ''
  visit.state.draft = null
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
  partsSubmitted.value = false
  draft.value = ''
  nextTick(() => {
    autoGrow()
    threadEl.value?.parentElement?.scrollTo(0, 0)
    if (!phone.value) inputEl.value?.focus({ preventScroll: true })
  })
}

async function fromCompanion({ sessionId, choice }) {
  if (user.isGuest || onboardingOpen.value || mapOpen.value || profileOpen.value) return '请先完成当前操作'
  if (chat.streaming) return '请等本次回复结束'
  if (sessionId && sessionId === activeSessionId.value && !opening.value) {
    scrollToBottom(true)
    return ''
  }
  if (!isEmpty.value && draft.value.trim()) return '当前对话还有未发送的内容，请先处理'
  if (sessionId) {
    await openSession(sessionId)
    return openFailure.value?.message || ''
  }
  if (mute.value) return '当前暂时无法发送消息'
  if (!choice?.parts.locations.length || !choice.text.trim()) return '请选择不适部位并描述症状'
  startNew()
  putChoice(choice)
  send()
  return ''
}
async function openNotice({ kind, sessionId, target }) {
  if (user.isGuest || onboardingOpen.value || profileOpen.value || mapOpen.value) return false
  if (kind === 'candidate') openProfile('candidates')
  else if (kind === 'visit') {
    if (target?.deptId || target?.recordId) {
      visit.state.hospital = {
        booked: true,
        recordId: target.recordId || '',
        candidates: target.deptId ? [{ deptId: target.deptId, name: target.deptName || '' }] : []
      }
    } else {
      await rail.value?.showHistory('booked')
    }
  } else if (sessionId) return !(await fromCompanion({ sessionId }))
  return true
}
defineExpose({ fromCompanion, openNotice })

function onArchiveChange({ session, archived }) {
  if (!archived) return
  if (activeSessionId.value === session.id) startNew()
}

let profileOpener = null
function openProfile(initialTab = 'profile') {
  profileTab.value = initialTab === 'candidates' ? 'candidates' : 'profile'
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

// 只为当前会话的最新建议补充位置。切换记录后丢弃旧响应，不改动导诊快照。
const candidateDirectory = ref(null)
watch(() => !isReplay.value && !user.isGuest && shown.value[lastCardIndex.value]?.card, async (card, _, onCleanup) => {
  candidateDirectory.value = null
  if (!card?.top3?.length || card.booked) return
  let cancelled = false
  onCleanup(() => { cancelled = true })
  try {
    const directory = await listDepts()
    if (!cancelled && Array.isArray(directory) && directory.length) candidateDirectory.value = directory
  } catch {
    // 科室目录不影响出卡、告警和挂号。患者主动打开导览时会重新请求。
  }
}, { immediate: true })
const hasConclusion = computed(() => lastCardIndex.value >= 0)
const isBooked = computed(() =>
  Boolean(
    replay.value?.session?.booked ||
    shown.value.some((e) => e.type === 'booking' || (e.type === 'card' && e.card?.booked))
  )
)
// 对话采用单栏。读屏用户仍能听到就诊进度变化。
const progressLabel = computed(() => {
  if (isBooked.value) return '已挂号'
  const current = guideStep({ hasConclusion: hasConclusion.value })
  return GUIDE_STEPS.find(step => step.n === current)?.label
})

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
  if (onboardingOpen.value) {
    if (onboardingStep.value < 2) onOnboardingStep(2)
    return
  }
  const content = messageWithDuration(typeof text === 'string' ? text : draft.value,
    isEmpty.value ? parts.value.duration : '')
  if (!content || user.isGuest || chat.streaming || opening.value || isReplay.value || mute.value) return
  if (needsLocation.value) {
    if (inlineChoice.value) focusChoices()
    else mapOpen.value = true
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
  let completion = null
  // 正文帧先更新对话，仍等终态再解除发送锁和播报。正文之后仍可能收到 error。
  const pendingReply = (kind, summary, announcement) => {
    completion = { kind, summary, announcement }
    canPauseTurn.value = false
    scrollToBottom()
  }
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
        onSession: ({ sessionId }) => {
          chat.setSession(sessionId)
          if (parts.value.locations.length) chat.saveSessionParts(sessionId, parts.value.locations)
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
          const summary = String(full || '').slice(0, 40)
          pendingReply('followup', summary, '助手在追问：' + summary)
        },

        onInfo: ({ content: full }) => {
          chat.clearCheckpoint()
          bubble.paused = false
          markPartsDelivered()
          bubble.type = 'info'
          bubble.content = full
          flushPendingTools()
          const summary = String(full || '').slice(0, 40)
          pendingReply('reply', summary, '助手已回复：' + summary)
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
          const summary = '建议就诊 ' + (data.dept || '所推荐科室')
          pendingReply('card', summary, '已给出导诊结论：' + summary)
        },

        onDone: () => {
          if (turnErrored || turnPaused) return
          if (bubble.type === 'ai' && !bubble.content) chat.removeEntry(bubble)
          chat.clearCheckpoint()
          bubble.paused = false
          if (!turnMuted) markPartsDelivered()
          flushPendingTools()
          // 仅收到 done 才发布成功摘要，断流、暂停和禁言均不得误报。
          if (seq === turnSeq && !turnMuted && !abortController.signal.aborted && !user.isGuest) {
            if (turnBooking) {
              completion = {
                kind: 'booking', summary: turnBooking.deptName || '可在「我的挂号」查看详情',
                announcement: '已完成挂号' + (turnBooking.deptName ? ' · ' + turnBooking.deptName : ''),
                target: {
                  recordId: turnBooking.recordId || '',
                  deptId: turnBooking.deptId || '',
                  deptName: turnBooking.deptName || ''
                }
              }
            } else if (!completion && bubble.content) {
              completion = { kind: 'reply', summary: bubble.content.slice(0, 40) }
            }
            if (completion) notify(completion.kind, completion.summary, chat.sessionId, completion.target || null)
            scheduleCandidateCheck()
          }
          endTurn(completion?.announcement || (bubble.content ? `助手已回复：${bubble.content.slice(0, 40)}` : ''))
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

function onLogout() {
  onboardingOpen.value = false
  preOnboardingSnapshot = null
  ++openSeq
  turnAbort?.abort()
  return visit.signOut()
}

function hhmm(at) {
  return at ? String(at).slice(11, 16) : ''
}

// 切换到确认挂号页后，可恢复当前会话中尚未发送的追问。
onBeforeRouteLeave(to => {
  if (user.isGuest || !to.meta.workspace) return
  if (chat.streaming && !window.confirm('助手还在回复，离开将停止接收本次回复。确定离开吗？')) return false
  if (isEmpty.value && !onboardingOpen.value && (draft.value || preferred.value || parts.value.locations.length)) {
    visit.state.draft = { initial: { text: draft.value, sample: sample.value, parts: { ...parts.value } }, preferred: preferred.value }
  } else {
    visit.state.draft = !isReplay.value && chat.sessionId && draft.value
      ? { sessionId: chat.sessionId, text: draft.value } : null
  }
})

function restoreEntry() {
  const state = visit.state
  const { incoming, draft: edit } = state
  state.incoming = state.draft = null
  const pending = chat.consumeReplay()
  if (pending) return openSession(pending.sessionId, 'booked')
  if (incoming) {
    chat.reset()
    preferred.value = incoming.department
    if (preferred.value) visit.load()
    putChoice({ sample: incoming.sample, text: incoming.sentence,
      parts: { ...emptyParts(), locations: incoming.locations, specific: incoming.specific, sentence: incoming.sentence } })
    return
  }
  if (edit?.initial) {
    preferred.value = edit.preferred
    putChoice(edit.initial)
    return
  }
  const active = chat.rememberedSession()
  if (active) {
    if (edit?.sessionId === active) draft.value = edit.text
    return openSession(active, 'restore')
  }
}

watch(() => router.currentRoute.value.hash, async (hash) => {
  if (hash !== '#history') return
  await nextTick()
  rail.value?.showHistory()
  router.replace('/chat')
}, { immediate: true })

function startOnboarding() {
  if (!isEmpty.value || mute.value) return
  preOnboardingSnapshot = {
    parts: JSON.parse(JSON.stringify(parts.value)),
    sample: sample.value,
    draft: draft.value,
    preferred: preferred.value,
    folded: folded.value
  }
  onboardingStep.value = 0
  onboardingOpen.value = true
}

function tryOnboardingSample() {
  if (needsLocation.value) choose('饭后胃胀')
}

function onOnboardingStep(step) {
  onboardingStep.value = step
  if (step === 0) {
    sideOpen.value = false
  } else if (step === 1) {
    sideOpen.value = false
    if (needsLocation.value) choose('饭后胃胀')
  } else {
    if (phone.value) sideOpen.value = true
    else if (folded.value) folded.value = false
  }
}

function endOnboarding() {
  onboardingOpen.value = false
  sideOpen.value = false
  if (preOnboardingSnapshot) {
    const snap = preOnboardingSnapshot
    preOnboardingSnapshot = null
    parts.value = snap.parts
    sample.value = snap.sample
    draft.value = snap.draft
    preferred.value = snap.preferred
    folded.value = snap.folded
    partsSubmitted.value = false
  }
  nextTick(() => {
    autoGrow()
    if (!phone.value) inputEl.value?.focus({ preventScroll: true })
  })
}

watch(
  () => profileOpen.value || mapOpen.value || Boolean(visit.state.hospital),
  (suspended, wasSuspended) => {
    if (wasSuspended && !suspended && onboardingOpen.value && onboardingStep.value >= 2) {
      if (phone.value) sideOpen.value = true
      else if (folded.value) folded.value = false
    }
  }
)

onMounted(() => {
  if (typeof ResizeObserver !== 'undefined') marksRO = new ResizeObserver(syncMarksScroll)
  restoreEntry()
  narrow.addEventListener('change', resizeRail)

  if (!user.isGuest) refreshRestriction()
  window.addEventListener('focus', onWindowFocus)
  syncMobileViewport()
  window.visualViewport?.addEventListener('resize', syncMobileViewport)
  window.visualViewport?.addEventListener('scroll', syncSideOffset)
})

onBeforeUnmount(() => {
  narrow.removeEventListener('change', resizeRail)
  ++openSeq
  ++muteSeq
  clearPauseTimer()
  clearMuteTimers()
  turnAbort?.abort()
  marksRO?.disconnect()
  cancelAnimationFrame(vvRaf)
  window.removeEventListener('focus', onWindowFocus)
  window.visualViewport?.removeEventListener('resize', syncMobileViewport)
  window.visualViewport?.removeEventListener('scroll', syncSideOffset)
})
</script>

<style scoped>
.desk {
  display: grid;
  position: relative;
  grid-template-columns: clamp(252px, 20.1vw, 300px) minmax(0, 1fr);
  height: var(--vv-height);
  grid-template-rows: minmax(0, 1fr);
  color: var(--ink);
  background: var(--consult-bg);
  font-size: var(--patient-ui-size);
  line-height: 1.55;
  transition: grid-template-columns 0.34s var(--ease);
}
.desk.folded {
  grid-template-columns: 78px minmax(0, 1fr);
}
.desk-work {
  min-width: 0;
  min-height: 0;
  display: grid;
  grid-template-rows: minmax(0, 1fr) auto;
  position: relative;
  isolation: isolate;
  background: var(--consult-bg);
}
/* 仅默认停靠时预留位置。桌面优先复用对话两侧的留白，避免挡住输入栏和结论。 */
@media (min-width: 1081px) {
  .page-chat:has(.pet-float.is-docked) .desk-work {
    --right-space: calc(var(--patient-pet-size) + 20px);
    padding-right: clamp(0px, 748px + 2 * var(--right-space) - 100%, var(--right-space));
  }
  .page-chat:has(.pet-float.is-docked.has-panel) .desk-work { --right-space: 332px; }
}
@media (min-width: 801px) and (max-width: 1080px) {
  .page-chat:has(.pet-float.is-docked) .desk-work { padding-top: calc(var(--patient-pet-size) + 12px); }
  .page-chat:has(.pet-float.is-docked.has-panel) .desk-work {
    padding-top: calc(max(var(--patient-pet-size), var(--patient-pet-panel)) + 18px);
  }
}
.desk-foot {
  position: relative;
  display: flex;
  align-items: center;
  flex-direction: column;
  justify-content: flex-end;
  gap: 13px;
  padding: 11px 12px max(15px, env(safe-area-inset-bottom));
  color: var(--ink-3);
  font-size: 12px;
  text-align: center;
  letter-spacing: 0.025em;
}
.p-chat__main {
  min-height: 0;
  min-width: 0;
  display: flex;
  flex-direction: column;
  container: chat-stage / size;
}
.p-chat__main .p-chat__thread {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: clamp(24px, 6vh, 72px) max(24px, (100% - 748px) / 2) 18px;
}
.p-chat__main .p-composer,
.p-chat__main .p-chat__lock,
.p-chat__main .p-chat__openfail {
  width: min(748px, 100% - 48px);
  margin-inline: auto;
}
.p-chat__main .p-composer {
  position: relative;
  padding: 12px 0 0;
  background: none;
}
.p-chat__main .p-chat__lock { padding-inline: 0; }
.p-chat__main .p-ai__text { font-weight: 390; line-height: 1.9; }
.p-chat__main .p-ai__ava { width: 34px; height: 34px; }
@keyframes act-in {
  from {
    opacity: 0;
    transform: translateY(11px);
  }
}
.start-frame {
  display: flex;
  min-height: 0;
  overflow: auto;
  flex-direction: column;
  padding: 20px clamp(28px, 5.1vw, 96px);
}
.first-act {
  margin: auto;
  animation: act-in 0.48s var(--ease);
}
.p-chat__main .center-start {
  width: min(100%, 748px);
  text-align: center;
  padding-bottom: clamp(20px, 5vh, 80px);
}
.opening .blossom {
  width: clamp(65px, 8.8vh, 88px);
  margin: 0 auto 20px;
  display: block;
  animation: wake 1.2s var(--ease);
}
@keyframes wake {
  from {
    opacity: 0.1;
    transform: scale(0.76) rotate(-38deg);
  }
}
.first-act h1 {
  font-size: clamp(32px, 3vw, 46px);
  line-height: 1.4;
  font-weight: 300;
  letter-spacing: 0.035em;
  color: var(--ink);
  text-wrap: balance;
}
.first-act h1 strong {
  font-weight: 530;
}
.opening {
  margin-bottom: 33px;
}
.guide-entry {
  display: flex;
  justify-content: center;
  margin: 0 auto clamp(18px, 3.2vh, 32px);
}
.guide-entry__btn {
  display: inline-flex;
  align-items: center;
  gap: 9px;
  max-width: 100%;
  min-height: 38px;
  padding: 5px 14px 5px 7px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--r-full);
  background: var(--surface);
  box-shadow: var(--sh-pill);
  color: var(--ink-2);
  font-family: var(--sans);
  font-size: calc(var(--patient-ui-size) - 1px);
  cursor: pointer;
  transition: border-color .2s ease, transform .2s var(--ease), box-shadow .2s ease;
}
.guide-entry__btn:hover {
  border-color: var(--line-2);
  box-shadow: var(--sh-raised);
  transform: var(--hover-lift);
}
.guide-entry__tag {
  flex: none;
  padding: 3px 10px;
  border-radius: var(--r-full);
  background: var(--consult-gold);
  color: var(--consult-navy);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: .03em;
}
.guide-entry__txt {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--ink-2);
}
.p-composer .write {
  display: block;
  border: 1px solid var(--line-2);
  background: var(--surface);
  text-align: left;
  box-shadow:
    0 15px 40px color-mix(in srgb, var(--navy) 4%, transparent),
    0 3px 7px color-mix(in srgb, var(--navy) 2%, transparent);
  border-radius: 25px;
  padding: 21px 18px 15px;
  position: relative;
  transition:
    border 0.22s,
    box-shadow 0.22s;
}
.write textarea {
  width: 100%;
  resize: none;
  display: block;
  padding: 0 6px;
  line-height: 1.62;
  font-size: calc(var(--patient-content-size) + 1px);
  color: var(--ink);
  min-height: 46px;
  outline: none !important;
}
.write textarea::placeholder {
  color: var(--muted);
  font-weight: 340;
}
.write-bottom {
  padding: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 13px;
}
.write-context {
  margin: 0 0 12px 5px;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.write-location,
.write-preferred {
  font-size: 13px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  min-height: 34px;
  border-radius: 10px;
}
.write-location {
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  padding: 6px 12px;
  text-align: left;
  animation: act-in 0.36s var(--ease);
}
.write-location svg,
.write-location .modify { flex: none; }
.write-location .modify {
  padding-left: 9px;
  margin-left: 3px;
  border-left: 1px solid var(--control-line);
  font-weight: 420;
}
.write-location:hover .modify {
  text-decoration: underline;
  text-underline-offset: 4px;
}
.write-preferred {
  color: var(--copper);
  background: var(--surface-soft);
  padding: 3px 7px 3px 12px;
}
.write-preferred button:not(.choice-map) {
  width: 27px;
  height: 27px;
}
.choice-map { overflow-wrap: anywhere; }
.write-preferred button { flex-shrink: 0; }
.write-preferred .choice-map { flex-shrink: 1; }
.write .p-composer__ctx { padding-inline: 4px; padding-top: 0; margin-bottom: 8px; }
.write:focus-within { border-color: var(--muted); box-shadow: var(--sh-raised); }
.write .send { margin-left: auto; width: 43px; height: 43px; }
.write .send:not(.is-pause, :disabled) { background: var(--rail-action); color: var(--rail-action-text); }
.write .send:not(.is-pause, :disabled):hover { background: var(--rail-action-hover); }
.write .send svg { width: 23px; height: 23px; }
.char-count { color: var(--muted); font-size: 12px; margin-left: auto; }
.char-count + .send { margin-left: 0; }
.quick-list {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 22px;
  animation: act-in 0.45s var(--ease);
}
.quick-list button {
  font-size: var(--patient-ui-size);
  font-weight: 400;
  color: var(--ink-2);
  background: transparent;
  border: 1px solid var(--control-line);
  border-radius: 30px;
  min-height: 40px;
  gap: 8px;
  padding: 0 17px;
  white-space: nowrap;
}
.quick-list .batch {
  border: none;
  color: var(--muted);
  padding: 0 8px;
}
.quick-list .other-location {
  color: var(--ink);
  padding: 0 15px;
  border: 1px dashed var(--control-line);
}
.quick-list button:hover {
  background: var(--surface-soft);
}
.desk .quick-list [aria-pressed='true'] {
  color: var(--icon-accent);
  background: var(--leaf-soft);
  border-color: var(--muted);
}
.write.compact {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  padding: 12px 14px;
  column-gap: 10px;
}
.write.compact .p-composer__ctx {
  grid-column: 1 / -1;
}
.write.compact textarea {
  min-height: 31px;
  font-size: var(--patient-content-size);
}
.write.compact .write-bottom {
  margin-top: 0;
}
@media (max-height: 745px) {
  .p-chat__main .center-start { padding-bottom: 15px; }
  .opening .blossom { width: 61px; margin-bottom: 14px; }
  .opening { margin-bottom: 25px; }
}
@media (max-width: 1150px) and (min-width: 801px) {
  .desk:not(.folded) { grid-template-columns: 231px minmax(0, 1fr); }
  .start-frame { padding-inline: 26px; }
  .quick-list { gap: 7px; }
  .quick-list button { padding-inline: 12px; }
}
@media (max-width: 800px) {
  .desk { grid-template-columns: minmax(0,1fr); }
  .desk-work { grid-template-rows: auto minmax(0, 1fr) auto; }
  .desk-corners { display: flex; align-items: center; justify-content: space-between; }
  .p-chat__main .p-chat__thread { padding: 22px 18px 12px; }
  .p-chat__main .p-composer:not(.center-start),
  .p-chat__main .p-chat__lock { width: calc(100% - 36px); }
  .shade-rail {
    position: absolute;
    inset: 0;
    background: color-mix(in srgb, var(--night) 35%, transparent);
    z-index: 19;
    backdrop-filter: blur(3px);
  }
  .desk .shade-rail:active {
    transform: none !important;
  }
  .desk-corners {
    position: relative;
    padding: 13px 20px 0 13px;
  }
  .page-chat:has(.pet-float.is-docked) .desk-corners {
    min-height: calc(var(--patient-pet-size) + 15px);
    padding-top: 5px;
  }
  .page-chat:has(.pet-float.is-docked) .corner-identity { visibility: hidden; }
  .page-chat:has(.pet-float.is-docked.has-panel:not(.is-beside)) .desk-corners {
    margin-bottom: calc(var(--patient-pet-panel) + 6px);
  }
  .page-chat:has(.pet-float.is-docked.has-panel.is-beside) .desk-corners {
    min-height: calc(max(var(--patient-pet-size), var(--patient-pet-panel)) + 14px);
  }
  .corner-identity {
    position: absolute;
    left: 50%;
    transform: translateX(-50%);
    display: inline-flex;
    align-items: center;
    gap: 6px;
    font-size: 17px;
    letter-spacing: 0.12em;
    font-weight: 320;
    color: var(--ink);
  }
  .corner-identity__mark {
    width: 21px;
    height: 21px;
    flex: none;
  }
  .corner-identity strong {
    font-weight: 530;
  }
  .start-frame {
    padding: 20px 22px;
  }
  .desk-foot {
    gap: 10px;
    padding: 11px 13px max(12px, env(safe-area-inset-bottom));
    font-size: 11px;
  }
}
@media (max-width: 600px) {
  .start-frame {
    padding: 14px 17px;
  }
  .p-chat__main .center-start {
    padding-bottom: 18px;
  }
  .opening {
    margin-bottom: 25px;
  }
  .opening .blossom {
    width: 64px;
    margin-bottom: 20px;
  }
  .opening h1 {
    font-size: clamp(23px, 6.45vw, 31px);
    letter-spacing: 0.015em;
  }
  .p-composer .write,
  .write.compact {
    border-radius: 21px;
    padding: 16px 12px 12px;
  }
  .write textarea,
  .write.compact textarea {
    padding-inline: 5px;
    font-size: 16px;
    min-height: 65px;
  }
  .write.compact { padding-block: 9px; }
  .write.compact textarea {
    min-height: 30px;
    align-self: center;
  }
  .write-bottom {
    gap: 6px;
    margin-top: 6px;
  }
  .desk .send {
    width: 39px;
    height: 39px;
  }
  .quick-list {
    max-width: 345px;
    gap: 10px 8px;
    margin: 0 auto 18px;
  }
  .quick-list .sym-quick {
    min-height: 40px;
    padding: 0 12px;
    font-size: 13.5px;
    gap: 6px;
  }
  .quick-list .batch { font-size: 13px; }
  .quick-list:has(.other-location:nth-child(4)) {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 130px));
  }
  .write-context { margin-left: 2px; gap: 6px; }
  .write-context .write-location { min-height: 38px; padding-inline: 9px; }
  .write-context:has(.write-location) .write-preferred {
    min-height: 38px;
    gap: 2px;
    padding-inline: 8px 3px;
  }
  .write-context:has(.write-location) .choice-map { gap: 3px; }
  .quick-list .other-location { padding-inline: 12px; }
  .write .send { min-width: 39px; min-height: 39px; }
}
@media (max-width: 439px) {
  .first-act .char-count { position: absolute; right: 16px; bottom: 54px; }
  .first-act .char-count + .send { margin-left: auto; }
  .first-act .write:has(.char-count) textarea { margin-bottom: 24px; }
  .write.compact .write-bottom:has(.char-count) { flex-direction: column; align-items: flex-end; gap: 4px; }
}
@media (max-width: 374px) {
  .desk-foot { font-size: 11px; letter-spacing: 0; }
  .start-frame { padding-inline: 13px; }
}
@media (max-height: 650px) {
  .opening .blossom { width: 45px; margin-bottom: 12px; }
  .opening { margin-bottom: 15px; }
  .quick-list { margin-bottom: 14px; }
  .desk-work .desk-foot { min-height: 0; padding-block: 6px; }
  .p-chat__main .center-start { padding-block: 12px; }
}
@media (max-height: 445px) {
  .desk-corners { padding-block: 1px; }
  .desk-foot { display: none; }
}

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

/* 只在首字到达之前显示进度，和正文共用首行基线。 */
.p-ai__wait {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 28px;
  font-size: var(--patient-ui-size);
  color: var(--ink-3);
}
.p-ai__dot {
  flex: none;
  width: 7px;
  height: 7px;
  border-radius: var(--r-full);
  background: var(--leaf);
}
@media (prefers-reduced-motion: no-preference) {
  .p-ai__dot { animation: p-wait-pulse 1.4s ease-in-out infinite; }
  @keyframes p-wait-pulse { 50% { opacity: .35; } }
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
  flex-direction: row-reverse;
  align-items: center;
  gap: 4px;
  max-width: calc(68% + 40px);
}
.p-q__col .p-user { min-width: 0; max-width: 100%; }
.p-q:hover .p-act__btn { opacity: 1; }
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


@media (max-width: 767px) {
  .p-chat__main.is-empty .p-composer { position: static; }
  .p-q__col { max-width: 96%; }
  .p-chat__lock { gap: 8px; padding: 12px 0; }
}
/* 横屏和虚拟键盘都可能让实际可用高度变小。主区按真实高度收紧。 */
@container chat-stage (max-height: 500px) {
  .p-chat .p-composer { padding-block: 4px max(4px, env(safe-area-inset-bottom)); }
  .p-chat .p-composer__input { max-height: min(90px, 18cqh); }
  .p-chat .p-composer__ctx { padding-block: 4px; flex-wrap: nowrap; overflow-x: auto; }
  .p-chat .p-composer__ctx > * { flex: none; }
  .p-composer .write.compact { padding-block: 6px; }
  .write.compact .p-composer__ctx { margin-bottom: 4px; }
  .first-act .opening .blossom { width: 42px; margin-bottom: 10px; }
  .p-chat .opening h1 { font-size: clamp(21px, 5vw, 28px); }
  .p-chat .p-chat__thread { padding-bottom: 10px; }
}
@media (max-width: 480px) {
  .guide-entry { margin-bottom: 14px; }
  .guide-entry__txt { font-size: 12px; }
}
@container chat-stage (max-height: 460px) {
  .guide-entry { display: none; }
}
@container chat-stage (max-height: 320px) {
  .opening .blossom { display: none; }
  .opening { margin-bottom: 12px; }
  .first-act .write { padding-block: 10px; }
  .first-act .write textarea { min-height: 34px; }
  .first-act .write-bottom { margin-top: 4px; }
  .quick-list { max-width: none; }
}
@media (min-height: 280px) {
  @container chat-stage (min-width: 440px) and (max-height: 320px) {
    /* 横屏时优先横排快捷选项，给输入框和发送键留出高度。 */
    .quick-list:has(.other-location:nth-child(4)) { display: flex; }
    .p-chat .p-composer__box--reply:has(.p-composer__ctx) {
      grid-template-columns: auto minmax(0, 1fr) auto;
    }
    .p-chat .write.compact .p-composer__ctx {
      grid-column: auto;
      margin: 0;
      max-width: 34cqw;
      padding-inline: 10px;
      border: 0;
      background: none;
    }
    .p-chat .p-composer__ctxbadge { display: none; }
  }
}
</style>
