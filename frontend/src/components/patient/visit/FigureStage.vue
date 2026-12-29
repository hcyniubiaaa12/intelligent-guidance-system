<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createProjection, fullBody, restingAngle } from './projection'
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
function projectPoster() {
  const el = root.value
  if (el?.clientWidth && el.clientHeight)
    project(el.clientWidth, el.clientHeight, { ...fullBody, angle: restingAngle(isBack()) })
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
  observer = new ResizeObserver(projectPoster)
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
    if (props.active) renderer.focus(props.active)
    poster.value = false
  } catch {
    fallback()
  }
})
watch(
  () => props.active,
  (id) => renderer?.focus(id)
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
  observer?.disconnect()
  renderer?.dispose()
})
</script>
<template>
  <div ref="root" class="figure-stage" :class="{ picker, still, poster }">
    <img
      v-if="poster"
      class="body-poster"
      :src="face === 'back' ? back : front"
      alt=""
      draggable="false"
      fetchpriority="high"
    />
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
