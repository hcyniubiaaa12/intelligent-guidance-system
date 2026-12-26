<template>
  <div class="patient-root p-reg">
    <!-- 顶栏：悬浮抬头 + 返回对话 -->
    <header class="p-topbar p-reg__topbar">
      <div class="p-reg__headleft">
        <button type="button" class="p-reg__back" @click="backToChat">← 返回对话</button>
        <div class="p-topbar__title">{{ mode === 'modify' ? '修改科室' : '挂号' }}</div>
      </div>
      <div class="p-topbar__sub">{{ topbarSub }}</div>
    </header>

    <main class="p-reg__body">
      <!-- 锁定成功态：清晰挂号凭条 -->
      <section v-if="done" class="p-card p-reg__done">
        <div class="p-reg__passhead">
          <span class="p-reg__passbadge">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M20 6 9 17l-5-5" />
            </svg>
            {{ justModified ? '修改科室成功' : '挂号成功' }}
          </span>
          <button type="button" class="p-reg__passcopy" @click="copyPass">
            {{ passCopied ? '已复制凭条 ✓' : '复制挂号凭条' }}
          </button>
        </div>

        <div class="p-card__dept">{{ booked.deptName }}</div>
        <p class="p-card__note">{{ doneNote }}</p>

        <div class="p-reg__passgrid">
          <div class="p-reg__passcell">
            <span class="p-reg__passk">就诊科室</span>
            <strong class="p-reg__passv">{{ booked.deptName }}</strong>
          </div>
          <div v-if="booked.location" class="p-reg__passcell">
            <span class="p-reg__passk">门诊位置</span>
            <strong class="p-reg__passv">{{ booked.location }}</strong>
          </div>
          <div v-if="bookedSourceLabel" class="p-reg__passcell">
            <span class="p-reg__passk">挂号方式</span>
            <strong class="p-reg__passv">{{ bookedSourceLabel }}</strong>
          </div>
          <div class="p-reg__passcell">
            <span class="p-reg__passk">登记状态</span>
            <strong class="p-reg__passv is-ok">已登记就诊 · 已锁定</strong>
          </div>
        </div>

        <div class="p-reg__actions">
          <button
            v-if="booked.sessionId"
            type="button"
            class="p-btn p-reg__actbtn"
            @click="openSessionReplay"
          >
            查看本次就诊记录
          </button>
          <button type="button" class="p-btn p-btn--ghost p-reg__actbtn" @click="startNewChat">
            开始新的咨询
          </button>
        </div>
      </section>

      <!-- 首次挂号态 / 代挂改科态 -->
      <template v-else>
        <div v-if="!recordId" class="p-error p-reg__tip">
          缺少导诊记录，请先在对话页完成一次导诊再来挂号。
          <button type="button" class="p-error__retry" @click="backToChat">返回对话页</button>
        </div>

        <div v-else-if="error" class="p-error p-reg__tip">
          {{ error.message }}
          <button v-if="error.action === 'reload'" type="button" class="p-error__retry" @click="loadDepts">
            重新加载
          </button>
          <button v-else type="button" class="p-error__retry" @click="backToChat">返回对话页</button>
        </div>

        <section v-if="mode === 'modify'" class="p-reg__banner" aria-live="polite">
          <div class="p-reg__btitle">修改科室（代挂仅限修改 1 次）</div>
          <p class="p-reg__bdesc">
            当前已代挂「{{ currentBooked.deptName }}」<template v-if="currentBooked.location">（{{ currentBooked.location }}）</template>。请选择其他启用科室提交；修改后将永久锁定，不可再次更改。
          </p>
        </section>

        <p v-else-if="!loading && recommendedDepts.length" class="p-reg__guide">
          已根据导诊结论为您预选推荐科室，确认无误可直接点击底部「确认挂号」。
        </p>

        <p v-if="loading" class="p-empty">正在加载科室…</p>
        <p v-else-if="!depts.length" class="p-empty">暂无可挂号科室，请稍后重试</p>

        <template v-else>
          <!-- 推荐科室（主区单列清晰呈现） -->
          <section v-if="recommendedDepts.length" class="p-reg__section">
            <div class="p-eyebrow p-reg__eb">为您推荐的科室</div>
            <div class="p-deptlist">
              <button
                v-for="d in recommendedDepts"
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
                  <span v-if="d.location" class="p-dept__loc">{{ d.location }}</span>
                  <span v-if="d.intro" class="p-dept__intro">{{ d.intro }}</span>
                </span>
                <span class="p-reg__badges">
                  <span
                    v-if="mode === 'modify' && d.id === currentBooked.deptId"
                    class="p-dept__hint p-reg__badge--cur"
                  >当前已挂</span>
                  <span v-if="d.id === recMeta.recDeptId" class="p-dept__hint">推荐</span>
                  <span v-else-if="recRank(d.id)" class="p-dept__hint p-dept__hint--alt">
                    备选 {{ recRank(d.id) }}
                  </span>
                </span>
              </button>
            </div>
          </section>

          <!-- 其他门诊科室：有推荐时默认折叠，点击按需展开，减少视觉压迫 -->
          <section v-if="otherDepts.length" class="p-reg__section">
            <button
              v-if="recommendedDepts.length"
              type="button"
              class="p-reg__morebtn"
              :aria-expanded="showOtherList"
              @click="otherExpanded = !otherExpanded"
            >
              <span>{{ showOtherList ? '收起其他门诊科室' : `改选其他门诊科室（共 ${otherDepts.length} 个）` }}</span>
              <span aria-hidden="true">{{ showOtherList ? '▴' : '▾' }}</span>
            </button>
            <div v-else class="p-eyebrow p-reg__eb">全部启用科室</div>

            <div v-if="showOtherList" class="p-reg__otherwrap">
              <div v-if="otherDepts.length > 5" class="p-reg__searchbar">
                <svg class="p-reg__searchic" width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
                  <circle cx="7.2" cy="7.2" r="4.8" stroke="currentColor" stroke-width="1.5" />
                  <path d="m11 11 3.2 3.2" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
                </svg>
                <input
                  v-model="keyword"
                  type="text"
                  class="p-reg__searchin"
                  placeholder="搜索科室名称或位置…"
                  aria-label="搜索其他科室"
                />
                <button
                  v-if="keyword"
                  type="button"
                  class="p-reg__searchclr"
                  aria-label="清空搜索"
                  @click="keyword = ''"
                >×</button>
              </div>

              <div v-if="!filteredOtherDepts.length" class="p-reg__nohit">
                <span>未找到与「{{ keyword }}」匹配的科室</span>
                <button type="button" class="p-btn-outline" @click="keyword = ''">清空搜索</button>
              </div>

              <div v-else class="p-deptlist">
                <button
                  v-for="d in filteredOtherDepts"
                  :key="d.id"
                  type="button"
                  class="p-dept"
                  :class="{
                    'p-dept--cur': mode === 'modify' && d.id === currentBooked.deptId,
                    'p-dept--on': d.id === selected?.id
                  }"
                  @click="pick(d)"
                >
                  <span class="p-dept__c" aria-hidden="true"></span>
                  <span class="p-dept__info">
                    <span class="p-dept__name">{{ d.name }}</span>
                    <span v-if="d.location" class="p-dept__loc">{{ d.location }}</span>
                    <span v-if="d.intro" class="p-dept__intro">{{ d.intro }}</span>
                  </span>
                  <span v-if="mode === 'modify' && d.id === currentBooked.deptId" class="p-reg__badges">
                    <span class="p-dept__hint p-reg__badge--cur">当前已挂</span>
                  </span>
                </button>
              </div>
            </div>
          </section>
        </template>
      </template>
    </main>

    <!-- 吸底确认条 -->
    <div v-if="!done && !loading && depts.length" class="p-reg__dock">
      <div class="p-reg__dockinfo">
        <template v-if="selected">
          <div class="p-reg__dockmain">
            <span class="p-reg__dockk">已选科室</span>
            <strong class="p-reg__dockv">{{ selected.name }}</strong>
            <span v-if="selected.location" class="p-reg__dockloc">{{ selected.location }}</span>
          </div>
          <p v-if="submitState.hint" id="p-reg-submit-hint" class="p-reg__hint" role="status">
            {{ submitState.hint }}
          </p>
        </template>
        <span v-else class="p-reg__dockempty">请先点击上方卡片选择一个科室</span>
      </div>
      <button
        type="button"
        class="p-btn p-reg__dockbtn"
        :disabled="submitState.disabled"
        :aria-describedby="submitState.hint ? 'p-reg-submit-hint' : undefined"
        @click="submit"
      >
        {{ submitState.label }}
      </button>
    </div>

    <!-- 就诊进度步进条 -->
    <nav class="p-steps p-steps--bottom p-reg__steps" aria-label="就诊进度">
      <template v-for="(s, i) in steps" :key="s.n">
        <span
          v-if="i"
          class="p-steps__link"
          :class="{ 'p-steps__link--done': stepState(s.n - 1, stepOpts) === 'done' }"
          aria-hidden="true"
        />
        <span
          class="p-steps__item"
          :class="{ 'p-steps__item--now': stepState(s.n, stepOpts) === 'now', 'p-steps__item--done': stepState(s.n, stepOpts) === 'done' }"
          :aria-current="stepState(s.n, stepOpts) === 'now' ? 'step' : undefined"
        ><span class="p-steps__no">{{ stepState(s.n, stepOpts) === 'done' ? '✓' : s.n }}</span>{{ s.label }}</span>
      </template>
    </nav>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { listDepts, confirmRegister, modifyRegister, getRegisterStatus } from '../../api/chat'
