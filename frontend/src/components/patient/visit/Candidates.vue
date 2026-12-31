<script setup>
import { computed } from 'vue'
import { Icon } from './Icon'
import { useVisit } from './portal'
import { addressOf, symptoms, symptomsForDepartment } from '../../../utils/visitIndex'

const props = defineProps({ selection: Object, compact: Boolean })
const emit = defineEmits(['clear', 'choose', 'pick'])
const { department, map, go } = useVisit()
const name = computed(() => props.selection?.department)
const title = computed(() => name.value || props.selection?.sample)
const others = computed(() => symptoms[props.selection?.sample]?.names || [])
const shortcuts = computed(() => symptomsForDepartment(name.value))
const location = computed(() => addressOf(department(name.value)))
const group = computed(() => (name.value?.endsWith('内科') || name.value === '风湿免疫科' ? '内科' : '专科'))
</script>
<template>
  <div class="choices" :class="{ compact }" aria-live="polite" aria-atomic="true">
    <div v-if="!selection" class="choice-content">
      <p class="kicker">您的选择</p>
      <p class="instruction">点选症状或科室，<br />在这里查看位置和路线。</p>
    </div>
    <div v-else class="choice-content" :key="title">
      <p v-if="!compact" class="kicker">{{ name ? group : '已选症状' }}</p>
      <h3 v-if="name || !compact" :aria-label="title">
        <span>{{ title.slice(0, -2) }}</span
        ><strong>{{ title.slice(-2) }}</strong>
      </h3>
      <template v-if="name">
        <p class="position">{{ location }}</p>
        <div v-if="!compact" class="shortcuts" role="group" :aria-label="name + '相关症状'">
          <p class="kicker">相关症状</p>
          <button v-for="item in shortcuts" :key="item" :aria-pressed="selection.sample === item"
            :aria-label="'带入' + item" @click="emit('pick', item)">
            <Icon v-if="selection.sample === item" name="Check" size="15" />{{ item }}
          </button>
        </div>
        <p v-else-if="selection.sample" class="selected-sample">已选症状 · {{ selection.sample }}</p>
      </template>
      <div v-else class="related">
        <p class="kicker">相关科室</p>
        <div v-for="item in others" :key="item" class="related-row">
          <button class="select-dept" :aria-label="'选择' + item" @click="emit('choose', item)">
            {{ item }} <Icon name="ChevronRight" size="14" />
          </button>
          <button class="route" :aria-label="'查看' + item + '的 3D 路线'" @click="map(item, others)">
            <Icon name="MapPin" size="15" />查看路线
          </button>
          <p>{{ addressOf(department(item)) }}</p>
        </div>
      </div>
      <div class="choice-cta">
        <button v-if="name" class="line-link light" @click="map(name, others)">
          查看 3D 路线 <Icon name="MoveRight" size="17" />
        </button>
        <button class="line-link light" @click="go('chat')">
          {{ selection.sample ? '带着症状去导诊' : '先描述症状' }} <Icon name="MoveRight" size="17" />
        </button>
      </div>
      <template v-if="compact && name">
        <button
          v-for="item of others.filter((d) => d !== name)"
          :key="item"
          class="alternative"
          :aria-label="'选择' + item"
          @click="emit('choose', item)"
        >
          {{ item }}<Icon name="ChevronDown" size="16" />
        </button>
      </template>
      <button class="line-link light clear" @click="emit('clear')">清除选择</button>
    </div>
  </div>
