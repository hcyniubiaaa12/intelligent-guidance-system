<template>
  <div class="p-scene" :class="{ 'is-evening': evening, 'is-walking': walking, 'is-outside': !floor }">
    <div ref="viewport" class="p-scene__viewport" @pointerdown="explored = true" @wheel.passive="explored = true" />
    <section v-if="unavailable" class="p-scene__fallback" aria-label="楼层索引">
      <p role="status">暂时无法显示 3D 模型，已切换到楼层索引。</p>
      <div ref="floorIndex" class="p-scene__index">
        <div v-for="level in directory" :key="level.name" :class="{ 'is-current': level.rows.some(r => r.id === selected.id) }">
          <strong>{{ level.name }}</strong>
          <div>
            <button v-for="row in level.rows" :key="row.id" type="button" :aria-pressed="selected.id === row.id"
              @click="emit('select', row)">{{ row.name }}</button>
          </div>
        </div>
      </div>
    </section>
    <p v-else-if="!ready" class="p-scene__loading" role="status">正在加载医院模型…</p>
    <WalkControls v-else-if="walking" :state="status" :selected="selected" @exit="endWalk" @next-stop="endWalk(true)" @command="command" />
    <template v-else>
      <div class="p-scene__wings p-switch" :class="{ 'is-second': building === 'emergency' }" role="group" aria-label="选择楼栋">
        <button v-for="(entry, key) in BUILDINGS" :key="key" type="button" :aria-pressed="building === key"
          @click="emit('building', key)">{{ entry.name }}</button>
      </div>
      <p v-if="!explored" class="p-scene__hint" aria-hidden="true">
        拖动旋转<span> · 滚轮缩放</span><span> · 双指缩放</span>
      </p>
      <div class="p-scene__floors" role="group" aria-label="选择楼层">
        <button type="button" :aria-pressed="!floor" @click="floorView(0)">院区</button>
        <div ref="levelBar" class="p-scene__levels">
          <button type="button" v-for="f in BUILDINGS[building].levels" :key="f"
            :aria-pressed="floor === f" @click="floorView(f)">{{ f }}F</button>
        </div>
      </div>
      <div class="p-scene__views">
        <button type="button" @click="explored = true; viewer?.control(floor ? 'plan' : 'entrance')">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 4h18v16H3zM3 13h7V4m5 16v-9h6"/></svg>
          {{ floor ? '俯视' : '正门' }}
        </button>
        <button type="button" :aria-pressed="evening" aria-label="傍晚光照" @click="toggleLight">
          <svg v-if="evening" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.4 1.4M17.6 17.6 19 19M5 19l1.4-1.4M17.6 6.4 19 5M7 12a5 5 0 1 0 10 0 5 5 0 1 0-10 0"/></svg>
          <svg v-else viewBox="0 0 24 24" aria-hidden="true"><path d="M20 15a9 9 0 0 1-11-12 9 9 0 1 0 11 12Z"/></svg>
          {{ evening ? '日间' : '傍晚' }}
        </button>
      </div>
      <button v-if="route" ref="walkButton" type="button" class="p-scene__play" @click="beginWalk">
        <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="14" cy="4" r="2"/><path d="m5 13 2-4 5-2 3 5 4 1M12 8l-2 6 5 3v5M10 14l-2 5-4 2"/></svg>
        自由行走
      </button>
      <div class="p-scene__controls" role="group" aria-label="调整视角">
        <button v-for="c in controls" :key="c.label" type="button" :aria-label="c.label" :title="c.label" @click="viewer?.control(c.action)">
          <svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" stroke-width="2" aria-hidden="true">
            <path :d="c.path" />
          </svg>
        </button>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { BUILDINGS } from '../../../utils/hospitalLocation'
import WalkControls from './WalkControls.vue'

