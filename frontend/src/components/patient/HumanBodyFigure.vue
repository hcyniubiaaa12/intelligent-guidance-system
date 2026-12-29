<template>
  <FigureStage
    picker
    :still="!interactive"
    :still-src="surface"
    :face="face"
    class="p-body"
    @orientation="emit('orientation', $event)"
  >
    <svg class="p-body__regions" viewBox="0 0 532 738" role="group" :aria-labelledby="`${uid}-title`">
      <title :id="`${uid}-title`">{{ faceName }}人体图</title>
      <defs>
        <mask :id="`${uid}-surface`" style="mask-type: alpha">
          <image :href="surface" width="532" height="738" />
        </mask>
      </defs>
      <g v-if="showSides" aria-hidden="true" class="p-body__sides">
        <text x="98" y="98">{{ face === 'front' ? '右' : '左' }}</text>
        <text x="434" y="98">{{ face === 'front' ? '左' : '右' }}</text>
      </g>
      <g :mask="`url(#${uid}-surface)`">
        <g class="p-body__pieces">
          <g
            v-for="area in areas"
            :key="area.key"
            :ref="(el) => setAreaRef(area.key, el)"
            class="p-body__area"
            :class="areaClasses(area)"
            :data-region="area.id"
            :data-part="area.part"
            :data-piece="area.key"
            role="button"
            :tabindex="enabled(area.id) && tabKey === area.key ? 0 : -1"
            :aria-label="`${faceName} ${area.label}`"
            :aria-pressed="selected(area.id) && matchesSide(area)"
            :aria-disabled="!enabled(area.id)"
            @click="choose(area)"
            @keydown="onAreaKey($event, area)"
            @focus="onFocus($event, area)"
            @blur="focusedKey = null"
            @pointerenter="onPointerEnter($event, area)"
            @pointerleave="clearPointer"
            @pointerdown="onPointerDown($event, area)"
            @pointerup="touchedKey = null"
            @pointercancel="touchedKey = null"
          >
            <path class="p-body__hit" vector-effect="non-scaling-stroke" :d="area.path" />
          </g>
        </g>
      </g>
      <g
        v-for="area in solidSelectedAreas"
        :key="area.key"
        :transform="`translate(${area.x} ${area.y})`"
        aria-hidden="true"
        class="p-body__badge"
      >
        <circle r="14" />
        <path d="m-6 0 4 4.5L6-5" />
      </g>
    </svg>
  </FigureStage>
</template>
<script setup>
import { computed, ref, useId, watch } from 'vue'
import FigureStage from './visit/FigureStage.vue'
import meshAreas from '../../assets/patient/visit/figure-areas.json'
import front from '../../assets/patient/visit/figure-front.webp'
import back from '../../assets/patient/visit/figure-back.webp'
import uprightAreas from '../../assets/patient/visit/figure-upright-areas.json'
import uprightFront from '../../assets/patient/visit/figure-upright-front.webp'
import uprightBack from '../../assets/patient/visit/figure-upright-back.webp'
import { regionById } from '../../utils/bodyMap'

const props = defineProps({
  interactive: Boolean,
  face: { type: String, default: 'front' },
  active: { type: String, default: null },
  selected: { type: Function, required: true },
  enabled: { type: Function, required: true },
  sideOf: { type: Function, default: () => '' },
  preview: { type: Function, default: () => false },
  showSides: { type: Boolean, default: true }
})
const emit = defineEmits(['select', 'point', 'orientation'])
const uid = `bf-${useId().replace(/[^a-zA-Z0-9_-]/g, '')}`
const areaRefs = new Map()
const hoveredKey = ref(null)
const focusedKey = ref(null)
const touchedKey = ref(null)
const rovingKey = ref(null)
const faceName = computed(() => (props.face === 'front' ? '正面' : '背面'))
const pose = computed(() => props.interactive
  ? { front, back, areas: meshAreas }
  : { front: uprightFront, back: uprightBack, areas: uprightAreas })
const surface = computed(() => pose.value[props.face])

const shapeRegion = (shape) => (['thigh', 'calf'].includes(shape) ? 'leg' : shape)
const shapeName = (shape) => regionById(shapeRegion(shape))?.label || ''

function bodySide(face, part) {
  if (part === 'c') return null
  if (face === 'front') return part === 'vl' ? '右' : '左'
  return part === 'vl' ? '左' : '右'
}

// 热区来自与海报同一帧的网格深度投影。左右以患者自身为准，不能根据屏幕左右直接落词。
const areas = computed(() =>
  pose.value.areas[props.face].map((area) => {
    const [shape, part] = area.key.split(':')
    return {
      ...area,
      shape,
      part,
      id: shapeRegion(shape),
      label: (bodySide(props.face, part) || '') + shapeName(shape)
    }
  })
)
const enabledAreas = computed(() => areas.value.filter((area) => props.enabled(area.id)))

const tabKey = computed(
  () => enabledAreas.value.find((area) => area.key === rovingKey.value)?.key || enabledAreas.value[0]?.key
)

