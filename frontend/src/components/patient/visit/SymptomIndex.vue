<script setup>
import { ref, computed, watch, onMounted, nextTick, onBeforeUnmount } from 'vue'
import { indexNames, indexDepts, symptoms } from '../../../utils/visitIndex'
import { Icon } from './Icon'
import Candidates from './Candidates.vue'
import { useVisit } from './portal'
const visit = useVisit()
const emit = defineEmits(['inspect'])
const groupStarts = { 头痛: '头部与颈肩', 咳嗽: '胸腹部', 皮肤发痒: '皮肤与腰腿' }
const internal = indexDepts.filter((name) => name.endsWith('内科') || name === '风湿免疫科')
const specialty = indexDepts.filter((name) => !internal.includes(name))
const departmentNames = [...internal, ...specialty]
const symptom = ref(visit.state.selection?.sample || '咳嗽')
const related = computed(() => symptoms[symptom.value].names)
const chosen = ref(
  related.value.includes(visit.state.selection?.department)
    ? visit.state.selection.department
    : related.value[0]
)
const grid = ref()
const lines = ref([])
function remember(sample = visit.state.selection?.sample || '') {
  visit.state.selection = { sample, department: chosen.value }
  if (matchMedia('(max-width:760px)').matches) nextTick(revealChoice)
}
// Bring the destination into view on short phones, keeping both ends of the line visible.
function revealChoice() {
  const root = grid.value?.closest('.visit-index')
  if (!root) return
  const bottom = root.querySelector('.index-right').getBoundingClientRect().bottom
  const first = Math.min(
    ...Array.from(
      grid.value.querySelectorAll('.sym-active,.is-related'),
      (el) => el.getBoundingClientRect().top
    )
  )
  const room = first - (document.querySelector('.mast')?.offsetHeight || 0) - 10
  const amount = Math.min(room, bottom - innerHeight)
  if (amount > 1)
    scrollBy({
      top: amount,
      behavior: matchMedia('(prefers-reduced-motion:reduce)').matches ? 'instant' : 'smooth'
    })
}
function change(s) {
  symptom.value = s
  chosen.value = related.value[0]
  remember(s)
}
function draw() {
  if (!grid.value) return
  const bounds = grid.value.getBoundingClientRect()
  const a = grid.value.querySelector('.sym-active span')?.getBoundingClientRect()
  if (!a) return
  lines.value = [...grid.value.querySelectorAll('.is-related i')].map((el) => {
    const b = el.getBoundingClientRect()
    const x = Math.round(a.right - bounds.left + 8),
      y = Math.round(a.top + a.height / 2 - bounds.top)
    const x2 = Math.round(b.left - bounds.left - 5),
      y2 = Math.round(b.top + b.height / 2 - bounds.top)
    const k = Math.round((x2 - x) * 0.53)
    return 'M' + x + ',' + y + ' C' + (x + k) + ',' + y + ' ' + (x2 - k) + ',' + y2 + ' ' + x2 + ',' + y2
  })
}
function choose(d) {
  // A directory lookup must leave the patient's symptom and suggestion intact.
  if (!related.value.includes(d)) return emit('inspect', d)
  chosen.value = d
  remember()
}
let observer
onMounted(() => {
  observer = new ResizeObserver(draw)
  observer.observe(grid.value)
  document.fonts.ready.then(draw)
})
onBeforeUnmount(() => observer?.disconnect())
watch(symptom, () => nextTick(draw))
</script>

<template>
  <section id="visit-symptoms" class="sym-index visit-index" tabindex="-1" aria-labelledby="sym-title">
    <div class="index-left">
      <div class="eyebrow">症状索引</div>
      <h2 id="sym-title">从症状 <strong>找科室</strong></h2>
      <p>点选常见症状，沿连线查看相关科室。<span>仅供参考。</span></p>
      <div class="match-grid" ref="grid">
        <div class="matrix-col">
          <h3>常见症状</h3>
          <template v-for="name in indexNames" :key="name">
            <h4 v-if="groupStarts[name]">{{ groupStarts[name] }}</h4>
            <button
              :aria-pressed="symptom === name"
              :class="{ 'sym-active': symptom === name }"
              @click="change(name)"
            >
              <span>{{ name }}</span
              ><i></i>
            </button>
          </template>
        </div>
        <div class="matrix-col">
          <h3>候选科室</h3>
          <template v-for="name in departmentNames" :key="name">
            <h4 v-if="name === internal[0]">内科</h4>
            <h4 v-if="name === specialty[0]">其他专科</h4>
            <button
              :aria-pressed="name === chosen"
              :class="{ 'is-related': related.includes(name), 'is-current': name === chosen }"
              @click="choose(name)"
            >
              <i></i>{{ name }}
            </button>
          </template>
          <button class="find-all" @click="$router.push('/departments')">
            全部科室<Icon name="ArrowUpRight" size="16" />
          </button>
        </div>
        <svg aria-hidden="true" class="relation" width="100%" height="100%" :key="symptom">
          <path
            v-for="d in lines"
            :key="d"
            :d="d"
            fill="none"
            stroke="currentColor"
            stroke-width="1"
            pathLength="1"
          />
        </svg>
      </div>
    </div>
    <div class="index-right">
      <Candidates
        v-bind="{ symptom, related, chosen }"
        :selection="visit.state.selection"
        @choose="choose"
        @map="visit.map"
        @book="visit.book"
      />
    </div>
  </section>
