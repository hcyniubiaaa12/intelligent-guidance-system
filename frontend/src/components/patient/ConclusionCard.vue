<template>
  <section class="p-card">
    <!-- 档案硬警报：最高优先级，先于结论呈现 -->
    <div v-if="card.alerts && card.alerts.length" class="p-card__alerts">
      <p
        v-for="(a, i) in card.alerts.slice(0, 3)"
        :key="i"
        class="p-card__alert"
        :class="`p-card__alert--${a.level || 'hard'}`"
      >
        {{ a.text }}
      </p>
    </div>

    <!-- 1. 核心结论：大号科室名 + 把握度胶囊 -->
    <div class="p-card__head">
      <div class="p-conc__titlecol">
        <div class="p-eyebrow">建议挂号科室</div>
        <div class="p-card__dept">{{ card.dept }}</div>
      </div>
      <div class="p-card__conf p-conc__conf" :class="{ 'p-card__conf--low': isLow(card) }">
        <span class="p-conc__conflabel">参考<span>把握度</span></span>
        <span>{{ confText(card.confidence) }}</span>
      </div>
    </div>

    <!-- 2. 一句话导诊理由 -->
    <p v-if="card.note" class="p-card__note p-conc__note">{{ card.note }}</p>

    <!-- 3. 健康档案参考行 -->
    <p v-if="card.profileText" class="p-card__profile">
      已参考您的健康档案：{{ card.profileText }}
    </p>

    <!-- 4. Top3 候选科室匹配条 -->
    <div v-if="card.top3 && card.top3.length" class="p-bars p-conc__bars">
      <button
        v-for="(c, k) in rankedCandidates"
        :key="c.deptId || c.name"
        type="button"
        class="p-bar"
        aria-haspopup="dialog"
        :aria-label="`查看${c.name}的 3D 位置${locations[k] ? '，' + locations[k] : ''}${c.pct == null ? '' : '，匹配度 ' + c.pct + '%'}`"
        @click="emit('locate', { candidates: rankedCandidates, initial: k, directory })"
        :class="{ 'p-bar--top': k === 0 }"
      >
        <span class="p-bar__rank">{{ k + 1 }}</span>
        <span class="p-bar__name">
          {{ c.name }}
          <small v-if="locations[k]" :title="locations[k]">{{ locations[k] }}</small>
        </span>
        <span class="p-bar__track"><span class="p-bar__fill" :style="{ width: (c.pct ?? 0) + '%' }" /></span>
        <span class="p-bar__pct">{{ c.pct == null ? '—' : c.pct + '%' }}</span>
        <span class="p-map-link"><LocationMark /><span>3D 位置</span></span>
      </button>
    </div>
    <button v-else-if="card.dept && !card.booked" class="p-map-link" type="button" aria-haspopup="dialog"
      @click="emit('locate', { candidates: [{ deptId: card.deptId, name: card.dept }] })">
      <LocationMark />查看 3D 位置
    </button>

    <p v-if="isLow(card)" class="p-card__lowhint">
      信息有限，结果仅供参考，建议进一步咨询医生。
    </p>

    <!-- 5. 已挂号状态条 -->
    <div v-if="card.booked" class="p-conc__visit">
      <div class="p-conc__visitmain">
        <span class="p-conc__visittxt">挂号科室　{{ card.actualDept }}</span>
        <span
          class="p-source-pill"
          :class="card.modifiable ? 'p-source-pill--agent' : 'p-source-pill--locked'"
        >
          {{ bookedBadgeText }}
        </span>
        <button v-if="card.actualDept" class="p-map-link" type="button" aria-haspopup="dialog"
          @click="emit('locate', { booked: true, recordId: entry.recordId, candidates: [{ deptId: card.actualDeptId, name: card.actualDept }] })">
          <LocationMark />挂号科室位置
        </button>
        <span v-if="card.actualDeptLocation" class="p-conc__visitloc">门诊位置　{{ card.actualDeptLocation }}</span>
      </div>
      <button
        v-if="card.modifiable"
        type="button"
        class="p-btn-outline"
        @click="emit('modify')"
      >
        修改科室
      </button>
    </div>

    <!-- 6. 主行动坞：去挂号放在最顺手的位置 -->
    <div class="p-conc__dock">
      <CopyButton
        class="p-conc__copy"
        :content="cardText(card)"
        aria-label="复制这条导诊结论"
        text="复制结论"
      />
      <button
        v-if="!replay && !card.booked"
        class="p-btn p-conc__go"
        :disabled="!canRegister"
        @click="emit('register')"
      >
        <span>去挂号</span>
        <span aria-hidden="true">→</span>
      </button>
    </div>

    <!-- 7. 判断依据默认折叠，按需展开，避免长卡片产生压迫感 -->
    <div v-if="card.cites && card.cites.length" class="p-card__foot p-conc__foot">
      <button
        type="button"
        class="p-conc__citetoggle"
        :aria-expanded="citesOpen"
        @click="toggleCites"
      >
        <span>{{ citesOpen ? '收起' : '查看' }}判断依据（{{ card.cites.length }} 条参考）</span>
        <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
          <path d="M4 6l4 4 4-4" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
      </button>
      <div v-if="citesOpen" class="p-conc__citelist">
        <p v-for="c in card.cites" :key="c.no" class="p-cite">
          <span class="p-cite__no">注{{ c.no }}</span>
          <span class="p-cite__title">{{ c.title }}</span>
          <span class="p-cite__body">{{ c.content }}</span>
        </p>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'
