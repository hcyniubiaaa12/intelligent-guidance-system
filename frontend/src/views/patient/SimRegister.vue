<template>
  <div class="patient-root p-reg">
    <!-- 顶栏：病历抬头式 + 返回对话出口（未挂号时患者可回进行中的会话继续补充） -->
    <header class="p-topbar">
      <div class="p-reg__headleft">
        <button type="button" class="p-reg__back" @click="backToChat">← 返回对话</button>
        <div class="p-topbar__title">{{ mode === 'modify' ? '修改科室' : '挂号' }}</div>
      </div>
      <div class="p-topbar__sub">{{ topbarSub }}</div>
    </header>

    <main class="p-reg__body">
      <!-- 锁定成功态（自挂完成 / 代挂已改科锁定 / 已锁记录只读回显） -->
      <section v-if="done" class="p-card p-reg__done">
        <div class="p-eyebrow">{{ justModified ? '修改科室成功' : '挂号成功' }}</div>
        <div class="p-card__dept">{{ booked.deptName }}</div>
        <p class="p-card__note">
          {{ doneNote }}
        </p>
        <div class="p-card__foot">
          <span class="p-eyebrow">就诊信息</span>
          <p class="p-cite"><span class="p-cite__no">科室</span>　{{ booked.deptName }}</p>
          <p v-if="booked.location" class="p-cite"><span class="p-cite__no">位置</span>　{{ booked.location }}</p>
          <p v-if="bookedSourceLabel" class="p-cite"><span class="p-cite__no">方式</span>　{{ bookedSourceLabel }}</p>
          <p class="p-cite"><span class="p-cite__no">状态</span>　已登记就诊 · 已锁定</p>
        </div>
        <div class="p-reg__actions">
          <button
            v-if="booked.sessionId"
            type="button"
            class="p-btn p-reg__gap"
            @click="openSessionReplay"
          >
            查看本次就诊记录
          </button>
          <button type="button" class="p-btn p-btn--ghost p-reg__gap" @click="startNewChat">
            开始新的咨询
          </button>
        </div>
      </section>

      <!-- 首次挂号态 / 代挂改科态 -->
      <template v-else>
        <!-- 缺少导诊记录（直接访问本页）／加载或提交失败：说清原因与下一步 -->
        <div v-if="!recordId" class="p-error p-reg__tip">
          缺少导诊记录，请先在对话页完成一次导诊再来挂号。
          <button type="button" class="p-error__retry" @click="backToChat">返回对话页</button>
        </div>
        <!-- 失败提示必须给出下一步：列表加载失败可重试，提交失败（已锁定/科室停用/网络）回对话页 -->
        <div v-else-if="error" class="p-error p-reg__tip">
          {{ error.message }}
          <button v-if="error.action === 'reload'" type="button" class="p-error__retry" @click="loadDepts">
            重新加载
          </button>
          <button v-else type="button" class="p-error__retry" @click="backToChat">返回对话页</button>
        </div>

        <!-- 代挂改科引导横幅：说明当前已代挂科室与「仅限修改 1 次」规则 -->
        <section v-if="mode === 'modify'" class="p-reg__banner" aria-live="polite">
          <div class="p-reg__btitle">修改科室（代挂仅限修改 1 次）</div>
          <p class="p-reg__bdesc">
            当前已代挂「{{ currentBooked.deptName }}」<template v-if="currentBooked.location">（{{ currentBooked.location }}）</template>。请选择其他启用科室提交；修改后将永久锁定，不可再次更改。
          </p>
        </section>

        <div class="p-eyebrow p-reg__eb">
          {{ orderedDepts.length ? sectionEyebrow : '科室列表 · 全部启用' }}
        </div>

        <p v-if="loading" class="p-empty">正在加载科室…</p>
        <p v-else-if="!depts.length" class="p-empty">暂无可挂号科室，请稍后重试</p>
        <div v-else class="p-deptlist">
          <button
            v-for="d in orderedDepts"
            :key="d.id"
            type="button"
            class="p-dept"
            :class="{
              'p-dept--rec': d.id === recMeta.recDeptId,
              'p-dept--cur': mode === 'modify' && d.id === currentBooked.deptId,
              'p-dept--on': d.id === selected?.id
            }"
            @click="pick(d)"
          >
            <span class="p-dept__c" aria-hidden="true"></span>
            <span class="p-dept__info">
              <span class="p-dept__name">{{ d.name }}</span>
              <span v-if="d.location" class="p-cite p-dept__loc">{{ d.location }}</span>
              <span v-if="d.intro" class="p-dept__intro">{{ d.intro }}</span>
            </span>
            <span class="p-reg__badges">
              <span
                v-if="mode === 'modify' && d.id === currentBooked.deptId"
                class="p-dept__hint p-reg__badge--cur"
              >
                当前已挂
              </span>
              <span v-if="d.id === recMeta.recDeptId" class="p-dept__hint">推荐</span>
              <span v-else-if="recRank(d.id)" class="p-dept__hint p-dept__hint--alt">
                备选 {{ recRank(d.id) }}
              </span>
            </span>
          </button>
        </div>

        <button
          type="button"
          class="p-btn p-reg__gap"
          :disabled="submitState.disabled"
          :aria-describedby="submitState.hint ? 'p-reg-submit-hint' : undefined"
          @click="submit"
        >
          {{ submitState.label }}
        </button>
        <p v-if="submitState.hint" id="p-reg-submit-hint" class="p-reg__hint" role="status">
          {{ submitState.hint }}
        </p>
      </template>
    </main>

    <!-- 步进流程条：未完成时第 2 步高亮当前态，锁定成功态三步全部完成 -->
    <nav class="p-steps">
      <span class="p-steps__item p-steps__item--done"><span class="p-steps__no">✓</span>导诊结论</span>
      <span class="p-steps__link" />
      <span
        class="p-steps__item"
        :class="done ? 'p-steps__item--done' : 'p-steps__item--now'"
        :aria-current="!done ? 'step' : undefined"
      >
        <span class="p-steps__no">{{ done ? '✓' : '2' }}</span>{{ mode === 'modify' ? '修改科室' : '挂号' }}
      </span>
      <span class="p-steps__link" />
      <span
        class="p-steps__item"
        :class="{ 'p-steps__item--done': done }"
        :aria-current="done ? 'step' : undefined"
      >
        <span class="p-steps__no">{{ done ? '✓' : '3' }}</span>确认完成
      </span>
    </nav>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { listDepts, confirmRegister, modifyRegister, getRegisterStatus } from '../../api/chat'
