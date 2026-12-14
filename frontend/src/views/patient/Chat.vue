<template>
  <div class="patient-root p-chat">
    <!-- 只播报一轮结束的摘要，逐字流式文本会让读屏反复打断患者。 -->
    <div class="p-sr-only" aria-live="polite" aria-atomic="true">{{ turnAnnouncement }}</div>
    <div class="p-chat__body">
      <!-- ---------- 左：我的就诊（会话目录，桌面常驻 / 手机覆盖层） ----------
           侧栏自管会话列表状态，页面只告诉它"正在看哪一条"，其余靠 reload / showBooked -->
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

      <!-- ---------- 中：对话舞台 ---------- -->
      <div class="p-chat__stage">
        <!-- 顶栏只剩手机端：桌面端整条移除——标题、用户区都归左侧栏，对话区顶上不再有一条横线。
             （手机没有侧栏可挂，只能留在顶栏） -->
        <header class="p-topbar p-chat__topbar">
          <button class="p-chat__menubtn" @click="sideOpen = true">会话</button>
          <div class="p-topbar__title">智能导诊</div>
          <!-- 游客态与左栏用户区**同一口径**：未登录 + 去登录。同一页面上两处对身份的
               表述不能打架——这里若照旧写「我的就诊」「退出」，游客会以为自己已登录 -->
          <div v-if="user.isGuest" class="p-topbar__ops">
            <span class="p-topbar__who">未登录</span>
            <button class="p-topbar__logout p-topbar__logout--guest" title="登录后可查看就诊记录" @click="goLogin">去登录</button>
          </div>
          <div v-else class="p-topbar__ops">
            <button class="p-topbar__nick" title="看我的挂号历史" @click="openBooked">{{ user.nickname || '我的就诊' }}</button>
            <button class="p-topbar__logout" @click="onLogout">退出</button>
          </div>
        </header>

        <!-- 常驻进度条：整页唯一一处流程提示，从首屏起就在，当前步高亮（判据见 utils/guideStage）。
             结论卡里不再重复"三步陪伴带"——进度只此一处。本轮挂上号即走完：三步全部转 ✓，
             「去挂号」不会停在"当前步"亮着不变绿。 -->
        <nav class="p-steps p-steps--top" aria-label="就诊进度">
          <template v-for="(s, i) in steps" :key="s.n">
            <span v-if="i" class="p-steps__link" aria-hidden="true" />
            <span
              class="p-steps__item"
              :class="{ 'p-steps__item--now': stepState(s.n, stepOpts) === 'now', 'p-steps__item--done': stepState(s.n, stepOpts) === 'done' }"
              :aria-current="stepState(s.n, stepOpts) === 'now' ? 'step' : undefined"
            ><span class="p-steps__no">{{ stepState(s.n, stepOpts) === 'done' ? '✓' : s.n }}</span>{{ s.label }}</span>
          </template>
        </nav>

        <!-- 对话区：有消息时＝对话流＋底部输入；空状态时＝欢迎块＋输入框＋免责一起居中 -->
        <div class="p-chat__main" :class="{ 'is-empty': isEmpty }">
          <main ref="threadEl" class="p-thread p-chat__thread" @scroll.passive="onThreadScroll">
            <!-- 空状态：「画布直选」导诊工作台 -->
            <EmptyState
              v-if="isEmpty && !opening && !openFailure"
              :stage="partStage"
              :parts="parts"
              @change="onInlinePartsChange"
              @clear="rechooseParts"
              @open-detail="mapOpen = true"
            />
            <p v-else-if="opening && isEmpty" class="p-empty" role="status">正在打开就诊记录…</p>

            <!-- 回放与实时共用同一套条目渲染：shown = 回放条目或本次对话条目 -->
            <template v-else>
              <template v-for="(m, i) in shown" :key="m.id">
                <!-- 用户消息：实心主色气泡（回放时带问题编号，书签靠它定位） -->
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

                <!-- 追问消息：与普通回复同款 -->
                <div v-else-if="m.type === 'question'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M4 6h16v11H8l-4 4z"/><path d="M12 9v5M9.5 11.5h5"/></svg>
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

                <!-- 资料回答：患者问的是知识库内容，系统如实复述片段作答（不推荐科室、不是追问）
                     与追问一样复用 AI 气泡的形状，只有标签不同——患者一眼能分出这不是分诊结论 -->
                <div v-else-if="m.type === 'info'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M4 6h16v11H8l-4 4z"/><path d="M12 9v5M9.5 11.5h5"/></svg>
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

                <!-- AI 回复：直排文字 + 主色小标签（SSE delta 逐字填充同一文本节点）
                     本块必须单行书写：.p-ai__text 是 pre-wrap，换行缩进会被原样渲染 -->
                <div v-else-if="m.type === 'ai'" class="p-ai">
                  <span class="p-ai__ava" aria-hidden="true">
                    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M4 6h16v11H8l-4 4z"/><path d="M12 9v5M9.5 11.5h5"/></svg>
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

                <!-- 系统提示沿用头像列与正文列，不挂导诊助手的身份或复制操作。 -->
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

                <!-- 推荐卡（签名元素 · 链路 A 结论单）：只有最新一张能继续挂号；回放时已代挂未改科仍可点「修改科室」 -->
                <ConclusionCard
                  v-else-if="m.type === 'card'"
                  :entry="m"
                  :replay="isReplay"
                  :can-register="i === lastCardIndex && !opening && !openFailure"
                  @register="goRegister(m)"
                  @modify="goModifyRegister(m)"
                />

                <!-- 近期就诊速览卡（recent_visits 工具的结构化呈现，支持点条目直接跳转历史会话回放） -->
                <RecentVisitsCard
                  v-else-if="m.type === 'visits'"
                  :visits="m.visits"
                  :current-session-id="activeSessionId || ''"
                  @open-session="(sid) => openSession(sid)"
                />

                <!-- 代挂成功卡（register_dept 工具的结构化呈现，支持实时对话与历史回放） -->
                <AgentBookingCard
                  v-else-if="m.type === 'booking'"
                  :booking="m.booking"
                  @modify="goModifyRegister(m.booking)"
                />

                <!-- SSE error：line 描边块，文案说清原因与下一步 -->
                <div v-else-if="m.type === 'error'" class="p-error">
                  {{ m.message }}
                  <button class="p-error__retry" @click="retry(m)">重新发送</button>
                </div>
              </template>
            </template>
          </main>

