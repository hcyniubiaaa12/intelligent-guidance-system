<template>
  <div ref="root" class="chart" role="group" :aria-label="data.year + ' 年' + labels[mode]"
    @pointerleave="leave" @pointerdown="showPoint" @pointermove="move"
    @pointercancel="hideTip" @focusin="showPoint" @focusout="hideTip" @keydown="navigate">
    <div v-for="(group, band) in chart.bands" :key="data.year + '-' + mode + '-' + band"
      class="band" :style="{ '--cols': group.length }">
      <div class="matrix">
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
      <div class="months" aria-hidden="true">
        <template v-for="(week, col) in group" :key="col">
          <span v-if="week.month" :style="{ gridColumn: (col + 1) + ' / span 2' }">{{ week.month }}月</span>
        </template>
      </div>
    </div>
    <div v-if="tip" ref="tooltip" role="tooltip" class="tooltip">
      {{ tip.label }}<strong>{{ tip.value }}</strong>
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
const compact = ref(mobile.matches)
const root = ref(null)
const tooltip = ref(null)
const focused = ref(null)
const active = ref(null)
const calendar = computed(() => activityCalendar(props.data))
const chart = computed(() => activityChart(calendar.value, props.mode, compact.value))
const tip = computed(() => chart.value.points[active.value])
const delay = (column, group) => Math.round(column / group.length * 210) + 'ms'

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
function leave(e) { if (e.pointerType !== 'touch') hideTip() }
function move(e) {
  // 仅真实移动指针时悬浮。打开弹窗或换图时，静止的鼠标不应遮挡标题。
  if (e.pointerType !== 'touch') return showPoint(e)
  // 触屏允许横向滑动查看相邻日期，纵向仍可滚动弹窗。
  if (e.buttons) showPoint(e, document.elementFromPoint(e.clientX, e.clientY))
}
async function showPoint(e, target = e.target) {
  const button = target?.closest('[data-point]')
  if (!button || !root.value.contains(button)) return hideTip()
  const index = Number(button.dataset.point)
  if (e.type === 'focusin') focused.value = index
  if (index === active.value) return
  active.value = index
  await nextTick()
  if (!tooltip.value || active.value !== index) return
  // 限制在弹窗可见区域内，首尾列的箭头仍指向实际格子。
  const box = tooltip.value
  const cell = button.getBoundingClientRect()
  const panel = root.value.closest('dialog').getBoundingClientRect()
  const area = root.value.getBoundingClientRect()
  const x = cell.left + cell.width / 2
  const left = Math.max(panel.left + 9, Math.min(x - box.offsetWidth / 2, panel.right - box.offsetWidth - 9))
  const flip = cell.top - box.offsetHeight - 10 < panel.top
  box.style.left = left - area.left + 'px'
  box.style.top = (flip ? cell.bottom + 10 : cell.top - box.offsetHeight - 10) - area.top + 'px'
  box.style.setProperty('--pointer', Math.max(10, Math.min(x - left, box.offsetWidth - 10)) + 'px')
  box.classList.toggle('flip', flip)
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
  --space: 3px;
  --cols: 53;
  --wait: 0ms;
  --row: 0;
  --tone: var(--activity-empty);
  position: relative;
  margin: 0 -1.5px;
  user-select: none;
}
.band + .band { margin-top: 17px; }
.matrix, .months {
  display: grid;
  grid-template-columns: repeat(var(--cols), minmax(0, 1fr));
}
.matrix { isolation: isolate; }
.week, .bar { display: grid; grid-template-rows: repeat(7, 1fr); grid-template-columns: minmax(0, 1fr); min-width: 0; }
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
.matrix button:disabled { opacity: .53; cursor: default; }
.cell, .dot, .void { display: block; position: relative; width: 100%; aspect-ratio: 1; }
.cell::before, .dot::before {
  content: '';
  position: absolute;
  inset: calc(var(--space) / 2);
  background: var(--tone);
  border-radius: 26%;
  animation: tile-in .34s var(--ease) backwards;
  animation-delay: calc(var(--wait) + var(--row) * 10ms);
}
.tone-1 { --tone: var(--activity-low); }
.tone-2 { --tone: var(--activity-mid); }
.tone-3, .lit { --tone: var(--activity-high); }
.tone-4 { --tone: var(--activity-peak); }
.matrix .cell:is([data-active], :focus-visible) { outline: none; z-index: 2; }
.cell:is([data-active], :focus-visible)::before {
  box-shadow: 0 0 0 1.5px var(--white);
  transform: scale(1.17);
  transition: transform .15s var(--ease);
}
.bar:is([data-active], :focus-visible) .lit { --tone: var(--activity-peak); }
.bar:is([data-active], :focus-visible) .dot:not(.lit) { --tone: var(--activity-hover); }
.matrix .bar:focus-visible { outline: 1px solid var(--white); outline-offset: 0; border-radius: 3px; }
@keyframes tile-in { from { opacity: .08; transform: translateY(3px) scale(.52); } }
.months { margin-top: 8px; color: var(--activity-muted); line-height: 1.5; font-size: 12px; }
.months span { white-space: nowrap; padding-left: 1px; }
.tooltip {
  --pointer: 50%;
  position: absolute;
  z-index: 6;
  pointer-events: none;
  background: var(--white);
  border-radius: 11px;
  box-shadow: 0 6px 24px color-mix(in srgb, var(--night) 27%, transparent);
  padding: 9px 13px;
  color: var(--ink-2);
  white-space: nowrap;
  line-height: 1.5;
  font-size: 12px;
  animation: tip-in .15s var(--ease);
}
.tooltip strong { display: block; color: var(--ink); font-size: 14px; font-weight: 600; font-variant-numeric: tabular-nums; }
.tooltip::after {
  content: '';
  background: inherit;
  position: absolute;
  left: var(--pointer);
  width: 9px;
  height: 9px;
  bottom: -4px;
  transform: translateX(-50%) rotate(45deg);
  border-radius: 1px;
}
.tooltip.flip::after { bottom: auto; top: -4px; }
@keyframes tip-in { from { opacity: 0; transform: translateY(3px); } }
@media (max-width: 780px) {
  .chart { --space: 2.55px; }
}
@media (max-width: 650px) {
  .months { font-size: 11.5px; margin-top: 5px; }
  .band + .band { margin-top: 13px; }
}
</style>
