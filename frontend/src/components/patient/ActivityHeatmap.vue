<template>
  <div ref="root" class="chart" role="group" :aria-label="data.year + ' 年' + labels[mode]"
    @pointerleave="leave" @pointerdown="showPoint" @pointermove="move"
    @pointercancel="hideTip" @focusin="showPoint" @focusout="hideTip" @keydown="navigate">
    <div v-for="(group, band) in chart.bands" :key="band"
      class="band" :style="{ '--cols': group.length }">
      <Transition name="plot" :mode="reducedMotion.matches ? undefined : 'out-in'"
        :css="!reducedMotion.matches" @before-leave="leavePlot">
        <div :key="data.year + '-' + mode" class="matrix">
          <template v-for="(week, col) in group" :key="col">
            <div v-if="mode === 'day'" class="week" :style="{ '--wait': delay(col, group) }">
              <template v-for="(cell, row) in week.cells" :key="row">
                <i v-if="!cell" class="void" aria-hidden="true"></i>
                <button v-else class="cell" :class="cell.level && 'tone-' + cell.level" :disabled="cell.future"
                  :style="{ '--row': row }" v-bind="pointAttrs(cell.index)"></button>
              </template>
            </div>
            <button v-else class="bar" :disabled="week.index == null" :style="{ '--wait': delay(col, group) }"
              v-bind="pointAttrs(week.index)">
              <i v-for="row in 7" :key="row" aria-hidden="true" class="dot" :class="{ lit: row > 7 - week.height }"
                :style="{ '--row': 7 - row }"></i>
            </button>
          </template>
        </div>
      </Transition>
      <div class="months" aria-hidden="true">
        <template v-for="(week, col) in group" :key="col">
          <span v-if="week.month" :style="{ gridColumn: (col + 1) + ' / span 2' }">{{ week.month }}月</span>
        </template>
      </div>
    </div>
    <div v-if="tip" ref="tooltip" role="tooltip" class="tooltip">
      <span>{{ tip.label }}</span><strong>{{ tip.value }}</strong>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { activityCalendar, activityChart } from '../../utils/patientActivity'

const props = defineProps({
  data: { type: Object, required: true },
  mode: { type: String, required: true }
})
const labels = { day: '每日 Token 用量', week: '每周 Token 用量', sum: '年初至各周末的累计 Token 用量' }
const mobile = window.matchMedia('(max-width: 650px)')
const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)')
const compact = ref(mobile.matches)
const root = ref(null)
const tooltip = ref(null)
const focused = ref(null)
const active = ref(null)
const calendar = computed(() => activityCalendar(props.data))
const chart = computed(() => activityChart(calendar.value, props.mode, compact.value))
const tip = computed(() => chart.value.points[active.value])
const delay = (column, group) => Math.round(column / group.length * 390) + 'ms'

function pointAttrs(index) {
  const point = chart.value.points[index]
  if (!point) return { 'aria-hidden': true }
  return {
    'data-point': index, 'data-active': active.value === index || undefined,
    'aria-label': point.label + '，' + point.value,
    tabindex: index === (focused.value ?? chart.value.points.length - 1) ? 0 : -1
  }
}

function hideTip() { active.value = null }
function leavePlot(el) {
  // 淡出的格子仍在 DOM 中，不能用旧索引查询新视图。
  el.inert = true
  hideTip()
}
function leave(e) { if (e.pointerType !== 'touch') hideTip() }
function move(e) {
  // 仅真实移动指针时悬浮。打开弹窗或换图时，静止的鼠标不应遮挡标题。
  if (e.pointerType !== 'touch') return showPoint(e)
  // 触屏允许横向滑动查看相邻日期，纵向仍可滚动弹窗。
  if (e.buttons) showPoint(e, document.elementFromPoint(e.clientX, e.clientY))
}
async function showPoint(e, target = e.target) {
  const button = target?.closest('[data-point]')
  if (!button || button.closest('[inert]') || !root.value.contains(button)) return hideTip()
  const index = Number(button.dataset.point)
  if (e.type === 'focusin') focused.value = index
  if (index === active.value) return
  active.value = index
  await nextTick()
  if (!tooltip.value || active.value !== index) return
  // 横向钳制到弹窗内，纵向空间不足时翻到格子下方。
  const box = tooltip.value
  const cell = button.getBoundingClientRect()
  const panel = root.value.closest('dialog').getBoundingClientRect()
  const area = root.value.getBoundingClientRect()
  const x = cell.left + cell.width / 2
  const left = Math.max(panel.left + 9, Math.min(x - box.offsetWidth / 2, panel.right - box.offsetWidth - 9))
  const top = cell.top - box.offsetHeight - 9
  box.style.left = Math.round(left - area.left) + 'px'
  box.style.top = Math.round((top < panel.top + 5 ? cell.bottom + 9 : top) - area.top) + 'px'
}
function navigate(e) {
  const point = e.target.dataset.point
  if (point == null) return
  const col = props.mode === 'day' ? 7 : 1
  const last = chart.value.points.length - 1
  const steps = { ArrowDown: 1, ArrowUp: -1, ArrowLeft: -col, ArrowRight: col, Home: -last, End: last }
  if (!Object.hasOwn(steps, e.key)) return
  e.preventDefault()
  const next = Math.max(0, Math.min(last, Number(point) + steps[e.key]))
  root.value.querySelector('[data-point="' + next + '"]')?.focus()
}
function resize() {
  compact.value = mobile.matches
  hideTip()
}
function outside(e) {
  if (!root.value.contains(e.target)) hideTip()
}
watch(chart, () => {
  hideTip()
  focused.value = null
})
onMounted(() => {
  window.addEventListener('resize', resize)
  document.addEventListener('pointerdown', outside)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', resize)
  document.removeEventListener('pointerdown', outside)
})
defineExpose({ hideTip })
</script>