<!-- 输入区：一整块「书写区」——上面写字，下面一行小字＋发送。
             看历史时换成只读条——一次会话 = 一次就诊，翻旧账不能往里写字。
             等待态（新会话还没声明部位，草案 06）：输入框只读 + 发送不可用。
             「人体图选部位」小按钮**等待态也不禁**——草案里它禁用是因为引导区有大按钮兜着，
             但结论卡出现后 EmptyState 已不在，禁掉它就是死路（声明就没了入口）。 -->
          <div v-if="openFailure" class="p-chat__openfail">
            <div class="p-error" role="alert">
              {{ openFailure.message }}
              <button class="p-error__retry" @click="openSession(openFailure.id, openFailure.mode)">重新加载</button>
            </div>
          </div>
          <footer v-else-if="!opening && !isReplay" class="p-composer" :class="{ 'is-waiting': partStage === 'awaiting' && !mute }">
            <button v-if="hasNewReply && !followingBottom" type="button" class="p-composer__newreply" @click="scrollToBottom(true)">↓ 有新回复</button>
            <!-- 禁言态：整块输入区换成禁用条，倒计时到期自动恢复；不在对话流里反复生成禁言回复 -->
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
            <div v-else-if="isEmpty && partStage === 'awaiting'" class="p-composer__await">
              <div class="p-composer__await-left">
                <span class="p-composer__await-ic" aria-hidden="true">
                  <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 19V5M5 12l7-7 7 7" /></svg>
                </span>
                <span>点一下上方人体图（或常见不适），书写框将自动解锁并为您生成主诉开头…</span>
              </div>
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
            </div>
            <div v-else class="p-composer__box" :class="{ 'p-composer__box--ready': isEmpty && partStage === 'locked' }">
              <textarea
                ref="inputEl"
                v-model="draft"
                class="p-composer__input"
                rows="1"
                :readonly="partStage === 'awaiting'"
                :placeholder="partStage === 'awaiting'
                  ? '先在上面选好位置，就能开始说了…'
                  : (chat.activeCheckpoint ? '输入「继续」接着回答，或直接补充新情况…' : (isEmpty ? '接着说一句，我边听边判断…' : '还有什么想补充的，慢慢说…'))"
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
                  <svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><ellipse cx="12" cy="4.6" rx="2.6" ry="2.9"/><path d="M8.2 8.6c1.1-.6 2.4-.9 3.8-.9s2.7.3 3.8.9c1 .5 1.5 1.5 1.5 2.6v4.2c0 .6-.5 1-1 1h-.6l-.5 5.6c-.1.6-.6 1-1.2 1h-4c-.6 0-1.1-.4-1.2-1l-.5-5.6h-.6c-.5 0-1-.4-1-1v-4.2c0-1.1.5-2.1 1.5-2.6z"/></svg>
                  人体图选部位
                </button>
                <!-- 免责语那一格：已登录是免责语，游客态**换成**「登录后我才能给您导诊 · 去登录」。
                     同位置、同角色，**不是新增一行**（医疗产品的免责在游客态下由这句话承担）。
                     它是个按钮而不是纯文本：点发送那一刻焦点要交给它，键盘用户也才够得着。 -->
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
                  @click="pauseCurrentTurn()"
                >
                  <svg width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
                    <rect x="3.5" y="3.5" width="9" height="9" rx="1.8" fill="currentColor" />
                  </svg>
                </button>
                <button
                  v-else
                  class="p-composer__send"
                  :disabled="chat.streaming || partStage === 'awaiting' || !draft.trim()"
                  aria-label="发送"
                  @click="send()"
                >
                  <svg width="15" height="15" viewBox="0 0 16 16" aria-hidden="true">
                    <path d="M8 13.5V3M3.2 7.8 8 3l4.8 4.8" fill="none" stroke="currentColor" stroke-width="1.8" />
                  </svg>
                </button>
              </div>
            </div>
          </footer>
          <div v-else-if="!opening && isReplay" class="p-chat__lock">
            <!-- 两种进入方式要说不同的话：挂号刚结束那次是"本次已收尾"，
                 回放历史会话仍是"历史记录"——别把翻旧账也说成刚才那次 -->
            <span class="p-chat__locktxt">{{ lockText }}</span>
            <button class="p-chat__lockbtn" @click="startNew">开始新的咨询</button>
          </div>
        </div>
      </div>

      <!-- ---------- 右缘：问题导航（只在回放时）——悬浮面板，鼠标移到右缘就展开 ----------
           面板脱离布局流（absolute）：进出回放不会把中间那一列顶来顶去。
           一根 = 这条会话里患者的一个问题，自上而下 = 问题 1 → 最新一问，跟正文同向 -->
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
          <!-- 放不下时面板内部自己滚（滚动条不画），滚到头再滚正文 -->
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

      <!-- ---------- 健康档案（选填）：浮层。自带加载与保存，页面只管开关 ---------- -->
      <HealthProfileOverlay v-model:open="profileOpen" />

      <!-- ---------- 人体图选部位：浮层。外壳与档案共用浮层语言，页面只管开关与提交 ---------- -->
      <!-- 重开时带上已提交的声明（locations + feelings），把上次选的部位与感觉回显出来 -->
      <BodyMapOverlay v-model:open="mapOpen" :initial="parts" @submit="onPartsSubmit" />
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { useChatStore } from '../../stores/chat'
import { logout as apiLogout } from '../../api/auth'
import { pauseTurn, getRestriction } from '../../api/chat'
import { sessionDetail } from '../../api/records'
import { streamChat } from '../../utils/sse'
import { copyToClipboard } from '../../utils/clipboard'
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
import '../../styles/patient.css'

/**
 * 对话页 —— 现在只是一层**壳**：左栏、空状态、推荐卡、健康档案各自成组件，
 * 这里留的是「消息流 / 书签 / 步进条 / 输入区」这条主线与 SSE 编排。
 * 拆出去的四块与留在本页的判据是「状态归谁」：谁的字段谁管
 * （会话列表归 SideRail、档案表单归 HealthProfileOverlay、结论的纯派生归 utils/conclusion.js）。
 */
