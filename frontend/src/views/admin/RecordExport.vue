<template>
  <Button type="button" class="a-btn a-btn--soft" :disabled="exporting" @click="openExportDialog">
    <AdminIcon :icon="Download" :size="17" />{{ exporting ? '导出中…' : '导出 Excel' }}
  </Button>
  <el-dialog
    v-model="exportDialogVisible"
    title="导出导诊记录"
    width="516px"
    top="clamp(16px, 100vh - 570px, 15vh)"
    :close-on-click-modal="!exporting"
    :close-on-press-escape="!exporting"
    :show-close="!exporting"
    destroy-on-close
  >
    <el-form label-width="82px" :disabled="exporting">
      <el-form-item label="数据范围">
        <el-radio-group v-model="exportForm.filter">
          <el-radio v-for="opt in filters" :key="opt.key" :value="opt.key">{{ opt.label }}</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="时间范围">
        <AdminSegments
          v-model="exportForm.rangeMode"
          class="a-segments--small"
          label="导出时间范围"
          :disabled="exporting"
          :options="EXPORT_RANGES"
        />
        <el-date-picker
          v-if="exportForm.rangeMode === 'custom'"
          v-model="exportForm.dateRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          range-separator="至"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          :disabled-date="disableFutureDate"
          :popper-options="datePopperOptions"
          style="width: 100%; margin-top: 12px"
        />
      </el-form-item>
      <el-form-item label="文件名称">{{ EXPORT_FILENAME }}</el-form-item>
      <el-form-item label="预计导出">
        <div aria-live="polite">
          <span v-if="exportPreviewError" class="a-danger">{{ exportPreviewError }}</span>
          <span v-else-if="exportCountLoading">正在统计…</span>
          <span v-else-if="!exportCountInfo">请选择日期</span>
          <span v-else-if="exportCountInfo.exceeded" class="a-danger">
            {{ exportCountInfo.count.toLocaleString() }} 条，超过 {{ exportCountInfo.maxRows.toLocaleString() }} 条上限，请缩小范围
          </span>
          <span v-else-if="!exportCountInfo.count">暂无可导出的记录</span>
          <strong v-else class="a-emphasis">{{ exportCountInfo.count.toLocaleString() }} 条</strong>
        </div>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="exporting" @click="exportDialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="exporting" :disabled="!canConfirmExport" @click="confirmExport">确认导出</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, defineAsyncComponent, reactive, ref, watch } from 'vue'
import { ElMessage } from '../../plugins/adminElements'
import { ElRadio, ElRadioGroup } from 'element-plus/es/components/radio/index'
import 'element-plus/es/components/radio/style/css'
import 'element-plus/es/components/radio-group/style/css'
import 'element-plus/es/components/date-picker/style/css'
import { Download } from 'lucide'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { countExportGuideRecords, exportGuideRecords } from '../../api/admin'
import { errText } from './adminView'
import AdminIcon from './AdminIcon'
import AdminSegments from './AdminSegments.vue'

const ElDatePicker = defineAsyncComponent(() => import('element-plus/es/components/date-picker/index'))
// 导出框上移为双月日历留出空间。高度仍不足时允许日历沿纵轴避开窗口边缘。
const datePopperOptions = { modifiers: [{ name: 'preventOverflow', options: { altAxis: true, padding: 8 } }] }
const props = defineProps({ filters: Array, activeFilter: String, days: Number })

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
  exportForm.filter = props.activeFilter
  exportForm.rangeMode = [7, 30, 90].includes(props.days) ? String(props.days) : '7'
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

</script>
