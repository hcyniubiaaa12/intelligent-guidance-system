<template>
  <div class="p-reg consult-page">
    <div class="consult-layout">
      <header class="p-reg__topbar site-ui">
        <button type="button" class="reg-back" :disabled="submitting" aria-label="返回对话" @click="backToChat">
          <Icon name="ArrowLeft" size="20" /><span>返回对话</span>
        </button>
        <TitleReveal :rows="[done ? '挂号凭条' : mode === 'modify' ? '修改科室' : '确认就诊科室']"/>
        <button v-if="!loading && !error && !!(done || depts.length)" type="button"
          class="p-reg__map line-link" :disabled="submitting" aria-haspopup="dialog" @click="openGuide">
          3D 位置 <Icon name="ArrowUpRight" size="17"/>
        </button>
      </header>
      <nav class="p-steps p-reg__steps" aria-label="就诊进度">
        <template v-for="(s, i) in GUIDE_STEPS" :key="s.n">
          <span v-if="i" class="p-steps__link p-steps__link--done" aria-hidden="true" />
          <span class="p-steps__item" :class="`p-steps__item--${stepState(s.n, stepOpts)}`"
            :aria-current="stepState(s.n, stepOpts) === 'now' ? 'step' : undefined">
            <span class="p-steps__no">{{ stepState(s.n, stepOpts) === 'done' ? '✓' : s.n }}</span>
            {{ s.label }}
          </span>
        </template>
      </nav>

      <div role="region" aria-label="挂号信息" ref="bodyEl" class="p-reg__body" :aria-busy="loading">
        <p v-if="loading" class="p-empty" role="status">
          {{ mode === 'unknown' ? '正在核对挂号状态…' : '正在加载科室…' }}
        </p>

        <section v-else-if="error" class="p-error p-reg__tip" role="alert">
          <p>{{ error.message }}</p>
          <button v-if="error.retry" type="button" class="p-error__retry" @click="init">
            {{ error.retry }}
          </button>
          <button v-else type="button" class="p-error__retry" @click="backToChat">返回对话</button>
        </section>

        <section v-else-if="done" class="p-card p-reg__done">
          <div class="p-reg__passhead">
            <span class="p-reg__passbadge" role="status">
              <svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
                <path d="M20 6 9 17l-5-5"/>
              </svg>
              {{ justModified ? '科室修改成功' : '已挂号' }}
            </span>
            <button type="button" class="p-reg__passcopy" aria-live="polite" @click="copyPass">
              {{ copyLabel }}
            </button>
          </div>
          <h2 class="p-card__dept">{{ booked.deptName || '就诊科室' }}</h2>
          <dl class="p-reg__receipt">
            <div v-if="booked.location"><dt>门诊位置</dt><dd>{{ booked.location }}</dd></div>
            <div v-if="bookedSourceLabel"><dt>挂号方式</dt><dd>{{ bookedSourceLabel }}</dd></div>
            <div><dt>登记状态</dt><dd>已登记，科室已锁定</dd></div>
          </dl>
          <p class="p-reg__note">这份凭条仅用于系统内演示，不能作为医院就诊凭证。</p>
          <div class="p-reg__actions">
            <button v-if="booked.sessionId" type="button" class="p-btn" @click="openSessionReplay">
              查看本次就诊记录
            </button>
            <button type="button" class="p-btn p-btn--ghost" @click="startNewChat">开始新的咨询</button>
          </div>
        </section>

        <section v-else-if="!depts.length" class="p-empty" role="status">
          <p>暂时没有可挂号的科室。</p>
          <button type="button" class="p-btn-outline" @click="init">重新加载</button>
        </section>

        <template v-else>
          <div v-if="mode === 'modify'" class="p-reg__banner">
            <h2>当前已代挂{{ currentBooked.deptName ? ' · ' + currentBooked.deptName : '' }}</h2>
            <p>可修改一次，请选择其他科室。确认后将无法再次修改。</p>
          </div>
          <div v-else class="p-reg__guide">
            <p>确认后无法更改科室。本次登记仅用于系统内演示。</p>
          </div>

          <section v-for="group in groups" :key="group.id" class="p-reg__section">
            <button v-if="group.collapsible" type="button" class="p-reg__morebtn"
              aria-controls="reg-other" :aria-expanded="otherExpanded" @click="otherExpanded = !otherExpanded">
              <span>其他门诊科室（{{ otherDepts.length }}）</span>
              <svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6"/></svg>
            </button>
            <h2 v-else class="p-reg__label">{{ group.id === 'recommended' ? '导诊建议' : '门诊科室' }}</h2>

            <div v-show="!group.collapsible || otherExpanded" :id="'reg-' + group.id" class="p-reg__options">
              <div v-if="group.id === 'other' && otherDepts.length > 5" class="p-reg__searchbar">
                <svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
                  <circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>
                </svg>
                <input v-model="keyword" type="text" class="p-reg__searchin"
                  placeholder="搜索科室名称或位置" aria-label="搜索其他科室" />
                <button v-if="keyword" type="button" class="p-reg__searchclr"
                  aria-label="清空搜索" @click="keyword = ''">×</button>
              </div>

              <div v-if="!group.items.length" class="p-reg__nohit">
                <span>没有匹配的科室</span>
                <button type="button" class="p-btn-outline" @click="keyword = ''">清空搜索</button>
              </div>

              <div v-else class="p-deptlist">
                <button v-for="d in group.items" :key="d.id" type="button" class="p-dept"
                  :class="{ 'p-dept--on': d.id === selected?.id }" :aria-pressed="d.id === selected?.id"
                  :disabled="submitting" @click="selected = d">
                  <span class="p-dept__c" aria-hidden="true"></span>
                  <span class="p-dept__info">
                    <span class="p-reg__depthead">
                      <span class="p-dept__name">{{ d.name }}</span>
                      <span v-if="mode === 'modify' && d.id === currentBooked.deptId"
                        class="p-dept__hint p-dept__hint--alt">当前已挂</span>
                      <span v-else-if="d.id === recMeta.recDeptId" class="p-dept__hint">推荐</span>
                      <span v-else-if="group.id === 'recommended'" class="p-dept__hint p-dept__hint--alt">
                        备选 {{ recRank(d.id) }}
                      </span>
                    </span>
                    <span v-if="d.location" class="p-dept__loc">{{ d.location }}</span>
                    <span v-if="d.intro" class="p-dept__intro">{{ d.intro }}</span>
                  </span>
                </button>
              </div>
            </div>
          </section>
        </template>
      </div>

      <div v-if="!done && !error && !loading && depts.length" class="p-reg__dock">
        <div class="p-reg__dockinfo" aria-live="polite">
          <template v-if="selected">
            <div class="p-reg__dockmain">
              <span>已选科室</span>
              <strong>{{ selected.name }}</strong>
              <span v-if="selected.location" class="p-reg__dockloc">{{ selected.location }}</span>
            </div>
            <p v-if="submitState.hint" id="p-reg-submit-hint" class="p-reg__hint">{{ submitState.hint }}</p>
          </template>
          <span v-else>请先选择科室</span>
        </div>
        <button type="button" class="p-btn p-reg__dockbtn" :disabled="submitState.disabled"
          :aria-describedby="submitState.hint ? 'p-reg-submit-hint' : undefined" @click="submit">
          {{ submitState.label }}
        </button>
      </div>
    </div>
    <HospitalGuide v-if="guide" v-bind="guide" @close="guide = null" />
  </div>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { listDepts, confirmRegister, modifyRegister, getRegisterStatus } from '../../api/chat'
