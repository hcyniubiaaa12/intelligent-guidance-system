<template>
  <div class="p-walk" role="group" aria-label="第一人称漫游">
    <div class="p-walk__top">
      <div class="p-walk__guide">
        <button class="p-walk__compass" type="button" aria-label="面向下一个路线点" :disabled="!state || state.arrived || state.cabin || state.lift === 'riding'" title="面向下一个路线点"
          @click="send('face')">
          <svg viewBox="0 0 24 24" aria-hidden="true" :style="{ transform: 'rotate(' + (state?.arrived ? 0 : state?.angle || 0) + 'deg)' }">
            <path v-if="state?.arrived" d="m4 12 5 5L20 6" fill="none" stroke="currentColor" stroke-width="3"/>
            <path v-else d="M12 1.8 21.3 22 12 17.5 2.7 22Z" fill="currentColor"/>
          </svg>
        </button>
        <div>
          <strong aria-live="polite">{{ state?.hint || '进入院区…' }}</strong>
          <span :title="selected.name">
            <template v-if="selected.simulated">仅模拟 · </template><em v-else-if="!state?.arrived">目的地 · </em>
            {{ BUILDINGS[selected.building].name }} {{ selected.floor }}F<template v-if="!state?.arrived">　{{ selected.name }}</template>
          </span>
        </div>
      </div>
      <div class="p-walk__top-actions">
        <button type="button" title="回到医院大门" @click="send('gate')">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 4v6h6M4 10a8 8 0 1 1 1 7"/></svg>
          回到院门
        </button>
        <button ref="exit" class="p-walk__exit" type="button" aria-label="退出漫游" @click="emit('exit')">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 5l14 14M5 19 19 5"/></svg>
          <span>退出漫游</span>
        </button>
      </div>
    </div>
    <template v-if="state">
      <button v-if="!state.cabin && !state.arrived" class="p-walk__map" type="button" :aria-expanded="mapOpen" aria-label="切换定位小地图"
        @click="mapOpen = !mapOpen">
        <svg v-if="mapOpen" class="p-walk__plan" :viewBox="inside ? '-42 -17 84 34' : '-46 -22 186 88'" aria-hidden="true">
          <template v-if="inside">
            <rect x="-39" y="-14" width="78" height="28" rx="1.5" class="p-walk__outline" />
            <rect v-for="(x, i) in ROOM_X" :key="i" :x="x - 2.28" y="-12.8" width="4.56" height="9.45"
              :class="{ 'is-target': onFloor && selected.slot === i }" rx=".48" />
            <rect x="-5.92" y="-12.8" width="11.84" height="9.45" rx=".59" />
            <path d="M-2.1 -8.1v-2.3l-1.1 1.1m5.3-.3v2.4l1.1-1.1" />
            <rect v-for="s in [-1, 1]" :key="s" :x="s * 24 - 13" y="4.48" width="26" height="1.8" />
          </template>
          <template v-else>
            <g v-for="(b, key) in BUILDINGS" :key="key">
              <rect :x="b.x - 39" y="-16" width="78" height="31" rx="3" :class="{ 'is-target': selected.building === key }"/>
              <text :x="b.x" y="4">{{ b.name }}</text>
            </g>
            <path d="M-39 25h172M-39 46h80m12 0h80" />
          </template>
          <path class="p-walk__direction" :d="line" />
          <circle v-if="waypoint" class="p-walk__end" :cx="waypoint[0] - offset" :cy="waypoint[1]" :r="inside ? 1.61 : 3.14" />
          <g :transform="'translate(' + (state.x - offset) + ' ' + state.z + ') rotate(' + (-state.yaw * 180 / Math.PI) + ') scale(' + (inside ? .74 : 1.62) + ')'">
            <circle r="4.6" />
            <path d="M0-3.3 2.73 2.81 0 1.67 -2.73 2.81Z" />
          </g>
        </svg>
        <span><i></i>{{ inside ? BUILDINGS[state.building].name + ' · ' + state.floor + 'F' : '院区广场' }}</span>
      </button>
      <div v-if="state.cabin || state.lift === 'riding'" class="p-walk__lift" aria-label="电梯控制面板">
        <div>
          {{ BUILDINGS[state.building].name }} · 客梯
          <strong>{{ state.indicator }}F</strong>
        </div>
        <template v-if="state.lift === 'open'">
          <p v-if="state.floor === state.next">已到楼层，可走出电梯</p>
          <button v-else type="button" class="p-walk__primary" @click="send('floor', state.next)">前往 {{ state.next }}F</button>
          <div class="p-walk__levels">
            <button v-for="n in BUILDINGS[state.building].levels" :key="n" type="button" :disabled="n === state.floor"
              :aria-label="'乘电梯到 ' + n + ' 层'" :aria-pressed="n === state.next" @click="send('floor', n)">{{ n }}</button>
          </div>
        </template>
        <p v-else>{{ state.hint }}</p>
      </div>
      <button v-else-if="state.call" type="button" class="p-walk__call p-walk__primary" @click="send('call')">
        呼叫电梯 <kbd>E</kbd>
      </button>
      <div class="p-walk__bottom">
        <div class="p-walk__stick" role="group" aria-label="方向摇杆" @pointerdown="grab" @pointermove="drag"
          @pointerup="release" @pointercancel="release" @lostpointercapture="release">
          <svg viewBox="0 0 100 100" aria-hidden="true"><path d="m44 14 6-6 6 6M44 86l6 6 6-6M14 44l-6 6 6 6m72-12 6 6-6 6"/></svg>
          <div :style="{ transform: 'translate(' + knob.x + 'px,' + knob.y + 'px)' }"></div>
        </div>
        <div class="p-walk__tips">
          <p><span>WASD 移动　方向键转向　</span>拖动环视</p>
          <small>模拟场景 · 位置以院内标识为准</small>
        </div>
        <div class="p-walk__actions">
          <button v-if="state.auto" type="button" aria-label="切换带路速度" @click="send('speed')">{{ state.speed }}×</button>
          <button v-if="!state.arrived || state.auto" type="button" class="p-walk__primary" :aria-pressed="state.auto" @click="send('toggle')">
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path v-if="state.auto" d="M8 5v14M16 5v14"/>
              <path v-else d="m3 11 18-8-8 18-2-8z"/>
            </svg>
            {{ state.auto ? '暂停带路' : '自动带路' }}
          </button>
          <template v-else>
            <button type="button" @click="emit('next-stop')">去下一科室</button>
            <button type="button" class="p-walk__primary" @click="emit('exit')">完成漫游</button>
          </template>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { BUILDINGS, ROOM_X } from '../../../utils/hospitalLocation'