import { useChatStore } from '../../stores/chat'
import { copyToClipboard } from '../../utils/clipboard'
import {
  resolveRegisterMode,
  resolveRecMeta,
  resolveInitialSelectedDept,
  getRegisterSubmitState,
  registerSourceLabel
} from '../../utils/registerState'
import { GUIDE_STEPS, stepState } from '../../utils/guideStage'
import '../../styles/patient.css'

const route = useRoute()
const router = useRouter()
const chat = useChatStore()

const steps = GUIDE_STEPS
const recordId = typeof route.query.recordId === 'string' ? route.query.recordId.trim() : ''

const statusData = ref(null)
const mode = ref('create')
const depts = ref([])
const selected = ref(null)
const keyword = ref('')
const otherExpanded = ref(false)
const loading = ref(false)
const submitting = ref(false)
const booked = ref(null)
const done = ref(false)
const stepOpts = computed(() => ({ current: 3, complete: done.value }))
const justModified = ref(false)
const error = ref(null)
const passCopied = ref(false)
let copyTimer = null

const recMeta = computed(() => resolveRecMeta(route.query, statusData.value))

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

function recRank(deptId) {
  const i = recMeta.value.recOrder.indexOf(deptId)
  return i > 0 ? i + 1 : 0
}

const orderedDepts = computed(() => {
  const order = recMeta.value.recOrder
  const rank = (d) => {
    const i = order.indexOf(d.id)
    return i === -1 ? order.length : i
  }
  return depts.value
    .map((d, i) => ({ d, i }))
    .sort((a, b) => rank(a.d) - rank(b.d) || a.i - b.i)
    .map((x) => x.d)
})