const props = defineProps({
  building: { type: String, required: true },
  rows: { type: Array, required: true },
  floor: { type: Number, required: true },
  selected: { type: Object, required: true },
  origin: Object,
  route: Object
})
const emit = defineEmits(['floor', 'select', 'unavailable', 'building', 'walking', 'next-stop'])
const viewport = ref(null)
const ready = ref(false)
const unavailable = ref(false)
const evening = ref(false)
const explored = ref(false)
const walking = ref(false)
const status = ref(null)
const walkButton = ref(null)
const floorIndex = ref(null)
const levelBar = ref(null)
const directory = computed(() => Object.entries(BUILDINGS).flatMap(([key, b]) =>
  Array.from({ length: b.levels }, (_, i) => ({
    name: b.name + ' ' + (i + 1) + 'F',
    rows: props.rows.filter(row => row.building === key && row.floor === i + 1)
  })).filter(l => l.rows.length)
))
const controls = [
  { label: '缩小', action: 'out', path: 'M5 12h14' },
  { label: '放大', action: 'in', path: 'M5 12h14M12 5v14' },
  { label: '向左旋转', action: 'left', path: 'M4 4v6h6M4 10a8 8 0 1 1 1 7' },
  { label: '向右旋转', action: 'right', path: 'M20 4v6h-6m6 0a8 8 0 1 0-1 7' },
  { label: '重置视角', action: 'reset', path: 'M12 2v4m0 12v4M2 12h4m12 0h4M5 12a7 7 0 1 0 14 0 7 7 0 1 0-14 0M11 12h2' }
]
let viewer
defineExpose({
  focusRoom() { viewer?.control('focus') },
  focusBuilding() { viewer?.control('building') },
  cancelWalk: endWalk
})
async function floorView(floor) {
  emit('floor', floor)
  await nextTick()
  if (!floor) viewer?.control('reset')
}
function command(action, value) {
  viewer?.walkCommand(action, value)
}
function beginWalk() {
  if (!viewer) return
  walking.value = true
  emit('walking', true)
}
async function endWalk(continueFromHere = false) {
  const arrived = status.value?.arrived
  walking.value = false
  status.value = null
  emit('walking', false)
  if (continueFromHere && arrived) return emit('next-stop')
  await nextTick()
  walkButton.value?.focus({ preventScroll: true })
}
function toggleLight() {
  evening.value = !evening.value
  viewer?.setEvening(evening.value)
}
function fallback() {
  walking.value = false
  emit('unavailable')
  unavailable.value = true
  viewer?.dispose()
  viewer = null
}
onMounted(async () => {
  try {
    const { createHospital } = await import('./viewer')
    if (!viewport.value) return
    viewer = createHospital(viewport.value, props.rows, (row) => emit('select', row), fallback, value => { status.value = value })
    viewer.update(props)
    ready.value = true
  } catch {
    fallback()
  }
})
watch(() => [props.building, props.floor, props.selected, props.origin, walking.value], () => {
  viewer?.update(props, walking.value)
})
watch([ready, () => props.floor, () => props.building, walking], async () => {
  await nextTick()
  const bar = levelBar.value
  if (!bar) return
  const el = bar.querySelector('[aria-pressed="true"]')
  bar.scrollLeft = el ? el.offsetLeft - (bar.clientWidth - el.clientWidth) / 2 : 0
  bar.scrollTop = el ? el.offsetTop - (bar.clientHeight - el.clientHeight) / 2 : 0
})
watch([unavailable, () => props.selected], async () => {
  if (!unavailable.value) return
  await nextTick()
  floorIndex.value?.querySelector('[aria-pressed="true"]')?.scrollIntoView({ block: 'nearest' })
})
onBeforeUnmount(() => viewer?.dispose())
</script>

