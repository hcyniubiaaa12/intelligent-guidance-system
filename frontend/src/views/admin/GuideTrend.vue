<template>
  <section class="a-panel trend">
    <div class="a-panel__head">
      <h2 class="a-panel__title">每日导诊量 · 挂号转化</h2>
      <div class="trend__legend">
        <span>已挂号</span><span>仅咨询</span>
      </div>
    </div>
    <div v-if="!peak" class="a-empty">近 {{ days }} 天暂无记录</div>
    <div v-else class="trend__plot" :class="{ 'trend__plot--dense': dense, 'trend__plot--large': peak > 9999 }">
      <div
        v-for="n in 6"
        :key="n"
        aria-hidden="true"
        class="trend__grid"
        :style="{ bottom: (n - 1) * 20 + '%' }"
      ><span>{{ formatCount((n - 1) * step) }}</span></div>
      <el-tooltip v-for="bar in bars" :key="bar.date" placement="top" :show-after="100" :content="bar.tip">
        <div class="trend__column" tabindex="0" role="img" :aria-label="bar.tip">
          <strong v-if="!dense && bar.total" class="trend__total" :style="{ bottom: bar.height + '%' }">
            {{ formatCount(bar.total) }}
          </strong>
          <div class="trend__stack" :style="{ height: bar.height + '%' }">
            <span class="trend__unregistered" :style="{ flexGrow: bar.unregistered }">
              <template v-if="bar.showUnregistered">{{ bar.unregistered }}</template>
            </span>
            <span class="trend__registered" :style="{ flexGrow: bar.registered }">
              <template v-if="bar.showRegistered">{{ bar.registered }}</template>
            </span>
          </div>
          <span v-if="bar.caption" class="trend__date">{{ bar.caption }}</span>
        </div>
      </el-tooltip>
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({ trend: { type: Array, required: true }, days: Number })
const totalOf = d => (d.registered ?? 0) + (d.unregistered ?? 0)
const peak = computed(() => Math.max(0, ...props.trend.map(totalOf)))
const dense = computed(() => props.trend.length > 7)
// 五个等距刻度。总量为个位数时也只显示整数，顶部留出总数的行高。
const step = computed(() => {
  const approx = Math.max(1, peak.value / 5)
  const unit = 10 ** Math.floor(Math.log10(approx))
  return Math.ceil(approx / unit) * unit
})
// 柱顶和纵轴使用相同的缩写规则，聚焦或悬停仍可读到完整次数。
const compact = new Intl.NumberFormat('zh-CN', { notation: 'compact', maximumFractionDigits: 1 })
function formatCount(n) {
  return n >= 10000 ? compact.format(n) : n.toLocaleString()
}
const bars = computed(() => {
  const scale = 100 / (step.value * 5)
  const interval = Math.ceil(props.trend.length / 6)
  return props.trend.map((day, i) => {
    const registered = day.registered ?? 0
    const unregistered = day.unregistered ?? 0
    const total = totalOf(day)
    const rate = total ? Math.round(registered / total * 100) + '%' : '—'
    const date = day.date
    const caption = !dense.value || i % interval === Math.floor(interval / 2) ? date.slice(5).replace('-', '/') : ''
    return {
      date, caption, total, registered, unregistered,
      height: total * scale,
      showRegistered: !dense.value && registered < 10000 && registered * scale > 11,
      showUnregistered: !dense.value && unregistered < 10000 && unregistered * scale > 11,
      tip: `${date} ${day.label || ''}　共 ${total} 次，已挂号 ${registered} 次，仅咨询 ${unregistered} 次，转化率 ${rate}`
    }
  })
})
</script>

<style scoped>
.trend { --bar: #2277ed; --consult: #b4dcff; container-type: inline-size; }
.trend__legend { display: flex; gap: 20px; color: var(--ink-2); }
.trend__legend span { display: inline-flex; align-items: center; gap: 7px; }
.trend__legend span::before { content: ''; width: 13px; height: 13px; border-radius: 3px; background: var(--bar); }
.trend__legend span:last-child::before { background: var(--consult); }
.trend__plot {
  position: relative;
  display: flex;
  height: 216px;
  margin: 42px 2px 27px 52px;
  border-bottom: 1px solid var(--line-strong);
}
.trend__grid {
  position: absolute;
  width: 100%;
  border-bottom: 1px dashed var(--line-strong);
  pointer-events: none;
}
.trend__grid span {
  position: absolute;
  right: calc(100% + 10px);
  white-space: nowrap;
  color: var(--ink-3);
  transform: translateY(-50%);
}
.trend__column {
  position: relative;
  display: flex;
  flex: 1;
  align-items: center;
  justify-content: flex-end;
  flex-direction: column;
  min-width: 0;
}
.trend__column:hover, .trend__column:focus-visible { background: #2478ee0c; }
.trend__stack {
  display: flex;
  flex-direction: column;
  width: 70%;
  max-width: 66px;
  border-radius: 4px 4px 0 0;
  overflow: hidden;
  transition: height .32s ease-out;
}
.trend__stack span { line-height: 1.15; display: grid; place-items: center; flex-basis: 0; min-height: 0; overflow: hidden; }
.trend__unregistered { background: var(--consult); }
.trend__registered { background: var(--bar); color: white; }
.trend__date { position: absolute; top: calc(100% + 7px); color: var(--ink-2); white-space: nowrap; }
.trend__total { position: absolute; margin-bottom: 3px; font-weight: 600; transition: bottom .32s ease-out; }
.trend__plot--dense .trend__stack { border-radius: 2px 2px 0 0; }
.trend .a-empty { display: grid; place-items: center; min-height: 260px; }
@container (max-width: 480px) {
  .trend__stack { width: 78%; }
  .trend__plot--large .trend__total { display: none; }
  .trend__legend { gap: 10px; }
  .trend__plot { margin-left: 48px; }
}
@media (max-height: 850px) {
  .trend { padding-block: 14px; }
  .trend__plot { height: 168px; margin-block: 34px 24px; }
  .trend .a-empty { min-height: 208px; }
}
</style>
