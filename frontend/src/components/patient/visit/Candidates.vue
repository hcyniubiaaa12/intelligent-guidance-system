<script setup>
import { ref, watch } from 'vue'
import { Icon } from './Icon'
import { useVisit } from './portal'
import { addressOf } from '../../../utils/visitIndex'
const { department } = useVisit()
const position = (name) => addressOf(department(name))

const props = defineProps({ symptom: String, related: Array, chosen: String, selection: Object })
const emit = defineEmits(['choose', 'map', 'book'])
const closed = ref(false)
watch(
  () => props.selection,
  () => (closed.value = false)
)
function toggle(name) {
  if (name === props.chosen && !closed.value) closed.value = true
  else emit('choose', name)
}
function locate() {
  emit('map', props.chosen, props.related)
}
// 只有患者点选的症状可以带入对话。初次展示的连线示例不代表患者主诉。
function register(includeDepartment) {
  emit('book', includeDepartment ? props.chosen : '', props.selection?.sample || '')
}
</script>
<template>
  <div class="choices">
    <span class="sr" role="status"
      >{{ symptom }}，对应{{ related.join('、') }}。已选{{ chosen }}，{{ position(chosen) }}。</span
    >
    <div class="choice-list" :key="symptom">
      <p class="kicker">{{ selection?.sample ? '所选症状' : '症状示例' }}</p>
      <h2>{{ symptom }}</h2>
      <div v-for="(name, i) in related" :key="name" class="branch">
        <button
          class="branch-label"
          :aria-controls="'candidate-' + i"
          :aria-label="'查看' + name + '位置'"
          :aria-expanded="!closed && chosen === name"
          @click="toggle(name)"
        >
          {{ name }}<Icon name="ChevronDown" size="18" />
        </button>
        <div
          class="place"
          :id="'candidate-' + i"
          :inert="closed || chosen !== name"
          :class="{ open: !closed && chosen === name }"
        >
          <div>
            <p><Icon name="MapPin" size="19" />{{ position(name) }}</p>
            <div class="where">
              <button class="line-link light" @click="locate">
                查看 3D 路线 <Icon name="ArrowUpRight" size="17" />
              </button>
              <button class="line-link light" @click="register(true)">
                预约挂号 <Icon name="MoveRight" size="18" />
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
    <div class="compact-choice" :key="chosen">
      <h2>{{ chosen }}</h2>
      <p><Icon name="MapPin" size="16" />{{ position(chosen) }}</p>
      <div class="where">
        <button class="route-button" @click="locate">
          查看 3D 路线 <Icon name="ArrowUpRight" size="17" />
        </button>
        <button class="line-link light" @click="register(true)">
          预约挂号 <Icon name="MoveRight" size="18" />
        </button>
      </div>
    </div>
    <button class="resume" @click="register(false)">
      补充症状，继续对话 <Icon name="MoveRight" size="18" />
    </button>
    <p class="notice">关联科室仅供参考，以导诊结果为准。</p>
  </div>
</template>
<style scoped>
.choices {
  position: sticky;
  top: calc(var(--mast) + 21px);
}
.choice-list,
.compact-choice {
  animation: visit-arrive 0.44s var(--ease);
}
.compact-choice {
  display: none;
}
.choice-list .kicker {
  color: var(--moon);
  line-height: 1.6;
  font-size: clamp(13px, 1.05vw, 20px);
}
h2 {
  font-weight: 530;
  margin: 17px 0 28px;
  font-size: clamp(29px, 2.4vw, 54px);
  line-height: 1.36;
  letter-spacing: 0.12em;
}
.branch {
  border-top: 1px solid color-mix(in srgb, var(--white) 21%, transparent);
}
.branch:last-child {
  border-bottom: 1px solid color-mix(in srgb, var(--white) 21%, transparent);
}
.branch-label {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  text-align: left;
  min-height: clamp(56px, 4.35vw, 84px);
  font-size: clamp(17px, 1.32vw, 27px);
  font-weight: 470;
  letter-spacing: 0.08em;
}
.branch-label svg {
  color: var(--gold);
  transition: transform 0.45s var(--ease);
}
.branch-label[aria-expanded='true'] svg {
  transform: rotate(180deg);
}
.branch-label:hover,
.resume:hover {
  color: var(--gold);
}
.place {
  display: grid;
  grid-template-rows: 0fr;
  transition: grid-template-rows 0.4s var(--ease);
}
.place > div {
  min-height: 0;
  overflow: hidden;
  visibility: hidden;
}
.place.open {
  grid-template-rows: 1fr;
}
.place.open > div {
  visibility: visible;
}
.place p,
.compact-choice p,
.resume,
.where,
.route-button {
  display: flex;
  align-items: center;
  gap: 9px;
}
.place p {
  font-size: clamp(15px, 1.19vw, 23px);
  font-weight: 330;
  color: var(--cloud);
  letter-spacing: 0.075em;
  margin: 2px 0 17px;
}
.place p svg,
.compact-choice p svg {
  color: var(--gold);
}
.where {
  gap: 10px clamp(15px, 1.8vw, 36px);
  padding: 4px 4px 22px;
  flex-wrap: wrap;
  margin-left: -3px;
}
.where .line-link {
  font-size: clamp(13px, 1vw, 20px);
  font-weight: 480;
  letter-spacing: 0.062em;
}
.resume {
  margin-top: clamp(26px, 2.5vw, 46px);
  letter-spacing: 0.1em;
  color: var(--cloud);
  font-size: clamp(14px, 1.13vw, 22px);
  min-height: 42px;
}
.notice {
  text-wrap: balance;
  margin-top: 15px;
  color: var(--leaf-line);
  font-size: clamp(13px, 0.93vw, 19px);
  font-weight: 320;
  line-height: 1.85;
  letter-spacing: 0.032em;
}
@media (max-width: 940px) {
  .where {
    column-gap: 13px;
  }
  .where .line-link {
    gap: 3px;
    letter-spacing: 0.02em;
  }
}
@media (max-width: 760px) {
  .choices {
    position: static;
  }
  .choice-list,
  .notice {
    display: none;
  }
  .compact-choice {
    display: grid;
    align-items: center;
    gap: 18px 4px;
    grid-template-columns: auto auto;
  }
  .compact-choice h2 {
    font-size: clamp(18px, 5.7vw, 31px);
    letter-spacing: 0.04em;
    line-height: 1.35;
    margin: 0;
  }
  .compact-choice p {
    justify-content: flex-end;
    font-size: clamp(12px, 3.4vw, 16px);
    gap: 5px;
    letter-spacing: 0.009em;
  }
  .where {
    margin: 0;
    grid-column: 1/-1;
    gap: 16px 5vw;
    padding: 0;
  }
  .route-button {
    min-height: 45px;
    flex: 1;
    justify-content: center;
    letter-spacing: 0.07em;
    font-size: 14px;
    font-weight: 500;
    color: var(--navy);
    border-radius: 44px;
    background: var(--ivory);
  }
  .where .line-link {
    font-size: 14px;
    letter-spacing: 0.07em;
  }
  .resume {
    margin-top: 9px;
    font-size: 14px;
    letter-spacing: 0.065em;
  }
}
</style>
