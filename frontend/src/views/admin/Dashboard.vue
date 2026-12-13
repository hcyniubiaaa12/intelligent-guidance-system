<template>
  <div v-if="loading" class="a-empty">加载中…</div>
  <div v-else-if="loadError" class="a-empty">{{ loadError }}</div>
  <template v-else>
    <!-- KPI 指标卡：环形 + 标签/数值/附注；盲区与知识库待处理均可点击联动 -->
    <section class="a-kpis">
      <div
        v-for="k in kpis"
        :key="k.label"
        class="a-kpi"
        :class="{ 'a-kpi--link': isInteractive(k) }"
        :role="isInteractive(k) ? 'button' : undefined"
        :tabindex="isInteractive(k) ? 0 : undefined"
        @click="onKpiClick(k)"
        @keydown.enter="onKpiClick(k)"
      >
        <div class="a-kpi__ring" :class="{ 'a-kpi__ring--warn': k.warn }">
          <svg width="56" height="56" viewBox="0 0 56 56">
            <circle cx="28" cy="28" r="24" fill="none" stroke="#F1F5F9" stroke-width="5" />
            <circle
              cx="28"
              cy="28"
              r="24"
              fill="none"
              :stroke="k.warn ? '#D97706' : '#0E7490'"
              stroke-width="5"
              stroke-linecap="round"
              :stroke-dasharray="`${((k.pct || 0) * 150.8).toFixed(1)} 150.8`"
            />
          </svg>
          <span class="a-kpi__ring-num">{{ k.ring }}</span>
        </div>
        <div class="a-kpi__body">
          <div class="a-kpi__head">
            <span class="a-kpi__label">{{ k.label }}</span>
            <span v-if="actionHint(k)" class="a-kpi__arrow">{{ actionHint(k) }}</span>
          </div>
          <div class="a-kpi__value">{{ k.value }}</div>
          <div class="a-kpi__yoy" :class="toneClass(k.tone)">{{ k.note }}</div>
        </div>
      </div>
    </section>

    <!-- 双列图表面板 -->
    <section class="a-grid">
      <!-- 柱状趋势：青靛=已挂号 / 浅灰=仅咨询 堆叠 + 悬停详情气泡 -->
      <div class="a-panel">
        <div class="a-panel__head">
          <span class="a-panel__title">每日导诊量 · 挂号转化</span>
          <span class="a-legend">
            <span><i class="a-legend__dot" style="background: #0E7490" />已挂号 {{ trendRegTotal }}</span>
            <span><i class="a-legend__dot" style="background: #CBD5E1" />仅咨询 {{ trendUnregTotal }}</span>
          </span>
        </div>
        <div v-if="trendTotal === 0" class="a-empty">近 {{ days }} 天暂无记录</div>
        <div v-else class="a-chart">
          <div v-for="d in trendBars" :key="d.date" class="a-chart__col">
            <div class="a-chart__tip">
              <div><strong>{{ d.date }}</strong>（{{ d.label }}）</div>
              <div>已挂号 {{ d.registered || 0 }} · 仅咨询 {{ d.unregistered || 0 }} · 转化 {{ d.convText }}</div>
            </div>
            <div class="a-chart__stack">
              <div v-if="showBarValues && d.total > 0" class="a-chart__top-val">{{ d.total }}</div>
              <div class="a-chart__unreg" :style="{ height: d.unregPct + '%' }" />
              <div class="a-chart__hit" :style="{ height: d.regPct + '%' }" />
            </div>
            <div class="a-chart__label">{{ d.label }}</div>
          </div>
        </div>
      </div>

      <!-- 横向分布：热门科室 Top-8（点击直达对应科室知识库） -->
      <div class="a-panel">
        <div class="a-panel__head">
          <span class="a-panel__title">热门科室分布</span>
          <span class="a-panel__hint">Top 8</span>
        </div>
        <div v-if="!topDepts.length" class="a-empty">近 {{ days }} 天暂无记录</div>
        <div v-else class="a-dist">
          <div
            v-for="dept in topDepts"
            :key="dept.deptId"
            class="a-dist__row a-dist__row--link"
            role="button"
            tabindex="0"
            :title="`查看「${dept.name}」的知识库文档`"
            @click="goToDeptDocs(dept.deptId)"
            @keydown.enter="goToDeptDocs(dept.deptId)"
          >
            <span class="a-dist__name" :title="dept.name">{{ dept.name }}</span>
            <span class="a-dist__track">
              <span class="a-dist__fill" :style="{ width: dept.pct + '%' }" />
            </span>
            <span class="a-dist__pct">
              <strong>{{ dept.count }}</strong> · {{ dept.pct }}%
            </span>
            <span
              class="a-tag"
              :class="dept.chunkCount < 5 ? 'a-tag--warn' : 'a-tag--plain'"
              :title="`知识库现有 ${dept.chunkCount} 条切片`"
            >
              {{ dept.chunkCount }} 片
            </span>
          </div>
        </div>
      </div>
    </section>

    <!-- 全宽表格：最近导诊记录（支持筛选 + 刷新 + 右侧抽屉证据回放） -->
    <section ref="recordsSectionRef" class="a-panel">
      <div class="a-panel__head">
        <div class="a-panel__ops">
          <span class="a-panel__title">最近导诊记录</span>
          <span class="a-panel__hint">共 {{ page.total }} 条</span>
          <button class="a-btn a-btn--ghost a-btn--sm" :disabled="refreshing" @click="refreshAll">
            <el-icon><Refresh /></el-icon>
            {{ refreshing ? '刷新中…' : '刷新' }}
          </button>
          <button
            class="a-btn a-btn--soft a-btn--sm"
            :disabled="exporting"
            @click="openExportDialog"
          >
            <el-icon><Download /></el-icon>
            {{ exporting ? '导出中…' : '导出 Excel' }}
          </button>
        </div>
        <div class="a-chips" style="margin: 0">
          <button
            v-for="opt in FILTERS"
            :key="opt.key"
            class="a-chip"
            :class="{ 'a-chip--on': activeFilter === opt.key }"
            @click="switchFilter(opt.key)"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <div v-if="!records.length" class="a-empty">
        {{ activeFilter === 'all' ? '暂无导诊记录' : '暂无匹配记录' }}
      </div>
      <template v-else>
        <table class="a-table">
          <thead>
            <tr>
              <th>时间</th>
              <th>主诉摘要</th>
              <th>推荐科室</th>
              <th>置信度</th>
              <th>实际科室</th>
              <th>挂号方式</th>
              <th>结果</th>
              <th style="width: 92px">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in records" :key="r.id">
              <td>{{ fmtTime(r.time) }}</td>
              <td class="d-complaint" :title="r.complaint">{{ r.complaint }}</td>
              <td>{{ r.recDept }}</td>
              <td>{{ r.confidence === null ? '—' : r.confidence + '%' }}</td>
              <td>{{ r.actualDept || '—' }}</td>
              <td>
                <span
                  v-if="sourceTag(r.registerSource)"
                  class="a-tag"
                  :class="sourceTag(r.registerSource).cls"
                >{{ sourceTag(r.registerSource).label }}</span>
                <template v-else>—</template>
              </td>
              <td>
                <span class="a-tag" :class="tagClass(r.tone)">{{ r.result }}</span>
              </td>
              <td>
                <el-button
                  v-if="r.hasEvidence"
                  link
                  type="primary"
                  size="small"
                  @click="openEvidence(r)"
                >
                  查看证据
                </el-button>
                <span v-else class="a-panel__hint">—</span>
              </td>
            </tr>
          </tbody>
        </table>
        <el-pagination
          :layout="PAGE_LAYOUT"
          :current-page="page.current"
          :page-size="page.size"
          :page-sizes="PAGE_SIZES"
          :total="page.total"
          background
          @current-change="loadRecords"
          @size-change="onRecordsSize"
        />
      </template>
    </section>

    <!-- 证据链回放抽屉（按需加载，留出更宽裕的阅读上下文） -->
    <el-drawer v-model="evidenceVisible" title="导诊证据回放" size="680px" destroy-on-close>
      <div v-if="evidenceLoading" class="a-empty">加载中…</div>
      <template v-else-if="evidenceDetail">
        <div class="d-ev-meta">
          <div class="d-ev-meta__row">
            <span><strong>主诉：</strong>{{ evidenceDetail.complaint }}</span>
            <span class="a-panel__hint">{{ fmtTime(evidenceDetail.time) }}</span>
          </div>
          <div class="d-ev-meta__tags">
            <span class="a-tag">推荐：{{ evidenceDetail.recDept }}</span>
            <span class="a-tag a-tag--plain">
              置信度：{{ evidenceDetail.confidence === null ? '—' : evidenceDetail.confidence + '%' }}
            </span>
            <span class="a-tag a-tag--plain">
              实际挂号：{{ evidenceDetail.actualDept || '未挂号' }}
            </span>
            <span
              v-if="sourceTag(evidenceDetail.registerSource)"
              class="a-tag"
              :class="sourceTag(evidenceDetail.registerSource).cls"
            >
              {{ sourceTag(evidenceDetail.registerSource).label }}
            </span>
            <span class="a-tag" :class="tagClass(evidenceDetail.tone)">
              {{ evidenceDetail.result }}
            </span>
          </div>
        </div>
        <EvidenceReplay :evidence="evidenceDetail.evidence || ''" />
      </template>
    </el-drawer>

    <!-- 导诊记录 Excel 导出弹窗（方案 A：数据范围 + 时间窗口 + 预检护栏） -->
    <el-dialog v-model="exportDialogVisible" title="导出导诊记录（Excel）" width="480px" destroy-on-close>
      <div class="d-export-form">
        <div class="d-export-sec">
          <div class="d-export-sec__title">1. 数据范围（默认跟随当前筛选）</div>
          <el-radio-group v-model="exportForm.filter">
            <el-radio v-for="opt in FILTERS" :key="opt.key" :value="opt.key">
              {{ opt.label }}
            </el-radio>
          </el-radio-group>
        </div>

        <div class="d-export-sec">
          <div class="d-export-sec__title">2. 时间窗口（单次最大跨度 90 天）</div>
          <div class="d-export-chips">
            <button
              v-for="opt in EXPORT_RANGES"
              :key="opt.key"
              type="button"
              class="a-chip"
              :class="{ 'a-chip--on': exportForm.rangeMode === opt.key }"
              @click="exportForm.rangeMode = opt.key"
            >
              {{ opt.label }}
            </button>
          </div>
          <el-date-picker
            v-if="exportForm.rangeMode === 'custom'"
            v-model="exportForm.dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            :disabled-date="disableFutureDate"
            style="width: 100%; margin-top: 10px"
          />
        </div>

        <div
          class="d-export-box"
          :class="{ 'd-export-box--warn': Boolean(exportPreviewError || exportCountInfo?.exceeded) }"
        >
          <template v-if="exportForm.rangeMode === 'custom' && (!exportForm.dateRange || exportForm.dateRange.length !== 2)">
            <div class="d-export-box__sub">请选择开始日期和结束日期。</div>
          </template>
          <template v-else-if="exportCountLoading">
            <div class="d-export-box__sub">正在统计预计导出条数…</div>
          </template>
          <template v-else-if="exportPreviewError">
            <div class="d-export-box__row d-export-box__row--warn">{{ exportPreviewError }}</div>
          </template>
          <template v-else-if="exportCountInfo">
            <div class="d-export-box__row">
              <span>预计导出条数</span>
              <strong :class="exportCountInfo.exceeded ? 'd-export-num--warn' : 'd-export-num'">
                {{ exportCountInfo.count.toLocaleString() }} 条 / 上限 {{ exportCountInfo.maxRows.toLocaleString() }} 条
              </strong>
            </div>
            <div v-if="exportCountInfo.exceeded" class="d-export-box__sub d-export-box__sub--warn">
              超过单次同步导出上限，请缩小时间范围或筛选条件。
            </div>
            <div v-else-if="exportCountInfo.count === 0" class="d-export-box__sub">
              当前筛选与时间窗口内暂无可导出的导诊记录。
            </div>
            <div v-else class="d-export-box__sub">
              文件名：<span class="d-export-file">{{ EXPORT_FILENAME }}</span>
            </div>
          </template>
        </div>
      </div>

      <template #footer>
        <el-button :disabled="exporting" @click="exportDialogVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="exporting"
          :disabled="!canConfirmExport"
          @click="confirmExport"
        >
          确认导出
        </el-button>
      </template>
    </el-dialog>
  </template>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Download, Refresh } from '@element-plus/icons-vue'
