<template>
  <section class="metrics" :class="{ 'metrics--large': metrics.some(k => k.number >= 1000000) }" aria-label="导诊指标">
    <el-popover
      v-for="k in metrics"
      :key="k.label"
      trigger="click"
      placement="bottom-start"
      :width="315"
      :disabled="k.jump"
    >
      <template #reference>
        <button
          type="button"
          class="metric"
          :style="{ '--ring': k.color }"
          :aria-label="k.label + ' ' + k.value + '，' + k.action"
          @click="act(k)"
        >
          <span class="metric__values">
            <span class="metric__title">{{ k.label.replace('（Top-1）', '') }}</span>
            <strong v-if="k.number != null" class="metric__number" :class="{ 'metric__number--long': k.number >= 10000 }">
              <SlidingNumber :number="k.number" :decimal-places="k.decimals" thousand-separator="," initially-stable />
              <span v-if="k.unit" :class="{ 'metric__unit': k.unit !== '%' }">{{ k.unit }}</span>
            </strong>
            <strong v-else class="metric__number">{{ k.value || '—' }}</strong>
          </span>
          <span class="metric__ring" aria-hidden="true">
            <svg viewBox="0 0 80 80">
              <circle cx="40" cy="40" r="35" stroke="#e7ecf3" />
              <circle
                cx="40" cy="40" r="35" stroke="var(--ring)" stroke-linecap="round" pathLength="100"
                :stroke-dasharray="(k.pct || 0) * 100 + ' 100'" :opacity="k.pct ? 1 : 0"
              />
            </svg>
            <strong>{{ k.ringText }}</strong>
          </span>
          <AdminIcon class="metric__arrow" :icon="ArrowRight" :size="19" />
        </button>
      </template>
      <strong>{{ k.label }}</strong>
      <div>{{ k.note }}</div>
    </el-popover>
  </section>

  <div class="overview-charts">
    <GuideTrend :trend="overview.trend || []" :days="days" />
    <section class="a-panel departments">
      <div class="a-panel__head">
        <h2 class="a-panel__title">热门科室分布</h2>
      </div>
      <div v-if="!overview.topDepts?.length" class="a-empty">近 {{ days }} 天暂无记录</div>
      <div v-else class="departments__list">
        <el-tooltip
          v-for="dept in overview.topDepts"
          :key="dept.deptId"
          placement="top"
          :show-after="300"
          :content="deptInfo(dept)"
        >
          <router-link
            :to="{ path: '/admin/kb', query: { deptId: dept.deptId } }"
            class="departments__row"
            :aria-label="deptInfo(dept) + '，查看科室文档'"
          >
            <span class="departments__name" :class="{ 'a-warning': dept.chunkCount != null && dept.chunkCount < 5 }">{{ dept.name }}</span>
            <span class="departments__track">
              <span class="departments__bar" :style="{ width: dept.count / maxCount * 100 + '%' }" />
            </span>
            <span class="departments__count">{{ dept.count.toLocaleString() }} · {{ dept.pct }}%</span>
          </router-link>
        </el-tooltip>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowRight } from 'lucide'
import { SlidingNumber } from '@animate-ui/vue/primitives/texts/sliding-number'
import AdminIcon from './AdminIcon'
import GuideTrend from './GuideTrend.vue'

const props = defineProps({ overview: { type: Object, required: true }, days: Number })
const emit = defineEmits(['blind'])
const router = useRouter()
const maxCount = computed(() => Math.max(1, ...(props.overview.topDepts || []).map(d => d.count)))
const colors = ['#2478ee', '#11b7ae', '#fa9219', '#7961ee']

const metrics = computed(() => (props.overview.kpis || []).map((k, i) => {
  // 单位和小数位来自原始显示值。无采纳样本时保留破折号，不让动画组件把它变成零。
  const value = String(k.value ?? '—')
  const parts = value.match(/^(\d+(?:\.(\d+))?)\s*([%次条项]?)$/)
  const blind = k.label === '低置信度盲区'
  const jump = Boolean(k.link || blind)
  const ratio = k.pct * 100
  return {
    ...k, value, jump, color: colors[i] || colors[0],
    number: parts ? Number(parts[1]) : null,
    decimals: parts?.[2]?.length || 0,
    unit: parts?.[3],
    ringText: jump && k.pct != null ? (ratio > 0 && ratio < .1 ? '<0.1%' : Number(ratio.toFixed(1)) + '%') : (k.ring ?? '—'),
    action: blind ? '查看盲区记录' : k.link ? '查看知识库' : '查看统计详情'
  }
}))

