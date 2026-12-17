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

    <div class="p-card__head">
      <div class="p-conc__titlecol">
        <div class="p-eyebrow">给您的导诊结论</div>
        <div class="p-card__dept">{{ card.dept }}</div>
      </div>

      <!-- 置信度仪表盘胶囊（环形进度 + 读数） -->
      <div class="p-conc__gauge">
        <svg
          v-if="hasNumericConf"
          class="p-conc__ring"
          :class="{ 'is-low': isLow(card) }"
          width="38"
          height="38"
          viewBox="0 0 38 38"
          aria-hidden="true"
        >
          <circle class="p-conc__ringbg" cx="19" cy="19" r="15" />
          <circle
            class="p-conc__ringfg"
            cx="19"
            cy="19"
            r="15"
            :stroke-dasharray="RING_CIRCUMFERENCE"
            :stroke-dashoffset="ringOffset"
          />
        </svg>
        <div class="p-card__conf" :class="{ 'p-card__conf--low': isLow(card) }">
          {{ confText(card.confidence) }}
        </div>
      </div>
    </div>

    <!-- Top3 候选科室匹配条 -->
    <div class="p-bars">
      <div
        v-for="(c, k) in rankedTop3(card)"
        :key="c.deptId || c.name"
        class="p-bar"
        :class="{ 'p-bar--top': k === 0 }"
      >
        <span class="p-bar__rank">{{ k + 1 }}</span>
        <span class="p-bar__name">{{ c.name }}</span>
        <span class="p-bar__track"><span class="p-bar__fill" :style="{ width: (c.pct ?? 0) + '%' }" /></span>
        <span class="p-bar__pct">{{ c.pct == null ? '—' : c.pct + '%' }}</span>
      </div>
    </div>

    <p class="p-card__note">{{ card.note }}</p>

    <!-- 渐进式披露医学参考依据（默认 2 行摘要，点单条或一键展开全部原文） -->
    <div v-if="card.cites && card.cites.length" class="p-card__foot">
      <div class="p-conc__citehd">
        <span class="p-eyebrow">判断依据 · {{ card.cites.length }} 条医学参考</span>
        <button type="button" class="p-conc__citeall" @click="toggleAllCites">
          {{ allCitesOpen ? '收起原文 ▴' : '展开全部原文 ▾' }}
        </button>
      </div>
      <div class="p-conc__citelist">
        <button
          v-for="c in card.cites"
          :key="c.no"
          type="button"
          class="p-cite p-conc__citebtn"
          :class="{ 'is-open': isCiteOpen(c.no) }"
          :aria-expanded="isCiteOpen(c.no)"
          @click="toggleCite(c.no)"
        >
          <span class="p-conc__citetop">
            <span class="p-cite__no">注{{ c.no }}</span>
            <span class="p-cite__title">{{ c.title }}</span>
            <span class="p-conc__citetag">{{ isCiteOpen(c.no) ? '收起' : '展开' }}</span>
          </span>
          <span class="p-cite__body p-conc__citebody">{{ c.content }}</span>
        </button>
      </div>
    </div>

    <!-- 健康档案参考行 -->
    <p v-if="card.profileText" class="p-card__profile">
      已参考您的健康档案：{{ card.profileText }}
    </p>

    <p v-if="isLow(card)" class="p-card__lowhint">
      信息有限，结果仅供参考，建议进一步咨询医生。
    </p>

    <!-- 已挂号信息 -->
    <div v-if="card.booked" class="p-conc__visit">
      <div class="p-conc__visitmain">
        <span class="p-conc__visittxt">
          就诊　{{ card.actualDept }}<template v-if="card.actualDeptLocation"> · {{ card.actualDeptLocation }}</template>
        </span>
        <span
          class="p-source-pill"
          :class="card.modifiable ? 'p-source-pill--agent' : 'p-source-pill--locked'"
        >
          {{ bookedBadgeText }}
        </span>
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

    <!-- 底部统一行动坞：复制结论 + 立即去挂号 -->
    <div class="p-conc__dock">
      <CopyButton
        class="p-conc__copy"
        :copied="copied"
        aria-label="复制这条导诊结论"
        text="复制结论"
        @copy="copy"
      />
      <button
        v-if="!replay && !card.booked"
        class="p-btn p-conc__go"
        :disabled="!canRegister"
        @click="emit('register')"
      >
        <span>立即去挂号</span>
        <span aria-hidden="true">→</span>
      </button>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue'
import { cardText, confText, isLow, rankedTop3 } from '../../utils/conclusion'
import { copyToClipboard } from '../../utils/clipboard'
import CopyButton from './CopyButton.vue'

