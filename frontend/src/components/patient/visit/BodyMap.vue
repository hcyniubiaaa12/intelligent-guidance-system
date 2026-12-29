<script setup>
import { computed, ref, watch } from 'vue'
import { bodyName, parts, detailParts, focusOf, detailOf } from '../../../utils/visitIndex'
import FigureStage from './FigureStage.vue'

const props = defineProps({ active: String })
const emit = defineEmits(['pick', 'static'])
const stage = ref(null)
const fixed = ref(false)
const focus = computed(() => focusOf(props.active))
const face = ref(focus.value === 'back' ? 'back' : 'front')
const anchors = [...parts, ...detailParts, { id: 'torso', name: bodyName('torso') }]
const visible = computed(() => {
  if (!focus.value) return ['head', 'neck', face.value === 'back' ? 'back' : 'torso', 'leg', 'foot']
  return detailOf(focus.value)
    .filter((p) => p.id !== 'back')
    .map((p) => p.id)
})
const labels = ['head', 'neck', 'arm', 'chest', 'belly', 'leg', 'foot', 'back']
function shade(id = '') {
  // 切换路由时，焦点有可能在画布卸载之后才离开部位按钮。
  stage.value?.shade(id)
}
defineExpose({ shade })
function select(id) {
  emit('pick', id)
}
function flip(value) {
  if (value === face.value) return
  if (focus.value) select('')
  face.value = value
}
function fallback() {
  fixed.value = true
  emit('static')
}
watch(focus, (id) => {
  if (id) face.value = id === 'back' ? 'back' : 'front'
})
</script>

<template>
  <section class="figure" aria-label="点选人体部位" :class="{ closeup: active, 'no-model': fixed }">
    <div class="face-controls" role="group" aria-label="人体方向">
      <button
        v-for="[value, name] in [
          ['front', '正面'],
          ['back', '背面']
        ]"
        :key="value"
        :aria-pressed="face === value"
        @click="flip(value)"
      >
        {{ name }}
      </button>
    </div>
    <FigureStage
      ref="stage"
      :face="face"
      :active="active"
      :data-zone="active"
      @pick="select"
      @orientation="face = $event"
      @static="fallback"
    >
      <button
        v-for="p in anchors"
        v-show="visible.includes(p.id)"
        :key="p.id"
        type="button"
        class="site-pin"
        :data-joint="p.id"
        :aria-label="(p.parent ? '定位' : '放大') + p.name"
        :aria-pressed="active === p.id"
        @click="select(p.id)"
        @pointerenter="shade(p.id)"
        @pointerleave="shade()"
        @focus="shade(p.id)"
        @blur="shade()"
      >
        <i></i><span>{{ p.name }}</span>
      </button>
    </FigureStage>
    <div class="part-nav" role="group" aria-label="按部位查看">
      <button
        v-for="key in labels"
        :key="key"
        :aria-label="'选择' + bodyName(key)"
        :aria-pressed="focus === key"
        @click="select(key)"
        @pointerenter="shade(key)"
        @pointerleave="shade()"
        @focus="shade(key)"
        @blur="shade()"
      >
        {{ bodyName(key) }}
      </button>
    </div>
  </section>
</template>

