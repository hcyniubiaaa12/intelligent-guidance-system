<template>
  <div ref="root" class="notice" role="status" @pointerenter="pause" @pointerleave="resume"
    @focusin="pause" @focusout="resume">
    <Icon class="notice-icon" :name="copy[0]" :size="19" />
    <div class="notice-text">
      <strong>{{ copy[1] }}</strong>
      <p>{{ copy[2] }}</p>
      <button v-if="kind !== 'test'" type="button" class="notice-link" @click="emit('open')">
        {{ copy[3] }}<Icon name="ArrowRight" :size="14" />
      </button>
    </div>
    <button type="button" class="notice-close" aria-label="关闭提醒" @click="emit('dismiss')">
      <Icon name="X" :size="16" />
    </button>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Icon } from './visit/Icon'

const props = defineProps({
  kind: { type: String, required: true },
  hasTarget: { type: Boolean, default: false }
})
const emit = defineEmits(['dismiss', 'expire', 'open'])
const root = ref(null)
const copy = computed(() => ({
  test: ['Bell', '测试通知', '站内提醒正常，未创建对话。'],
  candidate: ['FileHeart', '健康档案有待确认项', '确认后才会更新您的档案。', '查看待确认项'],
  visit: [
    props.hasTarget ? 'MapPin' : 'CalendarCheck',
    '挂号记录已更新',
    '出发前，请核对就诊科室和院区路线。',
    props.hasTarget ? '查看科室 3D 位置' : '查看我的挂号'
  ],
  booking: ['CalendarCheck', '代挂已完成', '您可以查看挂号结果。', '查看对话'],
  followup: ['Bell', '有一条新追问', '请在对话里补充信息。', '查看对话'],
  card: ['Bell', '导诊建议已生成', '返回对话查看详情。', '查看对话'],
  reply: ['Bell', '医向导已回复', '您有一条新回复。', '查看对话']
})[props.kind])

let timer
function pause() {
  clearTimeout(timer)
}
function resume() {
  pause()
  if (document.hidden || !document.hasFocus() || root.value?.matches(':hover, :focus-within')) return
  timer = setTimeout(() => {
    if (document.querySelector('dialog[open], .p-overlay, .p-tour')) resume()
    else emit('expire')
  }, 8000)
}
onMounted(() => {
  resume()
  document.addEventListener('visibilitychange', resume)
  window.addEventListener('focus', resume)
  window.addEventListener('blur', pause)
})
onBeforeUnmount(() => {
  pause()
  document.removeEventListener('visibilitychange', resume)
  window.removeEventListener('focus', resume)
  window.removeEventListener('blur', pause)
})
</script>

<style scoped>
.notice {
  pointer-events: auto;
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 15px 12px 15px 16px;
  border-radius: 16px;
  color: var(--settings-fg);
  background: var(--settings-dropdown);
  border: 1px solid var(--settings-border-strong);
  box-shadow: var(--settings-pop-shadow);
  font-size: var(--patient-ui-size);
  line-height: 1.5;
}
.notice-icon { margin-top: 3px; color: var(--settings-accent); flex: none; }
.notice-text { flex: 1; }
.notice-text p { margin-top: 3px; color: var(--settings-fg-2); font-size: max(13px, var(--patient-ui-size) - 1px); }
.notice-link, .notice-close {
  background: transparent;
  border: none;
  font: inherit;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 0;
  cursor: pointer;
}
.notice-link { color: var(--settings-accent); font-weight: 550; margin-top: 6px; }
.notice-close { padding: 6px; border-radius: 8px; color: var(--settings-muted); }
.notice-close:hover { color: var(--settings-fg); background: var(--settings-card-hover); }
@media (prefers-reduced-motion: no-preference) {
  .notice { animation: notice-in .22s var(--ease); }
  @keyframes notice-in { from { opacity: 0; transform: translateY(-8px); } }
}
</style>
