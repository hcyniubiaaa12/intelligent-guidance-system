<script setup>
import { computed } from 'vue'
import { Icon } from './Icon'
import { useVisit } from './portal'
import { addressOf, symptoms } from '../../../utils/visitIndex'

const props = defineProps({ selection: Object, compact: Boolean })
const emit = defineEmits(['clear', 'choose'])
const { department, map, book } = useVisit()
const name = computed(() => props.selection?.department)
const others = computed(() => symptoms[props.selection?.sample]?.names || [])
const location = computed(() => addressOf(department(name.value)))
const group = computed(() => (name.value?.endsWith('内科') || name.value === '风湿免疫科' ? '内科' : '专科'))
</script>
<template>
  <div class="choices" :class="{ compact }" aria-live="polite" aria-atomic="true">
    <div v-if="!selection" class="choice-content">
      <p class="kicker">您的选择</p>
      <p class="instruction">点选症状或科室，<br />在这里查看位置和路线。</p>
    </div>
    <div v-else class="choice-content" :key="name">
      <p v-if="!compact" class="kicker">{{ group }}</p>
      <h3 :aria-label="name">
        <span>{{ name.slice(0, -2) }}</span
        ><strong>{{ name.slice(-2) }}</strong>
      </h3>
      <p class="position">{{ location }}</p>
      <div class="choice-cta">
        <button class="line-link light" @click="map(name, others)">
          查看 3D 路线 <Icon name="MoveRight" size="17" />
        </button>
        <button class="line-link light" @click="book(name, selection.sample)">
          预约挂号 <Icon name="MoveRight" size="17" />
        </button>
      </div>
      <template v-if="compact">
        <button
          v-for="item of others.filter((d) => d !== name)"
          :key="item"
          class="alternative"
          :aria-label="'查看' + item + '位置'"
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
.compact .position {
  font-size: 14px;
  color: var(--muted);
  margin-top: 8px;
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
