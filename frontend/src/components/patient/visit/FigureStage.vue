<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  createProjection, createZoom, framing, fullBody,
  hitRegion, posterRegions, refineRegion, restingAngle
} from './projection'
import { focusOf } from '../../../utils/visitIndex'
import areas from '../../../assets/patient/visit/figure-areas.json'
import mesh from '../../../assets/patient/visit/figure.bin?url'
import front from '../../../assets/patient/visit/figure-front.webp'
import back from '../../../assets/patient/visit/figure-back.webp'

// 静态选区可传入与其热区同帧的正投影，首页降级时仍使用可旋转模型的默认姿态。
const props = defineProps({
  face: { type: String, default: 'front' },
  active: String,
  preview: String,
  picker: Boolean,
  still: Boolean,
  stillSrc: String
})
const emit = defineEmits(['pick', 'point', 'orientation', 'static'])
const root = ref(null),
  canvas = ref(null)
const poster = ref(true)
const controller = new AbortController()
let renderer, observer, project
const isBack = () => props.face === 'back'
const stillPose = { ...fullBody }
const zoom = createZoom(stillPose)
const reduced = matchMedia('(prefers-reduced-motion: reduce)')
let frame = 0

function drawPoster(now) {
  const el = root.value
  if (!el || !poster.value || props.picker) return
  const moving = zoom.tick(now, reduced.matches)
  el.style.setProperty('--outer-opacity', (1 - zoom.focus * 0.91) * 100 + '%')
  stillPose.angle = restingAngle(isBack())
  const { scale } = project(el.clientWidth, el.clientHeight, stillPose, focusOf(props.active))
  el.style.setProperty('--plane-width', 13.3 * scale + 'px')
  el.style.setProperty('--plane-height', fullBody.span * scale + 'px')
  el.style.setProperty('--plane-top', (stillPose.y - fullBody.y) * scale + 'px')
  if (moving) frame = requestAnimationFrame(drawPoster)
}
function projectPoster(animate = false) {
  const el = root.value
  if (props.picker || !el?.clientWidth || !el.clientHeight) return
  cancelAnimationFrame(frame)
  const next = framing(props.active, el.clientWidth / el.clientHeight, {
    poster: true,
    compact: matchMedia('(max-width: 820px)').matches
  })
  if (animate) zoom.move(next)
  else zoom.resize(next)
  frame = requestAnimationFrame(drawPoster)
}