import { useChatStore } from '../../stores/chat'
import { usePatientNotices } from '../../components/patient/usePatientNotices'
import { copyToClipboard } from '../../utils/clipboard'
import {
  resolveRegisterMode,
  resolveRecMeta,
  resolveInitialSelectedDept,
  getRegisterSubmitState,
  registerSourceLabel
} from '../../utils/registerState'
import { GUIDE_STEPS, stepState } from '../../utils/guideStage'
import TitleReveal from '../../components/patient/visit/TitleReveal.vue'
import { Icon } from '../../components/patient/visit/Icon'

const HospitalGuide = defineAsyncComponent(() => import('../../components/patient/HospitalGuide.vue'))
const guide = ref(null)

const route = useRoute()
const router = useRouter()
const chat = useChatStore()
const { notify } = usePatientNotices()
const bodyEl = ref(null)
const recordId = computed(() => typeof route.query.recordId === 'string' ? route.query.recordId.trim() : '')
const statusData = ref(null)
const depts = ref([])
const selected = ref(null)
const keyword = ref('')
const otherExpanded = ref(false)
const loading = ref(true)
const submitting = ref(false)
const booked = ref(null)
const done = computed(() => Boolean(booked.value))
const stepOpts = computed(() => ({ current: 3, complete: done.value }))
const justModified = ref(false)
const error = ref(null)
const copyLabel = ref('复制挂号凭条')
let copyTimer
let requestId = 0