/**
 * 导诊结论卡：临床编辑风卡片 + 置信度环形仪 + 渐进披露引用 + 统一行动坞。
 */
const props = defineProps({
  entry: { type: Object, required: true },
  replay: { type: Boolean, default: false },
  canRegister: { type: Boolean, default: false }
})
const emit = defineEmits(['register', 'modify'])

const card = computed(() => props.entry.card)

const RING_CIRCUMFERENCE = 2 * Math.PI * 15
const hasNumericConf = computed(() => typeof card.value.confidence === 'number' && Number.isFinite(card.value.confidence))
const ringOffset = computed(() => {
  if (!hasNumericConf.value) return RING_CIRCUMFERENCE
  const clamped = Math.max(0, Math.min(1, card.value.confidence))
  return RING_CIRCUMFERENCE * (1 - clamped)
})

const expandedCites = ref(new Set())
const allCitesOpen = computed(() => {
  const cites = card.value.cites || []
  return cites.length > 0 && cites.every((c) => expandedCites.value.has(c.no))
})

function isCiteOpen(no) {
  return expandedCites.value.has(no)
}

function toggleCite(no) {
  const next = new Set(expandedCites.value)
  if (next.has(no)) next.delete(no)
  else next.add(no)
  expandedCites.value = next
}

function toggleAllCites() {
  const cites = card.value.cites || []
  if (allCitesOpen.value) {
    expandedCites.value = new Set()
  } else {
    expandedCites.value = new Set(cites.map((c) => c.no))
  }
}

const bookedBadgeText = computed(() => {
  if (card.value.modifiable) return '已代挂 · 可改 1 次'
  if (card.value.registerSource === 'agent_modified') return '代挂·已改 · 已锁定'
  return '已挂号 · 已锁定'
})

const copied = ref(false)
let timer = null
async function copy() {
  await copyToClipboard(cardText(card.value))
  copied.value = true
  clearTimeout(timer)
  timer = setTimeout(() => { copied.value = false }, 1500)
}

onBeforeUnmount(() => clearTimeout(timer))
</script>

<style scoped>
.p-conc__titlecol {
  min-width: 0;
}

.p-conc__gauge {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 10px;
}

.p-conc__ring {
  transform: rotate(-90deg);
}

.p-conc__ringbg {
  fill: none;
  stroke: var(--apricot-line);
  stroke-width: 3.5;
}

.p-conc__ringfg {
  fill: none;
  stroke: var(--apricot);
  stroke-width: 3.5;
  stroke-linecap: round;
  transition: stroke-dashoffset .45s var(--ease-out);
}

.p-conc__ring.is-low .p-conc__ringbg {
  stroke: var(--alert-line);
}

.p-conc__ring.is-low .p-conc__ringfg {
  stroke: var(--alert);
}

/* 渐进披露医学依据 */
.p-conc__citehd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.p-conc__citehd .p-eyebrow {
  margin-bottom: 0;
}

.p-conc__citeall {
  padding: 4px 10px;
  border: 0;
  border-radius: var(--r-full);
  background: var(--surface-soft);
  font-family: var(--sans);
  font-size: 11.5px;
  font-weight: 600;
  color: var(--leaf-deep);
  cursor: pointer;
  transition: background .16s ease;
}

.p-conc__citeall:hover {
  background: var(--leaf-soft);
}

.p-conc__citelist {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.p-conc__citebtn {
  width: 100%;
  margin-top: 0;
  text-align: left;
  font-family: var(--sans);
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease;
}

.p-conc__citebtn:hover {
  border-color: var(--leaf-line);
  background: var(--surface);
}

.p-conc__citetop {
  display: flex;
  align-items: center;
  gap: 6px;
}

.p-conc__citetag {
  margin-left: auto;
  flex: none;
  font-size: 11px;
  font-weight: 600;
  color: var(--leaf-deep);
}

.p-conc__citebody {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.p-conc__citebtn.is-open .p-conc__citebody {
  display: block;
  -webkit-line-clamp: unset;
  overflow: visible;
}

/* 已挂号内嵌状态条 */
.p-conc__visit {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 16px;
  padding: 12px 16px;
  background: var(--surface-soft);
  border: 1px solid var(--border-subtle);
  border-radius: var(--r-md);
  font-family: var(--sans);
  font-size: 13px;
  color: var(--ink-2);
}

.p-conc__visitmain {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.p-conc__visittxt {
  font-weight: 600;
  color: var(--ink);
}

/* 底部行动坞 */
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

@media (max-width: 520px) {
  .p-conc__ring {
    display: none;
  }
  .p-conc__dock {
    flex-direction: column-reverse;
    align-items: stretch;
  }
  .p-conc__copy {
    justify-content: center;
  }
}
</style>