// 低配或 WebGL 中断时复用人体图已有轮廓。点击坐标反投影回模型，不依赖屏幕尺寸。
const posterGroups = {
  shoulder: 'neck', hand: 'arm', abd: 'belly', hip: 'leg', waist: 'back',
  knee: 'leg', thigh: 'leg', calf: 'leg'
}
function posterGroup(key) {
  const part = key.split(':')[0]
  return posterGroups[part] || part
}
function posterHit(event, key) {
  const group = posterGroup(key)
  const view = focusOf(props.active)
  if (!view) return group
  const box = event.currentTarget.ownerSVGElement.getBoundingClientRect()
  const x = ((event.clientX - box.left) / box.width - 0.5) * 13.3
  const y = fullBody.y + (0.5 - (event.clientY - box.top) / box.height) * fullBody.span
  const exact = hitRegion(view, x, y, stillPose)
  if (exact) return exact
  if (view === 'head' && y > 5.6) {
    const ear = x < -0.59 || x > 0.86
    return refineRegion(view, ear ? 0.88 : x, y, ear ? 0.15 : 1)
  }
  if (view === 'foot' && y < -6.85) return refineRegion(view, x, y, 0)
  return view === group ? refineRegion(group, x, y) : group
}
const zones = computed(() => {
  const { active, preview } = props
  const selected = posterRegions(active)
  return preview && preview !== active && focusOf(preview) === focusOf(active)
    ? selected.concat(posterRegions(preview).map(zone => ({ ...zone, class: 'preview' })))
    : selected
})
function posterClass(key) {
  const { preview, active } = props
  const group = posterGroup(key)
  const hand = key.startsWith('hand:')
  return {
    preview: preview && preview !== active && (
      group === preview || (preview === 'torso' && ['chest', 'belly'].includes(group)) ||
      (hand && preview === 'hand')
    ),
    selected: hand && active === 'hand'
  }
}
function usePoster() {
  poster.value = true
  root.value?.classList.remove('turning', 'profile')
  if (props.picker) return
  observer.observe(root.value)
  projectPoster()
}
function fallback() {
  if (controller.signal.aborted) return
  renderer?.dispose()
  renderer = null
  usePoster()
  emit('static')
}
onMounted(async () => {
  project = createProjection(root.value, props.picker)
  observer = new ResizeObserver(() => projectPoster())
  usePoster()
  if (props.still) return
  try {
    if (!canvas.value.getContext('webgl2', { alpha: true, antialias: true })) return fallback()
    const [{ createFigure }, data] = await Promise.all([
      import('./figure'),
      fetch(mesh, { signal: controller.signal }).then((response) => {
        if (!response.ok) throw new Error('人体图资源不可用')
        return response.arrayBuffer()
      })
    ])
    if (controller.signal.aborted) return
    renderer = createFigure(canvas.value, root.value, data, {
      picker: props.picker,
      back: isBack(),
      select: (id) => emit('pick', id),
      point: (id) => emit('point', id),
      side: (reverse) => emit('orientation', reverse ? 'back' : 'front'),
      fail: fallback
    })
    observer.disconnect()
    cancelAnimationFrame(frame)
    if (props.active) renderer.focus(props.active)
    if (props.preview) renderer.shade(props.preview)
    poster.value = false
  } catch {
    fallback()
  }
})
watch(
  () => props.active,
  id => {
    if (poster.value) projectPoster(true)
    else renderer.focus(id)
  },
  { flush: 'post' }
)
watch(
  () => props.face,
  () => {
    if (poster.value) projectPoster()
    else renderer.face(isBack())
  }
)
watch(() => props.preview, id => renderer?.shade(id))
defineExpose({ align: () => renderer?.face(isBack(), true) })
onBeforeUnmount(() => {
  controller.abort()
  cancelAnimationFrame(frame)
  observer?.disconnect()
  renderer?.dispose()
})
</script>
<template>
  <div ref="root" class="figure-stage" :class="{ picker, still, poster }" :data-view="focusOf(active)">
    <img
      v-if="poster"
      class="body-poster"
      :src="stillSrc || (face === 'back' ? back : front)"
      alt=""
      draggable="false"
      fetchpriority="high"
    />
    <svg v-if="poster && !picker" class="poster-hit" viewBox="0 0 532 738" aria-hidden="true"
      :style="{ maskImage: 'url(' + (isBack() ? back : front) + ')' }"
      @pointerleave="emit('point', '')">
      <path v-for="part in areas[face]" :key="part.key" :d="part.path" :class="posterClass(part.key)"
        @pointermove="$event.pointerType !== 'touch' && emit('point', posterHit($event, part.key))"
        @pointerleave="emit('point', '')"
        @click="emit('pick', posterHit($event, part.key))" />
      <ellipse v-for="(zone, i) in zones" :key="i" v-bind="zone" />
    </svg>
    <canvas
      v-if="!still"
      ref="canvas"
      :class="{ preparing: poster }"
      :aria-hidden="picker || poster"
      :aria-label="picker ? undefined : '三维人体图，左右拖动旋转，点击选择不适部位'"
    ></canvas>
    <slot :poster="poster" />
  </div>