import { PAGE_LAYOUT, PAGE_SIZES, applySizeChange } from '../../utils/pager'
import {
  countExportGuideRecords,
  exportGuideRecords,
  getDashboardOverview,
  getGuideRecordEvidence,
  pageGuideRecords
} from '../../api/admin'
import EvidenceReplay from './EvidenceReplay.vue'

const route = useRoute()
const router = useRouter()
const days = computed(() => Number(route.query.days) || 7)

const FILTERS = [
  { key: 'all', label: '全部' },
  { key: 'blind', label: '仅盲区' },
  { key: 'miss', label: '未命中或改科' }
]
const activeFilter = ref('all')
const recordsSectionRef = ref(null)

const kpis = ref([])
const trend = ref([])
const topDepts = ref([])
const records = ref([])
const page = reactive({ current: 1, size: 10, total: 0 })
const loading = ref(true)
const refreshing = ref(false)
const loadError = ref('')

const evidenceVisible = ref(false)
const evidenceLoading = ref(false)
const evidenceDetail = ref(null)

const EXPORT_FILENAME = '导诊记录导出.xlsx'
const EXPORT_MAX_DAYS = 90
const EXPORT_RANGES = [
  { key: '7', label: '近 7 天' },
  { key: '30', label: '近 30 天' },
  { key: '90', label: '近 90 天' },
  { key: 'custom', label: '自定义日期' }
]
const exportDialogVisible = ref(false)
const exportForm = reactive({
  filter: 'all',
  rangeMode: '7',
  dateRange: []
})
const exportCountLoading = ref(false)
const exportCountInfo = ref(null)
const exportPreviewError = ref('')
const exporting = ref(false)
let exportCountSeq = 0

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

