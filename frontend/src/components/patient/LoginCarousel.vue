<template>
  <section class="p-tour" aria-roledescription="轮播图" aria-label="导诊服务介绍"
    @focusin="focused = $event.target.matches(':focus-visible')" @focusout="focused = false"
    @pointerdown="beginSwipe" @pointerup="endSwipe" @pointercancel="start = null"
    @keydown.left.prevent="step($event, -1)" @keydown.right.prevent="step($event, 1)">
    <div class="p-tour__photos" aria-hidden="true">
      <img v-for="(slide, i) in slides" :key="slide.src" class="p-tour__image" :class="{ 'is-current': i === index }"
        :src="slide.src" :fetchpriority="i === 0 ? 'high' : 'low'" alt=""  draggable="false"/>
    </div>
    <div class="p-tour__caption" :aria-live="playing ? 'off' : 'polite'" aria-atomic="true">
      <div :key="index">
        <h2>{{ slides[index].title }}</h2>
        <p>{{ slides[index].text }}</p>
      </div>
    </div>
    <div class="p-tour__pager" role="group" aria-label="选择图片"
      @pointerenter="hovered = $event.pointerType === 'mouse'" @pointerleave="hovered = false">
      <button v-for="(slide, i) in slides" :key="slide.title" type="button" class="p-tour__dot"
        :aria-label="'第' + (i + 1) + '张，' + slide.title" :aria-current="index === i ? 'true' : null"
        @click="go(i)"/>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import guide from '../../assets/patient/visit/waterCare.webp'
import conversation from '../../assets/patient/visit/cardsCare.webp'
import records from '../../assets/patient/visit/spacesCare.webp'

const props = defineProps({ editing: Boolean })
const slides = [
  { src: guide, title: '出发前，先熟悉路线', text: '在 3D 医院里查看楼栋和楼层。' },
  { src: conversation, title: '从哪里不舒服说起', text: '选好部位，补充感受和持续时间。' },
  { src: records, title: '随时回看就诊记录', text: '在就诊记录里查看导诊建议和挂号信息。' }
]
const INTERVAL_MS = 3000
const index = ref(0)
const motion = window.matchMedia('(prefers-reduced-motion: reduce)')
const reduced = ref(motion.matches)
const hovered = ref(false)
const focused = ref(false)
const hidden = ref(document.hidden)
const playing = computed(() => !reduced.value && !hidden.value && !props.editing && !hovered.value && !focused.value)

function go(next) {
  index.value = (next + slides.length) % slides.length
}

function step(event, direction) {
  go(index.value + direction)
  event.currentTarget.querySelectorAll('button')[index.value]?.focus({ preventScroll: true })
}

// 输入期间与后台标签页不切图；手动切换后从当前图片重新计时。
watch([playing, index], ([active], _, cleanup) => {
  if (!active) return
  const timer = window.setTimeout(() => go(index.value + 1), INTERVAL_MS)
  cleanup(() => window.clearTimeout(timer))
}, { immediate: true })

function syncMotion() { reduced.value = motion.matches }
function syncVisibility() { hidden.value = document.hidden }
onMounted(() => {
  motion.addEventListener?.('change', syncMotion)
  document.addEventListener('visibilitychange', syncVisibility)
})
onBeforeUnmount(() => {
  motion.removeEventListener?.('change', syncMotion)
  document.removeEventListener('visibilitychange', syncVisibility)
})

let start = null
function beginSwipe(e) {
  if (!e.isPrimary || e.button !== 0 || e.target.closest('button')) return
  start = { id: e.pointerId, x: e.clientX, y: e.clientY }
  e.currentTarget.setPointerCapture(e.pointerId)
}
function endSwipe(e) {
  if (start?.id !== e.pointerId) return
  const dx = e.clientX - start.x
  const dy = e.clientY - start.y
  start = null
  if (Math.abs(dx) >= 32 && Math.abs(dx) > Math.abs(dy) * 1.4) go(index.value + (dx < 0 ? 1 : -1))
}
</script>