const recMeta = computed(() => resolveRecMeta(route.query, statusData.value))
const mode = computed(() => done.value ? 'locked' : resolveRegisterMode(statusData.value))
const currentBooked = computed(() => ({
  deptId: statusData.value?.actualDeptId || '',
  deptName: statusData.value?.actualDept || '',
  location: statusData.value?.actualDeptLocation || ''
}))
const bookedSourceLabel = computed(() => registerSourceLabel(booked.value?.registerSource))
const submitState = computed(() => getRegisterSubmitState({
  mode: mode.value,
  recordId: recordId.value,
  selectedDeptId: selected.value?.id || '',
  actualDeptId: currentBooked.value.deptId,
  submitting: submitting.value
}))

function recRank(deptId) {
  return recMeta.value.recOrder.indexOf(deptId) + 1
}

const recommendedDepts = computed(() =>
  recMeta.value.recOrder.map(id => depts.value.find(dept => dept.id === id)).filter(Boolean)
)

function openGuide() {
  if (done.value) {
    const { deptId, deptName } = booked.value
    guide.value = { booked: true, recordId: recordId.value, candidates: deptName ? [{ deptId, name: deptName }] : [] }
    return
  }
  const candidates = [...recommendedDepts.value]
  if (selected.value && !candidates.some(d => d.id === selected.value.id)) candidates.push(selected.value)
  // 导览仅作对照，切换目的地不改动挂号表单。
  const initial = Math.max(0, candidates.findIndex(d => d.id === selected.value?.id))
  guide.value = { candidates, initial, directory: depts.value }
}

const otherDepts = computed(() => depts.value.filter(d => !recRank(d.id)))
const filteredOtherDepts = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  if (!q) return otherDepts.value
  return otherDepts.value.filter(d =>
    [d.name, d.location, d.intro].some(v => String(v || '').toLowerCase().includes(q))
  )
})

const groups = computed(() => {
  const result = []
  if (recommendedDepts.value.length) {
    result.push({ id: 'recommended', items: recommendedDepts.value })
  }
  if (otherDepts.value.length) {
    result.push({ id: 'other', items: filteredOtherDepts.value, collapsible: recommendedDepts.value.length > 0 })
  }
  return result
})

async function copyPass() {
  if (!booked.value) return
  const lines = [
    `就诊科室：${booked.value.deptName}`,
    booked.value.location ? `门诊位置：${booked.value.location}` : '',
    bookedSourceLabel.value ? `挂号方式：${bookedSourceLabel.value}` : '',
    '仅用于系统内演示，不能作为医院就诊凭证。'
  ].filter(Boolean)
  const ok = await copyToClipboard(lines.join('\n'))
  copyLabel.value = ok ? '已复制凭条' : '复制失败，请手动复制'
  clearTimeout(copyTimer)
  copyTimer = setTimeout(() => { copyLabel.value = '复制挂号凭条' }, 2000)
}

// 状态查询是展示确认按钮的前提。重试只读接口，绝不自动重发 POST 或 PUT。
async function init() {
  const current = ++requestId
  statusData.value = null
  guide.value = null
  booked.value = null
  justModified.value = false
  error.value = null
  depts.value = []
  selected.value = null
  keyword.value = ''
  otherExpanded.value = false
  submitting.value = false
  loading.value = true
  try {
    if (!recordId.value) {
      error.value = { message: '缺少导诊记录，请从对话中的导诊建议进入挂号页。' }
      return
    }
    const status = await getRegisterStatus(recordId.value)
    if (current !== requestId) return
    statusData.value = status
    if (mode.value === 'unknown') {
      error.value = { message: '暂时无法核实挂号状态，请重新查询。', retry: '重新查询' }
      return
    }
    if (mode.value === 'locked') {
      booked.value = { ...currentBooked.value, sessionId: status.sessionId, registerSource: status.registerSource }
      return
    }
    const list = await listDepts()
    if (current !== requestId) return
    if (!Array.isArray(list)) {
      error.value = { message: '暂时无法获取科室列表。', retry: '重新加载' }
      return
    }
    depts.value = list
    selected.value = resolveInitialSelectedDept(list, {
      mode: mode.value,
      recDeptId: recMeta.value.recDeptId,
      actualDeptId: currentBooked.value.deptId
    })
    otherExpanded.value = mode.value === 'modify'
  } catch (e) {
    if (current !== requestId) return
    if (e.code === 6000) error.value = { message: '未找到导诊记录，请返回对话查看。' }
    else if (statusData.value) error.value = { message: '暂时无法获取科室列表。', retry: '重新加载' }
    else error.value = { message: '暂时无法核实挂号状态，请检查网络后重试。', retry: '重新查询' }
  } finally {
    if (current === requestId) loading.value = false
  }
}