function toneClass(tone) {
  if (tone === 'up') return 'a-kpi__yoy--up'
  if (tone === 'down') return 'a-kpi__yoy--down'
  return ''
}

function tagClass(tone) {
  if (tone === 'ok') return 'a-tag--ok'
  if (tone === 'warn') return 'a-tag--warn'
  return 'a-tag--plain'
}

function sourceTag(source) {
  if (source === 'manual') return { label: '自挂', cls: 'a-tag--plain' }
  if (source === 'agent') return { label: '代挂', cls: '' }
  if (source === 'agent_modified') return { label: '代挂·已改', cls: 'a-tag--warn' }
  return null
}

function fmtTime(value) {
  if (!value) return '—'
  const text = String(value)
  return text.length >= 16 ? text.slice(5, 16).replace('T', ' ') : text
}

function isInteractive(kpi) {
  return !!kpi?.link || kpi?.label === '低置信度盲区'
}

function actionHint(kpi) {
  if (kpi?.link) return '去处理 →'
  if (kpi?.label === '低置信度盲区') return '排查 →'
  return ''
}

function onKpiClick(kpi) {
  if (kpi?.link) {
    router.push(kpi.link)
    return
  }
  if (kpi?.label === '低置信度盲区') {
    activeFilter.value = 'blind'
    loadRecords(1)
    recordsSectionRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
}

function goToDeptDocs(deptId) {
  if (!deptId) return
  router.push({ path: '/admin/kb', query: { deptId } })
}

const trendRegTotal = computed(() =>
  trend.value.reduce((sum, d) => sum + (d.registered || 0), 0)
)
const trendUnregTotal = computed(() =>
  trend.value.reduce((sum, d) => sum + (d.unregistered || 0), 0)
)
const trendTotal = computed(() => trendRegTotal.value + trendUnregTotal.value)
const showBarValues = computed(() => trend.value.length <= 14)

// 柱高按当日总量归一化：留 24% 余量给顶部计数与底部星期标签
const trendBars = computed(() => {
  const max = Math.max(...trend.value.map((d) => (d.registered || 0) + (d.unregistered || 0)), 1)
  return trend.value.map((d) => {
    const reg = d.registered || 0
    const unreg = d.unregistered || 0
    const total = reg + unreg
    const convText = total > 0 ? `${Math.round((reg / total) * 100)}%` : '—'
    return {
      ...d,
      total,
      convText,
      regPct: ((reg / max) * 76).toFixed(1),
      unregPct: ((unreg / max) * 76).toFixed(1)
    }
  })
})

async function loadOverview(showSpinner = true) {
  if (showSpinner) loading.value = true
  loadError.value = ''
  try {
    const data = await getDashboardOverview(days.value)
    kpis.value = data.kpis || []
    trend.value = data.trend || []
    topDepts.value = data.topDepts || []
  } catch (e) {
    loadError.value = errText(e)
  } finally {
    if (showSpinner) loading.value = false
  }
}

async function loadRecords(pageNo = page.current) {
  try {
    const data = await pageGuideRecords({
      current: pageNo,
      size: page.size,
      filter: activeFilter.value
    })
    records.value = data.records
    page.current = data.current
    page.total = data.total
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function refreshAll() {
  refreshing.value = true
  try {
    await Promise.all([loadOverview(false), loadRecords(page.current)])
  } finally {
    refreshing.value = false
  }
}

function switchFilter(filter) {
  if (activeFilter.value !== filter) {
    activeFilter.value = filter
    loadRecords(1)
  }
}

function onRecordsSize(size) {
  applySizeChange(page, size, () => loadRecords(1))
}

async function openEvidence(row) {
  evidenceVisible.value = true
  evidenceLoading.value = true
  evidenceDetail.value = null
  try {
    evidenceDetail.value = await getGuideRecordEvidence(row.id)
  } catch (e) {
    ElMessage.error(errText(e))
    evidenceVisible.value = false
  } finally {
    evidenceLoading.value = false
  }
}

function fmtIsoDate(date) {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

function defaultCustomRange() {
  const end = new Date()
  const start = new Date()
  start.setDate(end.getDate() - 6)
  return [fmtIsoDate(start), fmtIsoDate(end)]
}

function disableFutureDate(date) {
  const endOfToday = new Date()
  endOfToday.setHours(23, 59, 59, 999)
  return date.getTime() > endOfToday.getTime()
}

function customRangeSpanDays(range) {
  if (!Array.isArray(range) || range.length !== 2 || !range[0] || !range[1]) return null
  const [sy, sm, sd] = range[0].split('-').map(Number)
  const [ey, em, ed] = range[1].split('-').map(Number)
  return Math.floor((Date.UTC(ey, em - 1, ed) - Date.UTC(sy, sm - 1, sd)) / 86400000) + 1
}

function buildExportParams() {
  if (exportForm.rangeMode === 'custom') {
    const [startDate, endDate] = exportForm.dateRange || []
    return { filter: exportForm.filter, startDate, endDate }
  }
  return { filter: exportForm.filter, days: Number(exportForm.rangeMode) || 7 }
}

const canConfirmExport = computed(() => {
  if (exporting.value || exportCountLoading.value || exportPreviewError.value) return false
  if (exportForm.rangeMode === 'custom' && exportForm.dateRange?.length !== 2) return false
  return Boolean(exportCountInfo.value && exportCountInfo.value.count > 0 && !exportCountInfo.value.exceeded)
})

async function refreshExportCount() {
  exportCountSeq += 1
  const seq = exportCountSeq
  exportPreviewError.value = ''
  exportCountInfo.value = null

  if (exportForm.rangeMode === 'custom') {
    const span = customRangeSpanDays(exportForm.dateRange)
    if (span === null) {
      exportCountLoading.value = false
      return
    }
    if (span <= 0) {
      exportCountLoading.value = false
      exportPreviewError.value = '开始日期不能晚于结束日期'
      return
    }
    if (span > EXPORT_MAX_DAYS) {
      exportCountLoading.value = false
      exportPreviewError.value = `单次导出时间跨度不能超过 ${EXPORT_MAX_DAYS} 天`
      return
    }
  }

  exportCountLoading.value = true
  try {
    const data = await countExportGuideRecords(buildExportParams())
    if (seq !== exportCountSeq || !exportDialogVisible.value) return
    exportCountInfo.value = data
  } catch (e) {
    if (seq !== exportCountSeq || !exportDialogVisible.value) return
    exportPreviewError.value = errText(e)
  } finally {
    if (seq === exportCountSeq) exportCountLoading.value = false
  }
}

function openExportDialog() {
  exportForm.filter = activeFilter.value
  exportForm.rangeMode = [7, 30, 90].includes(days.value) ? String(days.value) : '7'
  if (!exportForm.dateRange?.length) {
    exportForm.dateRange = defaultCustomRange()
  }
  exportDialogVisible.value = true
}

async function confirmExport() {
  if (!canConfirmExport.value) return
  exporting.value = true
  try {
    const blob = await exportGuideRecords(buildExportParams())
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = EXPORT_FILENAME
    document.body.appendChild(link)
    link.click()
    link.remove()
    URL.revokeObjectURL(url)
    exportDialogVisible.value = false
    ElMessage.success(`导出成功：${EXPORT_FILENAME}`)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    exporting.value = false
  }
}

watch(
  () => [exportDialogVisible.value, exportForm.filter, exportForm.rangeMode, exportForm.dateRange],
  ([visible]) => {
    if (visible) refreshExportCount()
  }
)

watch(days, () => {
  loadOverview()
})

onMounted(() => {
  loadOverview()
  loadRecords(1)
})
</script>

<style scoped>
.d-complaint {
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.d-ev-meta {
  padding: 12px 14px;
  margin-bottom: 14px;
  background: var(--wash);
  border: 1px solid var(--line);
  border-radius: 8px;
}
.d-ev-meta__row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
  font-size: 12.5px;
}
.d-ev-meta__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.d-export-form {
  display: flex;
  flex-direction: column;
  gap: 16px;
  font-size: 12.5px;
}
.d-export-sec__title {
  font-weight: 600;
  color: var(--ink);
  margin-bottom: 8px;
}
.d-export-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.d-export-box {
  padding: 12px 14px;
  background: var(--wash);
  border: 1px solid var(--line);
  border-radius: 8px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.d-export-box--warn {
  background: var(--coral-soft);
  border-color: var(--coral);
}
.d-export-box__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: var(--ink);
}
.d-export-box__row--warn {
  color: var(--coral);
  font-weight: 500;
}
.d-export-num {
  color: var(--accent);
  font-variant-numeric: tabular-nums;
}
.d-export-num--warn {
  color: var(--coral);
  font-variant-numeric: tabular-nums;
}
.d-export-box__sub {
  font-size: 12px;
  color: var(--ink-2);
}
.d-export-box__sub--warn {
  color: var(--coral);
}
.d-export-file {
  font-family: var(--mono);
  color: var(--ink);
}
</style>