import { useChatStore } from '../../stores/chat'
import { track } from '../../utils/track'
import {
  resolveRegisterMode,
  resolveRecMeta,
  resolveInitialSelectedDept,
  getRegisterSubmitState,
  registerSourceLabel
} from '../../utils/registerState'
import '../../styles/patient.css'

const route = useRoute()
const router = useRouter()
const chat = useChatStore()

// recordId 是挂号与改科的唯一凭证：由对话页结论卡 / 代挂成功卡 / 历史回放跳转时带上
const recordId = typeof route.query.recordId === 'string' ? route.query.recordId.trim() : ''

const statusData = ref(null)
const mode = ref('create') // 'create' | 'modify' | 'locked'
const depts = ref([])
const selected = ref(null)
const loading = ref(false)
const submitting = ref(false)
const booked = ref(null)
const done = ref(false)
const justModified = ref(false)
const error = ref(null) // { message, action: 'reload' | '' }

// 推荐元数据：优先路由参数，缺失时回落 register-status 的 recDeptId / recTop3 快照
const recMeta = computed(() => resolveRecMeta(route.query, statusData.value))

// 代挂改科态下的当前已挂科室信息
const currentBooked = computed(() => ({
  deptId: statusData.value?.actualDeptId || '',
  deptName: statusData.value?.actualDept || '',
  location: statusData.value?.actualDeptLocation || ''
}))

const topbarSub = computed(() => {
  if (done.value) return '就诊科室 · 已锁定'
  if (mode.value === 'modify') return '修改科室 · 仅限 1 次'
  return '就诊科室 · 选定'
})

const bookedSourceLabel = computed(() => registerSourceLabel(booked.value?.registerSource))

