<script setup>
import SymptomIcon from './SymptomIcon.vue'
import { Icon } from './visit/Icon'
defineProps({ name: String })
const icons = { 头痛: 'head', 饭后胃胀: 'abd', 腰背酸痛: 'waist', 皮肤发痒: 'skin' }
const paths = {
  咳嗽: 'M10.5 7.5c-2-2.5-4-1.2-6.2 3.5-2 4.1-3.8 10.4.8 9l4-1.7c1.1-.5 1.4-1.4 1.4-3.1z M13.5 7.5c2-2.5 4-1.2 6.2 3.5 2 4.1 3.8 10.4-.8 9l-4-1.7c-1.1-.5-1.4-1.4-1.4-3.1z M12 2v8l-5 4m5-4 5 4',
  膝盖疼:
    'M4 4l5 6c1.8 2.8 4.8.5 4-1L10 2M13 22l.6-6c.3-2.5-4-2.6-5-1.2L7 22 M17 9l2-1m-1 4 3 1m-5 2 1 2M10 12h2',
  鼻塞: 'M9 3C9 11 3 14 5 17c1 2 3 .6 4 1s1 2 3 2 2-2 3-2 3 1 4-1c1-3-4-6-4-14M8 15h1m6 0h1',
  颈肩酸痛: 'M8 2c0 5 1 8-1 10-2 2-5 1-5 6v3m14-19c0 5-1 8 1 10 2 2 5 1 5 6v3M8 15l4 2 4-2M19 3l2-1M19 7l3 1'
}
</script>
<template>
  <SymptomIcon v-if="icons[name]" :part="icons[name]" />
  <svg
    v-else-if="paths[name]"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    stroke-width="1.65"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
  >
    <path :d="paths[name]" />
  </svg>
  <Icon name="Activity" v-else />
</template>
