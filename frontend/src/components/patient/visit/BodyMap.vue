<script setup>
import { computed, ref, watch } from 'vue'
import { bodyName, parts, detailParts, focusOf, detailOf } from '../../../utils/visitIndex'
import FigureStage from './FigureStage.vue'

const props = defineProps({ active: String })
const emit = defineEmits(['pick', 'static'])
const preview = defineModel('preview', { type: String, default: '' })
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
const pinPreview = computed(() => !focus.value && ['chest', 'belly'].includes(preview.value)
  ? 'torso' : preview.value)
function shade(id = '', event) {
  if (event?.pointerType === 'touch' || (event?.type === 'focus' && !event.target.matches(':focus-visible'))) return
  preview.value = id
}
defineExpose({ shade })
function select(id) {
  shade()
  emit('pick', id)
}
function flip(value) {
  if (value === face.value) return stage.value?.align()
  if (focus.value) select('')
  face.value = value
}
function fallback() {
  fixed.value = true
  emit('static')
}
watch(() => props.active, () => {
  shade()
  if (focus.value) face.value = focus.value === 'back' ? 'back' : 'front'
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
      :preview="preview"
      :data-zone="active"
      @pick="select"
      @point="shade"
      @orientation="face = $event"
      @static="fallback"
    >
      <button
        v-for="p in anchors"
        v-show="visible.includes(p.id)"
        :key="p.id"
        type="button"
        class="site-pin"
        :class="{ preview: pinPreview === p.id }"
        :data-joint="p.id"
        :aria-label="(p.parent ? '定位' : '放大') + p.name"
        :aria-pressed="active === p.id"
        @click="select(p.id)"
        @pointerenter="shade(p.id, $event)"
        @pointerleave="shade()"
        @focus="shade(p.id, $event)"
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
        :class="{ preview: preview === key }"
        @click="select(active === key ? '' : key)"
        @pointerenter="shade(key, $event)"
        @pointerleave="shade()"
        @focus="shade(key, $event)"
        @blur="shade()"
      >
        {{ bodyName(key) }}
      </button>
    </div>
  </section>
</template>

<style scoped>
.figure {
  --nav-gap: clamp(16px, 2.67svh, 24px);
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
  min-height: 42px;
  cursor: pointer;
  white-space: nowrap;
  letter-spacing: 0.14em;
  font-weight: 400;
  font-size: 13px;
  transition: opacity 0.36s var(--ease);
  animation: pin-in 0.6s 0.2s var(--ease) backwards;
}
.figure-stage[data-view='']:is(.turning, .profile) .site-pin:not(:focus-visible),
.site-pin[data-occluded] {
  opacity: 0;
  pointer-events: none;
  transition-duration: 0.16s;
}
.site-pin[data-occluded] {
  visibility: hidden;
}
.site-pin[data-left] {
  left: calc(var(--pin) - var(--reach));
  transform: translate(-100%, -50%);
}
.site-pin i,
.site-pin i::after {
  height: 1px;
  background: var(--figure-line);
  position: absolute;
  right: 100%;
  display: block;
  width: var(--reach);
}
.site-pin i {
  box-sizing: content-box;
  border-block: 7px solid transparent;
  background-clip: content-box;
}
.site-pin[data-left] i {
  left: 100%;
  right: auto;
}
.site-pin i::before {
  content: '';
  position: absolute;
  width: 9px;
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
.site-pin[data-left] i::before {
  left: 100%;
}
.site-pin span {
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--navy);
  padding: 0 14px;
  height: 33px;
  border-radius: 40px;
  outline: 1px solid color-mix(in srgb, var(--ivory) 25%, transparent);
  transition:
    font-weight 0.16s var(--ease),
    background 0.24s,
    color 0.24s;
}
.site-pin:is(.preview, :focus-visible, [aria-pressed='true']) span {
  font-weight: 700;
}
.site-pin[aria-pressed='true'] span {
  color: var(--navy);
  background: var(--ivory);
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
  font-weight: 650;
}
.part-nav {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 0 0 var(--nav-gap);
  z-index: 1;
}
.part-nav button {
  font-size: 13px;
  letter-spacing: 0.14em;
  white-space: nowrap;
  min-height: 44px;
  padding: 0 clamp(9px, 1.11vw, 17px);
  border-radius: 30px;
  background: color-mix(in srgb, var(--ivory) 8%, transparent);
  transition:
    font-weight 0.16s var(--ease),
    background 0.24s,
    color 0.24s;
}
.part-nav button:is(.preview, :focus-visible) {
  background: color-mix(in srgb, var(--ivory) 18%, transparent);
  font-weight: 700;
}
.part-nav button[aria-pressed='true'] {
  font-weight: 700;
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
  .figure {
    margin-inline: clamp(-60px, 260px - 22vw, 0px);
    overflow: clip;
  }
  .figure-stage {
    --under-nav: calc(44px + var(--nav-gap));
    margin-top: -9px;
  }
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
    height: 36px;
    min-width: clamp(70px, 23vw, 108px);
    letter-spacing: 0.2em;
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
    font-weight: 320;
    min-height: 44px;
    flex: auto;
    padding: 0 1px;
    background: none;
    color: color-mix(in srgb, var(--ivory) 70%, transparent);
    border-radius: 0;
    letter-spacing: 0.06em;
  }
  .part-nav button:is(.preview, :focus-visible, [aria-pressed='true']) {
    color: var(--ivory);
    background: none;
    font-weight: 670;
  }
}
@media (max-width: 820px) and (min-height: 740px) {
  .face-controls {
    margin-block: 3svh 5svh;
  }
}
</style>
