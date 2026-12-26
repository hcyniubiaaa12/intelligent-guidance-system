<template>
  <div class="p-birth">
    <div class="p-birth__row" role="group" :aria-labelledby="labelId">
      <label class="p-birth__cell">
        <input
          class="p-birth__in p-birth__in--year"
          type="text"
          inputmode="numeric"
          autocomplete="bday-year"
          maxlength="4"
          aria-label="出生年"
          :value="parts.year"
          :aria-invalid="showError ? 'true' : 'false'"
          :disabled="disabled"
          @input="onInput('year', $event)"
          @blur="touched = true"
        />
        <span class="p-birth__unit" aria-hidden="true">年</span>
      </label>
      <label class="p-birth__cell">
        <input
          class="p-birth__in p-birth__in--short"
          type="text"
          inputmode="numeric"
          autocomplete="bday-month"
          maxlength="2"
          aria-label="出生月"
          :value="parts.month"
          :aria-invalid="showError ? 'true' : 'false'"
          :disabled="disabled"
          @input="onInput('month', $event)"
          @blur="touched = true"
        />
        <span class="p-birth__unit" aria-hidden="true">月</span>
      </label>
      <label class="p-birth__cell">
        <input
          class="p-birth__in p-birth__in--short"
          type="text"
          inputmode="numeric"
          autocomplete="bday-day"
          maxlength="2"
          aria-label="出生日"
          :value="parts.day"
          :aria-invalid="showError ? 'true' : 'false'"
          :disabled="disabled"
          @input="onInput('day', $event)"
          @blur="touched = true"
        />
        <span class="p-birth__unit" aria-hidden="true">日</span>
      </label>
    </div>
    <p v-if="showError" class="p-birth__err" role="alert">{{ error }}</p>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { parseBirthParts } from '../../utils/datePicker'

/* 校验规则在 utils/datePicker.js（与后端同一口径），这里只管输入过滤与错误提示。 */
const props = defineProps({
  /** `{ year, month, day }`，字符串，空串 = 未填 */
  modelValue: { type: Object, default: () => ({ year: '', month: '', day: '' }) },
  labelId: { type: String, default: '' },
  submitted: Boolean,
  disabled: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue'])

const touched = ref(false)

const parts = computed(() => ({
  year: String(props.modelValue?.year ?? ''),
  month: String(props.modelValue?.month ?? ''),
  day: String(props.modelValue?.day ?? '')
}))

const validation = computed(() => parseBirthParts(parts.value))
const error = computed(() => validation.value.error)
const showError = computed(() => (props.submitted || touched.value) && !!error.value)

function onInput(field, event) {
  const max = field === 'year' ? 4 : 2
  const value = String(event.target.value ?? '').replace(/\D/g, '').slice(0, max)
  event.target.value = value
  emit('update:modelValue', { ...parts.value, [field]: value })
}
</script>

<style scoped>
.p-birth { min-width: 0; }
.p-birth__row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.p-birth__cell {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}
.p-birth__in {
  height: 44px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--surface);
  font-family: var(--sans);
  font-size: 13.5px;
  font-variant-numeric: tabular-nums;
  color: var(--ink);
  text-align: center;
  outline: none;
  transition: border-color .18s ease, box-shadow .18s ease;
}
.p-birth__in::placeholder { color: var(--ink-3); }
.p-birth__in:hover { border-color: var(--line-2); }
.p-birth__in:focus,
.p-birth__in:focus-visible {
  outline: none;
  border-color: var(--leaf);
  box-shadow: 0 0 0 4px var(--leaf-glow);
}
.p-birth__in[aria-invalid="true"] { border-color: var(--alert); }
.p-birth__in--year { width: 76px; }
.p-birth__in--short { width: 52px; }
.p-birth__unit {
  font-family: var(--sans);
  font-size: 12px;
  color: var(--ink-2);
}
.p-birth__err {
  margin: 8px 0 0;
  font-family: var(--sans);
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--alert);
}

@media (max-width: 767px) {
  .p-birth__row {
    gap: 6px;
  }
  .p-birth__in {
    font-size: 16px;
    padding: 0 8px;
  }
  .p-birth__in--year {
    width: 88px;
  }
  .p-birth__in--short {
    width: 58px;
  }
}
</style>
