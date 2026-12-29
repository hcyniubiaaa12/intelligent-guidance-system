<script setup>
import { ref, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { number } from './content.js'
import approach from '../../../assets/patient/visit/cardsCare.webp'
import rooms from '../../../assets/patient/visit/spacesCare.webp'

const props = defineProps({ items: { type: Array, required: true }, interiors: Boolean, title: String })
const selected = ref(props.interiors ? 0 : 2)
const buttons = ref([])
const group = ref(null)
const seen = ref(false)
const playing = ref(false)
const autoplay = matchMedia('(min-width: 821px) and (prefers-reduced-motion: no-preference)')
let observer,
  visible = false,
  intent
function playback() {
  playing.value = visible && autoplay.matches && !document.hidden
}
onMounted(() => {
  observer = new IntersectionObserver(
    ([entry]) => {
      visible = entry.isIntersecting
      if (visible) seen.value = true
      playback()
    },
    { threshold: 0.16 }
  )
  observer.observe(group.value)
  autoplay.addEventListener('change', playback)
  document.addEventListener('visibilitychange', playback)
})
function advance() {
  if (playing.value) selected.value = (selected.value + 1) % props.items.length
}
function leave() {
  clearTimeout(intent)
}
async function open(i) {
  leave()
  selected.value = i
  if (!matchMedia('(max-width:820px)').matches) return
  await nextTick()
  const el = buttons.value[i]
  if (!el) return
  // The other panel is folding while this one grows. Align only after both settle.
  await Promise.allSettled(
    el
      .getAnimations()
      .filter((a) => a.transitionProperty === 'height')
      .map((a) => a.finished)
  )
  if (!el.isConnected || selected.value !== i) return
  const r = el.getBoundingClientRect()
  const safeTop = document.querySelector('.mast').offsetHeight + 12
  const bottom = innerHeight - 16
  if (r.top < safeTop || r.bottom > bottom) {
    const y = safeTop + Math.max(0, (bottom - safeTop - r.height) * 0.42)
    scrollBy({
      top: r.top - y,
      behavior: matchMedia('(prefers-reduced-motion:reduce)').matches ? 'instant' : 'smooth'
    })
  }
}
function hover(e, i) {
  leave()
  if (e.pointerType === 'mouse' && matchMedia('(hover:hover) and (min-width: 821px)').matches) {
    intent = setTimeout(() => open(i), 140)
  }
}
function step(i, dir) {
  const target = (i + dir + props.items.length) % props.items.length
  buttons.value[target]?.focus({ preventScroll: true })
  open(target)
}
onBeforeUnmount(() => {
  leave()
  observer?.disconnect()
  autoplay.removeEventListener('change', playback)
  document.removeEventListener('visibilitychange', playback)
})
</script>

<template>
  <div ref="group" class="stories" role="group" :aria-label="title" :class="{ gallery: interiors, seen }">
    <button
      v-for="(item, i) of items"
      :key="item.title"
      :ref="(el) => (buttons[i] = el)"
      class="story"
      :aria-label="number(i + 1) + ' ' + item.title"
      :aria-expanded="selected === i"
      :aria-describedby="(interiors ? 'space-' : 'step-') + i"
      @pointerenter="hover($event, i)"
      @pointerleave="leave"
      @click="open(i)"
      @keydown.right.prevent="step(i, 1)"
      @keydown.left.prevent="step(i, -1)"
    >
      <span aria-hidden="true" class="swells">
        <svg class="tide lower" viewBox="0 0 420 100" preserveAspectRatio="none">
          <path d="M0,59 Q60,3 120,34 T243,35 T376,33 Q398,36 420,21 V100 H0Z" />
        </svg>
        <svg class="tide upper" viewBox="0 0 460 100" preserveAspectRatio="none">
          <path d="M0,24 C45,40 72,77 139,54 C219,29 243,62 312,30 S409,8 460,47 V100 H0Z" />
        </svg>
      </span>
      <span class="story-n" aria-hidden="true">{{ number(i + 1) }}</span>
      <span
        class="photo-frame"
        :style="{
          '--slice': (-100 * (i + 0.5)) / 3 + '%',
          '--eye': interiors ? '50%' : i === 2 ? '23%' : '26%'
        }"
      >
        <img
          :src="interiors ? rooms : approach"
          :alt="item.alt + '（场景示意）'"
          loading="lazy"
          draggable="false"
        />
      </span>
      <span class="brief" :aria-hidden="selected === i"
        ><b>{{ item.title }}</b
        ><span>{{ item.short }}</span></span
      >
      <span class="story-detail" :aria-hidden="selected !== i">
        <b>{{ item.title }}</b>
        <span>{{ item.detail }}</span>
        <i aria-hidden="true"></i>
        <strong>{{ item.note }}</strong>
      </span>
      <span
        v-if="playing && selected === i"
        class="progress-line"
        aria-hidden="true"
        @animationend.self="advance"
      ></span>
      <span class="sr" :id="(interiors ? 'space-' : 'step-') + i">{{
        selected === i ? item.detail + ' ' + item.note : item.short
      }}</span>
    </button>
  </div>
