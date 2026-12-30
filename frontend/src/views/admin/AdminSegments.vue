<template>
  <RadioGroupRoot
    class="a-segments"
    :aria-label="label"
    :disabled="disabled"
    :model-value="modelValue"
    orientation="horizontal"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <Highlight
      mode="parent"
      :model-value="String(modelValue)"
      :click="false"
      container-class-name="a-segments__track"
      class="a-segments__active"
    >
      <RadioGroupItem
        v-for="opt in options"
        :key="opt.key"
        :value="opt.key"
        :data-value="String(opt.key)"
        class="a-segments__option"
      >{{ opt.label }}</RadioGroupItem>
    </Highlight>
  </RadioGroupRoot>
</template>

<script setup>
import { Highlight } from '@animate-ui/vue/primitives/effects/highlight'
import { RadioGroupRoot, RadioGroupItem } from '@animate-ui/vue/primitives/reka-ui/radio-group'

defineProps({
  label: { type: String, required: true },
  modelValue: { type: [Number, String], required: true },
  options: { type: Array, required: true },
  disabled: Boolean
})
defineEmits(['update:modelValue'])
</script>

<style>
.a-segments {
  display: inline-flex;
  min-width: 0;
  border: 1px solid var(--line-strong);
  border-radius: var(--r-sm);
  background: var(--card);
  color: var(--ink-2);
  font-size: var(--a-text-size);
}
.a-segments__track { display: inline-flex; flex-wrap: wrap; }
.a-segments__active {
  background: var(--accent);
  box-shadow: 0 0 0 1px var(--accent);
  border-radius: var(--r-sm);
  pointer-events: none;
}
.a-segments__option {
  position: relative;
  display: block;
  min-height: 32px;
  padding: 0 16px;
  font: inherit;
  color: inherit;
  background: transparent;
  border: none;
  cursor: pointer;
  white-space: nowrap;
}
.a-segments__option:hover { color: var(--accent); }
.a-segments__option[data-state="checked"] { color: white; }
.a-segments__option:focus-visible { outline: 2px solid var(--blue-deep); outline-offset: 2px; }
.a-segments--small .a-segments__option { min-height: 30px; padding: 0 10px; }
</style>