</template>
<style scoped>
.choices {
  max-width: 330px;
  overflow-wrap: anywhere;
}
.choice-content {
  animation: choice-in 0.52s var(--ease) both;
}
@keyframes choice-in {
  from {
    opacity: 0;
    filter: blur(5px);
    transform: translateY(7px);
  }
}
.kicker {
  color: var(--moon);
  font-size: 14px;
  font-weight: 460;
  letter-spacing: 0.18em;
}
.instruction,
.position {
  font-size: 17px;
  letter-spacing: 0.04em;
  color: var(--mist);
  font-weight: 330;
  line-height: 1.85;
}
.instruction {
  margin-top: 14px;
}
.selected-sample {
  margin-top: 8px;
  font-size: 14px;
  color: var(--moon);
}
.shortcuts {
  margin: 22px 0;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.shortcuts .kicker {
  width: 100%;
  margin-bottom: 4px;
}
.shortcuts button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 14px;
  padding: 0 12px;
  min-height: 36px;
  border: 1px solid color-mix(in srgb, var(--moon) 50%, transparent);
  border-radius: 24px;
  transition: background 0.24s, color 0.24s;
}
.shortcuts button:is(:hover, [aria-pressed='true']) {
  background: var(--ivory);
  color: var(--navy);
}
.related-row {
  display: grid;
  grid-template-columns: 1fr auto;
  align-items: center;
  column-gap: 6px;
  padding: 9px 0 13px;
  border-bottom: 1px solid color-mix(in srgb, currentColor 20%, transparent);
}
.related-row button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 36px;
  justify-self: start;
}
.related-row .select-dept {
  font-size: 16px;
  letter-spacing: 0.04em;
}
.related-row .route,
.related-row p {
  font-size: 13px;
  color: var(--mist);
}
.related-row p {
  grid-column: 1 / -1;
  line-height: 1.6;
}
.related-row button svg {
  transition: transform 0.25s var(--ease);
}
.related-row button:hover svg {
  transform: translateX(3px);
}
.related-row button:hover {
  text-decoration: underline;
  text-underline-offset: 5px;
}
h3 {
  font-size: clamp(26px, 2.1vw, 30px);
  letter-spacing: 0.125em;
  margin: 20px 0;
  line-height: 1.26;
  font-weight: 330;
}
h3 strong {
  font-weight: 570;
}
.choice-cta {
  display: flex;
  gap: 5px 23px;
  flex-wrap: wrap;
  align-items: center;
  margin: 16px 0 22px;
}
.line-link {
  font-size: 14px;
  font-weight: 440;
  letter-spacing: 0.12em;
}
.line-link.light:after {
  background: color-mix(in srgb, var(--ivory) 58%, transparent);
}
.clear {
  font-weight: 350;
  letter-spacing: 0.14em;
}
.compact {
  position: relative;
  top: auto;
  margin: 0 0 16px 7px;
  max-width: none;
  padding: 15px 0 0 20px;
}
.compact::before {
  position: absolute;
  left: 0;
  width: 1px;
  top: -5px;
  bottom: 19px;
  background: var(--wire);
  content: '';
}
.compact::after {
  position: absolute;
  content: '';
  width: 5px;
  height: 5px;
  top: -7px;
  left: -2px;
  background: var(--wire);
}
.compact h3,
.alternative {
  position: relative;
  display: flex;
  align-items: center;
  font-size: 15px;
  letter-spacing: 0.06em;
  margin: 0;
  line-height: 1.63;
  font-weight: 510;
}
.compact h3:before,
.compact .alternative:before,
.compact .clear:before {
  content: '';
  position: absolute;
  top: 50%;
  height: 1px;
  width: 14px;
  left: -20px;
  background: var(--wire);
}
.compact h3:after,
.compact .alternative:after {
  content: '';
  position: absolute;
  top: calc(50% - 2px);
  height: 5px;
  width: 5px;
  left: -10px;
  background: var(--wire);
}
.alternative {
  justify-content: space-between;
  width: 100%;
  min-height: 44px;
  border-top: 1px solid color-mix(in srgb, var(--navy) 16%, transparent);
}
.compact .selected-sample,
.compact .kicker,
.compact .related-row p,
.compact .position {
  font-size: 14px;
  color: var(--muted);
  margin-top: 8px;
}
.compact .related-row .route {
  color: var(--navy);
}
.compact .related-row button {
  min-height: 44px;
}
.compact .related-row p {
  margin-top: 0;
  font-size: 13px;
}
.compact .line-link {
  font-size: 13px;
  letter-spacing: 0.06em;
  min-height: 38px;
}
.compact .line-link:after {
  background: var(--wire);
}
.compact .choice-cta {
  margin: 4px 0 12px;
  gap: 4px 16px;
}
</style>