</template>
<style scoped>
.figure-stage {
  --mid: 50%;
  --under-nav: 0px;
  --outer-opacity: 0%;
  --outer-tone: color-mix(in srgb, currentColor var(--outer-opacity), transparent);
  --plane-top: 0px;
  --plane-width: 100%;
  --plane-height: 100%;
  position: relative;
  min-width: 0;
  min-height: 0;
  isolation: isolate;
  overflow: hidden;
  touch-action: pan-y;
  user-select: none;
}
.body-poster,
canvas {
  display: block;
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.body-poster {
  left: var(--mid);
  transform: translateX(-50%);
  pointer-events: none;
}
.figure-stage:not(.picker) :is(.body-poster, .poster-hit) {
  position: absolute;
  inset: calc(50% + var(--plane-top)) auto auto var(--mid);
  width: var(--plane-width);
  height: var(--plane-height);
  max-width: none;
  transform: translate(-50%, -50%);
}
.poster-hit {
  mask-size: 100% 100%;
  fill: transparent;
  stroke: transparent;
  stroke-width: 3;
  pointer-events: none;
}
.poster-hit path {
  pointer-events: all;
  cursor: pointer;
  transition: fill 0.24s;
}
.poster-hit ellipse,
.poster-hit .selected,
.poster-hit .preview {
  fill: color-mix(in srgb, var(--figure-warm) 28%, transparent);
  stroke: var(--figure-line);
  stroke-width: 1.5px;
  vector-effect: non-scaling-stroke;
}
.poster-hit .preview {
  stroke: none;
  filter: blur(0.8px);
}
.poster-hit ellipse {
  pointer-events: none;
}
/* 静态帧的明暗沿人体渐变，命中轮廓只负责拾取和提示，避免在关节处露出分区边界。 */
[data-view="head"] .body-poster {
  mask-image: linear-gradient(currentColor 14.7%, var(--outer-tone) 17%);
}
[data-zone="throat"] .body-poster {
  mask-image: linear-gradient(currentColor 18%, var(--outer-tone) 21%);
}
[data-view="neck"] .body-poster {
  mask-image: radial-gradient(ellipse 17% 5% at 50% 20%, currentColor 65%, var(--outer-tone) 107%);
}
[data-view="chest"] .body-poster {
  mask-image: radial-gradient(ellipse 12.4% 6.3% at 51% 27.5%, currentColor 82%, var(--outer-tone) 116%);
}
[data-view="belly"] .body-poster {
  mask-image: radial-gradient(ellipse 10% 7.2% at 51% 38.6%, currentColor 87%, var(--outer-tone) 121%);
}
[data-view="torso"] .body-poster {
  mask-image: radial-gradient(ellipse 12.3% 12.6% at 51% 33.4%, currentColor 86%, var(--outer-tone) 111%);
}
[data-view="back"] .body-poster {
  mask-image: radial-gradient(ellipse 11.7% 13.7% at 50% 35.4%, currentColor 85%, var(--outer-tone) 118%);
}
[data-view="arm"] .body-poster {
  mask-image:
    linear-gradient(to right, currentColor 36%, var(--outer-tone) 40% 60%, currentColor 64%),
    linear-gradient(transparent 18%, currentColor 24% 56%, transparent 59%);
  mask-composite: intersect;
}
[data-view="leg"] .body-poster {
  mask-image: linear-gradient(var(--outer-tone) 51%, currentColor 55% 87%, var(--outer-tone) 90%);
}
[data-view="foot"] .body-poster {
  mask-image: linear-gradient(var(--outer-tone) 86.5%, currentColor 90%);
}
canvas {
  height: calc(100% + var(--under-nav));
  touch-action: pan-y;
  cursor: grab;
}
.figure-stage[data-view='head'] {
  --top-fade: 0%;
}
@media (min-width: 821px) {
  /* 近景在导航后方自然收尾，外层 .figure 裁切。标签与问诊选区仍以原视口为准。 */
  .figure-stage:not(.picker) {
    overflow: visible;
    clip-path: inset(0 0 calc(0px - var(--under-nav)));
  }
  .figure-stage[data-view]:not([data-view=''], .picker) canvas {
    mask-image:
      linear-gradient(to right, transparent, currentColor 4%, currentColor 96%, transparent),
      linear-gradient(transparent, currentColor var(--top-fade, 8%));
    mask-composite: intersect;
  }
}
@media (max-width: 820px) {
  .figure-stage[data-view]:not([data-view=''], .picker) {
    mask-image:
      linear-gradient(to right, transparent, currentColor 7%, currentColor 93%, transparent),
      linear-gradient(transparent, currentColor var(--top-fade, 8%), currentColor 92%, transparent);
    mask-composite: intersect;
  }
}
canvas.preparing {
  visibility: hidden;
}
canvas.pointing {
  cursor: pointer;
}
canvas:active,
.turning canvas {
  cursor: grabbing;
}
</style>
