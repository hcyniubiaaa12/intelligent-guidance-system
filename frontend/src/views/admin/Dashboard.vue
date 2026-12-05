<template>
  <div v-if="loading" class="a-empty">加载中…</div>
  <div v-else-if="loadError" class="a-empty">{{ loadError }}</div>
  <template v-else>
    <!-- KPI 指标卡：环形 + 标签/数值/附注；带 link 的待办卡支持点击直达 -->
    <section class="a-kpis">
      <div
        v-for="k in kpis"
        :key="k.label"
        class="a-kpi"
        :class="{ 'a-kpi--link': !!k.link }"
        :role="k.link ? 'button' : undefined"
        :tabindex="k.link ? 0 : undefined"
        @click="onKpiClick(k)"
        @keydown.enter="onKpiClick(k)"
      >
        <div class="a-kpi__ring" :class="{ 'a-kpi__ring--warn': k.warn }">
          <svg width="56" height="56" viewBox="0 0 56 56">
            <circle cx="28" cy="28" r="24" fill="none" stroke="#EDF1F9" stroke-width="5" />
            <circle
              cx="28"
              cy="28"
              r="24"
              fill="none"
              :stroke="k.warn ? '#E06B4D' : '#4468B8'"
              stroke-width="5"
              stroke-linecap="round"
              :stroke-dasharray="`${((k.pct || 0) * 150.8).toFixed(1)} 150.8`"
            />
          </svg>
          <span class="a-kpi__ring-num">{{ k.ring }}</span>
        </div>
        <div>
          <div class="a-kpi__label">{{ k.label }}</div>
          <div class="a-kpi__value">{{ k.value }}</div>
          <div class="a-kpi__yoy" :class="toneClass(k.tone)">{{ k.note }}</div>
        </div>
      </div>
    </section>

    <!-- 双列图表面板 -->
    <section class="a-grid">
      <!-- 柱状趋势：深蓝=已挂号 / 浅灰蓝=仅咨询 堆叠 -->
      <div class="a-panel">
        <div class="a-panel__head">
          <span class="a-panel__title">每日导诊量 · 挂号转化</span>
          <span class="a-legend">
            <span><i class="a-legend__dot" style="background: #4468B8" />已挂号</span>
            <span><i class="a-legend__dot" style="background: #C7D4EC" />仅咨询</span>
          </span>
        </div>
        <div v-if="trendTotal === 0" class="a-empty">近 {{ days }} 天还没有导诊记录</div>
        <div v-else class="a-chart">
          <div
            v-for="d in trendBars"
            :key="d.date"
            class="a-chart__col"
            :title="`${d.date}：已挂号 ${d.registered || 0}，仅咨询 ${d.unregistered || 0}`"
          >
            <div class="a-chart__stack">
              <div class="a-chart__unreg" :style="{ height: d.unregPct + '%' }" />
              <div class="a-chart__hit" :style="{ height: d.regPct + '%' }" />
            </div>
            <div class="a-chart__label">{{ d.label }}</div>
          </div>
        </div>
      </div>

      <!-- 横向分布：热门科室 Top-8（附当前知识库切片数） -->
      <div class="a-panel">
        <div class="a-panel__head">
          <span class="a-panel__title">热门科室分布</span>
          <span class="a-panel__hint">Top 8 · 附切片数</span>
        </div>
        <div v-if="!topDepts.length" class="a-empty">近 {{ days }} 天还没有导诊记录</div>
        <div v-else class="a-dist">
          <div v-for="dept in topDepts" :key="dept.deptId" class="a-dist__row">
            <span class="a-dist__name" :title="dept.name">{{ dept.name }}</span>
            <span class="a-dist__track">
              <span class="a-dist__fill" :style="{ width: dept.pct + '%' }" />
            </span>
            <span class="a-dist__pct" :title="`${dept.count} 次`">{{ dept.pct }}%</span>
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

    <!-- 全宽表格：最近导诊记录（支持筛选 + 证据弹窗回放） -->
    <section class="a-panel">
      <div class="a-panel__head">
        <div class="a-panel__ops">
          <span class="a-panel__title">最近导诊记录</span>
          <span class="a-panel__hint">共 {{ page.total }} 条</span>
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
        {{ activeFilter === 'all' ? '还没有导诊记录' : '当前筛选下没有匹配的导诊记录' }}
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
              <th style="width: 88px">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in records" :key="r.id">
              <td>{{ fmtTime(r.time) }}</td>
              <td>{{ r.complaint }}</td>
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

    <!-- 证据链回放弹窗（按需加载） -->
    <el-dialog v-model="evidenceVisible" title="导诊证据回放" width="760px" destroy-on-close>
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
    </el-dialog>
  </template>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { PAGE_LAYOUT, PAGE_SIZES, applySizeChange } from '../../utils/pager'
import { getDashboardOverview, getGuideRecordEvidence, pageGuideRecords } from '../../api/admin'
import EvidenceReplay from './EvidenceReplay.vue'

// 区间由顶栏的切换按钮决定，状态就在路由 query（`?days=30`）——刷新与分享链接都不丢
const route = useRoute()
const router = useRouter()
const days = computed(() => Number(route.query.days) || 7)

const FILTERS = [
  { key: 'all', label: '全部' },
  { key: 'blind', label: '仅盲区' },
  { key: 'miss', label: '未命中或改科' }
]
const activeFilter = ref('all')

const kpis = ref([])
const trend = ref([])
const topDepts = ref([])
const records = ref([])
const page = reactive({ current: 1, size: 10, total: 0 })
const loading = ref(true)
const loadError = ref('')

const evidenceVisible = ref(false)
const evidenceLoading = ref(false)
const evidenceDetail = ref(null)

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

// 后端返 ISO 串（与 UserManage 的 fmtDate 同源约定），截成 MM-DD HH:mm
function fmtTime(value) {
  if (!value) return '—'
  const text = String(value)
  return text.length >= 16 ? text.slice(5, 16).replace('T', ' ') : text
}

function onKpiClick(kpi) {
  if (kpi?.link) {
    router.push(kpi.link)
  }
}

const trendTotal = computed(() =>
  trend.value.reduce((sum, d) => sum + (d.registered || 0) + (d.unregistered || 0), 0)
)

// 柱高按当日总量归一化：留 20% 余量给下方的星期标签
const trendBars = computed(() => {
  const max = Math.max(...trend.value.map((d) => (d.registered || 0) + (d.unregistered || 0)), 1)
  return trend.value.map((d) => ({
    ...d,
    regPct: (((d.registered || 0) / max) * 80).toFixed(1),
    unregPct: (((d.unregistered || 0) / max) * 80).toFixed(1)
  }))
})

async function loadOverview() {
  loading.value = true
  loadError.value = ''
  try {
    const data = await getDashboardOverview(days.value)
    kpis.value = data.kpis || []
    trend.value = data.trend || []
    topDepts.value = data.topDepts || []
  } catch (e) {
    loadError.value = errText(e)
  } finally {
    loading.value = false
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

function switchFilter(filter) {
  if (activeFilter.value !== filter) {
    activeFilter.value = filter
    loadRecords(1)
  }
}

/** 切换每页条数：回到第 1 页再拉一次 */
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

// 顶栏切区间只改路由 query，数据重取由这里触发（列表与分页不受区间影响）
watch(days, () => {
  loadOverview()
})

onMounted(() => {
  loadOverview()
  loadRecords(1)
})
</script>

<style scoped>
.d-ev-meta {
  padding: 10px 12px;
  margin-bottom: 12px;
  background: var(--wash);
  border-radius: 6px;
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
</style>
