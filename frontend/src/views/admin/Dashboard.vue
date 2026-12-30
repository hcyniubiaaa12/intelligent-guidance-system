<template>
  <div class="dashboard-head">
    <h1>运营概览</h1>
    <AdminSegments label="统计时间范围" :model-value="days" :options="ranges" @update:model-value="switchRange" />
  </div>

  <div v-if="overviewError" class="a-panel a-empty">
    <p>{{ overviewError }}</p>
    <Button type="button" class="a-btn a-btn--ghost" @click="loadOverview()">重新加载</Button>
  </div>
  <section v-else-if="!overview" v-loading="overviewLoading" class="a-panel a-empty">正在加载看板…</section>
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
    <el-table
      v-loading="recordsLoading"
      :data="records"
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
const state = useListState({ filter: 'all', page: { current: 1, size: 10, total: 0 } })
const overview = ref(null)
const records = ref([])
const recordsSection = ref(null)
const evidenceVisible = ref(false)
const detail = ref(null)

const { loading: overviewLoading, error: overviewError, load: loadOverview } = useLatestRequest(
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
  state.filter = filter
  state.page.current = 1
  records.value = []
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
.record-detail { padding-bottom: 14px; margin-bottom: 14px; border-bottom: 1px solid var(--line); }
.record-detail p { display: flex; gap: 14px; margin-bottom: 6px; color: var(--ink); }
.record-detail strong { width: 5em; flex: none; }
</style>