function matchesSide(area) {
  const side = props.sideOf(area.id) || ''
  return area.part === 'c' || !['左', '右'].includes(side) || bodySide(props.face, area.part) === side
}
const solidSelectedAreas = computed(() =>
  areas.value.filter((area) => props.selected(area.id) && matchesSide(area) && props.enabled(area.id))
)

function clearPointer() {
  hoveredKey.value = touchedKey.value = null
}
watch(() => props.face, clearPointer)
const pointed = computed(() => {
  const key = touchedKey.value || hoveredKey.value || focusedKey.value
  const area = areas.value.find((item) => item.key === key && props.enabled(item.id))
  return area ? area.label : null
})
watch(pointed, (label) => emit('point', label), { immediate: true })
function areaClasses(area) {
  return {
    'is-selected': props.selected(area.id) && matchesSide(area),
    'is-soft': props.selected(area.id) && !matchesSide(area),
    'is-active': props.active === area.id && matchesSide(area),
    'is-disabled': !props.enabled(area.id),
    'is-hovered':
      hoveredKey.value === area.key || touchedKey.value === area.key || focusedKey.value === area.key,
    'is-preview': props.preview(area.id) && !props.selected(area.id)
  }
}
function setAreaRef(key, el) {
  if (el) areaRefs.set(key, el)
  else areaRefs.delete(key)
}
function choose(area) {
  if (props.enabled(area.id))
    emit('select', area.id, { part: area.part, side: bodySide(props.face, area.part) })
}
function onFocus(e, area) {
  focusedKey.value = e.currentTarget.matches(':focus-visible') ? area.key : null
  rovingKey.value = area.key
}
function onPointerEnter(e, area) {
  if (e.pointerType === 'mouse' && window.matchMedia('(hover: hover)').matches) hoveredKey.value = area.key
}
function onPointerDown(e, area) {
  if (e.pointerType !== 'mouse' && props.enabled(area.id)) touchedKey.value = area.key
}
function onAreaKey(e, area) {
  if (!props.enabled(area.id)) return
  focusedKey.value = area.key
  if (e.key === 'Enter' || e.key === ' ') {
    e.preventDefault()
    choose(area)
    return
  }
  if (!['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(e.key)) return
  e.preventDefault()
  let target
  if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
    const list = enabledAreas.value
    const index = list.findIndex((item) => item.key === area.key)
    target = list[Math.max(0, Math.min(list.length - 1, index + (e.key === 'ArrowDown' ? 1 : -1)))]
  } else {
    const part = e.key === 'ArrowLeft' ? 'vl' : 'vr'
    target = enabledAreas.value.find((item) => item.shape === area.shape && item.part === part)
  }
  areaRefs.get(target?.key)?.focus()
}
</script>
<style scoped>
.p-body {
  width: 100%;
  height: 100%;
  aspect-ratio: 532/738;
}
.p-body__regions {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  overflow: visible;
  transition: opacity 0.15s var(--ease-out);
}
/* 并排展示时裁去两侧透明留白。图和选区等比居中，避免在窄列里缩小可点范围。 */
.p-body.still :deep(.body-poster),
.p-body.still .p-body__regions {
  width: 132%;
  max-width: none;
  left: 50%;
  transform: translateX(-50%);
}
.turning .p-body__regions {
  opacity: 0;
  pointer-events: none;
}
.p-body__area {
  outline: none;
}
.p-body__hit {
  cursor: pointer;
  pointer-events: all;
  fill: transparent;
  stroke: transparent;
  stroke-width: 1.6;
  transition:
    fill 0.18s,
    stroke 0.18s;
}
.p-body__area.is-soft .p-body__hit {
  fill: color-mix(in srgb, var(--body-sel) 12%, transparent);
}
.p-body__area:is(.is-preview, .is-hovered) .p-body__hit {
  fill: color-mix(in srgb, var(--gold) 49%, transparent);
  stroke: var(--gold);
}
.p-body__area.is-selected .p-body__hit {
  fill: color-mix(in srgb, var(--body-sel) 78%, transparent);
  stroke: var(--body-sel-deep);
}
.p-body__area.is-selected.is-active .p-body__hit {
  stroke: var(--gold);
  stroke-width: 2;
}
.p-body__area:focus-visible .p-body__hit {
  stroke: var(--navy);
  stroke-width: 3;
  fill: var(--gold);
}
.p-body__area.is-disabled .p-body__hit {
  pointer-events: none;
  fill: color-mix(in srgb, var(--navy) 72%, transparent);
}
.p-body__badge,
.p-body__sides {
  pointer-events: none;
}
.p-body__badge circle {
  fill: var(--navy);
  stroke: var(--ivory);
  stroke-width: 2;
}
.p-body__badge path {
  stroke: var(--ivory);
  stroke-width: 3;
  fill: none;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.p-body__sides {
  fill: var(--ivory);
  text-anchor: middle;
  font-weight: 450;
  font-size: 32px;
}
</style>
