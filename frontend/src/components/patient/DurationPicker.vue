<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { Icon } from './visit/Icon'
import { durations } from '../../utils/consultDraft'

const duration = defineModel({ type: String, default: '' })
const open = ref(false)
const tools = ref(null)
const anchor = ref(null)

function choose(value) {
  duration.value = value
  open.value = false
  anchor.value?.focus({ preventScroll: true })
}
function outside(event) {
  if (!tools.value?.contains(event.target)) open.value = false
}
onMounted(() => document.addEventListener('pointerdown', outside))
onBeforeUnmount(() => document.removeEventListener('pointerdown', outside))
</script>
<template>
  <div ref="tools" class="time-field" @keydown.esc.stop="choose(duration)"
    @focusout="$event.relatedTarget && !tools.contains($event.relatedTarget) && (open = false)">
    <button ref="anchor" class="writer-tool" :class="{ highlighted: duration }" :aria-expanded="open" @click="open = !open">
      <Icon name="Clock3" size="16" />{{ duration || '持续时间' }}<Icon name="ChevronDown" size="14" />
    </button>
    <div v-if="open" class="time-list" role="group" aria-label="选择持续时间">
      <button v-for="d in durations" :key="d" :aria-pressed="duration === d" @click="choose(d)">
        {{ d }}<Icon name="Check" v-if="d === duration" size="16" />
      </button>
      <button v-if="duration" @click="choose('')">清除时间</button>
    </div>
  </div>
</template>
<style scoped>
.time-field { position: relative; }
.time-list {
  position: absolute;
  z-index: 4;
  bottom: calc(100% + 10px);
  left: 0;
  width: 159px;
  max-height: min(240px, 39dvh);
  overflow-y: auto;
  padding: 7px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: var(--sh-raised);
  border: 1px solid var(--line);
  border-radius: 16px;
}
.time-list button {
  font-size: 14px;
  width: 100%;
  height: 42px;
  border-radius: 10px;
  padding: 0 13px;
  justify-content: space-between;
}
.time-list button:hover { background: var(--surface-soft); }
@media (max-width: 600px) {
  .time-list { right: 0; left: auto; }
}
/* 横屏时列表上方是可滚动的对话区边界，分两行显示，避免第一项被裁掉。 */
@container chat-stage (min-width: 380px) and (max-height: 480px) {
  .time-list {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    inset: auto auto calc(100% + 6px) 50%;
    transform: translateX(-50%);
    width: 252px;
    padding: 5px;
  }
  .time-list:has(> :nth-child(5)) {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    width: 354px;
  }
  .time-list button { height: 40px; padding: 0 8px; gap: 4px; }
}
</style>