const doneNote = computed(() => {
  if (justModified.value || booked.value?.registerSource === 'agent_modified') {
    return '已为您更新就诊科室并锁定，后续不可再修改。请携此信息前往门诊导医台取号。'
  }
  return '已为您登记就诊科室。请携此信息前往门诊导医台取号。'
})

const submitState = computed(() =>
  getRegisterSubmitState({
    mode: mode.value,
    recordId,
    selectedDeptId: selected.value?.id || '',
    actualDeptId: currentBooked.value.deptId,
    submitting: submitting.value
  })
)

/** 某科室是 Top3 的第几位（0 = 不在 Top3 里，即非推荐科室；1 = top1 走「推荐」不显示数字） */
function recRank(deptId) {
  const i = recMeta.value.recOrder.indexOf(deptId)
  return i > 0 ? i + 1 : 0
}

/** 推荐科室按推荐次序提到最前，其余保持后端原序 */
const orderedDepts = computed(() => {
  const order = recMeta.value.recOrder
  const rank = (d) => {
    const i = order.indexOf(d.id)
    return i === -1 ? order.length : i
  }
  // 稳定排序：同 rank（都是非推荐科室）保持后端返回的先后
  return depts.value
    .map((d, i) => ({ d, i }))
    .sort((a, b) => rank(a.d) - rank(b.d) || a.i - b.i)
    .map((x) => x.d)
})

// 列表顶部小标题：有推荐科室时说明「推荐在前、其余在后」，否则沿用原来的「全部启用」
const sectionEyebrow = computed(() =>
  recMeta.value.recOrder.length ? '系统推荐在前 · 其余科室在下' : '科室列表 · 全部启用'
)

// sim_register 触点：同一次访问里每个科室只上报一次，反复切换不刷量
const trackedDeptIds = new Set()

async function loadDepts() {
  loading.value = true
  error.value = null
  try {
    depts.value = await listDepts()
    selected.value = resolveInitialSelectedDept(depts.value, {
      mode: mode.value,
      recDeptId: recMeta.value.recDeptId,
      actualDeptId: currentBooked.value.deptId
    })
  } catch (e) {
    depts.value = []
    selected.value = null
    error.value = { message: e.message || '科室列表加载失败，请重新加载', action: 'reload' }
  } finally {
    loading.value = false
  }
}

function pick(dept) {
  selected.value = dept
  if (mode.value === 'create' && recordId && !trackedDeptIds.has(dept.id)) {
    trackedDeptIds.add(dept.id)
    track('sim_register', { recordId, deptId: dept.id })
  }
}

async function submit() {
  if (submitState.value.disabled || !selected.value) return
  submitting.value = true
  error.value = null
  try {
    if (mode.value === 'modify') {
      // 代挂单次改科：CAS 更新并永久锁定为 agent_modified，原地切入只读锁定成功态
      const res = await modifyRegister({ recordId, deptId: selected.value.id })
      booked.value = res
      mode.value = 'locked'
      justModified.value = true
      done.value = true
      return
    }
    // 首次手动挂号：写 actual_dept / register_source=manual / 命中标记 / 会话置 closed
    booked.value = await confirmRegister({ recordId, deptId: selected.value.id })
    mode.value = 'locked'
    done.value = true
    closeConversation()
  } catch (e) {
    error.value = {
      message: e.message || (mode.value === 'modify' ? '修改科室失败，请稍后重试' : '挂号失败，请稍后重试'),
      action: ''
    }
  } finally {
    submitting.value = false
  }
}

/**
 * 首次挂号成功 = 这次就诊收尾（2026-10-14 工单 04 定案）。
 * 先取走 sessionId 再 reset，随后请求打开刚结束会话的只读回放。
 */
function closeConversation() {
  const endedSessionId = booked.value?.sessionId
  chat.reset()
  if (endedSessionId) {
    chat.requestReplay(endedSessionId)
  }
  router.push('/')
}

function openSessionReplay() {
  const targetSessionId = booked.value?.sessionId
  chat.reset()
  if (targetSessionId) {
    chat.requestReplay(targetSessionId)
  }
  router.push('/')
}

function startNewChat() {
  chat.reset()
  router.push('/')
}

function backToChat() {
  router.push('/')
}

