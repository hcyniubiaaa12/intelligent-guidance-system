<script setup>
import { ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { Icon } from './Icon'
import { parts, bodyName } from '../../../utils/visitIndex.js'
import mesh from '../../../assets/patient/visit/figure.bin?url'
import front from '../../../assets/patient/visit/figure-front.webp'
import back from '../../../assets/patient/visit/figure-back.webp'
import { createProjection } from './projection'

const props = defineProps({ active: String })
const emit = defineEmits(['pick', 'static'])
const side = ref(false),
  stage = ref(),
  canvas = ref(),
  noWebgl = ref(false)
let figure, posterObserver
const poster = ref(true)
function placePoster() {
  posterObserver?.disconnect()
  const root = stage.value
  const project = createProjection(root)
  function resize() {
    if (root.clientWidth && root.clientHeight) project(root.clientWidth, root.clientHeight)
  }
  posterObserver = new ResizeObserver(resize)
  posterObserver.observe(root)
  resize()
}
const controller = new AbortController()
function fail() {
  if (controller.signal.aborted || noWebgl.value) return
  noWebgl.value = true
  poster.value = true
  if (props.active) side.value = props.active === 'back'
  emit('static')
  figure?.dispose()
  figure = null
  placePoster()
}
function pick(key) {
  emit('pick', key)
}
function flip(back) {
  if (props.active) pick('')
  if (figure) figure.face(back)
  else side.value = back
}
onMounted(async () => {
  side.value = props.active === 'back'
  placePoster()
  try {
    if (!canvas.value.getContext('webgl2', { alpha: true, antialias: true })) return fail()
    const [{ createFigure }, buffer] = await Promise.all([
      import('./figure'),
      fetch(mesh, { signal: controller.signal }).then((response) => {
        if (!response.ok) throw new Error('人体图资源不可用')
        return response.arrayBuffer()
      })
    ])
    if (controller.signal.aborted) return
    figure = createFigure(canvas.value, stage.value, buffer, {
      select: pick,
      side: (back) => (side.value = back),
      fail
    })
    posterObserver.disconnect()
    if (props.active) figure.focus(props.active)
    else if (side.value) figure.face(true)
    poster.value = false
  } catch {
    if (!controller.signal.aborted) fail()
  }
})
watch(
  () => props.active,
  (key) => figure?.focus(key)
)
onBeforeUnmount(() => {
  controller.abort()
  posterObserver?.disconnect()
  figure?.dispose()
})
</script>

<template>
  <section class="figure" aria-label="点选人体部位" :class="{ closeup: active, 'no-model': noWebgl }">
    <div ref="stage" class="figure-stage" :data-zone="active">
      <img
        v-if="poster"
        class="body-poster"
        :src="side ? back : front"
        alt=""
        draggable="false"
        fetchpriority="high"
      />
      <canvas
        v-show="!noWebgl"
        :class="{ preparing: poster }"
        ref="canvas"
        aria-label="三维人体图，左右拖动旋转，点击选择不适部位"
      ></canvas>
      <div class="feet-light"></div>
      <template v-for="p in parts" :key="p.id">
        <button
          v-show="
            active ? poster && p.id === active : side ? !['belly', 'chest'].includes(p.id) : p.id !== 'back'
          "
          type="button"
          class="site-pin"
          :data-joint="p.id"
          :aria-label="active ? '取消选择' + p.name : '选择' + p.name"
          @click="pick(active ? '' : p.id)"
          @pointerenter="figure?.shade(p.id)"
          @pointerleave="figure?.shade('')"
          @focus="figure?.shade(p.id)"
          @blur="figure?.shade('')"
        >
          <i></i><span>{{ p.name }}</span>
        </button>
      </template>
      <div v-if="active && !poster" class="focus-name">{{ bodyName(active) }}</div>
    </div>
    <div class="figure-tools">
      <button v-if="active" class="reset-view" @click="pick('')">
        <Icon name="Rotate3d" size="18" />查看全身
      </button>
      <template v-else>
        <div class="face-controls" role="group" aria-label="人体方向" :class="{ reverse: side }">
          <button :aria-pressed="!side" @click="flip(false)">正面</button>
          <button :aria-pressed="side" @click="flip(true)">背面</button>
        </div>
        <span v-if="!poster" class="drag-tip"><Icon name="MoveHorizontal" size="16" />拖动旋转</span>
      </template>
    </div>
  </section>
</template>

<style scoped>
.body-poster {
  display: block;
  position: absolute;
  top: 0;
  left: var(--mid);
  width: 100%;
  height: 100%;
  transform: translateX(-50%);
  object-fit: contain;
  z-index: 1;
  pointer-events: none;
}
.figure {
  --footprint: 0;
  --row: 0;
  --pin: 0;
  --reach: 0;
}
.figure {
  position: relative;
  display: flex;
  flex-direction: column;
  align-self: stretch;
  min-width: 0;
  min-height: 0;
  --mid: 43.2%;
  container-type: inline-size;
}
.figure-stage {
  position: relative;
  flex: 1;
  min-height: 0;
  isolation: isolate;
  overflow: hidden;
}
canvas {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  touch-action: pan-y;
  cursor: grab;
  z-index: 1;
}
canvas.preparing {
  visibility: hidden;
}
canvas.pointing {
  cursor: pointer;
}
canvas:active {
  cursor: grabbing;
}
.feet-light {
  position: absolute;
  bottom: var(--footprint, 0);
  width: 65%;
  height: 7.7%;
  left: var(--mid);
  transform: translateX(-50%);
  background: radial-gradient(
    ellipse,
    color-mix(in srgb, var(--sky) 24%, transparent),
    color-mix(in srgb, var(--sky) 13%, transparent) 35%,
    transparent 71%
  );
  transition: opacity 0.3s;
}
.closeup .feet-light {
  opacity: 0;
}
.closeup canvas {
  mask-image: linear-gradient(transparent, var(--mask-black) 11%, var(--mask-black) 87%, transparent);
}
.closeup .figure-stage:is([data-zone='head'], [data-zone='neck'], [data-zone='arm']) canvas {
  mask-image: linear-gradient(var(--mask-black) 84%, transparent);
}
.closeup .figure-stage[data-zone='leg'] canvas {
  mask-image: linear-gradient(transparent, var(--mask-black) 16%);
}
.site-pin {
  position: absolute;
  display: flex;
  top: var(--row);
  left: var(--pin);
  height: 44px;
  align-items: center;
  transform: translateY(-50%);
  z-index: 3;
  white-space: nowrap;
  animation: label-in 0.45s both;
  font-size: clamp(14px, 1.12vw, 19px);
  letter-spacing: 0.15em;
  font-weight: 430;
  line-height: 1;
  pointer-events: auto;
}
.site-pin i {
  position: relative;
  display: block;
  width: var(--reach);
  height: 1px;
  background: color-mix(in srgb, var(--gold) 71%, transparent);
  pointer-events: none;
}
.site-pin i::before {
  content: '';
  position: absolute;
  width: 8px;
  height: 8px;
  left: 0;
  top: 50%;
  transform: translate(-50%, -50%);
  background: var(--ivory);
  border: 1.5px solid var(--navy);
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--ivory) 42%, transparent);
  pointer-events: auto;
}
.site-pin span,
.focus-name {
  padding: 0.56em 1.24em 0.59em 1.38em;
  border: 1px solid color-mix(in srgb, var(--ivory) 60%, transparent);
  border-radius: 40px;
  transition:
    background 0.25s,
    color 0.25s;
  background: color-mix(in srgb, var(--navy) 52%, transparent);
  color: var(--ivory);
  pointer-events: auto;
}
.site-pin:is(:hover, :focus-visible) span,
.focus-name {
  background: var(--ivory);
  color: var(--navy);
}
.site-pin:is(:hover, :focus-visible) i::before {
  background: var(--gold);
  box-shadow: 0 0 0 6px color-mix(in srgb, var(--gold) 22%, transparent);
}
.site-pin.pin-left {
  flex-direction: row-reverse;
  transform: translate(-100%, -50%);
}
.site-pin.pin-left i::before {
  left: 100%;
}
.focus-name {
  position: absolute;
  right: 7%;
  top: 43%;
  font-size: 16px;
  letter-spacing: 0.18em;
  z-index: 2;
  pointer-events: none;
}
.figure-tools {
  display: flex;
  position: relative;
  justify-content: center;
  width: fit-content;
  margin-left: var(--mid);
  transform: translateX(-50%);
  padding: 10px 0 5px;
}
.face-controls,
.reset-view {
  border: 1px solid color-mix(in srgb, var(--ivory) 52%, transparent);
  border-radius: 44px;
  position: relative;
  display: flex;
}
.face-controls::before {
  position: absolute;
  content: '';
  top: -1px;
  bottom: -1px;
  left: -1px;
  width: calc(50% + 1px);
  background: var(--ivory);
  border-radius: 44px;
  transition: transform 0.38s var(--ease);
}
.reverse::before {
  transform: translateX(100%);
}
.face-controls button,
.reset-view {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  position: relative;
  height: 38px;
  font-size: 14px;
  letter-spacing: 0.15em;
  padding: 0 21px 0 23px;
  font-weight: 450;
  transition: color 0.24s;
}
.face-controls button[aria-pressed='true'] {
  color: var(--navy);
  font-weight: 600;
}
.reset-view:hover {
  background: color-mix(in srgb, var(--white) 8%, transparent);
}
.drag-tip {
  display: flex;
  align-items: center;
  gap: 6px;
  position: absolute;
  left: calc(100% + 22px);
  top: 50%;
  transform: translateY(-40%);
  font-size: 12px;
  letter-spacing: 0.1em;
  white-space: nowrap;
  color: var(--moon);
}
@keyframes label-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}
@container (max-width:489px) {
  .site-pin {
    font-size: 13px;
    letter-spacing: 0.08em;
  }
  .site-pin span {
    display: flex;
    justify-content: center;
    min-width: 58px;
    padding: 8px 10px;
  }
  .drag-tip {
    left: calc(100% + 12px);
    letter-spacing: 0.02em;
    font-size: 11px;
  }
  .face-controls button {
    height: 36px;
    font-size: 13px;
    padding: 0 15px;
  }
}
@media (max-width: 760px) {
  .figure-tools {
    margin: 0 auto;
    transform: none;
    padding: 8px 0;
    gap: 18px;
    align-items: center;
  }
  .drag-tip {
    position: static;
    transform: none;
  }
  .focus-name {
    right: 4%;
    font-size: 13px;
  }
  .figure.closeup .figure-tools {
    display: none;
  }
}
</style>