function act(k) {
  if (k.link) router.push(k.link)
  else if (k.jump) emit('blind')
}
function deptInfo(dept) {
  const slices = dept.chunkCount == null ? '—' : dept.chunkCount + ' 片'
  const suggestion = dept.chunkCount != null && dept.chunkCount < 5 ? '，建议补充文档' : ''
  return `${dept.name} · 推荐 ${dept.count} 次 · 占比 ${dept.pct}% · 知识库 ${slices}${suggestion}`
}
</script>

<style scoped>
.metrics { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; }
.metric {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-width: 0;
  min-height: 114px;
  padding: 18px;
  gap: 10px;
  color: var(--ink);
  font: inherit;
  text-align: left;
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  box-shadow: 0 1px 3px #19345706;
  cursor: pointer;
  transition: border-color .18s, box-shadow .18s;
}
.metric:hover { border-color: #a0c5fb; box-shadow: 0 4px 16px #2349770e; }
.metric__values { min-width: 0; flex: 1; container-type: inline-size; }
.metric__title { display: block; margin-bottom: 9px; font-weight: 600; }
.metric__number {
  display: flex;
  align-items: center;
  font-size: 28px;
  font-weight: 650;
  line-height: 1.2;
}
.metric__number--long { font-size: clamp(18px, calc(25cqi - 7px), 28px); }
.metric__unit { font-size: var(--a-text-size); font-weight: 600; padding: 5px 0 0 6px; }
.metric__ring {
  position: relative;
  width: 76px;
  aspect-ratio: 1;
  display: grid;
  place-items: center;
  flex: none;
}
.metric__ring svg { position: absolute; width: 100%; transform: rotate(-90deg); fill: none; stroke-width: 8; }
.metric__ring circle { transition: stroke-dasharray .4s ease; }
.metric__arrow { color: var(--blue); transition: transform .15s; }
.metric:hover .metric__arrow { transform: translateX(3px); }
.overview-charts { display: grid; grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr); gap: 16px; }
.departments__list { display: grid; gap: 4px; }
.departments__row {
  display: grid;
  grid-template-columns: minmax(6em, 28%) 1fr minmax(106px, auto);
  align-items: center;
  gap: 12px;
  min-height: 31px;
  margin: 0 -6px;
  padding: 0 6px;
  font-size: var(--a-text-size);
  color: var(--ink);
  text-decoration: none;
  border-radius: var(--r-sm);
}
.departments__row:hover { background: var(--wash-accent); color: var(--blue); }
.departments__name { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.departments__track { background: #e8edf4; height: 11px; border-radius: 6px; overflow: hidden; }
.departments__bar { display: block; height: 100%; background: var(--accent); border-radius: 6px; transition: width .32s ease; }
.departments__count { text-align: right; white-space: nowrap; }
.departments .a-empty { min-height: 260px; display: grid; place-items: center; }
@media (max-width: 1450px) {
  .metric { padding: 14px; gap: 6px; }
  .metric__arrow { display: none; }
  .metric__ring { width: 72px; }
}
@media (max-width: 1230px) {
  .metrics { gap: 10px; }
  .metric { padding: 12px; }
  .metric__ring { width: 62px; }
  .departments__row { gap: 9px; }
}
@media (max-height: 850px) {
  .metric { min-height: 100px; padding-block: 12px; }
  .metric__ring { max-width: 74px; }
  .metric__title { margin-bottom: 5px; }
  .departments { padding-block: 14px; }
  .departments .a-panel__head { margin-bottom: 10px; }
  .departments__list { gap: 3px; }
  .departments__row { min-height: 24px; }
  .departments .a-empty { min-height: 208px; }
}

/* 百万以上的计数单独占一行，保留精确值和单位。 */
.metrics--large .metric {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  row-gap: 2px;
  padding-block: 10px;
}
.metrics--large .metric__values { display: contents; }
.metrics--large .metric__title { margin-bottom: 0; }
.metrics--large .metric__number { grid-row: 2; grid-column: 1 / -1; font-size: clamp(20px, 2vw, 28px); }
.metrics--large .metric__ring { width: 58px; }
.metrics--large .metric__arrow { display: none; }
</style>
