<template>
  <span class="companion-sprite" :class="{ 'is-working': thinking, 'is-moving': dragging }"
    :data-base="companion.base || companion.id">
    <img :src="thinking ? working : idle" :alt="companion.name" draggable="false" />
  </span>
</template>

<script setup>
import idle from '../../assets/patient/companions/idle.webp'
import working from '../../assets/patient/companions/thinking.webp'

defineProps({
  companion: { type: Object, required: true },
  thinking: Boolean,
  dragging: Boolean
})
</script>

<style scoped>
/* 每张图三列伙伴，第二行为同一姿态的闭眼帧。 */
.companion-sprite {
  display: block;
  width: 100%;
  height: 100%;
  position: relative;
  overflow: hidden;
  pointer-events: none;
  user-select: none;
  animation: hover-idle 3.6s ease-in-out infinite;
}
.companion-sprite img {
  position: absolute;
  inset: 0 auto auto 0;
  display: block;
  width: 300%;
  max-width: none;
  height: 200%;
  animation: blink 5.6s step-end infinite;
}
.companion-sprite[data-base="qingnang"] img { left: -100%; }
.companion-sprite[data-base="nuandeng"] img { left: -200%; }
.companion-sprite.is-working { animation: working 1.3s ease-in-out infinite; transform-origin: 50% 94%; }
.companion-sprite.is-working img { animation-duration: 2.8s; }
.companion-sprite.is-moving { animation: none; transform: rotate(7deg); }
@keyframes hover-idle { 50% { transform: translateY(-5%); } }
@keyframes working { 50% { transform: translateY(2%) rotate(-2deg); } }
@keyframes blink {
  0%, 36%, 81%, 100% { transform: translateY(0); }
  33%, 73% { transform: translateY(-50%); }
}
</style>