const isRecommended = (d) => d.id === recMeta.value.recDeptId || recRank(d.id) > 0
const recommendedDepts = computed(() => orderedDepts.value.filter(isRecommended))
const otherDepts = computed(() => orderedDepts.value.filter((d) => !isRecommended(d)))

const showOtherList = computed(() =>
  !recommendedDepts.value.length || otherExpanded.value || Boolean(keyword.value.trim())
)

const filteredOtherDepts = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  if (!q) return otherDepts.value
  return otherDepts.value.filter((d) =>
    [d.name, d.location, d.intro].some((v) => String(v || '').toLowerCase().includes(q))
  )
})

async function copyPass() {
  if (!booked.value) return
  const lines = [
    `就诊科室：${booked.value.deptName}`,
    booked.value.location ? `门诊位置：${booked.value.location}` : '',
    bookedSourceLabel.value ? `挂号方式：${bookedSourceLabel.value}` : '',
    '登记状态：已登记就诊 · 已锁定'
  ].filter(Boolean)
  await copyToClipboard(lines.join('\n'))
  passCopied.value = true
  clearTimeout(copyTimer)
  copyTimer = setTimeout(() => { passCopied.value = false }, 1600)
}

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
}

async function submit() {
  if (submitState.value.disabled || !selected.value) return
  submitting.value = true
  error.value = null
  try {
    if (mode.value === 'modify') {
      const res = await modifyRegister({ recordId, deptId: selected.value.id })
      booked.value = res
      mode.value = 'locked'
      justModified.value = true
      done.value = true
      return
    }
    booked.value = await confirmRegister({ recordId, deptId: selected.value.id })
    mode.value = 'locked'
    done.value = true
    openSessionReplay()
  } catch (e) {
    error.value = {
      message: e.message || (mode.value === 'modify' ? '修改科室失败，请稍后重试' : '挂号失败，请稍后重试'),
      action: ''
    }
  } finally {
    submitting.value = false
  }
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

async function loadStatus() {
  if (!recordId) return 'create'
  try {
    const status = await getRegisterStatus(recordId)
    statusData.value = status
    const nextMode = resolveRegisterMode(status)
    mode.value = nextMode
    if (nextMode === 'modify') otherExpanded.value = true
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

onBeforeUnmount(() => clearTimeout(copyTimer))
</script>

<style scoped>
/* 挂号页 —— 680px 聚焦单列引导流 + 吸底确认坞 */
.p-reg {
  display: flex;
  flex-direction: column;
  height: 100vh;
  height: 100dvh;
  background: var(--stage-aura), var(--bg);
}

.p-reg__topbar,
.p-reg__steps {
  padding-left: max(20px, calc((100% - 680px) / 2));
  padding-right: max(20px, calc((100% - 680px) / 2));
}

.p-reg__body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 24px max(20px, calc((100% - 680px) / 2)) 32px;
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
  min-height: 40px;
  padding: 0 14px;
  border: 1px solid var(--line);
  border-radius: var(--r-full);
  background: var(--surface);
  box-shadow: var(--sh-rest);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .18s ease, color .18s ease, background .18s ease;
}
.p-reg__back:hover {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}
@media (hover: none) {
  .p-reg__back { min-height: 44px; }
}

.p-reg__guide {
  margin-bottom: 18px;
  padding: 12px 16px;
  border-radius: var(--r-md);
  background: var(--surface);
  border: 1px solid var(--border-subtle);
  font-size: 13px;
  font-weight: 500;
  color: var(--ink-2);
}

.p-reg__banner {
  margin-bottom: 18px;
  padding: 14px 18px;
  background: var(--leaf-soft);
  border: 1px solid var(--leaf-line);
  border-left: 3.5px solid var(--leaf);
  border-radius: var(--r-md);
}
.p-reg__btitle {
  font-size: 14px;
  font-weight: 700;
  color: var(--leaf-deep);
}
.p-reg__bdesc {
  margin: 4px 0 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ink-2);
}

.p-reg__section + .p-reg__section {
  margin-top: 20px;
}
.p-reg__eb {
  margin-bottom: 10px;
}

.p-reg__morebtn {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 40px;
  padding: 0 16px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-full);
  background: var(--surface);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .18s ease, color .18s ease, background .18s ease;
}
.p-reg__morebtn:hover {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}