<style scoped>
.chart {
  --space: 2px;
  --cols: 53;
  --wait: 0ms;
  --row: 0;
  --tone: var(--activity-empty);
  position: relative;
  margin: 0 -1px;
  user-select: none;
}
.band + .band { margin-top: 17px; }
.matrix, .months {
  display: grid;
  grid-template-columns: repeat(var(--cols), minmax(0, 1fr));
}
.matrix { isolation: isolate; }
.plot-leave-active { transition: opacity .14s ease-out; }
.plot-leave-to { opacity: 0; }
.week, .bar { display: grid; grid-template-rows: repeat(7, 1fr); grid-template-columns: minmax(0, 1fr); min-width: 0; }
.bar { --tone: var(--activity-bar-empty); }
.matrix button {
  border: 0;
  padding: 0;
  border-radius: 0;
  background: transparent;
  min-width: 0;
  position: relative;
  width: 100%;
  cursor: pointer;
  touch-action: pan-y;
  -webkit-tap-highlight-color: transparent;
}
.matrix button:disabled { pointer-events: none; }
.cell:disabled { --tone: var(--activity-bar-empty); opacity: .72; }
.bar:disabled { opacity: .72; }
.cell, .dot, .void { display: block; position: relative; width: 100%; aspect-ratio: 1; }
.cell::before, .dot::before {
  content: '';
  position: absolute;
  inset: calc(var(--space) / 2);
  background: var(--tone);
  border-radius: 26%;
  animation: tile-in .24s var(--ease) backwards;
  animation-delay: calc(var(--wait) + var(--row) * 14ms);
  transition: background-color .14s var(--ease), box-shadow .15s var(--ease);
}
.tone-1 { --tone: var(--activity-low); }
.tone-2 { --tone: var(--activity-mid); }
.tone-3, .lit { --tone: var(--activity-high); }
.tone-4 { --tone: var(--activity-peak); }
.matrix .cell:is([data-active], :focus-visible) { outline: none; z-index: 2; }
.cell:not([class*="tone-"]):is([data-active], :focus-visible) { --tone: var(--activity-hover); }
.cell[class*="tone-"]:is([data-active], :focus-visible) { --tone: var(--activity-hover-lit); }
.cell:focus-visible::before {
  box-shadow: 0 0 0 1.5px var(--white);
}
.bar:is([data-active], :focus-visible) .lit { --tone: var(--activity-hover-lit); }
.bar:is([data-active], :focus-visible) .dot:not(.lit) { --tone: var(--activity-hover); }
.matrix .bar:focus-visible { outline: 1px solid var(--white); outline-offset: 0; border-radius: 3px; }
@keyframes tile-in { from { opacity: 0; transform: scale(.58); } }
.months { margin-top: 9px; color: var(--activity-muted); line-height: 1.5; font-size: 12px; }
.months span { white-space: nowrap; padding-left: 1px; }
.tooltip {
  position: absolute;
  z-index: 6;
  pointer-events: none;
  background: var(--activity-popup);
  border: 1px solid color-mix(in srgb, var(--white) 12%, transparent);
  border-radius: 12px;
  box-shadow: 0 6px 22px color-mix(in srgb, var(--mask-black) 34%, transparent);
  padding: 9px 13px;
  color: var(--activity-text);
  font-weight: 500;
  white-space: nowrap;
  line-height: 1.45;
  font-size: 13px;
  animation: tip-in .15s var(--ease);
}
.tooltip strong { display: block; color: var(--activity-muted); font-size: 13px; font-weight: 460; font-variant-numeric: tabular-nums; margin-top: 2px; }
@keyframes tip-in { from { opacity: 0; transform: translateY(3px); } }
@media (max-width: 780px) {
  .chart { --space: 1.85px; }
}
@media (max-width: 650px) {
  .months { font-size: 11.5px; margin-top: 5px; }
  .band + .band { margin-top: 13px; }
}
</style>