</template>

<style scoped>
.sym-index {
  display: grid;
  grid-template-columns: 62% 38%;
  color: var(--navy);
  background: var(--ivory);
  border-top: 1px solid color-mix(in srgb, var(--gold) 27%, transparent);
}
.index-left,
.index-right {
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: clamp(65px, 9vh, 135px) 6.1vw;
}
.index-left .eyebrow {
  color: var(--bronze);
}
#sym-title {
  font-size: clamp(38px, 4.15vw, 80px);
  letter-spacing: 0.12em;
  line-height: 1.25;
  margin: 19px 0 14px;
  font-weight: 270;
}
#sym-title strong {
  font-weight: 620;
}
.index-left p {
  font-size: clamp(15px, 1.36vw, 23px);
  font-weight: 390;
  color: var(--ink-2);
  letter-spacing: 0.08em;
}
.index-left p span {
  font-size: 0.78em;
  display: inline-block;
  letter-spacing: 0.04em;
}

.match-grid {
  display: grid;
  grid-template-columns: 45% 37%;
  justify-content: space-between;
  position: relative;
  margin-top: clamp(28px, 4.7vh, 65px);
}
.matrix-col {
  display: flex;
  flex-direction: column;
  gap: 0;
}
.matrix-col h3 {
  font-size: clamp(16px, 1.36vw, 23px);
  letter-spacing: 0.18em;
  color: var(--bronze);
  padding-bottom: 16px;
  margin-bottom: 9px;
  border-bottom: 1px solid var(--sand);
  font-weight: 530;
}
.matrix-col button {
  display: flex;
  align-items: center;
  text-align: left;
  gap: clamp(10px, 1.12vw, 23px);
  font-weight: 400;
  letter-spacing: 0.055em;
  min-height: clamp(43px, 5.71vh, 68px);
  font-size: clamp(16px, 1.48vw, 24px);
  transition:
    color 0.18s,
    transform 0.18s;
  color: var(--ink-2);
}
.matrix-col button i {
  width: 10px;
  height: 10px;
  flex: none;
  border: 1.25px solid var(--wire);
  display: inline-block;
}
.matrix-col:first-child i {
  border: 0;
  border-radius: 50%;
}
.matrix-col button:is(.sym-active, .is-related) {
  font-weight: 620;
  color: var(--navy);
}
.matrix-col button:is(.sym-active, .is-related) i {
  background: var(--focus-gold);
  border-color: transparent;
}
.matrix-col button.is-current i {
  outline: 1px solid var(--focus-gold);
  outline-offset: 3px;
}
.matrix-col button:hover {
  color: var(--copper);
}
.matrix-col button.find-all {
  font-size: clamp(13px, 1.03vw, 17px);
  letter-spacing: 0.09em;
  gap: 6px;
  color: var(--copper);
}
.relation {
  pointer-events: none;
  position: absolute;
  inset: 0;
  color: var(--focus-gold);
}
.relation path {
  stroke-dasharray: 1;
  animation: connect 0.72s var(--ease);
}
@keyframes connect {
  from {
    stroke-dashoffset: 1;
  }
  to {
    stroke-dashoffset: 0;
  }
}
.index-right {
  background: var(--navy);
  color: var(--ivory);
  padding-inline: 4.5vw;
}
@media (max-width: 760px) {
  .sym-index {
    grid-template-columns: 100%;
    min-height: 0;
  }
  .index-left .eyebrow {
    font-size: 11px;
  }
  #sym-title {
    font-size: clamp(28px, 7.8vw, 42px);
    margin: 12px 0;
  }
  .index-left p {
    font-size: 14px;
    letter-spacing: 0.015em;
  }
  .index-left p span {
    font-size: 12px;
  }
  .match-grid {
    grid-template-columns: 43% 41%;
    margin-top: 20px;
  }
  .matrix-col h3 {
    font-size: 14px;
    padding-bottom: 10px;
    letter-spacing: 0.11em;
  }
  .matrix-col button {
    font-size: clamp(14px, 3.7vw, 17px);
    min-height: 41px;
    gap: 10px;
    letter-spacing: 0.03em;
  }
  .matrix-col button i {
    width: 7px;
    height: 7px;
  }
}
.visit-index {
  grid-template-columns: 65.35% 34.65%;
  min-height: min(100svh, 109vw);
  --inset: clamp(63px, 8vw, 138px);
  border: 0;
}
.visit-index .index-left,
.visit-index .index-right {
  justify-content: flex-start;
  padding-block: var(--inset);
}
.visit-index .index-left {
  padding-inline: max(9.43vw, calc(50vw - 790px)) 4.9vw;
}
.visit-index .index-right {
  padding-inline: 3.05vw max(6.25vw, calc(50vw - 790px));
}
.visit-index .eyebrow {
  font-size: clamp(13px, 1.05vw, 21px);
  line-height: 1.6;
  letter-spacing: 0.2em;
  font-weight: 440;
  color: var(--ink-3);
}
.visit-index .relation {
  color: var(--wire);
}
.visit-index .matrix-col button {
  gap: 8px;
  line-height: 1.5;
  letter-spacing: 0.08em;
}
.visit-index .matrix-col button i {
  width: 6px;
  height: 6px;
  border: none;
}
.visit-index .matrix-col:first-child i {
  transform: translateX(-3px);
}
.visit-index .matrix-col button:not(.is-current, .is-related, .sym-active, .find-all) {
  color: var(--ink-3);
  font-weight: 340;
}
.visit-index .matrix-col button:not(.is-current, .is-related, .sym-active):hover {
  color: var(--copper);
}
.visit-index .matrix-col button:is(.sym-active, .is-related) i {
  border-radius: 0;
  background: var(--wire);
}
.visit-index .matrix-col button.is-current i {
  outline: none;
}
.visit-index .matrix-col button.is-current {
  color: var(--navy);
}
.visit-index .matrix-col button.is-related:not(.is-current) {
  font-weight: 500;
}
.visit-index .matrix-col h4 {
  display: none;
}
@media (min-width: 761px) {
  .visit-index #sym-title {
    font-size: clamp(37px, 3.5vw, 71px);
    margin: 19px 0 22px;
  }
  .visit-index .index-left p {
    font-weight: 330;
    line-height: 1.72;
    letter-spacing: 0.042em;
  }
  .visit-index .index-left p span {
    margin-left: 3px;
  }
  .visit-index .match-grid {
    margin-top: clamp(32px, 3.55vw, 67px);
    grid-template-columns: 46% 42.5%;
  }
  .visit-index .matrix-col h3,
  .visit-index .matrix-col h4 {
    margin: 0;
    font-size: clamp(13px, 1.05vw, 20px);
    font-weight: 430;
    color: var(--ink-2);
    letter-spacing: 0.18em;
    padding: 0;
    border: 0;
  }
  .visit-index .matrix-col h4 {
    display: block;
    font-size: clamp(13px, 1vw, 18px);
    color: var(--bronze);
    margin: clamp(20px, 1.85vw, 40px) 0 7px;
  }
  .visit-index .matrix-col button {
    font-size: clamp(16px, 1.26vw, 25px);
    min-height: clamp(37px, 2.65vw, 51px);
  }
  .visit-index .matrix-col:nth-child(2) button:not(.find-all) {
    margin-left: -14px;
  }
  .visit-index .matrix-col button.find-all {
    font-size: clamp(13px, 1.06vw, 20px);
    margin-top: clamp(17px, 1.58vw, 31px);
  }
}
@media (min-width: 761px) and (max-width: 1100px) {
  .visit-index .index-left {
    padding-inline: 6vw 4vw;
  }
  .visit-index .index-right {
    padding-inline: 3vw;
  }
  .visit-index .index-left p {
    letter-spacing: 0.02em;
  }
}
@media (max-width: 760px) {
  .visit-index {
    grid-template-columns: 100%;
    min-height: 0;
  }
  .visit-index .index-left {
    padding: 32px 6vw 22px;
  }
  .visit-index .index-right {
    padding: 24px 6vw 25px;
  }
  .visit-index .matrix-col button {
    min-height: 43px;
    letter-spacing: 0.023em;
  }
  .visit-index .matrix-col:nth-child(2) button:not(.find-all) {
    margin-left: -14px;
  }
  .visit-index .match-grid {
    grid-template-columns: 45% 38%;
  }
  .visit-index .index-left p span {
    margin-left: 2px;
  }
}
</style>