const props = defineProps({ state: Object, selected: { type: Object, required: true } })
const emit = defineEmits(['exit', 'command', 'next-stop'])
const send = (action, data) => emit('command', action, data)
const exit = ref(null)
const mapOpen = ref(true)
const inside = computed(() => !!props.state.building)
const offset = computed(() => BUILDINGS[props.state.building]?.x || 0)
const onFloor = computed(() => props.state.building === props.selected.building && props.state.floor === props.selected.floor)
const waypoint = computed(() => props.state.points.at(-1))
const line = computed(() => {
  const { x, z, points } = props.state
  return 'M' + (x - offset.value) + ' ' + z + points.map(([u, v]) => 'L' + (u - offset.value) + ' ' + v).join('')
})
let pointer = null
const knob = ref({ x: 0, y: 0 })
function grab(e) {
  if (pointer !== null || e.button !== 0) return
  pointer = e.pointerId
  e.currentTarget.setPointerCapture(pointer)
  drag(e)
}
function drag(e) {
  if (e.pointerId !== pointer) return
  const { left, top, width } = e.currentTarget.getBoundingClientRect()
  const x = e.clientX - left - width / 2
  const y = e.clientY - top - width / 2
  const radius = width * .315
  const size = Math.max(radius, Math.hypot(x, y))
  knob.value = { x: x * radius / size, y: y * radius / size }
  send('stick', { side: x / size, forward: -y / size })
}
function release(e) {
  if (e.pointerId !== pointer) return
  pointer = null
  knob.value = { x: 0, y: 0 }
  send('stick', { side: 0, forward: 0 })
}
onMounted(() => exit.value?.focus({ preventScroll: true }))
</script>