<style scoped>
.p-tour {
  position: relative;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  border-radius: 30px;
  color: var(--surface);
  background: var(--login-sky);
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
  padding: clamp(16px, 2.15vw, 34px);
  padding-bottom: clamp(12px, 2.1vh, 22px);
  touch-action: pan-y pinch-zoom;
  user-select: none;
  isolation: isolate;
}
.p-tour__photos, .p-tour::after {
  position: absolute;
  inset: 0;
  pointer-events: none;
  z-index: -1;
}
.p-tour__photos { overflow: hidden; container-type: size; }
.p-tour::after { content: ''; background: var(--login-shade); }
.p-tour__image {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: 50% 47%;
  opacity: 0;
  transition: opacity .68s ease-in-out;
}
/* 后两张复用就诊指南与院内空间的三联图，分别对齐医生和候诊区。 */
.p-tour__image:nth-child(2), .p-tour__image:nth-child(3) {
  left: 50%;
  top: 50%;
  width: max(303cqw, 202cqh);
  height: auto;
  max-width: none;
  transform: translate(-50%, -50%);
}
.p-tour__image:nth-child(2) { top: 26%; transform: translate(-50%, -26%); }
.p-tour__image:nth-child(3) { transform: translate(-83.333%, -50%); }
.p-tour__image.is-current { opacity: 1; }
.p-tour__caption { text-shadow: var(--login-shadow-text); }
.p-tour__caption > div { animation: p-arrive .42s var(--ease-out); }
.p-tour__caption h2 { font-size: clamp(22px, 2.13vw, 34px); line-height: 1.45; font-weight: 500; letter-spacing: .08em; }
.p-tour__caption p { margin-top: 7px; font-size: clamp(15px, 1.12vw, 18px); line-height: 1.6; }
.p-tour__pager { display: flex; align-items: center; align-self: flex-start; margin-top: 7px; }
.p-tour__dot {
  position: relative;
  display: grid;
  place-items: center;
  height: 44px;
  width: 40px;
  padding: 0;
  border: none;
  background: transparent;
  color: inherit;
  cursor: pointer;
}
.p-tour__dot::after {
  content: '';
  width: 8px;
  height: 8px;
  opacity: .68;
  border-radius: var(--r-full);
  background: currentColor;
  transition: width .36s var(--ease-out), opacity .2s;
}
.p-tour__dot[aria-current]::after { width: 35px; opacity: 1; }
.p-tour__dot:hover::after { opacity: 1; }
.p-tour .p-tour__dot:focus-visible { outline-color: var(--surface); outline-offset: -5px; border-radius: var(--r-sm); }
@media (max-width: 959px) and (orientation: portrait),
       (max-width: 790px) and (min-height: 561px), (max-width: 559px) {
  .p-tour {
    padding: 0;
    align-items: center;
    border-radius: 18px;
  }
  .p-tour__caption { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  .p-tour::after { background: var(--login-shade-small); }
  .p-tour__pager { position: relative; margin-top: 0; align-self: center; padding-inline: 3px; }
  .p-tour__pager::before {
    content: '';
    position: absolute;
    inset: 10px 0;
    border-radius: var(--r-full);
    background: var(--login-glass);
  }
  .p-tour__dot { width: 36px; }
  .p-tour__dot[aria-current]::after { width: 25px; }
  .p-tour__dot::after { height: 6px; width: 6px; }
}
@media (max-height: 560px) and (min-width: 560px) {
  .p-tour { border-radius: 20px; padding: 9px 15px; }
  .p-tour__caption p { display: none; }
  .p-tour__caption h2 { font-size: 20px; }
  .p-tour__pager { margin-top: 2px; }
}
@media (max-height: 355px) and (min-width: 560px) {
  .p-tour__caption h2 { font-size: 17px; }
  .p-tour__pager { margin-block: -5px; }
}
</style>
