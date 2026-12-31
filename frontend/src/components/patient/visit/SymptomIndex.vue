<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch, nextTick, toRef, useId } from 'vue'
import {
  indexNames,
  indexDepts,
  indexLinks,
  symptomsForDepartment,
  selectSymptom,
  selectDepartment
} from '../../../utils/visitIndex'
import Candidates from './Candidates.vue'
import { Icon } from './Icon'
import { useVisit } from './portal'

const { state, go } = useVisit()
const groupStarts = { 头痛: '头部与颈肩', 咳嗽: '胸腹部', 皮肤发痒: '皮肤与腰腿' }
const deptStarts = { 消化内科: '内科', 骨科: '其他专科' }
const selection = toRef(state, 'selection')
const pairs = computed(() => indexLinks(selection.value))
const mobile = matchMedia('(max-width:820px)')
const compact = ref(mobile.matches)
const grid = ref(null)
const paths = ref([])
const marker = 'endpoint-' + useId()
let observer, trigger

function choose(name, event) {
  if (event) trigger = event.currentTarget
  state.area = ''
  selection.value = selectDepartment(name, selection.value)
}
function change(name, event) {
  if (event) trigger = event.currentTarget
  state.area = ''
  const current = selection.value
  const next = current?.sample === name ? null : selectSymptom(name)
  // 先选科室再点关联症状时，索引列与右栏快捷按钮保留同一份主动选择。
  selection.value = !compact.value && current?.department && symptomsForDepartment(current.department).includes(name)
    ? selectDepartment(current.department, next)
    : next
  if (compact.value && selection.value) nextTick(reveal)
}
function clear() {
  selection.value = null
  if (trigger?.isConnected) trigger.focus({ preventScroll: true })
}
function reveal() {
  const button = grid.value?.querySelector('.sym-active')
  const detail = grid.value?.querySelector('.choices')
  if (!button || !detail) return
  const top = button.getBoundingClientRect().top - (document.querySelector('.mast')?.offsetHeight || 0) - 12
  const bottom = detail.getBoundingClientRect().bottom - innerHeight + 14
  const amount = top < 0 ? top : Math.min(top, Math.max(0, bottom))
  if (Math.abs(amount) > 1)
    scrollBy({
      top: amount,
      behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth'
    })
}
function draw() {
  if (!grid.value || compact.value || !pairs.value.length) {
    paths.value = []
    return
  }
  const root = grid.value
  const bounds = root.getBoundingClientRect()
  paths.value = pairs.value.map(([name, dept]) => {
    const a = root.querySelector('[data-symptom="' + name + '"] span').getBoundingClientRect()
    const b = root.querySelector('[data-dept="' + dept + '"] span').getBoundingClientRect()
    const x = Math.round(a.right - bounds.left + 12),
      y = Math.round(a.top + a.height / 2 - bounds.top)
    const x2 = Math.round(b.left - bounds.left - 13),
      y2 = Math.round(b.top + b.height / 2 - bounds.top)
    const mid = Math.round((x + x2) / 2)
    return 'M' + x + ' ' + y + ' C' + mid + ' ' + y + ' ' + mid + ' ' + y2 + ' ' + x2 + ' ' + y2
  })
}
function resize() {
  compact.value = mobile.matches
}
onMounted(() => {
  mobile.addEventListener('change', resize)
  observer = new ResizeObserver(draw)
  observer.observe(grid.value)
  document.fonts.ready.then(draw)
})
onBeforeUnmount(() => {
  observer?.disconnect()
  mobile.removeEventListener('change', resize)
})
watch([pairs, compact], draw, { flush: 'post' })
</script>
<template>
  <section id="visit-symptoms" class="visit-index" tabindex="-1" aria-labelledby="sym-title">
    <div class="index-left">
      <div class="kicker">症状索引</div>
      <h2 id="sym-title">从症状 <strong>找科室</strong></h2>
      <p class="index-intro">点选常见症状，查看相关科室和位置。<br />科室关联仅供参考。</p>
      <div class="match-grid" ref="grid">
        <div class="matrix-col">
          <h3 class="sr">常见症状</h3>
          <Candidates
            v-if="compact && selection && !selection.sample"
            :selection="selection"
            compact
            @clear="clear"
          />
          <template v-for="name in indexNames" :key="name">
            <h4 v-if="groupStarts[name]">{{ groupStarts[name] }}</h4>
            <button
              :class="{ 'sym-active': selection?.sample === name, linked: pairs.some(([s]) => s === name) }"
              :data-symptom="name"
              :aria-pressed="selection?.sample === name"
              :aria-expanded="compact ? selection?.sample === name : undefined"
              @click="change(name, $event)"
            >
              <span>{{ name }}</span>
            </button>
            <Candidates
              v-if="compact && selection?.sample === name"
              compact
              :selection="selection"
              @choose="choose"
              @clear="clear"
            />
          </template>
        </div>
        <div class="matrix-col dept-col" v-if="!compact">
          <h3>候选科室</h3>
          <template v-for="name in indexDepts" :key="name">
            <h4 v-if="deptStarts[name]">{{ deptStarts[name] }}</h4>
            <button
              :data-dept="name"
              :class="{ linked: pairs.some(([, d]) => d === name) }"
              :aria-pressed="selection?.department === name"
              @click="choose(name, $event)"
            >
              <span>{{ name }}</span>
            </button>
          </template>
        </div>
        <svg v-if="!compact" aria-hidden="true" class="relation" width="100%" height="100%">
          <defs>
            <marker
              :id="marker"
              markerWidth="5"
              markerHeight="5"
              refX="2.5"
              refY="2.5"
              markerUnits="userSpaceOnUse"
            >
              <rect width="5" height="5" fill="currentColor" />
            </marker>
          </defs>
          <path
            v-for="(d, i) in paths"
            :key="d"
            :d="d"
            pathLength="1"
            fill="none"
            stroke="currentColor"
            stroke-width="1"
            :marker-start="'url(#' + marker + ')'"
            :marker-end="'url(#' + marker + ')'"
            :style="{ animationDelay: i * 95 + 'ms' }"
          />
        </svg>
      </div>
      <a class="line-link" href="/departments" @click.prevent="go('departments')"
        >全部科室 <Icon name="ArrowUpRight" size="16"
      /></a>
    </div>
    <aside class="index-right" v-if="!compact" aria-label="科室位置">
      <Candidates :selection="selection" @choose="choose" @pick="change" @clear="clear" />
    </aside>
  </section>
