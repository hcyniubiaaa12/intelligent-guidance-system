<template>
  <div class="admin-switch">
    <SwitchRoot
      class="admin-switch__track"
      :aria-label="label"
      :model-value="modelValue"
      :disabled="disabled"
      @update:model-value="$emit('update:modelValue', $event)"
    >
      <SwitchThumb class="admin-switch__thumb" />
    </SwitchRoot>
    {{ modelValue ? '启用' : '停用' }}
  </div>
</template>

<script setup>
import { SwitchRoot, SwitchThumb } from '@animate-ui/vue/primitives/reka-ui/switch'
defineProps({ label: { type: String, required: true }, modelValue: Boolean, disabled: Boolean })
defineEmits(['update:modelValue'])
</script>

<style>
.admin-switch { display: flex; align-items: center; gap: 10px; font-size: var(--a-text-size); }
.admin-switch__track {
  display: flex;
  padding: 3px;
  width: 42px;
  height: 24px;
  border: 0;
  background: var(--dis-text);
  border-radius: 12px;
  cursor: pointer;
}
.admin-switch__track[data-state="checked"] { background: var(--accent); justify-content: flex-end; }
.admin-switch__track:disabled { opacity: .55; cursor: default; }
.admin-switch__thumb { background: white; width: 18px; height: 18px; border-radius: 12px; }
</style>