/**
 * 加载：先按 recordId 查一次挂号状态，区分三态：
 * - create：未挂号，加载科室列表走首次确认
 * - modify：代挂且可改（register_source=agent），加载科室列表进入「修改科室（仅限 1 次）」态
 * - locked：自挂或已改科锁定，直接渲染只读成功态（不提供修改或确认按钮）
 */
async function loadStatus() {
  if (!recordId) return 'create'
  try {
    const status = await getRegisterStatus(recordId)
    statusData.value = status
    const nextMode = resolveRegisterMode(status)
    mode.value = nextMode
    if (nextMode === 'locked') {
      booked.value = {
        sessionId: status.sessionId || '',
        deptId: status.actualDeptId || '',
        deptName: status.actualDept || '',
        location: status.actualDeptLocation || '',
        registerSource: status.registerSource || null,
        modifiable: false
      }
      done.value = true
    }
    return nextMode
  } catch (e) {
    console.warn('[register] 挂号状态查询失败，按未挂号走选科室流程', e)
    mode.value = 'create'
    return 'create'
  }
}

onMounted(async () => {
  const nextMode = await loadStatus()
  if (nextMode === 'locked') return
  loadDepts()
})
</script>

<style scoped>
/* 挂号页 —— 方向 04「导诊伙伴」
   除了「这一页怎么摆」，一律吃共享件 patient.css：科室列表 `.p-dept*`、卡片 `.p-card*`、
   按钮 `.p-btn*`、步进条 `.p-steps*`、提示 `.p-error*` 都在那里——本页不再各写一份。 */

.p-reg {
  display: flex;
  flex-direction: column;
  height: 100vh;
  height: 100dvh; /* 与对话页一样，底部流程条避让动态地址栏 */
  background: var(--bg);
}
.p-reg__body {
  flex: 1;
  overflow-y: auto;
  /* 桌面端由本页媒体查询收成 1000px 居中并把左右内边距放宽到 32px */
  padding: 20px 16px;
}
.p-reg__headleft {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.p-reg__back {
  flex: none;
  display: inline-flex;
  align-items: center;
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-xs);
  background: none;
  font-family: var(--sans);
  font-size: 12px;
  letter-spacing: .06em;
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .18s ease, color .18s ease;
}
.p-reg__back:hover {
  border-color: var(--leaf);
  color: var(--leaf-deep);
}
/* 代挂改科说明横幅：主色浅底 + 3px 玉绿左竖线，与错误提示区分 */
.p-reg__banner {
  margin-bottom: 16px;
  padding: 12px 16px;
  background: var(--leaf-soft);
  border: 1px solid var(--leaf-line);
  border-left: 3px solid var(--leaf);
  border-radius: var(--r-sm);
}
.p-reg__btitle {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--leaf-deep);
}
.p-reg__bdesc {
  margin: 4px 0 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ink-2);
}
/* 右侧标签组：同一科室可能同时是「当前已挂」与「推荐/备选」，横向排开靠右 */
.p-reg__badges {
  flex: none;
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.p-reg__badges .p-dept__hint {
  margin-left: 0;
}
.p-reg__badge--cur {
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}
/* 改科态同科禁用提示：紧贴主按钮下方，说清为何不可提交 */
.p-reg__hint {
  margin: 8px 0 0;
  text-align: center;
  font-size: 12px;
  color: var(--ink-2);
}
/* 成功态：卡里科室名紧跟 eyebrow，别留一道缝 */
.p-reg__done .p-card__dept { margin-top: 4px; }
/* 锁定成功态操作区 */
.p-reg__actions {
  display: flex;
  flex-direction: column;
}
/* 页面内提示：与科室列表保持间距，不挤在一起 */
.p-reg__tip { margin-bottom: 12px; }
/* 区块小标题 */
.p-reg__eb { margin-bottom: 12px; }
/* 卡与主按钮之间的间距 */
.p-reg__gap { margin-top: 16px; }

@media (min-width: 768px) {
  .p-reg > .p-topbar,
  .p-reg__body,
  .p-reg > .p-steps {
    width: 100%;
    max-width: 1000px;
    margin-left: auto;
    margin-right: auto;
    border-left: 1px solid var(--line);
    border-right: 1px solid var(--line);
    padding-left: 32px;
    padding-right: 32px;
  }
}
</style>