async function submit() {
  if (error.value || loading.value || submitState.value.disabled || !selected.value) return
  const current = requestId
  const modify = mode.value === 'modify'
  submitting.value = true
  try {
    const send = modify ? modifyRegister : confirmRegister
    const result = await send({ recordId: recordId.value, deptId: selected.value.id })
    if (current !== requestId) return
    if (!result?.deptId || !result?.sessionId) {
      error.value = { message: '暂时无法确认提交结果，请先查询挂号状态。', retry: '查询挂号状态' }
      return
    }
    justModified.value = modify
    booked.value = result
    notify('visit', '', result.sessionId, {
      recordId: recordId.value,
      deptId: result.deptId,
      deptName: result.deptName || selected.value.name || ''
    })
    if (!modify) openSessionReplay()
  } catch (e) {
    if (current === requestId) {
      error.value = {
        message: e.code && e.code !== 1000 ? e.message : '暂时无法确认提交结果，请先查询挂号状态。',
        retry: '查询挂号状态'
      }
    }
  } finally {
    if (current === requestId) {
      submitting.value = false
      if (bodyEl.value) bodyEl.value.scrollTop = 0
    }
  }
}

function openSessionReplay() {
  chat.reset()
  if (booked.value?.sessionId) chat.requestReplay(booked.value.sessionId)
  router.replace('/chat')
}

function startNewChat() {
  chat.reset()
  router.replace('/chat')
}

function backToChat() {
  if (done.value) openSessionReplay()
  else router.replace('/chat')
}

// 提交期间避免经站点导航中断确认结果，授权过期仍按原路径返回登录。
onBeforeRouteLeave(to => !submitting.value || to.name === 'login')

watch(recordId, init, { immediate: true })
onBeforeUnmount(() => {
  requestId++
  clearTimeout(copyTimer)
})
</script>

<style scoped>
.p-reg { overflow-wrap: anywhere; }
.p-reg__topbar {
  grid-area: heading;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding-bottom: clamp(12px, 2vh, 24px);
  border-bottom: 1px solid var(--line);
}
.p-reg__topbar .reg-back {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
  font-size: 14px;
  min-height: 44px;
  color: var(--ink-2);
}
.p-reg__topbar .reg-back:hover { color: var(--bronze); }
@media (max-width: 600px) {
  .reg-back span { display: none; }
  .p-reg__topbar .reg-back { width: 32px; }
}
.p-reg__topbar .display { font-size: clamp(23px, 3vw, 46px); letter-spacing: .07em; }
.p-reg__map { white-space: nowrap; min-height: 44px; }
.p-reg__steps { grid-area: progress; justify-content: center; width: 100%; padding-inline: 0; }
@media (min-width: 961px) {
  .p-reg__steps { min-height: 56px; }
}


.p-reg__body .p-dept { background: var(--ivory); box-shadow: none; border-color: var(--line); }
.p-reg__body .p-dept--on {
  border-color: var(--navy);
  box-shadow: inset 0 0 0 1px var(--navy);
}
.p-reg__body .p-dept__name { font-size: 17px; font-weight: 520; letter-spacing: .045em; }
.p-reg__body .p-dept__loc { margin-top: 5px; font-weight: 390; }
.p-reg__body .p-dept__hint { font-weight: 510; }
.p-reg__body .p-reg__done { box-shadow: none; }
.p-reg__dock .p-btn,
.p-reg__actions .p-btn { border-radius: var(--r-full); letter-spacing: .07em; font-weight: 510; }
.p-reg__morebtn svg { stroke: currentColor; stroke-width: 1.9; fill: none; }
.p-reg__morebtn, .p-reg__passcopy, .p-reg__searchclr {
  display: inline-flex;
  gap: 4px;
  align-items: center;
  justify-content: center;
  min-height: 44px;
  padding: 0;
  border: 0;
  background: none;
  color: var(--leaf-deep);
  font-size: 14px;
  font-weight: 550;
  cursor: pointer;
}
.p-reg__morebtn:hover, .p-reg__passcopy:hover { color: var(--leaf); }
.p-reg__body {
  grid-area: dialogue;
  padding-right: 7px;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding-block: 12px max(18px, env(safe-area-inset-bottom));
}
.p-reg__body > * { animation: p-arrive .26s var(--ease-out); }
.p-reg__tip { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; justify-content: space-between; }
.p-reg__tip p { flex: 1 1 230px; }
.p-reg__tip button { margin: 0; min-height: 44px; }
.p-reg__banner h2 { font-size: 20px; line-height: 1.45; font-weight: 510; }
.p-reg__guide p, .p-reg__banner p, .p-reg__note {
  font-size: 14px;
  color: var(--ink-2);
  line-height: 1.7;
  margin-top: 8px;
}
.p-reg__section { margin-top: 22px; }
.p-reg__label { font-size: 15px; font-weight: 460; color: var(--copper); letter-spacing: .1em; margin-bottom: 12px; }
.p-reg__morebtn {
  width: 100%;
  justify-content: space-between;
  border-top: 1px solid var(--line);
  padding-block: 14px;
  color: var(--ink-2);
  font-size: 15px;
}
.p-reg__morebtn svg { transition: transform .22s var(--ease-out); }
.p-reg__morebtn[aria-expanded="true"] svg { transform: rotate(180deg); }
.p-reg__options { animation: p-arrive .22s var(--ease-out); }
.p-reg__depthead { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.p-reg__searchbar {
  position: relative;
  display: flex;
  align-items: center;
  margin-bottom: 14px;
  color: var(--ink-3);
}
.p-reg__searchbar svg { position: absolute; left: 14px; pointer-events: none; }
.p-reg__searchin {
  width: 100%;
  padding: 0 46px 0 40px;
  height: 46px;
  font-size: 16px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-sm);
  color: var(--ink);
  background: var(--surface);
}
.p-reg__searchin::placeholder { color: var(--ink-3); }
.p-reg__searchclr { position: absolute; right: 1px; width: 44px; font-size: 22px; }
.p-reg__nohit { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; font-size: 14px; }