const router = useRouter()
const user = useUserStore()
const chat = useChatStore()

const draft = ref('')
const turnAnnouncement = ref('')
/** 本轮流式等待阶段文案（由 SSE status 事件实时更新，首字到达后隐藏） */
const turnStatus = ref(DEFAULT_WAIT_TEXT)
const threadEl = ref(null)
const inputEl = ref(null)
const rail = ref(null)
/** 手机端左栏是覆盖层，展开与否归本页管（组件只负责渲染形态） */
const sideOpen = ref(false)
/** 健康档案浮层的开关 */
const profileOpen = ref(false)

/**
 * 输入区左下角那句「登录后我才能给您导诊 · 去登录」（游客态）——**点击路径的闸**（工单 05）。
 *
 * 它是**常驻**的，不是按需浮出来的：它占的就是免责语那一格（同位置、同角色，不新增一行）。
 * 游客点发送时只是把这一格**高亮 1.5s** 并把焦点交给它，不弹浮层、不跳转——
 * 跳转会打断一个刚选完部位、写完一句话的游客，页面突然消失是惩罚性交互。
 */
const loginHintEl = ref(null)
const loginNudged = ref(false)
let loginNudgeTimer = null

function nudgeLogin() {
  loginNudged.value = true
  clearTimeout(loginNudgeTimer)
  loginNudgeTimer = setTimeout(() => { loginNudged.value = false }, 1500)
  // 焦点直接落到「去登录」上：键盘用户按回车之后，下一步该按的就是它
  nextTick(() => loginHintEl.value?.focus())
}

/**
 * 部位声明的两样东西与它的**三态机**（草案 06：引导 → 选图 → 已锁定）。
 *
 * `partStage` 是门禁，不是装饰——「必填的是这一步动作，不是必须点中某个区域」：
 *   awaiting：新会话的首条输入还没准备好，输入框是等待态（发送不可用）；
 *   locked  ：声明完成。选了部位、点了「说不清在哪儿」都算——出口是完成声明的一种方式，
 *             不是失败；区别只写在回执文案里（`parts.locations` 是否为空）。
 *
 * 什么时候回到 awaiting（与后端「新主诉判定」同口径，**以后端状态为准**）：
 *   - startNew()：患者主动开新咨询；
 *   - 挂号成功那一刻（SimRegister.vue 的成功回调 → chat.reset()）：会话被置 closed，
 *     这是会话**唯一**的结束信号（工单 05）。
 *   出结论**不再**回 waiting：患者出结论后接着问仍是同一次就诊的续聊，
 *   期间 partStage 一直是 locked、partsSubmitted 已为 true ⇒ 不重复带声明，两端一致。
 * 回放是只读的，根本没有输入框，天然不涉及门禁。
 */
const parts = ref(emptyParts())
const partStage = ref('awaiting') // 'awaiting' | 'locked'
const mapOpen = ref(false)
/**
 * 这份声明是不是**已经跟着某条消息发出去了**。
 *
 * 为什么需要它：声明只在新就诊的首条生效，重复带是无效注入（后端也会丢弃，但载荷应当诚实）。
 * 判据用的全是**前端自己的状态**——"我手里这份声明花掉了没有"。**不再拿 `sessionId` 有没有
 * 去猜"后端会不会开新会话"**：猜错的那一刻正是唯一需要声明的那一轮（出结论后接着问、
 * 挂号成功后回来问，后端都会新建会话并愿意收声明）。**接不接纳由后端裁决**，前端不猜。
 */
const partsSubmitted = ref(false)

// 发言限制（临时禁言）：服务端给剩余秒数，前端按本地时钟递减；到期再查一次确认，不自行放行。
const mute = ref(null) // { message } | null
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
    // 倒计时归零只代表本地时间到了：必须回查服务端，防止客户端时钟偏差提前放行。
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
    // 到期时确认失败：保持禁用态，稍后再查；聚焦/加载时的失败保持现状（后端入口仍会拦）。
    if (retry) muteRetryTimer = setTimeout(() => refreshRestriction(true), 5000)
  }
}

function onWindowFocus() {
  refreshRestriction()
}

/** 空声明：开新咨询、重选、归档当前会话三处都要用，字面量只写这一处（登出靠组件卸载，不必清） */
function emptyParts() {
  return { locations: [], sentence: '', feelings: [], duration: '' }
}

/** 首屏画布直选的实时变更：同步更新声明与草稿前缀，门禁随部位有值自动解除 */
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

/** 覆盖层交回来的结果：句子落进输入框，声明单独存着，门禁随之解除 */
function onPartsSubmit(result) {
  const previous = parts.value
  // feelings 留着只为重开人体图时回显；请求体与门禁仍只认 locations
  parts.value = { locations: result.locations, sentence: result.sentence, feelings: result.feelings || [], duration: '' }
  partStage.value = 'locked'
  partsSubmitted.value = false // 新一轮声明：还没发出去过（含「说不清在哪儿」出口——出口也是完成声明）
  // 重选部位时**替换**上次注入的声明句，而不是在草稿前面再叠一句（回显让"原样再确认"成为常路径）
  const nextDraft = replaceDeclaredSentence(draft.value, previous.sentence, result.sentence)
  if (nextDraft !== draft.value) {
    draft.value = nextDraft
    nextTick(autoGrow)
  }
  // 浮层关闭后统一恢复入口焦点，避免提交时的输入框聚焦与它相互抢焦点。
}

/** 清空重来，回等待态 */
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

/** 输入框随内容长高（120px 封顶后自己滚）——别让一段长主诉挤在一条缝里写 */
function autoGrow() {
  const el = inputEl.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = `${Math.min(el.scrollHeight, 120)}px`
}

function onEnter(e) {
  // 输入法组字中的回车是上屏，不是发送；229 兼容旧版 Safari 的组字事件。
  if (e.isComposing || e.keyCode === 229) return
  e.preventDefault()
  send()
}
// 当前流的终止句柄：离开页面或退出登录时中断，避免回调写已卸载的组件
let turnAbort = null
// 暂停请求发送中（防止双击暂停重复请求）
const pausing = ref(false)
// 后端若未启用 Agent 断点（或已先收尾），pause 接口返回 paused=false 时自动退回普通等待态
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

