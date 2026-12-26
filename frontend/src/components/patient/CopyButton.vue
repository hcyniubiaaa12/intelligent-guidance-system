<template>
  <button
    type="button"
    class="p-act__btn"
    :class="{ 'is-copied': copied, 'is-failed': status && !copied }"
    :aria-label="status ? ariaLabel + '，' + status : ariaLabel"
    @click="copy"
  >
    <svg v-if="!copied" width="11" height="11" viewBox="0 0 12 12" aria-hidden="true"><rect x="3.5" y="3.5" width="7" height="7" fill="none" stroke="currentColor"/><path d="M8.5 3.5v-2h-7v7h2" fill="none" stroke="currentColor"/></svg>
    <svg v-else width="11" height="11" viewBox="0 0 12 12" aria-hidden="true"><path d="M2 6.5 5 9.5 10 3.5" fill="none" stroke="currentColor" stroke-width="1.4"/></svg>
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