.p-reg__dock {
  grid-area: actions;
  display: flex;
  align-items: center;
  gap: 16px;
  padding-block: 16px max(16px, env(safe-area-inset-bottom));
  border-top: 1px solid var(--line);
}
.p-reg__dockinfo {
  flex: 1 1 auto;
  min-width: 0;
  font-size: 14px;
  color: var(--ink-2);
  max-height: 22dvh;
  overflow-y: auto;
}
.p-reg__dockmain { display: flex; align-items: baseline; flex-wrap: wrap; gap: 5px 10px; }
.p-reg__dockmain strong { font-size: 16px; color: var(--ink); }
.p-reg__hint { margin-top: 4px; font-size: 13px; color: var(--apricot-deep); }
.p-reg__dockbtn { flex: none; width: auto; min-width: 168px; }
.p-reg__passhead, .p-reg__receipt > div {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: center;
}
.p-reg__passbadge { display: flex; gap: 6px; align-items: center; color: var(--leaf-deep); font-weight: 650; }
.p-reg__passhead { flex-wrap: wrap; }
.p-reg__receipt { margin-block: 22px; border-block: 1px dashed var(--line-2); padding-block: 8px; }
.p-reg__receipt > div { padding-block: 8px; font-size: 14px; align-items: baseline; }
.p-reg__receipt dt { flex: none; color: var(--ink-2); }
.p-reg__receipt dd { margin: 0; font-weight: 600; text-align: end; }
.p-reg__actions { margin-top: 24px; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
@media (max-width: 960px) {
  .p-reg__topbar { padding: 7px 0; border-bottom: 0; }
  .p-reg__body { padding: 8px 0 14px; }
  .p-reg__topbar .display { font-size: clamp(21px, 5.8vw, 29px); }
}
@media (max-width: 600px) {
  .p-reg__dock { flex-direction: column; align-items: stretch; gap: 12px; padding-block: 12px max(12px, env(safe-area-inset-bottom)); }
  .p-reg__dockbtn { width: 100%; }
  .p-reg__actions { grid-template-columns: 1fr; }
}
@media (max-height: 500px) {
  .p-reg__topbar .display { font-size: 20px; }
  .p-reg__body { padding-top: 8px; }
  .p-reg__banner h2 { font-size: 18px; }
  .p-reg__guide p, .p-reg__banner p { margin-top: 4px; font-size: 13px; }
  .p-reg__section { margin-top: 10px; }
  .p-reg__label { margin-bottom: 6px; }
  .p-reg__dock { flex-direction: row; gap: 8px; padding-block: 8px max(8px, env(safe-area-inset-bottom)); }
  .p-reg__dockbtn { min-width: 128px; width: auto; }
  .p-reg__dockloc { display: none; }
}
@media (max-height: 500px) {
  .p-reg__topbar { padding-bottom: 0; }
  .p-reg__steps { min-height: 32px; padding: 0; }
}
</style>