const replay = ref(null) // { session, entries, questions, justBooked }
const activeQ = ref(null)
const qRefs = ref({})

/**
 * 只读条文案：**挂号刚结束**的那次是专用句（本次挂号已结束 · 记录在左侧，随时可回看），
 * 从侧栏点开的**历史**回放仍用原句（历史记录 · 只读）——两种进入方式必须能区分，
 * 否则翻旧账会被说成"刚才那次"，患者以为刚出的结论丢了（工单 04 规则 4）。
 */
const lockText = computed(() =>
  replay.value?.justBooked ? '本次挂号已结束 · 记录在左侧，随时可回看' : '历史记录 · 只读')

const isReplay = computed(() => !!replay.value)
/** 一句话都还没说过：空状态把欢迎块、输入框、免责当成一整块居中 */
const isEmpty = computed(() => !replay.value && chat.entries.length === 0)
/** 渲染的统一来源：看历史用回放条目，否则用本次对话条目 */
const shown = computed(() => (replay.value ? replay.value.entries : chat.entries))
const marks = computed(() => replay.value?.questions || [])

/** 正在看的是哪一条：看历史就是历史的，实时对话就是本轮的（侧栏据此高亮） */
const activeSessionId = computed(() => replay.value?.session?.id || chat.sessionId || null)

/**
 * 把 RecordService 的详情转成对话区能渲染的条目——与实时 SSE 出来的形状保持一致。
 *
 * 一条会话可以出**多张**结论卡（出结论后患者继续补充、模型再出结论，工单 05 定案）：
 * 卡插回消息流的哪个位置由后端算好（CardVO.afterMessageIndex，规则只有一处 Java 实现），
 * 前端只负责"插到这条消息之后"，**不再自己推位置**——同一份事实不许两处各算一次。
 */
function toReplayEntries(d) {
  // 会话前缀防止切换两份回放时复用另一会话的组件状态。
  const prefix = `r-${d.session?.id || activeSessionId.value || 'replay'}`
  const out = (d.messages || []).map((m, i) => ({
    id: `${prefix}-${i}`,
    // 系统提示、追问和资料回答都按服务端定性展示，未知角色保留普通回复兜底。
    type: ['user', 'question', 'info', 'notice'].includes(m.role) ? m.role : 'ai',
    content: m.content,
    qNo: m.role === 'user' ? m.questionNo : undefined
  }))
  // 卡片（近期就诊速览卡 + 导诊结论卡）按锚点分组，再**从后往前**插：往后插会让后面的下标错位。
  // 同一轮若同时有就诊速览卡与结论卡，先展示查到的既往记录，再展示本次新结论。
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
    // afterMessageIndex 是回放位置，不是卡的内容，别混进 props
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

/** 将当前实时消息流原地转为只读收尾态（代挂成功后不离页、不跳动滚动条，同时补齐问题书签编号） */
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

/** 从实时消息流派生用户问题书签，供原地切只读收尾态后右侧问题导航立即可用 */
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

// 详情读取可能乱序返回。切换目标、开新或离页后，旧请求不能重新激活之前的会话。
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
      startNew() // 本标签页离开期间，会话可能在别处完成了挂号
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
    marksOpen.value = false // 每进一次回放都从收起态开始——面板别自己摊在正文上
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

/** 开一段全新咨询：撤回放、清对话态（下一条消息即新会话），光标直接落进输入框 */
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
  // 声明必须一起清：上一轮选过的部位漏进新会话，会让模型拿到一条与新主诉无关的"已知位置"。
  // 门禁也回等待态——新的一次就诊要重新声明（工单 05）
  parts.value = emptyParts()
  partStage.value = 'awaiting'
  partsSubmitted.value = false
  draft.value = ''
  nextTick(() => inputEl.value?.focus())
}

/**
 * 侧栏把一条会话收进了归档 / 取回了。归档的若正是当前正在看（回放）或正在聊的那条，
 * **把视图一起收掉**——它已经不在列表主区了，还留在对话区会让人以为归档没生效；
 * 正在聊的那条则回到"新咨询"状态（新消息不会再回到归档会话）。
 */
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

/** 触屏没有 hover：点一下把手切换面板（桌面端交给 mouseenter） */
function onGripClick() {
  if (window.matchMedia?.('(hover: none)').matches) marksOpen.value = !marksOpen.value
}

/** 面板内是否放不下：放不下才给它画上下渐隐（不溢出时渐隐会把最后一条抹淡） */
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

/** 滚轮落在面板上：面板自己没滚到头就归面板，滚到头（或本来就放得下）转给正文 */
function onMarksWheel(e) {
  const el = marksEl.value
  if (!el) return
  if (marksScroll.value) {
    const atTop = el.scrollTop <= 0 && e.deltaY < 0
    const atBottom = el.scrollTop + el.clientHeight >= el.scrollHeight - 1 && e.deltaY > 0
    if (!atTop && !atBottom) return // 面板自己滚，不拦
  }
  e.preventDefault()
  if (threadEl.value) threadEl.value.scrollTop += e.deltaY
}

/** 把某一根书签带回视野（手动算，不用 scrollIntoView——免得连带滚到别的容器） */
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

// ---------------------------------------------------------------- 一键复制（气泡与回复）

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

// ---------------------------------------------------------------- 对话

// 只有最新一张结论卡可继续挂号（一个聊天页可先后承载多个会话与多张卡）
const lastCardIndex = computed(() => {
  for (let i = shown.value.length - 1; i >= 0; i--) {
    if (shown.value[i].type === 'card') return i
  }
  return -1
})
// 结论已经出现时患者的下一步是挂号，不能继续把导诊标成当前步骤。
const hasConclusion = computed(() => lastCardIndex.value >= 0)
// 本次就诊是否已完成挂号（实时代挂或已挂号回放）：步进条三步全亮。
const isBooked = computed(() =>
  Boolean(
    replay.value?.session?.booked ||
    shown.value.some((e) => e.type === 'booking' || (e.type === 'card' && e.card?.booked))
  )
)
// 整页进度：一处常驻（顶部 .p-steps 渲染），步号与完成态来自 utils/guideStage 的纯判据。
// complete=isBooked：本轮已挂号即走完，三步全转 ✓（「去挂号」不再停在"当前步"）。
const stepOpts = computed(() => ({
  current: guideStep({ hasConclusion: hasConclusion.value, isBooked: isBooked.value }),
  complete: isBooked.value
}))
const steps = GUIDE_STEPS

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
  // 强制请求不能被同一帧的普通增量吞掉；执行前再检查用户是否刚刚往上滚过。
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

