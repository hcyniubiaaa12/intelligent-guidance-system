<template>
  <DropdownMenuRoot :modal="false">
    <DropdownMenuTrigger v-if="ripple" ref="trigger" as-child>
      <RippleButton
        v-bind="$attrs"
        type="button"
        :tap-scale="0.97"
        @pointerdown="rememberTrigger"
        @focus="rememberTrigger"
        @click="rememberTrigger"
      >
        <slot />
        <RippleButtonRipples color="rgba(255, 255, 255, 0.24)" />
      </RippleButton>
    </DropdownMenuTrigger>
    <DropdownMenuTrigger v-else ref="trigger" v-bind="$attrs" type="button">
      <slot />
    </DropdownMenuTrigger>
    <DropdownMenuPortal>
      <DropdownMenuContent class="a-popup-menu" :side="side" :side-offset="6" :align="align">
        <DropdownMenuItem
          v-for="item in items"
          :key="item.key"
          :disabled="item.disabled"
          class="a-popup-menu__item"
          @select="select(item.key)"
        >
          <AdminIcon v-if="item.icon" :icon="item.icon" :size="17" />
          {{ item.label }}
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenuPortal>
  </DropdownMenuRoot>
</template>

<script setup>
import { ref } from 'vue'
import {
  DropdownMenuRoot, DropdownMenuTrigger, DropdownMenuPortal, DropdownMenuContent, DropdownMenuItem
} from '@animate-ui/vue/primitives/reka-ui/dropdown-menu'
import { RippleButton, RippleButtonRipples } from '@animate-ui/vue/primitives/buttons/ripple'
import AdminIcon from './AdminIcon'

defineOptions({ inheritAttrs: false })
defineProps({
  items: { type: Array, required: true },
  side: { type: String, default: 'bottom' },
  align: { type: String, default: 'end' },
  ripple: Boolean
})
const emit = defineEmits(['select'])
const trigger = ref(null)
let triggerEl = null
function rememberTrigger(event) {
  if (event.currentTarget instanceof HTMLElement) triggerEl = event.currentTarget
}
function select(key) {
  // 弹窗需要记录可返回的焦点，菜单项会随退场动画卸载。
  const el = triggerEl ?? (typeof trigger.value?.$el?.focus === 'function' ? trigger.value.$el : null)
  el?.focus({ preventScroll: true })
  emit('select', key)
}
</script>

<style>
.a-popup-menu {
  z-index: 100;
  min-width: 144px;
  padding: 5px;
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  box-shadow: 0 6px 24px #1b34551f;
  font: var(--a-text-size)/1.5 var(--sans);
  color: var(--ink);
}
.a-popup-menu__item {
  display: flex;
  gap: 10px;
  align-items: center;
  min-height: 38px;
  padding: 0 12px;
  border-radius: var(--r-sm);
  cursor: pointer;
  user-select: none;
  outline: none;
}
.a-popup-menu__item[data-highlighted] { background: var(--wash-accent); color: var(--blue); }
.a-popup-menu__item[data-disabled] { color: var(--dis-text); cursor: not-allowed; }
</style>
