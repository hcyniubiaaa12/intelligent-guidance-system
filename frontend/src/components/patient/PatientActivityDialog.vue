<template>
  <dialog ref="dialog" class="activity" aria-labelledby="activity-title"
    @click.self="dialog.close()" @close="emit('close')" @cancel.prevent="cancel"
    @pointerdown="dismissYear" @scroll="chart?.hideTip()">
    <section>
      <header>
        <h2 id="activity-title">个人资料</h2>
        <button class="close" autofocus aria-label="关闭个人资料" @click="dialog.close()">
          <Icon name="X" :size="20" />
        </button>
      </header>
      <template v-if="data">
        <div class="identity-block">
          <div class="avatar" aria-hidden="true">{{ initial }}</div>
          <h3>{{ data.nickname }}</h3>
          <p>@{{ data.username }}</p>
        </div>

        <AnimateUIProvider :tempo="0.85" reduced-motion="user">
          <dl class="figures" :aria-label="data.year + ' 年个人统计'">
            <div v-for="figure in figures" :key="figure.label" :title="figure.title">
              <dt>{{ figure.label }}</dt>
              <dd>
                <template v-for="([number, unit, decimals], index) in figure.parts" :key="index">
                  <SlidingNumber :number="number" :decimal-places="decimals || 0" thousand-separator="," />
                  <small v-if="unit">{{ unit }}</small>
                </template>
                <span v-if="!figure.parts.length" :aria-label="figure.title">—</span>
              </dd>
            </div>
          </dl>
        </AnimateUIProvider>

        <div class="plot-tools">
          <h3>Token 活动</h3>
          <div ref="yearPicker" class="year-picker" @focusout="leaveYear" @keydown="yearKey">
            <button ref="yearTrigger" class="year" :aria-expanded="yearOpen" aria-label="选择统计年份"
              @click="yearOpen = !yearOpen">
              {{ data.year }} 年 <Icon name="ChevronDown" :size="13" />
            </button>
            <div v-if="yearOpen" class="years" role="group" aria-label="统计年份">
              <button v-for="year in years" :key="year" :aria-pressed="data.year === year" @click="selectYear(year)">
                {{ year }} 年 <Icon v-if="data.year === year" name="Check" :size="14" />
              </button>
            </div>
          </div>
          <div class="periods" role="group" aria-label="Token 活动视图" :data-mode="mode">
            <button v-for="(label, key) in modes" :key="key" :aria-pressed="key === mode"
              @click="mode = key">{{ label }}</button>
          </div>
        </div>

        <ActivityHeatmap ref="chart" :data="data" :mode="mode" />
        <p v-if="note" class="note">{{ note }}</p>
      </template>
      <div v-if="loading || failed" class="state" :class="{ empty: !data }">
        <span v-if="loading" role="status">正在加载{{ requestedYear ? requestedYear + ' 年' : '个人资料' }}…</span>
        <template v-else>
          <span role="alert">{{ requestedYear ? requestedYear + ' 年数据' : '个人资料' }}加载失败</span>
          <button @click="load(requestedYear)">重新加载</button>
        </template>
      </div>
    </section>
  </dialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { AnimateUIProvider } from '@animate-ui/vue/provider'
import { SlidingNumber } from '@animate-ui/vue/primitives/texts/sliding-number'
import { Icon } from './visit/Icon'
import ActivityHeatmap from './ActivityHeatmap.vue'
import { getPatientActivity } from '../../api/records'
import { activityFigures } from '../../utils/patientActivity'

const emit = defineEmits(['close'])
const dialog = ref(null)
const chart = ref(null)
const data = shallowRef(null)
const failed = ref(false)
const loading = ref(true)
const requestedYear = ref()
let controller
const modes = { day: '每天', week: '每周', sum: '累计总量' }
const mode = ref('day')
const figures = computed(() => activityFigures(data.value))
const initial = computed(() => Array.from(data.value.nickname.trim() || '我')[0])
const note = computed(() => {
  if (data.value.totalTokens == null) return '该年度的对话没有可用的 Token 记录。'
  if (data.value.days.some(d => d.missingCalls)) return '部分调用未返回用量，图中仅统计已记录的 Token。'
  if (!data.value.days.length) return '该年度暂无 Token 活动。'
  return ''
})