// 用户主动发送：插用户气泡 + 跑一轮导诊。
// 门禁在这里再拦一道（UI 已把等待态的发送禁用，这里兜键盘 Enter 等旁路）：
// partStage === 'awaiting' 意味着这一条会是新会话的首条输入，没声明部位就不该发出去
function send(text) {
  const content = (typeof text === 'string' ? text : draft.value).trim()
  // 游客态：闸只在**点击路径**上（工单 05）。按钮本身不禁用——灰按钮会让人以为"我哪里没填对"，
  // 真正的原因必须在他试图发送时告诉他。这里不动草稿、不跳转、不发请求。
  // 注意顺序：`partStage === 'awaiting'` 那条仍是硬拦截（等待态按钮本来就禁用，这条兜 Enter 旁路）。
  if (!content || chat.streaming || partStage.value === 'awaiting' || mute.value) return
  if (user.isGuest) {
    nudgeLogin()
    return
  }
  draft.value = ''
  nextTick(autoGrow) // 清空后缩回单行

  if (chat.activeCheckpoint) {
    if (isResumeText(content)) {
      resumeFromCheckpoint(chat.activeCheckpoint.checkpointId, content)
      return
    }
    // 患者未选继续而是补充新情况：将已有半段文字温和收尾留在对话流中，清掉旧暂停态后再开启新一轮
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

/** 从已暂停位置继续回答（可由气泡内「继续回答」按钮触发，或由输入「继续」短指令路由至此） */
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

/** 点击输入框暂停按钮：通知服务端及时停止并等待服务端返回暂停事件，超时兜底对账 */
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
      // 未命中可暂停的活跃轮次（如未启用 Agent 模式或服务端已先完成）：停止兜底中止，保持流自然结束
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

// 一轮导诊：占位 AI 气泡 → SSE 事件流（session / delta / question / info / result / notice / paused / done / error）
// turnSeq 标记「当前这一轮」：终态事件（question/result/paused/error）先于流关闭到达时，
// 收尾只认最新一轮，避免上一轮的收尾把新一轮的流式态关掉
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
  // 占位气泡的响应式引用：续跑时原地复用已有暂停气泡；普通轮新建空占位气泡。
  let bubble = reuseBubble || chat.pushEntry({ type: 'ai', content: '' })
  bubble.paused = false
  scrollToBottom(true)

  const endTurn = (announcement = '') => {
    if (seq !== turnSeq) return
    clearPauseTimer()
    pausing.value = false
    // error 后还有 done，重复收尾不能覆盖已经播报的错误、暂停或结论。
    if (announcement && !announced) {
      turnAnnouncement.value = announcement
      announced = true
    }
    chat.streaming = false
    turnStatus.value = DEFAULT_WAIT_TEXT
    scrollToBottom()
  }

  // 本轮带不带位置声明：按**前端自己的状态**决定（走了声明流程、且这份声明还没发出去过）。
  // **后端会不会采纳是后端的事**——非首轮它一律丢弃，且有日志。不拿 sessionId 猜会话状态。
  const partsToSend = !resumeCheckpointId && partStage.value === 'locked' && !partsSubmitted.value
    ? parts.value.locations
    : []
  const markPartsDelivered = () => {
    // 只有非错误收尾才锁定为「已提交」：若首轮在 session 之后因超时/模型异常走 error，
    // 后端 askRound/hasResult 均未推进，点「重新发送」仍需带着本次部位声明。
    if (partsToSend.length && !turnErrored) partsSubmitted.value = true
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
        // 会话事实由后端给（不再自己拿 sessionId 推）：
        // firstTurn = 后端把这轮当成新就诊的首条。若患者这轮**没走过声明流程**
        // （本地不是 locked），说明会话在后端已经翻页而我们还在旧形态里（比如挂号成功后
        // 会话被置 closed，下一句就是新会话），把门禁摆回等待态请患者重新声明。
        onSession: ({ sessionId, firstTurn }) => {
          chat.setSession(sessionId)
          if (firstTurn && !resumeCheckpointId && partStage.value !== 'locked') partStage.value = 'awaiting'
        },

        // agent 阶段提示（analyzing / tool / answering）：只在首字到达前展示面向患者的暖心进度，
        // 绝不暴露思维链或原始工具名。
        onStatus: (payload) => {
          if (seq === turnSeq && !pausing.value) turnStatus.value = formatAgentStatus(payload)
        },

        // 捕获 recent_visits / register_dept 工具的结构化返回：
        // - recent_visits：待本轮助手回复落定后贴在气泡下方展示速览卡；
        // - register_dept：立即同步更新消息流中对应结论卡的已代挂/可修改态，并待气泡落定后展示代挂成功卡。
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

        // 处置提示（敏感词累计触发的警告）：
        // ① 当前气泡还空着就把它收掉，免得留下一个空气泡；
        // ② 另起一泡显示提示，并把占位气泡换成新的——否则提示后面的答案仍写进同一个气泡，
        //    提示与结论就粘成一段话了（这正是后端用独立 notice 事件而不是 delta 的原因）
        onNotice: ({ content: text }) => {
          if (!bubble.content) chat.removeEntry(bubble)
          chat.pushEntry({ type: 'notice', content: text })
          bubble = chat.pushEntry({ type: 'ai', content: '' })
          scrollToBottom()
        },

        // 进入禁言：本轮不再生成助手回复，直接把输入区换成禁用态并开始倒计时。
        // 刚触发的那条患者发言已在 send() 里先行展示；随后的 done 会收走空助手占位。
        onMuted: (payload) => {
          turnMuted = true
          // 让在途的 restriction 查询失效：否则聚焦时发出的旧响应（禁言前）可能把刚触发的禁用态清掉
          ++muteSeq
          applyRestriction(payload)
          scrollToBottom()
        },

        onPaused: (payload) => {
          turnPaused = true
          turnCtl.paused = true
          clearPauseTimer()
          pausing.value = false
          if (partsToSend.length) partsSubmitted.value = true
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
          // 两条来源：① 模型已随 delta 流出追问文本——本事件只是定性标记，内容以事件为准，
          // 绝不能重复渲染；② 规则模板兜底（无 delta，占位气泡本就是空的）。
          // 两种情况下都复用当前气泡，视觉上等价于「新建一个追问气泡」。
          chat.clearCheckpoint()
          bubble.paused = false
          markPartsDelivered()
          bubble.type = 'question'
          bubble.content = full
          flushPendingTools()
          endTurn(`助手在追问：${String(full || '').slice(0, 40)}`)
        },

        // 资料回答（患者问的是知识库内容而不是描述症状）：内容同样已随 delta 流过，
        // 事件只做定性——复用当前气泡换个标签即可。它既不是追问（系统没在要信息）也不是结论
        // （没有科室推荐），必须让患者看出来，否则会把一段资料读成分诊结论。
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
          // 结论前的自然语言（若有）保留在气泡里；没有则收起占位气泡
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
              // 档案硬警报（工单 10）：只在结论轮下发；空数组 = 无冲突，卡片不渲染警示条
              alerts: data.alerts || []
            }
          })
          scrollToBottom(true)
          endTurn(`已给出导诊结论：建议就诊 ${data.dept || '所推荐科室'}`)
        },

        // error / paused 之后无需再按普通 done 覆盖收尾状态；
        // 出结论**不再**把门禁摆回等待态（工单 05）：归零门禁的唯一时机是挂号成功那一刻。
        onDone: () => {
          if (turnErrored || turnPaused) return
          // 禁止词的 notice 后直接 done，没有后续正文，收回本轮预留的空助手行。
          if (bubble.type === 'ai' && !bubble.content) chat.removeEntry(bubble)
          chat.clearCheckpoint()
          bubble.paused = false
          // 禁言轮没有进入导诊，部位声明未被后端采纳：保留未提交状态，解除后首条发言仍能带上。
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

    // 流结束后的分类收敛：
    // ① 已收到 paused 事件：静默完成，绝不误判为断连或触发挂号错误对账；
    // ② 主动点击暂停后超时或断连仍未收到 paused：拉取详情对账（恢复已落库暂停态或已提交代挂态），绝不弹 error 红框；
    // ③ 非主动暂停的意外断连 / 异常：走原有断连代挂对账 + error 重试块；
    // ④ 正常完成且含代挂：原地收敛为只读收尾态。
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
          // 后端已通过 tool_result(ok=true) 确认代挂落库，但随后断网且对账拉取失败：
          // 仍按已代挂原地收尾，绝不向患者误报「挂号失败」并诱导重发。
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
    // streamChat 内部已兜底全部异常路径，这里只兜住意外，避免未处理的 Promise 拒绝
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
    // 这一轮可能刚落库或完成代挂收尾：刷新左侧列表（新会话 / 提问数 / 挂号状态都靠它）
    rail.value?.reload()
  }
}

