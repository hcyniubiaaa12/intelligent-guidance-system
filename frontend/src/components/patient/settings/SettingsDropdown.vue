<template>
  <div ref="root" class="s-select" :class="{ 'is-open': open }" @focusout="onFocusOut" @keydown="onKeydown">
    <button
      ref="trigger"
      type="button"
      class="s-select__trigger"
      :aria-expanded="open"
      :aria-label="ariaLabel"
      aria-haspopup="listbox"
      @click="open = !open"
    >
      <span class="s-select__label">{{ currentLabel }}</span>
      <Icon name="ChevronDown" :size="15" class="s-select__chev" />
    </button>
    <div v-if="open" ref="menu" class="s-select__menu" :class="{ 'with-samples': options.some(o => o.stack) }"
      role="listbox" :aria-label="ariaLabel">
      <button
        v-for="opt in options"
        :key="opt.value"
        type="button"
        role="option"
        class="s-select__opt"
        :aria-selected="opt.value === modelValue"
        :class="{ 'is-selected': opt.value === modelValue }"
        :style="opt.stack ? { fontFamily: opt.stack } : undefined"
        @click="choose(opt.value)"
      >
        <span>{{ opt.label }}</span>
        <span v-if="opt.stack" aria-hidden="true" class="s-select__sample">医向导 Aa 12</span>
        <Icon v-if="opt.value === modelValue" name="Check" :size="14" />
      </button>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Icon } from '../visit/Icon'

const props = defineProps({
  modelValue: { type: String, required: true },
  options: { type: Array, required: true },
  ariaLabel: { type: String, default: '选择选项' }
})
const emit = defineEmits(['update:modelValue'])

const root = ref(null)
const trigger = ref(null)
const menu = ref(null)
const open = ref(false)
const currentLabel = computed(() => props.options.find((o) => o.value === props.modelValue)?.label || '')

// 设置正文独立滚动。按实际可见空间翻转列表，并让小屏上靠左的触发器向右展开。
function positionMenu() {
  if (!trigger.value || !menu.value) return
  const box = trigger.value.getBoundingClientRect()
  const pane = root.value.closest('.settings-body')?.getBoundingClientRect()
  const above = box.top - Math.max(0, pane?.top || 0) - 12
  const below = Math.min(innerHeight, pane?.bottom ?? innerHeight) - box.bottom - 12
  const el = menu.value
  const up = below < Math.min(el.scrollHeight + 2, 440) && above > below
  el.style.top = up ? 'auto' : 'calc(100% + 6px)'
  el.style.bottom = up ? 'calc(100% + 6px)' : 'auto'
  el.style.maxHeight = Math.max(0, Math.min(440, up ? above : below)) + 'px'
  const left = Math.max(8, (pane?.left ?? 0) + 8)
  const right = Math.min(innerWidth, pane?.right ?? innerWidth) - 8
  el.style.maxWidth = Math.max(0, right - left) + 'px'
  const target = box.right - el.offsetWidth >= left ? box.right - el.offsetWidth : box.left
  el.style.left = Math.max(left, Math.min(right - el.offsetWidth, target)) - box.left + 'px'
}

watch(open, (visible, _, cleanup) => {
  if (!visible) return
  positionMenu()
  const selected = menu.value.querySelector('[aria-selected="true"]')
  if (selected) menu.value.scrollTop = selected.offsetTop - (menu.value.clientHeight - selected.offsetHeight) / 2
  const pane = root.value.closest('.settings-body')
  pane?.addEventListener('scroll', positionMenu, { passive: true })
  window.addEventListener('resize', positionMenu)
  cleanup(() => {
    pane?.removeEventListener('scroll', positionMenu)
    window.removeEventListener('resize', positionMenu)
  })
}, { flush: 'post' })

function choose(value) {
  open.value = false
  if (value !== props.modelValue) emit('update:modelValue', value)
  trigger.value?.focus({ preventScroll: true })
}

function onClickAway(e) {
  if (!root.value?.contains(e.target)) open.value = false
}

function onFocusOut(e) {
  if (e.relatedTarget && !root.value?.contains(e.relatedTarget)) open.value = false
}

async function onKeydown(e) {
  if (e.key === 'Escape' && open.value) {
    e.preventDefault()
    open.value = false
    trigger.value?.focus()
    return
  }
  if (!['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(e.key)) return
  e.preventDefault()
  open.value = true
  await nextTick()
  const items = [...(root.value?.querySelectorAll('.s-select__opt') || [])]
  if (!items.length) return
  const idx = items.indexOf(e.target)
  const cur = idx < 0 ? props.options.findIndex((o) => o.value === props.modelValue) : idx
  const next = e.key === 'Home' ? 0 : e.key === 'End' ? items.length - 1
    : (cur + (e.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length
  items[next]?.focus()
}

onMounted(() => document.addEventListener('pointerdown', onClickAway))
onBeforeUnmount(() => document.removeEventListener('pointerdown', onClickAway))
</script>

<style scoped>
.s-select {
  position: relative;
}
.s-select__trigger {
  min-width: 118px;
  height: 36px;
  padding: 0 12px;
  border-radius: 10px;
  border: 1px solid var(--settings-border-strong);
  background: var(--settings-input);
  color: var(--settings-fg);
  font: inherit;
  font-size: calc(var(--patient-ui-size) - 0.5px);
  display: inline-flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  cursor: pointer;
  transition: background-color .16s var(--ease), border-color .16s var(--ease);
}
.s-select__trigger:hover {
  background: var(--settings-card-hover);
}
.s-select__chev {
  color: var(--settings-muted);
  transition: transform .18s var(--ease);
}
.s-select.is-open .s-select__chev {
  transform: rotate(180deg);
}
.s-select__menu {
  position: absolute;
  width: max-content;
  overflow-y: auto;
  overscroll-behavior: contain;
  top: calc(100% + 6px);
  min-width: 162px;
  background: var(--settings-dropdown);
  border: 1px solid var(--settings-border-strong);
  border-radius: 12px;
  padding: 5px;
  box-shadow: var(--settings-pop-shadow);
  z-index: 30;
  display: flex;
  flex-direction: column;
  gap: 2px;
  animation: s-menu-in .15s var(--ease);
}
.s-select__menu.with-samples {
  width: 270px;
}
.with-samples .s-select__opt {
  display: grid;
  grid-template-columns: 1fr auto 14px;
}
.s-select__sample {
  margin-left: auto;
  color: var(--settings-muted);
  font-size: clamp(14px, var(--patient-ui-size), 17px);
  white-space: nowrap;
}
@keyframes s-menu-in {
  from { opacity: 0; transform: translateY(4px) scale(.98); }
}
.s-select__opt {
  flex: none;
  border: 0;
  background: transparent;
  color: var(--settings-fg);
  font: inherit;
  font-size: calc(var(--patient-ui-size) - 0.5px);
  padding: 8px 10px;
  border-radius: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  cursor: pointer;
  text-align: left;
  white-space: nowrap;
}
.s-select__opt:hover,
.s-select__opt:focus-visible {
  background: var(--settings-card-hover);
}
.s-select__opt.is-selected {
  font-weight: 600;
  color: var(--settings-accent);
}
@media (prefers-reduced-motion: reduce) {
  .s-select__menu { animation: none; }
}
</style>