<style scoped>
.p-scene { position: relative; min-height: 0; flex: 1; }
.p-scene__hint {
  pointer-events: none; position: absolute; bottom: 27px; right: 24px;
  font-size: 13px; color: var(--ink-2);
}
.p-scene__hint span:last-child { display: none; }
@media (pointer: coarse) {
  .p-scene__hint span:first-child { display: none; }
  .p-scene__hint span:last-child { display: inline; }
}
.p-scene:not(.is-walking) { margin: 0 12px; border-radius: var(--r-md); overflow: hidden; }
.p-scene.is-walking { overflow: hidden; }
.p-scene::before {
  content: ''; position: absolute; inset: 0; background: var(--building-dusk);
  opacity: 0; border-radius: var(--r-lg); transition: opacity .32s ease-out;
}
.p-scene.is-evening::before { opacity: 1; }
.p-scene__viewport { position: absolute; inset: 0; overflow: hidden; }
.p-scene__viewport :deep(canvas) { display: block; width: 100%; height: 100%; touch-action: none; cursor: grab; }
.p-scene__viewport :deep(canvas:active) { cursor: grabbing; }
.p-scene__viewport :deep(.p-scene__pin) {
  --offset-x: 0px;
  --offset-y: 25px;
  --stem-length: 25px;
  --stem-angle: 0rad;
  position: absolute; transform: translate(calc(-50% + var(--offset-x)), calc(-100% - var(--offset-y)));
  padding: 7px 13px; width: max-content; max-width: 48%; border: 1px solid var(--surface); border-radius: var(--r-full);
  color: var(--ink); font-size: 13px; font-weight: 650; cursor: pointer;
  line-height: 1.35; overflow-wrap: anywhere; box-shadow: var(--sh-control);
  background: var(--surface-glass-strong);
}
.p-scene__viewport :deep(.p-scene__pin.is-origin) { color: var(--on-leaf); background: var(--route-start); }
.p-scene__viewport :deep(.p-scene__pin.is-active) { color: var(--on-leaf); background: var(--building-active); font-size: 15px; }
.p-scene__viewport :deep(.p-scene__pin::after) {
  content: ''; position: absolute; height: var(--stem-length); width: 2px; top: 100%; left: calc(50% - 1px);
  pointer-events: none; transform-origin: 50% 0; transform: rotate(var(--stem-angle));
  background: var(--surface); box-shadow: 0 0 4px var(--leaf);
}
.p-scene__viewport :deep(.p-scene__pin::before) {
  content: ''; position: absolute; height: 10px; width: 10px; pointer-events: none;
  top: calc(100% + var(--offset-y) - 6px); left: calc(50% - var(--offset-x) - 7px);
  background: var(--leaf); border: 2px solid var(--surface); border-radius: 50%; box-shadow: var(--sh-control);
}
.p-scene__viewport :deep(.p-scene__pin.is-origin::before) { background: var(--route-start); }
.p-scene__fallback {
  position: absolute; inset: 12px 16px; display: flex; min-height: 0; flex-direction: column;
  align-items: center; gap: 12px; color: var(--ink-2); font-size: 14px;
}
.p-scene__index { width: min(100%, 660px); overflow: auto; overscroll-behavior: contain; }
.p-scene__index > div {
  display: grid; grid-template-columns: 5em minmax(0, 1fr); gap: 8px; align-items: center;
  background: var(--surface-glass); padding: 8px; border: 1px solid transparent; border-radius: var(--r-md);
}
.p-scene__index > div + div { margin-top: 7px; }
.p-scene__index > div.is-current { border-color: var(--leaf-line); }
.p-scene__index strong { text-align: center; color: var(--leaf-deep); font-size: 16px; }
.p-scene__index > div > div { display: flex; flex-wrap: wrap; gap: 4px; }
.p-scene .p-scene__index button { width: auto; height: auto; min-height: 40px; padding: 4px 8px; border-radius: var(--r-sm); overflow-wrap: anywhere; }
.p-scene__loading {
  position: absolute; top: 50%; left: 50%; transform: translate(-50%, -50%);
  width: 90%; text-align: center; color: var(--ink-2);
}
.p-scene__floors, .p-scene__controls { position: absolute; display: flex; }
.p-scene__floors {
  flex-direction: column; gap: 6px; right: 18px; top: 50%; transform: translateY(-50%);
  max-height: calc(100% - 140px); align-items: center;
}
.p-scene__levels {
  position: relative; display: flex; flex-direction: inherit; gap: inherit;
  overflow: auto; overscroll-behavior: contain; padding: 3px;
}
.p-scene__controls {
  gap: 2px; bottom: 10px; left: 50%; transform: translateX(-50%); background: var(--surface-glass-strong);
  padding: 3px; border-radius: var(--r-full); box-shadow: var(--sh-control);
}
.p-scene button {
  display: grid; place-items: center; background: none; border: 0; color: var(--leaf-deep);
  width: 44px; height: 44px; border-radius: var(--r-full); font-size: 14px; font-weight: 650; cursor: pointer;
  transition: background .2s, transform .24s var(--ease-out);
}
.p-scene .p-scene__play {
  display: inline-flex; align-items: center; justify-content: center; gap: 4px; width: auto;
  min-width: 78px; height: 40px; padding: 0 17px; border-radius: var(--r-full);
  position: absolute; left: 24px; bottom: 15px; background: var(--building-active);
  color: var(--on-leaf); box-shadow: var(--sh-control);
}
.p-scene .p-scene__play:hover { background: var(--building-active-hover); }
.p-scene__play svg { width: 20px; stroke: currentColor; fill: none; stroke-linecap: round; stroke-linejoin: round; stroke-width: 1.9; }
.p-scene__views { position: absolute; top: 10px; right: 18px; display: flex; gap: 6px; }
.p-scene__views button {
  display: inline-flex; justify-content: center; align-items: center; gap: 5px; padding: 0 12px; width: auto;
  height: 39px; white-space: nowrap; font-size: 13px; background: var(--surface-glass-strong); box-shadow: var(--sh-control);
}
.p-scene__views svg { width: 17px; height: 17px; fill: none; stroke: currentColor; stroke-width: 1.8; stroke-linejoin: round; stroke-linecap: round; }
.p-scene__floors button {
  flex: none; width: 48px; height: 37px; background: var(--surface-glass-strong);
  border: 1px solid var(--surface); border-radius: var(--r-sm); box-shadow: var(--sh-control);
}
.p-scene button:hover { background: var(--leaf-soft); transform: var(--hover-lift); }
.p-scene button[aria-pressed="true"] { background: var(--building-active); color: var(--on-leaf); }
.p-scene__wings {
  position: absolute; top: 10px; left: 14px; padding: 3px;
  background: var(--surface-glass-strong); box-shadow: var(--sh-control);
}
.p-scene__wings::before { background: var(--building-active); }
.p-scene .p-scene__wings button {
  width: auto; min-height: 34px; height: 34px; padding: 0 15px; white-space: nowrap;
  background: none; transform: none; transition: color .18s;
}
.p-scene:is(.is-outside, .is-evening) .p-scene__hint { background: var(--surface-glass-strong); padding: 5px 11px; bottom: 17px; border-radius: var(--r-full); }
@container (max-width: 800px) or (max-height: 746px) {
  .p-scene:not(.is-walking) { margin: 0; border-radius: 0; }
  .p-scene__fallback { inset: 8px 12px; font-size: 13px; gap: 8px; }
  .p-scene__index > div { padding: 4px; }
  .p-scene .p-scene__index button { font-size: 13px; padding-inline: 6px; }
  .p-scene__floors {
    top: 0; left: 0; right: 0; transform: none; flex-direction: row;
    gap: 4px; padding: 3px 5px; max-height: none; justify-content: center;
  }
  .p-scene__views { top: auto; bottom: 54px; right: 10px; gap: 4px; }
  .p-scene__views button { height: 34px; font-size: 12px; padding: 0 10px; }
  .p-scene__controls { bottom: 5px; padding: 1px; }
  .p-scene__controls button { height: 39px; }
  .p-scene__floors button { width: clamp(39px, 10vw, 47px); height: 33px; font-size: 13px; }
  .p-scene__wings { top: 49px; left: 8px; }
  .p-scene .p-scene__wings button { font-size: 12px; height: 30px; min-height: 30px; padding: 0 10px; }
  .p-scene__hint, .p-scene.is-outside .p-scene__hint { display: none; }
  .p-scene .p-scene__play { left: 10px; bottom: 54px; font-size: 13px; height: 34px; padding-inline: 11px; }
}
@container (max-height: 510px) and (min-width: 558px) {
  .p-scene__wings { top: 45px; grid-template-columns: 1fr; border-radius: var(--r-md); }
  .p-scene__wings::before { width: calc(100% - 6px); height: calc(50% - 3px); border-radius: var(--r-full); }
  .p-scene__wings.is-second::before { transform: translateY(100%); }
  .p-scene__controls button { width: 36px; }
  .p-scene__viewport :deep(.p-scene__pin) { padding: 4px 8px; font-size: 12px; }
  .p-scene__views { top: 46px; bottom: auto; flex-direction: column; right: 5px; }
  .p-scene__views button { padding-inline: 6px; }
  .p-scene__views svg { display: none; }
  .p-scene .p-scene__play { bottom: 7px; left: 5px; padding-inline: 6px; min-width: 0; }
  .p-scene__play svg { display: none; }
}
@supports not selector(::-webkit-scrollbar) {
  .p-scene__levels { scrollbar-width: thin; }
}
.p-scene__levels::-webkit-scrollbar { width: 4px; height: 4px; }
.p-scene__levels::-webkit-scrollbar-thumb { background: var(--ink-3); border-radius: 4px; }
</style>