// 重发上一条输入：撤掉错误块再跑一轮（用户气泡已在对话流里，不重复插入）
function retry(entry) {
  if (chat.streaming) return
  const text = entry.text
  const cpId = entry.resumeCheckpointId || null
  chat.removeEntry(entry)
  if (cpId) resumeFromCheckpoint(cpId, text)
  else runTurn(text)
}

function goRegister(cardEntry) {
  // 把 Top3 的科室 id 按推荐次序一并带过去（逗号分隔）：挂号页据此把推荐科室提到列表最前，
  // 否则整份列表只能按创建时间序排，推荐科室夹在中间（患者要自己找哪条是「推荐」）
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

// 退出登录：先调后端删 Redis 登录态（登出即时失效），再清本地态，**留在 `/` 的游客态**（工单 06）。
// 退出登录的语义是"不再以这个身份操作"，不是"这个产品对我关门了"——跳到登录页再让他自己点回首页，
// 是一段没有信息量的绕路。游客态本身不用这里摆：`user.logout()` 清空 token 后 `user.isGuest` 即为 true
// （全仓唯一的游客判定），左栏用户区 / 顶栏 / 输入区闸门都跟着它变。
// 接口失败也照常清本地态：后端 `/api/auth/logout` 不在 permitAll 里，token 已失效时它必然 401，
// 而那正是最需要清干净的情况——被一个失败的网络请求卡住就等于"退不出去"。
async function onLogout() {
  turnAbort?.abort()
  try {
    await apiLogout()
  } catch (e) {
    // **这里必须吞掉**，不是偷懒：登出接口失败时用户无事可做，也不该给他一个"登出失败"的
    // 提示（那会让人以为还登录着）。但**不能连日志一起吞**——不带 catch 的话异常会冒成一条
    // 未捕获 promise rejection，控制台里看起来像个真 bug，排查时白费时间。
    console.warn('[chat] 登出接口失败，本地照常清态', e)
  } finally {
    // ① `startNew()` 而不是只调 `chat.reset()`：reset() 只清 sessionId / entries / streaming，
    //    **不碰**页面局部的 `replay` / `parts` / `partStage` / `draft`。只调 reset() 会留下
    //    「左栏已经是游客态、正文却停在一段只读回放里」的中间态；startNew() 正是这四样的归零口径
    //    （收掉回放、声明回 awaiting、输入框清空、关掉手机端左栏覆盖层）。
    // ② `clearGuestDraft()` 放在 startNew() **之后**（最后一道）：它清的是 store 里那份跨登录存活的草稿，
    //    startNew() 不碰它（`reset()` 刻意不清——草稿不是"这次会话"的一部分）；登出根本不经过对话页挂载，
    //    `consumeGuestDraft()` 那条兜不到它，所以必须显式清——不清的后果是共用设备上下一个人登录回来
    //    会看到上一位患者写的主诉。放最后，是为了让"登出后草稿一定为空"由最后一步保证：将来 startNew()
    //    若被加了任何写草稿的动作，也覆不回来。
    startNew()
    chat.clearGuestDraft()
    user.logout()
    // 不跳 `/login`（包括不"跳转后由路由守卫决定去向"）。本页就挂在 `/` 上，这一行只是兜底：
    // 万一将来从别的路由点到退出，也回到首页的游客态，而不是留在一个需要登录的页面上。
    if (router.currentRoute.value.path !== '/') router.push('/')
  }
}

// 游客的「去登录」：带上回跳地址 `/`（本页就是患者首页）。去重与落点判定在 Login.vue，
// 这里只负责给出"回到哪"。
//
// 走之前把草稿存进 store（工单 05）：跳登录那一刻本页卸载，`draft` / `parts` / `partStage`
// 都是局部状态，三样全没了——**而这是我们要求他去登录的，不是他改了主意**。
// 只有游客态才存：已登录用户点这里本来就不会发生（那句提示只在游客态渲染）。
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
  // 两样"交回本页"的内存态，取走即清，互不覆盖：
  //   ① 挂号成功那一刻把"刚结束的这条会话"交代给了 store——这里按只读回放打开它。
  //      只读态是内存态：刷新页面回到普通空状态，那确实是新的一次就诊；刚才那段在左侧记录里仍可回放。
  //   ② 游客从"去登录"回来：把文字与部位声明还原到本页状态（工单 05）。
  //      两者不会同时有值（一个来自挂号、一个来自游客去登录），谁先取都行；先取回放，
  //      因为回放态下输入区整块不渲染，草稿留着也不会被它顶掉。
  const pending = chat.consumeReplay()
  if (!user.isGuest) {
    if (pending) openSession(pending.sessionId, 'booked')
    else {
      const active = chat.rememberedSession()
      if (active) openSession(active, 'restore')
    }
  }

  // 草稿还原：`parts` 是 `{ locations, sentence, feelings }`，而 store 只存 locations——
  // `sentence` 只用于"选完部位那一次把句子拼进输入框"，已经拼进 draft 了，不必还原；
  // `feelings` 只在重开人体图时回显，登录往返这一趟丢了不影响门禁（门禁只看 `partStage`）
  // 与请求体（只看 locations）。
  const saved = chat.consumeGuestDraft()
  if (saved) {
    draft.value = saved.draft
    parts.value = { locations: saved.parts, sentence: '', feelings: [], duration: '' }
    partStage.value = saved.partStage
    nextTick(autoGrow)
  }

  // 页面加载与窗口重新聚焦都回查发言限制：管理员解除禁言、另一标签页触发禁言都能同步过来。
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
   对话页 —— 方向 04「导诊伙伴」
   规范：.claude/rules/前端设计方案-患者端.md §3 / §4.1

   本页只写「本页私有部件」与「页面布局」。共享部件（气泡 / 推荐卡 / 步进条 /
   输入区 / 浮层 / 标签 / 按钮 / 复制按钮…）一律吃 patient.css 的定义，**同名类
   不在这里重复实现**——两份定义里页面那份会静默覆盖全局，改一处漏一处（2026-10-07 收掉）。

   左栏 / 空状态 / 推荐卡 / 健康档案各自是组件（`components/patient/`），样式随组件走。
   ============================================================ */

.p-chat { height: 100vh; height: 100dvh; background: var(--bg); }

/* ---------- 两栏：会话目录 + 对话舞台 ---------- */
.p-chat__body { position: relative; display: flex; height: 100%; }
.p-chat__stage {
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
  padding-bottom: 20px;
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
  background: var(--surface);
  color: var(--leaf-deep);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  box-shadow: var(--sh-raised);
  z-index: 2;
}

/* 流式等待：首字到达前的轻提示（随 agent status 阶段更新），随 delta 填充自动消失 */
.p-ai__wait {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-family: var(--sans);
  font-size: 12px;
  letter-spacing: .06em;
  color: var(--ink-2);
}
.p-ai__dot {
  flex: none;
  width: 6px;
  height: 6px;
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

/* 滚动条：颜色与未滑动隐藏规则统一继承 patient.css；这里只保留 12px 定宽，
   让问题导航的把手能**精确**停在滚动条左边（3px 透明边框使中间圆角滑块保持 6px）。 */
.p-chat__thread::-webkit-scrollbar,
.p-chat__main::-webkit-scrollbar { width: 12px; }
.p-chat__thread::-webkit-scrollbar-thumb,
.p-chat__main::-webkit-scrollbar-thumb {
  border: 3px solid transparent;
}

/* 空状态：导诊卡与输入区当一整块，在顶栏以下的空白里垂直居中。
   用上下 auto 外边距而不是 justify-content——空间不够时它退化成 0，不会把顶部裁掉；
   顶部铺一层极淡青绿柔光，且输入区与导诊工作台同宽居中（800px），消除左右不齐。 */
.p-chat__main.is-empty {
  overflow-y: auto;
  background: var(--stage-aura), var(--stage);
}
.p-chat__main.is-empty .p-chat__thread {
  flex: 0 1 auto;
  margin-top: auto;
  padding-bottom: 0;
}
/* 空状态下输入区不在纸的底边（下方还有居中留白），别在那儿画一条假纸边 */
.p-chat__main.is-empty .p-composer {
  border-top: none;
  background: none;
  padding-top: 16px;
  margin-bottom: auto;
}
.p-chat__main.is-empty .p-composer__box,
.p-chat__main.is-empty .p-composer__await {
  width: 100%;
  max-width: 800px;
  margin: 0 auto;
}

/* ---------- 回放时的只读条（替代输入区） ---------- */
.p-chat__lock {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  background: var(--stage);
  border-top: 1px solid var(--line);
}
.p-chat__locktxt {
  font-family: var(--sans);
  font-size: 12px;
  letter-spacing: .08em;
  color: var(--ink-3);
}
.p-chat__lockbtn {
  flex: none;
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 0 16px;
  border: 0;
  border-radius: var(--r-sm);
  background: var(--leaf);
  color: var(--on-accent);
  cursor: pointer;
  font-family: var(--sans);
  font-size: 12.5px;
  letter-spacing: .08em;
  transition: background .18s ease;
}
.p-chat__lockbtn:hover { background: var(--leaf-deep); }

/* 用户气泡那一列（右对齐，复制按钮挂在下面）——`.p-user` 本身是共享件 */
.p-q__col {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  max-width: 64%;
}
.p-q__col .p-user { max-width: 100%; }
/* 复制按钮在气泡这一列 hover 才浮现（共享件里 `.p-act__btn` 是常隐的）。
   **这两条不能少**——少了它，追问 / 资料 / AI 回复三处的复制按钮在桌面端永远不出现。 */
.p-q:hover .p-act__btn,
.p-ai:hover .p-act__btn { opacity: 1; }
/* 书签跳到的那一问：左侧一条主色短竖线 */
.p-q { position: relative; display: flex; justify-content: flex-end; }
.p-q.is-active::before {
  content: '';
  position: absolute;
  left: -8px;
  top: 2px;
  bottom: 2px;
  width: 2px;
  background: var(--leaf);
}

/* ---------- 右缘：问题导航（悬浮面板） ----------
   absolute 而不是列：面板不占布局位，进出回放时正文那一列一动不动。
   收起时右缘只留一根细把手，鼠标挨到就展开 */
.p-chat__marks {
  position: absolute;
  /* 让开最右那条 12px 滚动条：把手停在它左边，两条竖线各归各位、互不打架 */
  right: 12px;
  top: 0;
  bottom: 0;
  width: 22px;
  z-index: 6;
  display: flex;
  align-items: center;
  justify-content: center;
}
/* 把手：收起态唯一看得见的东西。热区是整条右缘（够大够好按），视觉只有中间那 2px */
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
  width: 2px;
  height: 46px;
  background: var(--leaf-line);
  transition: background .18s ease, height .18s ease;
}
.p-chat__marks:hover .p-chat__marksgrip::before { background: var(--leaf); height: 62px; }
.p-chat__marks.is-open .p-chat__marksgrip::before { background: var(--leaf); }

.p-chat__markspanel {
  position: absolute;
  right: 100%; /* 贴在把手左侧 */
  top: 50%;
  width: 220px;
  max-height: min(56vh, 318px);
  display: flex;
  flex-direction: column;
  background: var(--surface);
  border: 1px solid var(--line-2);
  border-radius: var(--r-md);
  /* 这一块是**浮在纸上**的——没有阴影就和正文糊在一起 */
  box-shadow: var(--sh-overlay);
  /* 收起态：往右挪一点 + 透明，不接收鼠标 */
  transform: translate(12px, -50%);
  opacity: 0;
  pointer-events: none;
  transition: opacity .18s ease, transform .18s ease;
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
  padding: 12px;
  border-bottom: 1px solid var(--line);
}
.p-chat__marksno {
  font-family: var(--sans);
  font-size: 12px;
  letter-spacing: .06em;
  color: var(--ink-3);
}
/* 放不下就在面板里自己滚；滚动条不画（220px 的一条卡片，画上滚动条更乱） */
.p-chat__markset {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-width: none;
  padding: 4px 0;
}
.p-chat__markset::-webkit-scrollbar { display: none; }
/* 溢出时上下渐隐——被截掉的那条不该看起来像正常的一条。
   渐隐用的是**遮罩模板色**（任意不透明色都行），借 `--surface` 当"不透明"，
   免得这里再散写一个 `#000` */
.p-chat__markset.is-scroll {
  -webkit-mask-image: linear-gradient(to bottom, transparent 0, var(--surface) 10px, var(--surface) calc(100% - 10px), transparent 100%);
  mask-image: linear-gradient(to bottom, transparent 0, var(--surface) 10px, var(--surface) calc(100% - 10px), transparent 100%);
}
/* 一行 = 一个问题的正文首句 + 右缘一根横杠（当前那根长而粗） */
.p-mark {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px;
  border: none;
  background: none;
  cursor: pointer;
  text-align: left;
  transition: background .18s ease;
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
  width: 13px;
  height: 2px;
  background: var(--ink-3);
  transition: width .18s ease, height .18s ease, background .18s ease;
}
.p-mark.on .p-mark__x { color: var(--leaf-deep); }
.p-mark.on .p-mark__bar {
  width: 20px;
  height: 4px;
  background: var(--leaf);
}

/* ---------- 桌面 ≥768px：DS 式布局——侧栏贴窗口最左，对话内容在中央收 1000px ----------
   两栏靠底色差分开（--rail vs --stage），中间一条线都不画 */
@media (min-width: 768px) {
  .p-chat__body { max-width: none; margin: 0; border: none; }
  /* 整条顶栏在桌面端移除：标题、用户区都归左侧栏，对话区顶上不再有一条横线 */
  .p-chat .p-chat__topbar { display: none; }
  /* 滚动容器是**整幅宽**的：滚动条因此落在窗口最右缘，而不是缩在"对话框"里。
     内容改由内边距收成 1000px 居中——内边距不会带着滚动条一起走 */
  .p-chat__main { width: 100%; max-width: none; margin: 0; }
  /* .p-chat__main 的**每一个**直接子元素都要在这里列全——容器全宽之后，
     漏掉一个（比如只读条）它就会自己铺满整幅宽，跟旁边的区块错位 */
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
    /* 宽屏收到 1000px 居中，窄屏退化成 32px 内边距 */
    padding-left: max(32px, calc((100% - 1000px) / 2));
    padding-right: max(32px, calc((100% - 1000px) / 2));
  }
  .p-chat__menubtn { display: none; }
}

/* ---------- 手机 <768px：对话区全宽（会话目录的覆盖层形态在 SideRail 里）---------- */
@media (max-width: 767px) {
  /* 触屏没有 hover，右缘那条得够宽才点得中；面板也收窄一点，别盖掉半屏正文。
     手机滚动条是悬浮式不占位，把手可以更贴边 */
  .p-chat__marks { width: 34px; right: 4px; }
  .p-chat__markspanel { width: 186px; }
  .p-chat__menubtn {
    flex: none;
    margin-right: 8px;
    min-height: 44px; /* 触控目标 ≥ 44px */
    border: 1px solid var(--line);
    border-radius: var(--r-xs);
    background: none;
    padding: 0 12px;
    cursor: pointer;
    font-family: var(--sans);
    font-size: 12px;
    letter-spacing: .08em;
    color: var(--ink-2);
    transition: border-color .18s ease, color .18s ease;
  }
  .p-chat__menubtn:hover { border-color: var(--leaf); color: var(--leaf-deep); }
  .p-chat .p-topbar__title { flex: 1; }
}
</style>