import { cardText, confText, isLow, rankedTop3 } from '../../utils/conclusion'
import { mapDepartments, matchCandidates } from '../../utils/hospitalLocation'
import LocationMark from './LocationMark.vue'
import CopyButton from './CopyButton.vue'

/**
 * 导诊结论卡：重点突出推荐科室与「去挂号」下一步，判断依据默认折叠收起。
 */
const props = defineProps({
  entry: { type: Object, required: true },
  directory: { type: Array, default: null },
  replay: { type: Boolean, default: false },
  canRegister: { type: Boolean, default: false }
})
const emit = defineEmits(['register', 'modify', 'locate'])

const card = computed(() => props.entry.card)
const rankedCandidates = computed(() => rankedTop3(card.value))
const locations = computed(() => props.directory
  ? matchCandidates(rankedCandidates.value, mapDepartments(props.directory)).map(row => row.location)
  : [])
const citesOpen = ref(false)

async function toggleCites(event) {
  const button = event.currentTarget
  citesOpen.value = !citesOpen.value
  if (citesOpen.value) {
    await nextTick()
    button.scrollIntoView({ block: 'start' })
  }
}

const bookedBadgeText = computed(() => {
  if (card.value.modifiable) return '已代挂 · 可改 1 次'
  if (card.value.registerSource === 'agent_modified') return '已改科 · 已锁定'
  return '已挂号 · 已锁定'
})
</script>

<style scoped>
.p-conc__titlecol {
  min-width: 0;
}

.p-conc__conf {
  gap: 6px;
}

.p-conc__conflabel {
  font-size: 11.5px;
  font-weight: 500;
  opacity: .85;
}

.p-conc__note {
  margin-bottom: 16px;
}

.p-conc__bars {
  margin-top: 14px;
  margin-bottom: 0;
}

.p-conc__visit {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 16px;
  padding: 12px 16px;
  background: var(--leaf-wash);
  border: 1px solid var(--leaf-line);
  border-radius: var(--r-md);
  font-family: var(--sans);
  font-size: 13px;
  color: var(--ink-2);
}

.p-conc__visitmain {
  flex: 1 1 auto;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 10px;
}
.p-conc__visitloc { flex-basis: 100%; }

.p-conc__visittxt {
  font-weight: 600;
  color: var(--leaf-deep);
}

.p-conc__dock {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 18px;
}

.p-conc__copy {
  flex: none;
  margin-top: 0;
  min-height: 46px;
  padding: 0 16px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-md);
  background: var(--surface);
  color: var(--ink-2);
  font-weight: 600;
  opacity: 1;
}

.p-conc__copy:hover {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}

.p-conc__go {
  flex: 1;
}

.p-conc__foot {
  margin-top: 16px;
  padding-top: 12px;
}

.p-conc__citetoggle {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  min-height: 36px;
  padding: 4px 2px;
  border: 0;
  background: transparent;
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-2);
  cursor: pointer;
  transition: color .16s ease;
}

.p-conc__citetoggle[aria-expanded="true"] svg { transform: rotate(180deg); }
@media (prefers-reduced-motion: no-preference) {
  .p-conc__citetoggle svg { transition: transform .22s var(--ease-out); }
}

.p-conc__citetoggle:hover {
  color: var(--leaf-deep);
}

.p-conc__citelist {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

@media (max-width: 520px) {
  .p-conc__conflabel > span { display: none; }
  .p-conc__copy {
    justify-content: center;
    padding-inline: 12px;
  }
  .p-conc__go {
    min-height: 46px;
    padding-inline: 12px;
  }
  .p-conc__citetoggle {
    min-height: 44px;
  }
  .p-conc__visit {
    padding: 10px 12px;
    gap: 8px;
  }
  .p-conc__visit .p-btn-outline {
    width: 100%;
  }
}
</style>
