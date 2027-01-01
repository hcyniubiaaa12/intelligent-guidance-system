<template>
  <ListPanel :loading="docLoading && !polling" @search="searchDocs" @reset="resetDocQuery" @refresh="refresh">
    <template #filters>
      <div class="a-query__field">
        <label for="doc-dept">所属科室</label>
        <el-select id="doc-dept" v-model="filters.deptId" filterable clearable placeholder="全部科室" @change="searchDocs">
          <el-option v-for="d in enabledDepts" :key="d.id" :label="d.name" :value="d.id" />
        </el-select>
      </div>
      <div class="a-query__field">
        <label for="doc-status">状态</label>
        <el-select id="doc-status" v-model="filters.status" clearable placeholder="全部状态" @change="searchDocs">
          <el-option v-for="(label, value) in statuses" :key="value" :label="label" :value="value" />
        </el-select>
      </div>
      <div class="a-query__field">
        <label for="doc-title">文档标题</label>
        <el-input id="doc-title" v-model="filters.keyword" placeholder="请输入文档标题" clearable @clear="searchDocs" />
      </div>
    </template>
    <template #actions>
      <Button type="button" class="a-btn" @click="upload.open()">
        <AdminIcon :icon="Upload" />上传文档
      </Button>
    </template>
    <template #tools>
      <SettingsLink to="/admin/config/kb" label="入库设置" />
    </template>

    <el-table v-loading="docLoading && !polling" :data="docs" row-key="id" :empty-text="docError || '暂无文档'">
      <el-table-column prop="title" label="文档标题" min-width="116" show-overflow-tooltip />
      <el-table-column prop="deptName" label="所属科室" min-width="90" show-overflow-tooltip />
      <el-table-column label="入库进度" min-width="110">
        <template #default="{ row }">
          <el-popover v-if="row.status === 'failed'" placement="top" :width="360" trigger="click">
            <template #reference>
              <button type="button" class="a-text-link">查看失败原因</button>
            </template>
            <p class="kb-error">{{ row.failReason || '入库失败' }}</p>
          </el-popover>
          <template v-else>
            <div>{{ row.progress.text }}</div>
            <ProgressRoot
              v-if="row.progress.bar"
              :key="(row.task?.stage || 'queue') + (row.progress.ratio == null ? '-ind' : '-det')"
              class="kb-progress"
              :model-value="row.progress.ratio"
              :aria-label="row.title + '的阶段进度'"
              :aria-valuetext="row.progress.text"
            >
              <ProgressIndicator
                class="kb-progress__fill"
                :style="row.progress.ratio == null ? undefined : { transform: 'translateX(' + (row.progress.ratio - 100) + '%)' }"
              />
            </ProgressRoot>
          </template>
        </template>
      </el-table-column>
      <el-table-column label="状态" min-width="68">
        <template #default="{ row }">
          <span :class="statusColors[row.status]">{{ statuses[row.status] || '—' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="上传时间" width="144">
        <template #default="{ row }">{{ fmtDateTime(row.createdAt) || '—' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="204" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="chunks.open(row)">查看切片</el-button>
          <el-button
            v-if="row.status === 'failed' && row.failType === 'retryable' && row.reprocessable"
            type="primary"
            link
            :disabled="busy.has(row.id)"
            @click="onReprocess(row)"
          >重新处理</el-button>
          <el-button type="danger" link :disabled="busy.has(row.id)" @click="onDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
    <Pager :page="docPage" @go="loadDocs" />
    <KbUpload ref="upload" :depts="enabledDepts" :dept-id="query.deptId" @uploaded="showUploaded" />
    <KbChunks ref="chunks" />
  </ListPanel>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from '../../plugins/adminElements'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { ProgressIndicator, ProgressRoot } from '@animate-ui/vue/primitives/reka-ui/progress'
import { Upload } from 'lucide'
import { deleteKbDoc, listKbDepts, pageKbDocs, reprocessKbDoc } from '../../api/admin'
import { errText, useLatestRequest, useListState } from './adminView'
import AdminIcon from './AdminIcon'
import KbChunks from './KbChunks.vue'
import KbUpload from './KbUpload.vue'
import ListPanel from './ListPanel.vue'
import Pager from './Pager.vue'
import SettingsLink from './SettingsLink.vue'

const statuses = { parsing: '入库中', done: '已完成', failed: '失败' }
const statusColors = { parsing: 'a-emphasis', done: 'a-success', failed: 'a-danger' }
const route = useRoute()
const router = useRouter()
const upload = ref(null)
const chunks = ref(null)
const busy = reactive(new Set())
const depts = ref([])
const enabledDepts = computed(() => depts.value.filter(d => d.enabled))
const docs = ref([])
const { docPage, query } = useListState({
  docPage: { current: 1, size: 10, total: 0 },
  query: { deptId: '', status: '', keyword: '' }
})
const filters = reactive({ ...query })
const { load: loadDepts } = useLatestRequest(listKbDepts, list => { depts.value = list })
const { loading: docLoading, error: docError, load: requestDocs } = useLatestRequest(
  async page => ({
    page,
    data: await pageKbDocs({
      page, size: docPage.size, deptId: query.deptId || undefined,
      status: query.status || undefined, keyword: query.keyword || undefined
    })
  }),
  ({ page, data }) => {
    docs.value = data.records.map(row => ({ ...row, progress: progressOf(row) }))
    docPage.current = page
    docPage.total = data.total
    notifyFinished()
  }
)

function fmtDateTime(s) {
  return s ? String(s).replace('T', ' ').slice(0, 16) : ''
}

// 只展示后端提供的当前阶段量；尚未拿到正百分比或处于排队/切分阶段时显示不定态流动条，避免死卡 0% 空灰条。
function progressOf(row) {
  if (row.status === 'done') return { text: row.chunkTotal == null ? '—' : row.chunkTotal + ' 片', bar: false, ratio: null }
  const task = row.task
  if (!task) return { text: '排队中', bar: true, ratio: null }
  if (task.stage === 'parse') {
    if (task.done == null || task.done <= 0) return { text: '正在解析文档', bar: true, ratio: null }
    const pct = Math.min(100, Math.round(task.done))
    return { text: `解析 ${pct}%`, bar: true, ratio: pct }
  }
  if (task.stage === 'split') return { text: '正在切分文档', bar: true, ratio: null }
  if (task.stage === 'embed') {
    const ratio = task.total > 0 && task.done != null && task.done > 0
      ? Math.min(100, Math.round(task.done / task.total * 100))
      : null
    return {
      text: `写入 ${task.done ?? '—'} / ${task.total ?? '—'}`,
      bar: true,
      ratio
    }
  }
  return { text: '处理中', bar: true, ratio: null }
}

const POLL_MS = 1500
const polling = ref(false)
let timer
let parsingIds = new Set()
const pendingUploadIds = new Set()
let loadSequence = 0
let disposed = false

function notifyFinished() {
  const nowParsing = new Set(docs.value.filter((d) => d.status === 'parsing').map((d) => d.id))
  const fullFirstPage = !query.status && !query.keyword && docPage.current === 1
  for (const doc of docs.value) {
    if (parsingIds.has(doc.id) && !nowParsing.has(doc.id)) {
      if (doc.status === 'done') ElMessage.success(`《${doc.title}》入库完成，共 ${doc.chunkTotal ?? '—'} 片`)
      else if (doc.status === 'failed') ElMessage.error(`《${doc.title}》入库失败：${doc.failReason || '请查看失败原因'}`)
    }
    if (doc.status !== 'parsing') pendingUploadIds.delete(doc.id)
  }
  if (fullFirstPage) {
    for (const id of [...pendingUploadIds]) {
      if (!nowParsing.has(id)) pendingUploadIds.delete(id)
    }
  }
  parsingIds = nowParsing
}

// 下一次轮询从本次响应后起算。离开页签或手动筛选后，旧请求不再启动定时器。
async function loadDocs(page = docPage.current, silent = false) {
  if (disposed) return
  const seq = ++loadSequence
  clearTimeout(timer)
  polling.value = silent
  await requestDocs(page)
  if (disposed || seq !== loadSequence) return
  polling.value = false
  if (parsingIds.size || pendingUploadIds.size) timer = setTimeout(() => loadDocs(docPage.current, true), POLL_MS)
}
function onVisibilityChange() {
  if (document.visibilityState === 'visible' && (parsingIds.size || pendingUploadIds.size) && !docLoading.value) {
    loadDocs(docPage.current, true)
  }
}
function searchDocs() {
  docs.value = []
  parsingIds.clear()
  docPage.current = 1
  query.deptId = filters.deptId || ''
  query.status = filters.status || ''
  query.keyword = filters.keyword.trim()
  if ((route.query.deptId || '') !== query.deptId) {
    router.replace({ path: '/admin/kb', query: { ...route.query, deptId: query.deptId || undefined } })
  }
  loadDocs(1)
}
function resetDocQuery() {
  Object.assign(filters, { deptId: '', status: '', keyword: '' })
  searchDocs()
}
function showUploaded(payload) {
  const deptId = typeof payload === 'string' ? payload : payload?.deptId
  const docId = typeof payload === 'object' ? payload?.docId : ''
  if (docId) pendingUploadIds.add(docId)
  // 清掉会遮住新文档的旧状态和标题条件，已有科室筛选跟随本次上传。
  Object.assign(filters, { deptId: query.deptId ? deptId : '', status: '', keyword: '' })
  searchDocs()
}
function syncDept() {
  const deptId = String(route.query.deptId || '')
  if (deptId === query.deptId) return false
  Object.assign(query, { deptId, status: '', keyword: '' })
  Object.assign(filters, query)
  docs.value = []
  parsingIds.clear()
  docPage.current = 1
  return true
}
watch(() => route.query.deptId, () => {
  if (route.name === 'kb' && syncDept()) loadDocs()
})
function refresh() {
  return Promise.all([loadDepts(), loadDocs()])
}

async function onReprocess(row) {
  if (busy.has(row.id)) return
  try {
    await ElMessageBox.confirm(
      '将清除原切片并重新解析，期间该文档暂不可检索。如需更换文件，请删除后重新上传。',
      '重新处理',
      { confirmButtonText: '重新处理', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  busy.add(row.id)
  try {
    await reprocessKbDoc(row.id)
    ElMessage.success('已提交重新处理')
  } catch (e) {
    ElMessage.error(errText(e))
  }
  // 先建任务再清理旧索引，清理失败的响应也会带来新的失败原因。
  await loadDocs()
  busy.delete(row.id)
}

async function onDelete(row) {
  if (busy.has(row.id)) return
  try {
    await ElMessageBox.confirm(
      `确认删除「${row.title}」？将一并清除原文件与切片数据，不可撤销。`,
      '删除文档',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  busy.add(row.id)
  let previous = false
  try {
    await deleteKbDoc(row.id)
    previous = docs.value.length === 1 && docs.value[0].id === row.id && docPage.current > 1
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error(errText(e))
  }
  // 即使清理失败，原先正在运行的任务也已终止。
  await loadDocs(previous ? docPage.current - 1 : docPage.current)
  busy.delete(row.id)
}

onMounted(() => {
  document.addEventListener('visibilitychange', onVisibilityChange)
  syncDept()
  refresh()
})
onBeforeUnmount(() => {
  disposed = true
  clearTimeout(timer)
  document.removeEventListener('visibilitychange', onVisibilityChange)
})
defineExpose({ refresh })
</script>

<style>
.kb-error {
  max-height: min(240px, 35vh);
  overflow-y: auto;
  overflow-wrap: anywhere;
  font: var(--a-text-size)/1.7 var(--sans);
}
.kb-progress { margin-top: 5px; height: 6px; border-radius: 3px; background: var(--line); overflow: hidden; }
.kb-progress__fill { height: 100%; background: var(--accent); border-radius: inherit; }
.kb-progress__fill[data-state="indeterminate"] {
  width: 38%;
  animation: kb-progress-indeterminate 1.25s ease-in-out infinite;
}
@keyframes kb-progress-indeterminate {
  0% { transform: translateX(-110%); }
  100% { transform: translateX(270%); }
}
@media (prefers-reduced-motion: reduce) {
  .kb-progress__fill[data-state="indeterminate"] {
    width: 45%;
    animation: none;
    opacity: .55;
  }
}
</style>
