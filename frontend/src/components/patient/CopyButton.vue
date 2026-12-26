<template>
  <button
    type="button"
    class="p-act__btn"
    :class="{ 'p-act__btn--icon': !text, 'is-copied': copied, 'is-failed': status && !copied }"
    :aria-label="status ? ariaLabel + '，' + status : ariaLabel"
    :title="text ? undefined : status || ariaLabel"
    @click="copy"
  >
    <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor"
      stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true">
      <path v-if="copied" d="m4 12 5 5L20 6" />
      <g v-else>
        <rect x="8" y="8" width="13" height="13" rx="2.5" />
        <path d="M15.5 5V4.8A1.8 1.8 0 0 0 13.7 3H5.5A2.5 2.5 0 0 0 3 5.5v8.2a1.8 1.8 0 0 0 1.8 1.8H5" />
      </g>
    </svg>
    <span aria-live="polite">{{ status || text }}</span>
  </button>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue'
import { copyToClipboard } from '../../utils/clipboard'

const props = defineProps({
  content: { type: String, required: true },
  ariaLabel: { type: String, required: true },
  text: { type: String, default: '复制' }
})

const status = ref('')
const copied = computed(() => status.value === '已复制')
let timer
let attempt = 0

async function copy() {
  const current = ++attempt
  clearTimeout(timer)
  status.value = ''
  const ok = await copyToClipboard(props.content)
  if (current !== attempt) return
  status.value = ok ? '已复制' : '复制失败'
  timer = setTimeout(() => { status.value = '' }, 2000)
}

onBeforeUnmount(() => {
  ++attempt
  clearTimeout(timer)
})
</script>