.p-reg__otherwrap {
  margin-top: 12px;
}

.p-reg__searchbar {
  position: relative;
  display: flex;
  align-items: center;
  margin-bottom: 12px;
}
.p-reg__searchic {
  position: absolute;
  left: 14px;
  color: var(--ink-3);
  pointer-events: none;
}
.p-reg__searchin {
  width: 100%;
  height: 42px;
  padding: 0 38px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-full);
  background: var(--surface);
  font-family: var(--sans);
  font-size: 13px;
  color: var(--ink);
  transition: border-color .18s ease, box-shadow .18s ease;
}
.p-reg__searchin::placeholder { color: var(--ink-3); }
.p-reg__searchin:focus {
  outline: none;
  border-color: var(--leaf);
  box-shadow: 0 0 0 3px var(--leaf-glow);
}
.p-reg__searchclr {
  position: absolute;
  right: 6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border: 0;
  border-radius: var(--r-full);
  background: var(--surface-soft);
  color: var(--ink-2);
  font-size: 16px;
  cursor: pointer;
}

.p-reg__nohit {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 32px 16px;
  border: 1px dashed var(--line-2);
  border-radius: var(--r-lg);
  background: var(--surface);
  color: var(--ink-2);
  font-size: 13px;
}

.p-reg__badges {
  flex: none;
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.p-reg__badges .p-dept__hint {
  margin-left: 0;
}
.p-reg__badge--cur {
  background: var(--leaf-soft);
  border-color: var(--leaf-line);
  color: var(--leaf-deep);
}

.p-reg__dock {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px max(20px, calc((100% - 680px) / 2));
  background: var(--surface-glass-strong);
  backdrop-filter: blur(16px);
  -webkit-backdrop-filter: blur(16px);
  border-top: 1px solid var(--border-subtle);
}
.p-reg__dockinfo {
  flex: 1;
  min-width: 0;
}
.p-reg__dockmain {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 10px;
}
.p-reg__dockk {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--ink-3);
}
.p-reg__dockv {
  font-size: 15.5px;
  font-weight: 700;
  color: var(--ink);
}
.p-reg__dockloc {
  font-size: 12px;
  color: var(--ink-2);
}
.p-reg__dockempty {
  font-size: 13px;
  color: var(--ink-3);
}
.p-reg__hint {
  margin: 3px 0 0;
  font-size: 12px;
  font-weight: 500;
  color: var(--alert);
}
.p-reg__dockbtn {
  flex: none;
  width: auto;
  min-width: 152px;
}