</template>
<style scoped>
.visit-index {
  --index-width: min(calc(100% - 2 * var(--paper-margin)), 1152px);
  --index-space: clamp(78px, 8.32vw, 112px);
  --gutter: clamp(28px, 3.2vw, 44px);
  display: grid;
  grid-template-columns: minmax(0, 1fr) var(--index-width) minmax(0, 1fr);
  background: var(--navy);
  color: var(--navy);
}
.index-left,
.index-right {
  padding-block: var(--index-space);
  grid-row: 1;
  grid-column: 2;
}
.visit-index:before {
  content: '';
  grid-row: 1;
  grid-column: 1;
  background: var(--ivory);
}
.index-left {
  width: 69.1%;
  background: var(--ivory);
  padding-right: var(--gutter);
}
.index-right {
  margin-left: 69.1%;
  padding-left: var(--gutter);
  color: var(--ivory);
  min-width: 0;
}
.index-right > .choices {
  position: sticky;
  top: var(--index-space);
}
.index-left .kicker,
.matrix-col h3,
.matrix-col h4 {
  color: var(--muted);
  font-weight: 470;
  letter-spacing: 0.19em;
  font-size: 14px;
  line-height: 1.5;
}
#sym-title {
  font-size: clamp(37px, 3.7vw, 50px);
  letter-spacing: 0.125em;
  line-height: 1.22;
  margin: 23px 0 22px;
  font-weight: 260;
}
#sym-title strong {
  font-weight: 580;
}
.index-intro {
  font-size: clamp(17px, 1.48vw, 20px);
  font-weight: 310;
  line-height: 1.68;
  letter-spacing: 0.03em;
  color: var(--ink-2);
}
.match-grid {
  display: grid;
  grid-template-columns: 56% 44%;
  position: relative;
  margin: clamp(33px, 3.7vw, 48px) 0 28px;
}
.matrix-col {
  display: flex;
  flex-direction: column;
  align-items: start;
}
.matrix-col h4 {
  color: var(--wire);
  margin: 29px 0 8px;
}
.matrix-col h3.sr + h4 {
  margin-top: 0;
}
.matrix-col > button {
  font-size: 17px;
  letter-spacing: 0.035em;
  font-weight: 320;
  line-height: 1.6;
  min-height: 37px;
  justify-self: start;
  color: var(--muted);
  transition:
    color 0.24s,
    font-weight 0.28s;
}
.dept-col > button {
  min-height: 34px;
  font-size: 16px;
}
.matrix-col > button:is(.linked, :hover, :focus-visible) {
  color: var(--navy);
  font-weight: 530;
}
.relation {
  position: absolute;
  inset: 0;
  pointer-events: none;
  overflow: visible;
  color: var(--wire);
}
.relation path {
  stroke-dasharray: 1;
  animation: draw-curve 0.9s cubic-bezier(0.22, 1, 0.28, 1) both;
}
@keyframes draw-curve {
  from {
    stroke-dashoffset: 1;
  }
  to {
    stroke-dashoffset: 0;
  }
}
@media (max-width: 1100px) {
  .index-left {
    width: 65%;
  }
  .index-right {
    margin-left: 65%;
  }
}
@media (max-width: 820px) {
  .visit-index {
    display: block;
    padding: 48px var(--paper-margin) 54px;
    background: var(--ivory);
  }
  .index-left {
    width: 100%;
    padding: 0;
  }
  .index-left .kicker,
  .matrix-col h4 {
    font-size: 13px;
    letter-spacing: 0.15em;
  }
  #sym-title {
    font-size: clamp(26px, 6.6vw, 36px);
    margin: 18px 0;
    letter-spacing: 0.09em;
  }
  .index-intro {
    font-size: 15px;
    line-height: 1.78;
  }
  .index-intro br {
    display: none;
  }
  .match-grid {
    display: block;
    margin: 31px 0 24px;
  }
  .matrix-col {
    align-items: stretch;
  }
  .matrix-col > button {
    width: 100%;
    text-align: left;
    border-top: 1px solid color-mix(in srgb, var(--navy) 15%, transparent);
    min-height: 48px;
    font-size: 16px;
    font-weight: 350;
    color: var(--ink-2);
  }
}
</style>