</template>

<style scoped>
.stories {
  display: flex;
  gap: clamp(14px, 1.52vw, 20px);
  margin: 31px 0 27px;
  --height: clamp(435px, 40vw, 500px);
  --gap: 8px;
  --corner: 24px;
  --pan: 0.7s cubic-bezier(0.4, 0, 0.2, 1);
}
.story {
  position: relative;
  min-width: 0;
  height: var(--height);
  border-radius: var(--corner);
  overflow: hidden;
  isolation: isolate;
  flex: 1 1 0;
  background: var(--ivory);
  color: var(--navy);
  text-align: left;
  transition: flex-grow var(--pan);
}
.story[aria-expanded='true'] {
  flex-grow: 2.63;
}
.photo-frame {
  --eye: 50%;
  --slice: 0%;
  display: block;
  overflow: hidden;
  position: absolute;
  left: var(--gap);
  top: var(--gap);
  height: 60%;
  width: calc(100% - 2 * var(--gap));
  border-radius: calc(var(--corner) - var(--gap) + 1px);
  transition:
    height var(--pan),
    width var(--pan);
  container-type: size;
}
.photo-frame img {
  position: absolute;
  display: block;
  max-width: none;
  left: 50%;
  top: var(--eye);
  width: 304%;
  width: max(303cqw, 202cqh);
  height: auto;
  transform: translate(var(--slice), calc(-1 * var(--eye)));
  pointer-events: none;
}
.story[aria-expanded='true'] .photo-frame {
  height: calc(100% - 2 * var(--gap));
  width: 47.1%;
}
.story-n {
  display: grid;
  place-items: center;
  position: absolute;
  left: calc(var(--gap) + 12px);
  top: calc(var(--gap) + 12px);
  border-radius: 50%;
  font-weight: 520;
  background: var(--ivory);
  color: var(--navy);
  z-index: 2;
  font-size: 14px;
  width: 40px;
  aspect-ratio: 1;
}
.brief,
.story-detail {
  display: block;
  position: absolute;
  pointer-events: none;
}
.brief {
  left: 8.1%;
  right: 7%;
  top: calc(60% + var(--gap) + 16px);
  transition:
    opacity 0.28s ease 0.34s,
    transform 0.48s var(--ease) 0.26s;
}
.brief b,
.story-detail b {
  display: block;
  font-size: 17px;
  font-weight: 430;
  letter-spacing: 0.095em;
}
.brief span {
  display: block;
  text-wrap: balance;
  margin-top: 9px;
  color: var(--muted);
  font-size: 15px;
  font-weight: 350;
  line-height: 1.73;
  letter-spacing: 0.01em;
}
.story[aria-expanded='true'] .brief {
  opacity: 0;
  transform: translateY(15px);
  transition:
    opacity 0.11s,
    transform 0.25s;
}
.story-detail {
  bottom: 8%;
  left: 52.2%;
  right: 4.5%;
  color: var(--ivory);
  opacity: 0;
  transform: translateX(14px);
  filter: blur(7px);
  transition:
    opacity 0.12s,
    transform 0.2s var(--ease);
}
.story[aria-expanded='true'] .story-detail {
  opacity: 1;
  transform: none;
  filter: none;
  transition:
    opacity 0.9s cubic-bezier(0.22, 1, 0.36, 1) 0.26s,
    filter 0.9s cubic-bezier(0.22, 1, 0.36, 1) 0.26s,
    transform 0.71s var(--ease) 0.24s;
}
.story-detail b {
  font-size: 26px;
  font-weight: 340;
  margin-bottom: 18px;
}
.story-detail span {
  display: block;
  text-wrap: pretty;
  font-size: 16px;
  font-weight: 330;
  line-height: 1.75;
  letter-spacing: 0.018em;
  color: var(--cloud);
}
.story-detail i {
  display: block;
  height: 1px;
  width: 17%;
  background: color-mix(in srgb, var(--paper) 33%, transparent);
  margin: 26px 0 18px;
}
.story-detail strong {
  font-weight: 440;
  font-size: 16px;
  line-height: 1.62;
  display: block;
}
.swells {
  position: absolute;
  inset: 0 0 -25%;
  background: var(--navy);
  z-index: -1;
  transform: translateY(75.2%);
  transition: transform var(--pan);
}
.story[aria-expanded='true'] .swells {
  transform: translateY(-18%);
}
.tide {
  display: block;
  position: absolute;
  bottom: calc(100% - 3px);
  transform-origin: bottom;
  width: 170%;
  height: clamp(40px, 4vw, 62px);
  left: -15%;
  fill: var(--navy);
  animation: tide 11s ease-in-out infinite alternate;
}
.lower {
  bottom: calc(100% - 2px);
  opacity: 0.35;
  animation-direction: alternate-reverse;
  animation-duration: 8s;
}
.story:nth-child(2) .tide {
  animation-delay: -5s;
  height: 9%;
}
.story:nth-child(3) .tide {
  animation-delay: -2s;
}
@keyframes tide {
  from {
    transform: translateX(-3%) scaleY(0.92);
  }
  to {
    transform: translateX(-28%) scaleY(1.15);
  }
}
.progress-line {
  display: block;
  position: absolute;
  left: 52.2%;
  right: 4.5%;
  bottom: 22px;
  height: 1px;
  background: var(--ivory);
  transform-origin: left;
  animation: fill-line 5s linear both;
}
.stories:is(:hover, :focus-within) .progress-line {
  animation-play-state: paused;
}
@keyframes fill-line {
  from {
    transform: scaleX(0);
  }
  to {
    transform: scaleX(1);
  }
}
@media (prefers-reduced-motion: no-preference) {
  .stories.seen .story {
    animation: story-arrive 0.8s var(--ease) backwards;
  }
  .stories.seen .story:nth-child(2) {
    animation-delay: 0.095s;
  }
  .stories.seen .story:nth-child(3) {
    animation-delay: 0.19s;
  }
}
@keyframes story-arrive {
  from {
    opacity: 0;
    filter: blur(8px);
    transform: translateY(19px);
  }
}
@media (min-width: 821px) and (max-width: 1040px) {
  .story[aria-expanded='true'] {
    flex-grow: 2.94;
  }
  .story-detail {
    left: 48%;
    right: 4%;
    bottom: 7%;
  }
  .story[aria-expanded='true'] .photo-frame {
    width: 43%;
  }
  .story-detail span {
    font-size: 14px;
  }
  .brief {
    top: calc(59% + 15px);
    left: 8%;
    right: 7%;
  }
  .photo-frame {
    height: 57%;
  }
  .brief span {
    font-size: 13px;
  }
}
@media (max-width: 820px) {
  .stories {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 11px;
    --gap: 8px;
    margin: 25px 0;
  }
  .stories {
    overflow-anchor: none;
  }
  .stories:not(.gallery) .story .photo-frame {
    --eye: 6% !important;
  }
  .stories:not(.gallery) .story:nth-child(2) .photo-frame {
    --eye: 13% !important;
  }
  .story,
  .story[aria-expanded='true'] {
    display: block;
    height: auto;
    min-height: 65px;
    transition: height 0.54s var(--ease);
  }
  .story {
    height: 64px;
  }
  .story[aria-expanded='true'] {
    display: block;
    height: calc(clamp(176px, 50vw, 305px) + 241px);
  }
  .photo-frame,
  .story[aria-expanded='true'] .photo-frame {
    width: calc(100% - 16px);
    height: clamp(176px, 50vw, 305px);
    opacity: 0;
    transform: translateY(-22px);
    transition:
      opacity 0.25s,
      transform 0.38s var(--ease);
  }
  .story[aria-expanded='true'] .photo-frame {
    opacity: 1;
    transform: none;
    transition-delay: 0.13s;
  }
  .story-n {
    top: 12px;
    left: 12px;
    background: var(--navy);
    color: var(--ivory);
    transition:
      background 0.36s,
      color 0.36s;
    width: 39px;
  }
  .story[aria-expanded='true'] .story-n {
    background: var(--ivory);
    color: var(--navy);
  }
  .brief {
    top: 19px;
    left: 65px;
    transition: opacity 0.24s ease 0.16s;
  }
  .brief b {
    font-size: 16px;
    font-weight: 500;
  }
  .brief span {
    display: none;
  }
  .story-detail {
    left: 20px;
    right: 20px;
    bottom: auto;
    top: calc(clamp(176px, 50vw, 305px) + 26px);
  }
  .story[aria-expanded='true'] .story-detail {
    transition-delay: 0.2s;
  }
  .story-detail b {
    font-size: 21px;
    margin: 0 0 11px;
  }
  .story-detail span {
    font-size: 14px;
    line-height: 1.69;
  }
  .story-detail i {
    margin: 15px 0 11px;
  }
  .story-detail strong {
    font-size: 15px;
  }
  .swells {
    transform: translateY(79.2%);
    transition-duration: 0.5s;
  }
  .tide,
  .story:nth-child(2) .tide {
    height: 11px;
  }
  .story[aria-expanded='true'] .swells {
    transform: translateY(-5%);
  }
}
@media (min-width: 500px) and (max-width: 820px) {
  .story[aria-expanded='true'] {
    height: calc(clamp(176px, 50vw, 305px) + 215px);
  }
  .story-detail {
    left: 26px;
    right: 26px;
  }
}
</style>