.p-reg__done .p-card__dept { margin-top: 10px; }
.p-reg__passhead {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.p-reg__passbadge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  border: 1px solid var(--leaf-line);
  color: var(--leaf-deep);
  font-size: 12px;
  font-weight: 700;
}
.p-reg__passcopy {
  padding: 5px 12px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-full);
  background: var(--surface);
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .16s ease, color .16s ease, background .16s ease;
}
.p-reg__passcopy:hover {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}
.p-reg__passgrid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-top: 18px;
}
.p-reg__passcell {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 12px 14px;
  border-radius: var(--r-md);
  background: var(--surface-soft);
  border: 1px solid var(--border-subtle);
}
.p-reg__passk {
  font-size: 11px;
  font-weight: 600;
  color: var(--ink-3);
}
.p-reg__passv {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--ink);
}
.p-reg__passv.is-ok {
  color: var(--leaf-deep);
}
.p-reg__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 20px;
}
.p-reg__actbtn {
  flex: 1 1 200px;
}
.p-reg__tip { margin-bottom: 14px; }

@media (max-width: 767px) {
  .p-reg__topbar {
    padding: max(10px, env(safe-area-inset-top)) max(14px, env(safe-area-inset-right)) 10px max(14px, env(safe-area-inset-left));
  }
  .p-reg__headleft {
    gap: 8px;
  }
  .p-reg__back {
    padding: 0 12px;
  }
  .p-reg__body {
    padding: 16px 14px 24px;
    overscroll-behavior: contain;
  }
  .p-reg__searchin {
    height: 44px;
    padding: 0 42px 0 38px;
    font-size: 16px;
  }
  .p-reg__searchclr {
    width: 36px;
    height: 36px;
  }
  .p-reg__morebtn {
    min-height: 44px;
    width: 100%;
    justify-content: center;
  }
  .p-reg__steps {
    padding: 10px max(10px, env(safe-area-inset-right)) max(10px, env(safe-area-inset-bottom)) max(10px, env(safe-area-inset-left));
  }
}

@media (max-width: 600px) {
  .p-reg__badges {
    flex-wrap: wrap;
    justify-content: flex-end;
  }
  .p-reg__dock {
    flex-direction: column;
    align-items: stretch;
    gap: 10px;
    padding: 12px 16px;
  }
  .p-reg__dockbtn {
    width: 100%;
  }
  .p-reg__passhead {
    flex-wrap: wrap;
    gap: 8px;
  }
  .p-reg__passcopy {
    min-height: 40px;
    padding: 0 14px;
  }
  .p-reg__passgrid {
    grid-template-columns: 1fr;
  }
  .p-reg__actions {
    flex-direction: column;
  }
  .p-reg__actbtn {
    flex: none;
    width: 100%;
  }
}
</style>