<style scoped>
.figure {
  position: relative;
  display: grid;
  grid-template-rows: minmax(0, 1fr) auto;
  min-height: 0;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
.figure-stage {
  --pin: 0;
  --row: 0;
  --reach: 0;
  --lift: 0;
}
.site-pin {
  display: flex;
  align-items: center;
  position: absolute;
  top: var(--row);
  left: calc(var(--pin) + var(--reach));
  transform: translateY(-50%);
  min-height: 40px;
  cursor: pointer;
  white-space: nowrap;
  letter-spacing: 0.12em;
  font-weight: 450;
  font-size: 14px;
  animation: pin-in 0.45s 0.2s var(--ease) both;
}
.site-pin.pin-left {
  left: calc(var(--pin) - var(--reach));
  transform: translate(-100%, -50%);
}
.site-pin i,
.site-pin i::after {
  height: 1px;
  background: color-mix(in srgb, var(--ivory) 33%, transparent);
  position: absolute;
  right: 100%;
  display: block;
  width: var(--reach);
  pointer-events: none;
}
.pin-left i {
  left: 100%;
  right: auto;
}
.site-pin i:before {
  pointer-events: auto;
  content: '';
  position: absolute;
  width: 8px;
  aspect-ratio: 1;
  border: 2px solid var(--navy);
  box-sizing: border-box;
  background: var(--ivory);
  top: calc(0.5px - var(--lift));
  left: 0;
  transform: translate(-50%, -50%);
}
.site-pin i::after {
  content: '';
  height: abs(var(--lift));
  width: 1px;
  top: min(0px, calc(0px - var(--lift)));
  left: 0;
}
.pin-left i:before {
  left: 100%;
}
.site-pin span {
  display: flex;
  align-items: center;
  justify-content: center;
  background: color-mix(in srgb, var(--navy) 94%, transparent);
  padding: 0 15px;
  height: 34px;
  border-radius: 40px;
  border: 1px solid color-mix(in srgb, var(--ivory) 29%, transparent);
  transition:
    background 0.25s,
    color 0.25s,
    border-color 0.25s;
}
.site-pin:is(:hover, :focus-visible, [aria-pressed='true']) span {
  color: var(--navy);
  background: var(--ivory);
  border-color: var(--ivory);
}
.face-controls {
  justify-self: start;
  display: flex;
  align-items: center;
  position: absolute;
  left: 7%;
  bottom: 15%;
  border: 1px solid color-mix(in srgb, var(--ivory) 28%, transparent);
  padding: 3px;
  z-index: 2;
  border-radius: 40px;
  color: var(--mist);
  background: var(--navy);
}
.face-controls button {
  height: 29px;
  min-width: 52px;
  letter-spacing: 0.11em;
  border-radius: 32px;
  font-size: 13px;
  transition:
    background 0.3s,
    color 0.3s;
}
.face-controls button[aria-pressed='true'] {
  background: var(--ivory);
  color: var(--navy);
}
.part-nav {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: clamp(5px, 0.55vw, 10px);
  padding: 6px 0 20px;
}
.part-nav button {
  font-size: 13px;
  letter-spacing: 0.14em;
  white-space: nowrap;
  min-height: 36px;
  padding: 0 clamp(9px, 0.87vw, 17px);
  border-radius: 30px;
  background: color-mix(in srgb, var(--ivory) 8%, transparent);
  transition:
    background 0.35s var(--ease),
    color 0.35s var(--ease);
}
.part-nav button:is(:hover, :focus-visible, [aria-pressed='true']) {
  color: var(--navy);
  background: var(--ivory);
}
.closeup .site-pin {
  animation-delay: 0.38s;
}
.figure-stage[data-view="head"] :is(.site-pin, .site-pin span) {
  z-index: 1;
}
@keyframes pin-in {
  from {
    opacity: 0;
    filter: blur(4px);
  }
}
@media (min-width: 821px) {
  .closeup .face-controls {
    left: 1%;
    top: 1%;
    bottom: auto;
  }
}
@media (max-width: 1150px) {
  .part-nav button {
    padding-inline: 10px;
  }
  .face-controls {
    left: 0;
  }
  .site-pin span {
    padding-inline: 11px;
  }
}
@media (max-width: 960px) {
  .part-nav button {
    padding-inline: 6px;
    letter-spacing: 0.03em;
  }
}
@media (max-width: 820px) {
  .figure {
    grid-template-rows: auto minmax(0, 1fr) auto;
  }
  .face-controls {
    position: relative;
    left: 0;
    bottom: 0;
    margin: 6px 0 12px;
  }
  .face-controls button {
    height: 33px;
    min-width: 76px;
    letter-spacing: 0.17em;
  }
  .site-pin {
    display: none;
  }
  .part-nav {
    justify-content: space-between;
    gap: 0;
    padding: 3px 0 4px;
  }
  .part-nav button {
    font-size: clamp(12px, 3.25vw, 15px);
    font-weight: 400;
    min-height: 44px;
    flex: auto;
    padding: 0 1px;
    background: none;
    color: var(--moon);
    border-radius: 0;
    letter-spacing: 0.06em;
  }
  .part-nav button:is(:hover, :focus-visible, [aria-pressed='true']) {
    color: var(--ivory);
    background: none;
    font-weight: 670;
  }
  .part-nav button[aria-pressed='true'] {
    box-shadow: inset 0 -1px currentColor;
  }
}
</style>