async function load(year) {
  controller?.abort()
  const request = new AbortController()
  controller = request
  requestedYear.value = year
  loading.value = true
  failed.value = false
  try {
    const result = await getPatientActivity(year, request.signal)
    if (!request.signal.aborted) data.value = result
  } catch {
    if (!request.signal.aborted) failed.value = true
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

const yearPicker = ref(null)
const yearTrigger = ref(null)
const yearOpen = ref(false)
const years = computed(() => {
  const current = Number(data.value.today.slice(0, 4))
  return Array.from({ length: current - data.value.firstYear + 1 }, (_, n) => current - n)
})
function dismissYear(e) {
  if (!yearPicker.value?.contains(e.target)) yearOpen.value = false
}
function leaveYear(e) {
  if (e.relatedTarget && !yearPicker.value.contains(e.relatedTarget)) yearOpen.value = false
}
function selectYear(year) {
  yearOpen.value = false
  yearTrigger.value.focus({ preventScroll: true })
  if (year !== data.value.year || failed.value || loading.value) load(year)
}
async function yearKey(e) {
  if (!['ArrowDown', 'ArrowUp'].includes(e.key)) return
  e.preventDefault()
  yearOpen.value = true
  await nextTick()
  const items = [...yearPicker.value.querySelectorAll('.years button')]
  const index = items.indexOf(e.target)
  const next = index < 0 ? years.value.indexOf(data.value.year) : index + (e.key === 'ArrowDown' ? 1 : -1)
  items[(next + items.length) % items.length].focus()
}
function cancel() {
  if (!yearOpen.value) return dialog.value.close()
  yearOpen.value = false
  yearTrigger.value.focus()
}
onMounted(() => {
  dialog.value.showModal()
  load()
})
onBeforeUnmount(() => {
  controller?.abort()
  dialog.value?.close()
})
// 对话可能在打开弹窗或切换年份期间结束。用最新请求替换旧快照，保留已选择的年份。
function refresh() {
  if (dialog.value?.open) load(requestedYear.value ?? data.value?.year)
}
defineExpose({ refresh })
</script>

<style scoped>
.activity {
  --divider: color-mix(in srgb, var(--white) 13%, transparent);
  margin: auto;
  width: min(824px, 100vw - 36px);
  max-width: none;
  max-height: calc(100dvh - 36px);
  overflow-y: auto;
  overscroll-behavior: contain;
  color: var(--activity-text);
  background: var(--activity-panel);
  border: 1px solid var(--divider);
  border-radius: 24px;
  box-shadow: var(--activity-shadow);
  font-family: var(--sans);
}
.activity[open] { animation: profile-in .34s var(--ease); }
.activity::backdrop {
  background: var(--activity-mask);
  backdrop-filter: blur(4px);
  animation: fade .2s;
}
@keyframes fade { from { opacity: 0; } }
@keyframes profile-in { from { opacity: 0; transform: translateY(12px) scale(.98); } }
section { position: relative; padding: 35px 42px 37px; }
header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  position: absolute;
  left: 26px;
  right: 19px;
  top: 17px;
}
h2 { font-size: 15px; font-weight: 480; color: var(--mist); letter-spacing: .03em; }
button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: none;
  background: transparent;
  color: inherit;
  cursor: pointer;
  font: inherit;
  transition: color .17s, background-color .17s, transform .22s;
}
.close { width: 34px; height: 34px; border-radius: 10px; color: var(--moon); }
.close:hover, .year:hover, .years button:is(:hover,:focus-visible) {
  background: color-mix(in srgb, var(--white) 7%, transparent);
  color: var(--white);
}
.close:active { transform: scale(.94); }
.identity-block { text-align: center; overflow-wrap: anywhere; }
.avatar {
  display: grid;
  place-items: center;
  border-radius: 50%;
  width: 90px;
  height: 90px;
  margin: 0 auto;
  font-size: 37px;
  font-weight: 480;
  line-height: 1;
  color: var(--copper);
  background: var(--paper);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--white) 5%, transparent);
}
.identity-block h3 { font-size: 23px; font-weight: 560; line-height: 1.45; margin-top: 13px; letter-spacing: .035em; }
.identity-block p { font-size: 14px; color: var(--activity-muted); line-height: 1.45; letter-spacing: .016em; margin-top: 4px; }
.figures {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  margin: 32px 0 36px;
  border: 1px solid var(--divider);
  border-radius: 16px;
  padding: 14px 0;
  background: color-mix(in srgb, var(--white) 1%, transparent);
}
.figures > div {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-direction: column-reverse;
  gap: 5px;
  text-align: center;
  padding: 0 5px;
}
.figures > div + div { border-left: 1px solid var(--divider); }
dt { color: var(--activity-muted); font-size: 13px; font-weight: 410; line-height: 1.45; }
dd {
  display: flex;
  align-items: baseline;
  font: 540 17px/1.2 var(--sans);
  color: var(--white);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
dd small { font-size: 13px; font-weight: 460; margin-left: 3px; }
dd small:not(:last-child) { margin-right: 3px; }
.plot-tools { display: flex; align-items: center; gap: 11px; margin-bottom: 13px; }
.plot-tools h3 { font-size: 15.5px; font-weight: 540; letter-spacing: .01em; white-space: nowrap; }
.year-picker { position: relative; font-size: 13px; color: var(--activity-muted); }
.year { min-height: 32px; padding: 0 6px; border-radius: 7px; gap: 5px; white-space: nowrap; }
.year svg { transition: transform .2s var(--ease); }
.year[aria-expanded=true] svg { transform: rotate(180deg); }
.years {
  position: absolute;
  bottom: calc(100% + 4px);
  left: 0;
  z-index: 5;
  padding: 4px;
  width: 105px;
  max-height: min(190px, 32dvh);
  overflow: auto;
  border: 1px solid var(--divider);
  border-radius: 12px;
  background: var(--account-menu);
  box-shadow: var(--activity-shadow);
  animation: fade .17s;
}
.years button { justify-content: space-between; width: 100%; padding: 8px; border-radius: 8px; }
.years button[aria-pressed=true] { color: var(--activity-peak); }
.periods {
  --gap: 14px;
  position: relative;
  display: flex;
  gap: var(--gap);
  margin-left: auto;
  font-size: 13.5px;
}
.periods button { min-height: 32px; color: var(--activity-muted); font-weight: 430; white-space: nowrap; }
.periods button[aria-pressed=true], .periods button:hover { color: var(--white); }
.periods button[aria-pressed=true] { font-weight: 570; }
.periods::after {
  content: '';
  position: absolute;
  bottom: 0;
  left: 0;
  width: 2em;
  height: 2px;
  background: var(--activity-peak);
  border-radius: 3px;
  transition: transform .34s var(--ease), width .34s var(--ease);
  pointer-events: none;
}
.periods[data-mode=week]::after { transform: translateX(calc(2em + var(--gap))); }
.periods[data-mode=sum]::after { width: 4em; transform: translateX(calc(4em + 2 * var(--gap))); }
.state, .note { margin-top: 14px; text-align: center; font-size: 13px; color: var(--activity-muted); }
.state.empty { min-height: min(472px, 60dvh); display: flex; align-items: center; justify-content: center; }
.state:not(.empty):has([role=status]) { position: absolute; bottom: 4px; left: 0; right: 0; font-size: 12px; }
.state button { margin-left: 10px; color: var(--activity-peak); }
@media (max-width: 780px) {
  section { padding: 34px 28px 29px; }
  .figures { margin: 27px 0 30px; }
  dt { font-size: 12.5px; }
  dd { font-size: 16px; }
}
@media (max-width: 650px) {
  .activity { width: min(490px, 100vw - 24px); border-radius: 21px; max-height: calc(100dvh - 24px); }
  section { padding: 36px 20px 23px; }
  header { left: 19px; right: 12px; top: 10px; }
  h2 { font-size: 14px; }
  .avatar { width: 68px; height: 68px; font-size: 30px; }
  .identity-block h3 { font-size: 20px; margin-top: 10px; }
  .identity-block p { font-size: 13px; margin-top: 2px; }
  .figures { grid-template-columns: repeat(6, minmax(0, 1fr)); margin: 22px 0 21px; row-gap: 16px; padding: 13px 0; border-radius: 13px; }
  .figures > div { grid-column: span 2; gap: 3px; padding: 0 1px; }
  .figures > div:nth-child(-n+2) { grid-column: span 3; }
  .figures > div:nth-child(3) { border: 0; }
  dt { font-size: 11.5px; }
  dd { font-size: 15.5px; }
  dd small { font-size: 11.5px; margin-left: 2px; }
  dd small:not(:last-child) { margin-right: 2px; }
  .plot-tools { gap: 4px; margin-bottom: 11px; }
  .plot-tools h3 { font-size: 14px; }
  .periods { --gap: 11px; font-size: 12.5px; }
  .periods button { min-height: 34px; }
  .year { font-size: 12px; padding: 0 3px; gap: 2px; }
  .note { font-size: 12px; }
}
@media (max-width: 360px) {
  .activity { width: calc(100vw - 14px); max-height: calc(100dvh - 14px); }
  section { padding-inline: 14px; }
  .periods { --gap: 7px; font-size: 12px; }
  dd { font-size: 14.5px; }
  dt { font-size: 11px; }
}
@media (max-height: 620px) {
  section { padding-block: 26px 19px; }
  .avatar { width: 58px; height: 58px; font-size: 26px; }
  .identity-block h3 { margin-top: 8px; font-size: 19px; }
  .identity-block p { margin-top: 1px; }
  .figures { margin: 16px 0 18px; padding: 10px 0; row-gap: 11px; }
  .plot-tools { margin-bottom: 8px; }
}
@media (prefers-reduced-motion: reduce) {
  .activity::backdrop { animation: none; }
}
</style>