<style scoped>
.p-walk {
  --walk-gap: clamp(14px, 2.3vw, 32px);
  position: absolute; inset: env(safe-area-inset-top) env(safe-area-inset-right) env(safe-area-inset-bottom) env(safe-area-inset-left);
  color: var(--on-accent); user-select: none; pointer-events: none;
}
.p-walk__top, .p-walk__bottom {
  position: absolute; display: flex; gap: 12px; justify-content: space-between;
  align-items: flex-start; left: var(--walk-gap); right: var(--walk-gap);
}
.p-walk__top { top: var(--walk-gap); }
.p-walk__bottom { bottom: var(--walk-gap); align-items: center; }
.p-walk__guide, .p-walk__top-actions, .p-walk__actions, .p-walk__lift > div, .p-walk__map span { display: flex; gap: 10px; align-items: center; }
.p-walk__guide, .p-walk__tips, .p-walk__lift, .p-walk__map, .p-walk__stick, .p-walk button {
  background: var(--walk-panel); border: 1px solid var(--walk-border); box-shadow: var(--walk-shadow);
  border-radius: 18px; backdrop-filter: blur(15px);
}
.p-walk button, .p-walk__stick, .p-walk__lift { pointer-events: auto; touch-action: none; }
.p-walk button {
  display: inline-flex; align-items: center; justify-content: center; gap: 7px; color: inherit;
  padding: 0 17px; border-radius: var(--r-full); min-height: 46px; font-weight: 600; white-space: nowrap;
}
.p-walk button:hover { background: var(--walk-on-accent); }
.p-walk button svg:not(.p-walk__plan) { width: 19px; height: 19px; fill: none; stroke: currentColor; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; }
.p-walk__guide { padding: 13px 20px 13px 13px; min-width: 0; max-width: min(65vw, 680px); }
.p-walk__guide > div { min-width: 0; }
.p-walk__guide strong, .p-walk__guide span { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.p-walk__guide strong { font-size: clamp(16px, 1.5vw, 22px); }
.p-walk__guide span, .p-walk__tips small { color: var(--walk-note); font-size: 13px; }
.p-walk__guide em { font-style: normal; }
.p-walk__guide .p-walk__compass { flex: none; width: 49px; padding: 0; min-height: 49px; background: var(--walk-accent); color: var(--walk-on-accent); }
.p-walk__guide .p-walk__compass svg { width: 23px; height: 23px; stroke: none; }
.p-walk__guide .p-walk__compass:hover { color: var(--walk-on-accent); background: var(--on-accent); }
.p-walk__guide .p-walk__compass:disabled { opacity: 1; color: var(--walk-on-accent); background: var(--walk-accent); }
.p-walk .p-walk__map {
  position: absolute; top: calc(var(--walk-gap) + 60px); right: var(--walk-gap);
  display: grid; border-radius: 16px; padding: 10px 13px; font-size: 14px; min-height: 38px;
}
.p-walk__plan { width: 206px; fill: var(--walk-border); }
.p-walk__plan g rect:not(.is-target) { fill: var(--walk-wash); }
.p-walk__plan text { font-size: 11px; fill: var(--on-accent); text-anchor: middle; }
.p-walk__plan path, .p-walk__outline { stroke: var(--walk-border); fill: none; stroke-width: 1; }
.p-walk__plan .is-target { fill: var(--walk-route); }
.p-walk__plan .p-walk__direction { stroke: var(--walk-accent); stroke-dasharray: 5 3; stroke-width: 2; vector-effect: non-scaling-stroke; stroke-linejoin: round; }
.p-walk__plan .p-walk__end { fill: var(--walk-accent); stroke: var(--on-accent); stroke-width: .6; }
.p-walk__plan circle { fill: var(--on-accent); }
.p-walk__plan g path { fill: var(--walk-on-accent); stroke: none; }
.p-walk__map span { justify-content: center; }
.p-walk__map i { width: 8px; height: 8px; background: var(--walk-accent); border-radius: 50%; }
.p-walk__tips { margin-right: auto; padding: 8px 17px; font-size: 14px; line-height: 1.6; }
.p-walk__actions { margin-left: auto; }
.p-walk .p-walk__primary { min-height: 49px; color: var(--walk-on-accent); background: var(--walk-accent); border: 0; padding-inline: 21px; }
.p-walk .p-walk__primary:hover { background: var(--on-accent); }
.p-walk__call { position: absolute; left: 50%; bottom: 21%; transform: translateX(-50%); }
.p-walk__stick { position: relative; display: grid; place-items: center; width: 122px; height: 122px; border-radius: 50%; background: var(--walk-control); cursor: grab; }
.p-walk__stick svg { position: absolute; width: 100%; height: 100%; stroke: var(--on-accent); fill: none; stroke-width: 2; stroke-linecap: round; }
.p-walk__stick div { border-radius: 50%; width: 40%; height: 40%; background: var(--on-accent); box-shadow: var(--walk-shadow); }
.p-walk__stick:active { cursor: grabbing; }
.p-walk__lift { position: absolute; top: 47%; right: var(--walk-gap); transform: translateY(-50%); padding: 16px; display: grid; gap: 12px; min-width: 206px; }
.p-walk__lift > div { justify-content: space-between; }
.p-walk__lift strong { color: var(--walk-accent); font-size: 24px; }
.p-walk__lift .p-walk__levels { display: grid; grid-template-columns: repeat(5, 1fr); gap: 7px; }
.p-walk__levels button { border-radius: 12px; padding: 0; width: 44px; min-height: 44px; font-size: 17px; background: var(--walk-wash); }
.p-walk__levels button[aria-pressed="true"] { color: var(--walk-accent); border-color: var(--walk-accent); }
@media (max-width: 790px), (max-height: 555px) {
  .p-walk { --walk-gap: 10px; }
  .p-walk__guide { gap: 7px; padding: 8px 10px; max-width: none; border-radius: 14px; }
  .p-walk__guide .p-walk__compass { width: 36px; min-height: 36px; }
  .p-walk__guide strong { font-size: 14px; }
  .p-walk__guide span { font-size: 11px; }
  .p-walk__top, .p-walk__top-actions { gap: 6px; }
  .p-walk button { font-size: 13px; min-height: 40px; padding: 0 10px; gap: 4px; }
  .p-walk__exit span, .p-walk__top-actions button:first-child svg { display: none; }
  .p-walk__plan { width: 137px; }
  .p-walk .p-walk__map { top: 74px; font-size: 12px; padding: 8px 10px; }
  .p-walk__stick { width: 109px; height: 109px; }
  .p-walk__tips { position: absolute; right: 0; bottom: 0; text-align: right; font-size: 12px; padding: 5px 10px; border-radius: 11px; }
  .p-walk__tips span { display: none; }
  .p-walk__tips small { font-size: 11px; }
  .p-walk__actions { margin-bottom: 55px; gap: 5px; }
  .p-walk .p-walk__primary { min-height: 42px; padding-inline: 15px; font-size: 14px; }
  .p-walk__lift { font-size: 13px; padding: 10px; gap: 8px; }
  .p-walk__levels button { width: 38px; }
}
@media (max-height: 550px) {
  .p-walk .p-walk__map { top: 57px; }
  .p-walk__plan { width: 119px; }
  .p-walk__actions { margin-bottom: 0; }
  .p-walk__tips { position: static; }
  .p-walk__stick { width: 90px; height: 90px; }
  .p-walk__levels button { touch-action: pan-y; }
  .p-walk__tips p { display: none; }
  .p-walk__lift { top: 50%; max-height: calc(100% - 130px); overflow-y: auto; overscroll-behavior: contain; touch-action: pan-y; }
  .p-walk__lift .p-walk__levels { grid-template-columns: repeat(8, 1fr); gap: 4px; }
  .p-walk__levels button { width: 33px; min-height: 33px; }
  .p-walk__call { bottom: 32%; }
}
@media (max-width: 555px) and (min-height: 551px) {
  .p-walk__lift { top: auto; bottom: 144px; transform: none; right: 50%; translate: 50% 0; }
  .p-walk .p-walk__map { top: 74px; }
}
@media (max-width: 375px) {
  .p-walk__guide em { display: none; }
  .p-walk__guide span { white-space: normal; line-height: 1.3; }
  .p-walk__guide { max-height: 76px; overflow: hidden; }
  .p-walk .p-walk__map { top: 85px; }
  .p-walk__stick { width: 96px; height: 96px; }
}
@media (max-height: 550px) and (max-width: 545px) {
  .p-walk__lift .p-walk__levels { grid-template-columns: repeat(5, 1fr); }
  .p-walk__lift { max-height: calc(100% - 180px); top: 48%; }
  .p-walk__tips { position: absolute; right: 0; }
  .p-walk__actions { margin-bottom: 33px; }
  .p-walk__stick { width: 84px; height: 84px; }
}
</style>
