<template>
  <div class="dashboard-head">
    <h1>运营概览</h1>
    <AdminSegments label="统计时间范围" :model-value="days" :options="ranges" @update:model-value="switchRange" />
  </div>

  <div v-if="overviewError" class="a-panel a-empty">
    <p>{{ overviewError }}</p>
    <Button type="button" class="a-btn a-btn--ghost" @click="loadOverview()">重新加载</Button>
  </div>
  <div v-else-if="!overview" class="sk-overview" aria-busy="true" aria-label="正在加载数据看板">
    <div class="sk-metrics">
      <div v-for="n in 4" :key="n" class="a-panel sk-metric">
        <div class="sk-metric__text">
          <span class="sk-block sk-metric__label" />
          <span class="sk-block sk-metric__value" />
        </div>
        <span class="sk-block sk-metric__ring" />
      </div>
    </div>
    <div class="sk-charts">
      <section class="a-panel sk-chart">
        <span class="sk-block sk-chart__title" />
        <div class="sk-bars">
          <span v-for="(h, i) in skBarHeights" :key="i" class="sk-block sk-bar" :style="{ height: h + '%' }" />
        </div>
      </section>
      <section class="a-panel sk-chart">
        <span class="sk-block sk-chart__title" />
        <div class="sk-depts">
          <div v-for="(w, i) in skDeptWidths" :key="i" class="sk-dept">
            <span class="sk-block sk-dept__name" />
            <span class="sk-block sk-dept__track" :style="{ width: w + '%' }" />
            <span class="sk-block sk-dept__num" />
          </div>
        </div>
      </section>
    </div>
  </div>
  <DashboardOverview v-else :overview="overview" :days="days" @blind="showBlind" />

  <section ref="recordsSection" class="a-panel dashboard-records">
    <div class="a-panel__head">
      <h2 class="a-panel__title">最近导诊记录</h2>
      <div class="a-actions">
        <AdminSegments
          :model-value="state.filter"
          :options="filters"
          label="导诊记录筛选"
          @update:model-value="switchFilter"
        />
        <RecordExport :filters="filters" :active-filter="state.filter" :days="days" />
      </div>
    </div>
    <div class="dashboard-records__table">
      <div v-if="recordsLoading && !records.length && !recordsError" class="sk-table" aria-busy="true" aria-label="正在加载导诊记录">
        <div class="sk-table__head">
          <span v-for="n in 6" :key="n" class="sk-block sk-table__cell" />
        </div>
        <div v-for="r in 8" :key="r" class="sk-table__row">
          <span v-for="c in 6" :key="c" class="sk-block sk-table__cell" />
        </div>
      </div>
      <el-table
        v-else
        v-loading="recordsLoading"
        :data="recordsError ? [] : records"
        row-key="id"
        :empty-text="recordsError || (state.filter === 'all' ? '暂无导诊记录' : '暂无匹配记录')"
      >
        <el-table-column label="时间" width="178">
          <template #default="{ row }">{{ fmtTime(row.time) }}</template>
        </el-table-column>
        <el-table-column prop="complaint" label="主诉摘要" min-width="166" show-overflow-tooltip />
        <el-table-column prop="recDept" label="推荐科室" min-width="118" show-overflow-tooltip />
        <el-table-column label="置信度" width="80">
          <template #default="{ row }">{{ confidence(row) }}</template>
        </el-table-column>
        <el-table-column prop="actualDept" label="实际科室" min-width="118" show-overflow-tooltip />
        <el-table-column label="挂号方式" width="96">
          <template #default="{ row }">{{ sources[row.registerSource] || '—' }}</template>
        </el-table-column>
        <el-table-column label="结果" width="112">
          <template #default="{ row }">
            <span :class="resultClass(row.tone)">{{ row.result }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="96" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.hasEvidence" link type="primary" @click="openEvidence(row)">查看证据</el-button>
            <span v-else>—</span>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <Pager :page="state.page" @go="loadRecords" />
  </section>

  <el-drawer v-model="evidenceVisible" title="导诊证据回放" size="680px" destroy-on-close>
    <div v-if="evidenceLoading" class="a-empty">加载中…</div>
    <div v-else-if="evidenceError" class="a-empty">{{ evidenceError }}</div>
    <template v-else-if="detail">
      <div class="record-detail">
        <p><strong>主诉</strong>{{ detail.complaint }}</p>
        <p><strong>时间</strong>{{ fmtTime(detail.time) }}</p>
        <p><strong>推荐科室</strong>{{ detail.recDept }}　置信度 {{ confidence(detail) }}</p>
        <p>
          <strong>实际挂号</strong>{{ detail.actualDept && detail.actualDept !== '—' ? detail.actualDept : '未挂号' }}
          {{ sources[detail.registerSource] }}
          <span :class="resultClass(detail.tone)">{{ detail.result }}</span>
        </p>
      </div>
      <EvidenceReplay :evidence="detail.evidence || ''" />
    </template>
  </el-drawer>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { getDashboardOverview, getGuideRecordEvidence, pageGuideRecords } from '../../api/admin'
import { useLatestRequest, useListState } from './adminView'
import AdminSegments from './AdminSegments.vue'
import DashboardOverview from './DashboardOverview.vue'
import EvidenceReplay from './EvidenceReplay.vue'
import Pager from './Pager.vue'
import RecordExport from './RecordExport.vue'

const route = useRoute()
const router = useRouter()
const days = computed(() => Number(route.query.days) === 30 ? 30 : 7)
const ranges = [7, 30].map(key => ({ key, label: `近 ${key} 天` }))
const filters = [
  { key: 'all', label: '全部' },
  { key: 'blind', label: '仅盲区' },
  { key: 'miss', label: '未命中或改科' }
]
const sources = { manual: '自挂', agent: '代挂', agent_modified: '代挂·已改' }
const skBarHeights = [42, 68, 52, 88, 60, 74, 48]
const skDeptWidths = [96, 80, 68, 56, 46, 36]
const state = useListState({ filter: 'all', page: { current: 1, size: 10, total: 0 } })
const overview = ref(null)
const records = ref([])
const recordsSection = ref(null)
const evidenceVisible = ref(false)
const detail = ref(null)

const { error: overviewError, load: loadOverview } = useLatestRequest(
  () => getDashboardOverview(days.value),
  data => { overview.value = data }
)
const { loading: recordsLoading, error: recordsError, load: loadRecords } = useLatestRequest(
  (current = state.page.current) => pageGuideRecords({ current, size: state.page.size, filter: state.filter }),
  data => {
    records.value = data.records
    state.page.current = data.current
    state.page.total = data.total
  }
)
const { loading: evidenceLoading, error: evidenceError, load: loadEvidence } = useLatestRequest(
  getGuideRecordEvidence, data => { detail.value = data }
)
function openEvidence(row) {
  evidenceVisible.value = true
  detail.value = null
  loadEvidence(row.id)
}
function resultClass(tone) {
  return { ok: 'a-success', warn: 'a-warning', plain: 'a-muted' }[tone]
}
function fmtTime(value) {
  return value ? String(value).slice(0, 19).replace('T', ' ') : '—'
}
function confidence(row) {
  return row.confidence == null ? '—' : row.confidence + '%'
}
function switchRange(value) {
  router.replace({ path: route.path, query: { ...route.query, days: value } })
}
function switchFilter(filter) {
  if (state.filter === filter && records.value.length) return
  state.filter = filter
  state.page.current = 1
  loadRecords(1)
}
function showBlind() {
  switchFilter('blind')
  recordsSection.value?.scrollIntoView({
    behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth',
    block: 'start'
  })
}
function refresh() {
  return Promise.all([loadOverview(), loadRecords()])
}
watch(days, () => {
  if (route.name === 'dashboard') loadOverview()
})
onMounted(refresh)
defineExpose({ refresh })
</script>

<style scoped>
.dashboard-head { display: flex; justify-content: space-between; align-items: center; }
.dashboard-head h1 { font-size: 20px; line-height: 36px; font-weight: 600; }
.dashboard-records { scroll-margin-top: 112px; }
.dashboard-records .a-actions { gap: 18px; }
.dashboard-records__table { min-height: 432px; }
.sk-block {
  display: block;
  border-radius: var(--r-sm);
  background: linear-gradient(90deg, var(--wash) 25%, var(--line) 50%, var(--wash) 75%);
  background-size: 200% 100%;
  animation: sk-shimmer 1.4s ease-in-out infinite;
}
.sk-overview { display: flex; flex-direction: column; gap: 16px; }
.sk-metrics { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; }
.sk-metric {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-height: 114px;
  padding: 18px;
}
.sk-metric__text { display: flex; flex-direction: column; gap: 12px; flex: 1; }
.sk-metric__label { width: 58%; height: 16px; }
.sk-metric__value { width: 76%; height: 30px; }
.sk-metric__ring { width: 76px; height: 76px; border-radius: 50%; flex: none; }
.sk-charts { display: grid; grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr); gap: 16px; }
.sk-chart { display: flex; flex-direction: column; gap: 16px; }
.sk-chart__title { width: 140px; height: 20px; }
.sk-bars {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  height: 216px;
  margin-top: 42px;
  margin-bottom: 27px;
  padding: 0 12px;
  border-bottom: 1px solid var(--line);
}
.sk-bar { flex: 1; max-width: 66px; border-radius: 4px 4px 0 0; }
.sk-depts { display: grid; gap: 14px; padding-top: 4px; }
.sk-dept { display: grid; grid-template-columns: minmax(6em, 28%) 1fr 38px; align-items: center; gap: 12px; }
.sk-dept__name { height: 16px; width: 78%; }
.sk-dept__track { height: 11px; border-radius: 6px; }
.sk-dept__num { height: 16px; width: 100%; }
.sk-table { display: flex; flex-direction: column; gap: 10px; }
.sk-table__head,
.sk-table__row {
  display: grid;
  grid-template-columns: 1.2fr 2fr 1fr .7fr 1fr .8fr;
  gap: 14px;
  padding: 10px 8px;
  border-bottom: 1px solid var(--line);
}
.sk-table__head { background: var(--wash); border-radius: var(--r-sm); }
.sk-table__cell { height: 16px; }
@keyframes sk-shimmer {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}
@media (max-width: 1230px) {
  .sk-metrics { gap: 10px; }
  .sk-metric { padding: 12px; }
  .sk-metric__ring { width: 62px; height: 62px; }
}
@media (max-height: 850px) {
  .sk-overview { gap: 12px; }
  .sk-metric { min-height: 100px; padding-block: 12px; }
  .sk-bars { height: 168px; margin-block: 34px 24px; }
  .dashboard-records__table { min-height: 360px; }
}
@media (prefers-reduced-motion: reduce) {
  .sk-block { animation: none; background: var(--wash); }
}
.record-detail { padding-bottom: 14px; margin-bottom: 14px; border-bottom: 1px solid var(--line); }
.record-detail p { display: flex; gap: 14px; margin-bottom: 6px; color: var(--ink); }
.record-detail strong { width: 5em; flex: none; }
</style>
