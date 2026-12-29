<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createProjection, createZoom, framing, fullBody, hitRegion, posterRegions, refineRegion, restingAngle } from './projection'
import { focusOf } from '../../../utils/visitIndex'
import areas from '../../../assets/patient/visit/figure-areas.json'
import mesh from '../../../assets/patient/visit/figure.bin?url'
import front from '../../../assets/patient/visit/figure-front.webp'
import back from '../../../assets/patient/visit/figure-back.webp'

// 交互式全身图、对话内多选图、双面精细选区共用同一模型与正投影。
// 并排的正反面无须旋转，直接使用同一网格的离线渲染帧。
const props = defineProps({
  face: { type: String, default: 'front' },
  active: String,
  picker: Boolean,
  still: Boolean
})
const emit = defineEmits(['pick', 'orientation', 'static'])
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
  el.style.setProperty('--outer-opacity', (1 - zoom.focus) * 100 + '%')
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
function pickPoster(event, key) {
  const region = key.split(':')[0]
  const group = posterGroups[region] || region
  const view = focusOf(props.active)
  if (!view) return emit('pick', group)
  const box = event.currentTarget.ownerSVGElement.getBoundingClientRect()
  const x = ((event.clientX - box.left) / box.width - 0.5) * 13.3
  const y = fullBody.y + (0.5 - (event.clientY - box.top) / box.height) * fullBody.span
  const exact = hitRegion(view, x, y)
  if (exact) return emit('pick', exact)
  if (view === 'head' && y > 5.6) {
    const ear = x < -0.59 || x > 0.86
    return emit('pick', refineRegion(view, ear ? 0.88 : x, y, ear ? 0.15 : 1))
  }
  if (view === 'foot' && y < -6.85) return emit('pick', refineRegion(view, x, y, 0))
  emit('pick', view === group ? refineRegion(group, x, y) : group)
}
function usePoster() {
  poster.value = true
  root.value?.classList.remove('turning')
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
      side: (reverse) => emit('orientation', reverse ? 'back' : 'front'),
      fail: fallback
    })
    observer.disconnect()
    cancelAnimationFrame(frame)
    if (props.active) renderer.focus(props.active)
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
defineExpose({ shade: (key) => renderer?.shade(key) })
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
      :src="face === 'back' ? back : front"
      alt=""
      draggable="false"
      fetchpriority="high"
    />
    <svg v-if="poster && !picker" class="poster-hit" viewBox="0 0 532 738" aria-hidden="true">
      <path v-for="part in areas[face]" :key="part.key" :d="part.path"
        @click="pickPoster($event, part.key)" />
      <ellipse v-for="(zone, i) in posterRegions(active)" :key="i" v-bind="zone" />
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
  fill: transparent;
  stroke: transparent;
  stroke-width: 3;
  cursor: pointer;
}
.poster-hit ellipse {
  pointer-events: none;
  fill: color-mix(in srgb, var(--gold) 44%, transparent);
  stroke: var(--bronze);
  stroke-width: 1.5px;
  vector-effect: non-scaling-stroke;
}
[data-view="head"] .body-poster {
  mask-image: linear-gradient(currentColor 14.2%, var(--outer-tone) 18.5%);
}
[data-zone="throat"] .body-poster {
  mask-image: linear-gradient(currentColor 18%, var(--outer-tone) 21%);
}
[data-view="leg"] .body-poster {
  mask-image: linear-gradient(color-mix(in srgb, currentColor 14%, transparent) 46%, currentColor 53%);
}
[data-view="foot"] .body-poster {
  mask-image: linear-gradient(var(--outer-tone) 84.2%, currentColor 89%);
}
canvas {
  touch-action: pan-y;
  cursor: grab;
}
canvas.preparing {
  visibility: hidden;
}
canvas.pointing {
  cursor: pointer;
}
canvas:active,
.turning {
  cursor: grabbing;
}
</style>
