<template>
  <section class="a-panel">
    <div class="kb-toolbar">
      <el-select
        v-model="docQuery.deptId"
        clearable
        placeholder="全部科室"
        style="width: 168px"
        @change="searchDocs"
      >
        <el-option v-for="d in depts" :key="d.id" :label="d.name" :value="d.id" />
      </el-select>
      <el-select
        v-model="docQuery.status"
        clearable
        placeholder="全部状态"
        style="width: 130px"
        @change="searchDocs"
      >
        <el-option label="解析中" value="parsing" />
        <el-option label="已完成" value="done" />
        <el-option label="失败" value="failed" />
      </el-select>
      <el-input
        v-model="docQuery.keyword"
        placeholder="请输入文档标题"
        clearable
        style="width: 200px"
        @keyup.enter="searchDocs"
        @clear="searchDocs"
      />
      <button class="a-btn" @click="searchDocs">查询</button>
      <button class="a-btn a-btn--ghost" @click="resetDocQuery">重置</button>

      <div class="kb-toolbar__right">
        <span class="a-panel__hint">共 {{ docPage.total }} 份</span>
        <button type="button" class="a-btn a-btn--ghost kb-settings-btn" @click="goKbConfig">
          <el-icon><Setting /></el-icon>
          入库设置
        </button>
        <button type="button" class="a-btn" @click="openUpload">上传文档</button>
      </div>
    </div>

    <el-table v-loading="docLoading" :data="docs" empty-text="暂无文档">
      <el-table-column prop="title" label="文档标题" min-width="200" show-overflow-tooltip />
      <el-table-column prop="deptName" label="所属科室" width="120" />
      <el-table-column label="入库进度" min-width="230">
        <template #default="{ row }">
          <!-- 进度按阶段显示真实量：解析百分比来自外部服务，写入计数来自后端 -->
          <div
            v-if="progressOf(row).ratio !== null"
            class="a-progress"
            style="margin-bottom: 5px"
          >
            <div
              class="a-progress__fill"
              :class="progressOf(row).tone"
              :style="{ width: progressOf(row).ratio + '%' }"
            />
          </div>
          <span class="a-panel__hint" :class="{ 'kb-fail': row.status === 'failed' }">
            {{ progressOf(row).text }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="96">
        <template #default="{ row }">
          <el-tag :type="statusTag(row).type" :effect="statusTag(row).effect" size="small">
            {{ statusTag(row).label }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="上传时间" width="140">
        <template #default="{ row }">{{ fmtDateTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="210">
        <template #default="{ row }">
          <el-button link size="small" @click="openChunks(row)">查看切片</el-button>
          <el-button
            v-if="row.status === 'failed' && row.reprocessable"
            type="primary"
            link
            size="small"
            @click="onReprocess(row)"
          >
            重新处理
          </el-button>
          <el-button type="danger" link size="small" @click="onDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-model:current-page="docPage.current"
      :page-size="docPage.size"
      :page-sizes="PAGE_SIZES"
      :total="docPage.total"
      :layout="PAGE_LAYOUT"
      background
      @current-change="loadDocs"
      @size-change="onDocSize"
    />

    <!-- 上传弹窗 -->
    <el-dialog v-model="uploadVisible" title="上传文档" width="500px">
      <el-form label-width="80px">
        <el-form-item label="所属科室">
          <el-select v-model="uploadForm.deptId" placeholder="选择科室" style="width: 100%">
            <el-option
              v-for="d in depts"
              :key="d.id"
              :label="d.enabled ? d.name : `${d.name}（已停用）`"
              :value="d.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="文档标题">
          <el-input v-model="uploadForm.title" placeholder="留空则用文件名" />
        </el-form-item>
        <el-form-item label="文件">
          <el-upload
            ref="uploadRef"
            class="a-upload"
            drag
            :auto-upload="false"
            :limit="1"
            :show-file-list="false"
            :accept="ACCEPT"
            :on-change="onFileChange"
            :on-exceed="onFileExceed"
          >
            <template v-if="uploadFile">
              <div class="a-upload__file" :title="uploadFile.name">
                <el-icon class="a-upload__file-icon"><document /></el-icon>
                <span class="a-upload__file-name">{{ uploadFile.name }}</span>
                <span class="a-upload__file-size">{{ uploadFileSize }}</span>
                <el-icon class="a-upload__file-remove" title="移除，重新选择" @click.stop="removeUploadFile"><close /></el-icon>
              </div>
              <div class="a-upload__swap">点击或拖入新文件替换</div>
            </template>
            <template v-else>
              <el-icon class="el-icon--upload"><upload-filled /></el-icon>
              <div class="el-upload__text">把文件拖到这里，或<em>点击选择</em></div>
            </template>
            <template #tip>
              <div class="el-upload__tip">
                支持 pdf / docx / png / txt / md / html，单文件不超过 50MB，提交后后台解析。
              </div>
            </template>
          </el-upload>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="uploadVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="uploading"
          :disabled="!uploadFile || !uploadForm.deptId"
          @click="submitUpload"
        >
          开始入库
        </el-button>
      </template>
    </el-dialog>

    <!-- 切片抽屉 -->
    <el-drawer v-model="chunksVisible" size="680px">
      <template #header>
        <div class="kb-drawer-hd">
          <span class="kb-drawer-hd__title" :title="chunksTitle">{{ chunksTitle }}</span>
          <div v-if="hasParentBlocks" class="kb-chunk__mode" role="group" aria-label="切片展示方式">
            <button
              type="button"
              class="kb-chunk__mode-btn"
              :class="{ 'is-on': chunkViewMode === 'parent' }"
              @click="setChunkViewMode('parent')"
            >按父块分组</button>
            <button
              type="button"
              class="kb-chunk__mode-btn"
              :class="{ 'is-on': chunkViewMode === 'flat' }"
              @click="setChunkViewMode('flat')"
            >平铺子块</button>
          </div>
          <div v-if="hasAnyTableInView" class="kb-chunk__mode" role="group" aria-label="本页表格切片默认展示方式">
            <button
              type="button"
              class="kb-chunk__mode-btn"
              :class="{ 'is-on': chunkTableMode === 'table' }"
              @click="setChunkTableMode('table')"
            >表格</button>
            <button
              type="button"
              class="kb-chunk__mode-btn"
              :class="{ 'is-on': chunkTableMode === 'raw' }"
              @click="setChunkTableMode('raw')"
            >原文</button>
          </div>
        </div>
      </template>
      <div v-if="drawerLoading" class="a-empty">加载中…</div>
      <template v-else-if="chunkViewMode === 'parent' && hasParentBlocks">
        <div v-if="!parentEntries.length" class="a-empty">
          {{ parentPage.total ? '本页没有父块' : '这份文档还没有父块' }}
        </div>
        <div v-else class="kb-chunks">
          <KbChunkCard
            v-for="pEntry in parentEntries"
            :key="pEntry.parent.id"
            card-class="kb-parent"
            :seq-text="'#P' + pEntry.parent.seq"
            tag-text="父块"
            :show-title="true"
            :title="pEntry.parent.title"
            :meta-badges="['共 ' + (pEntry.parent.childCount ?? pEntry.children.length) + ' 个子块']"
            :char-count="(pEntry.parent.content || '').length"
            :content="pEntry.parent.content"
            :blocks="pEntry.blocks"
            :has-table="pEntry.hasTable"
            :mode="effectiveChunkMode('parent:' + pEntry.parent.id)"
            toggle-aria-label="切换本父块表格展示方式"
            @update:mode="setSingleChunkMode('parent:' + pEntry.parent.id, $event)"
          >
            <div v-if="pEntry.children.length" class="kb-parent__foot">
              <button
                type="button"
                class="kb-parent__toggle"
                @click="toggleParentChildren(pEntry.parent.id)"
              >
                {{ isParentExpanded(pEntry.parent.id) ? '收起' : '查看' }}下属子块（{{ pEntry.children.length }}）
              </button>
            </div>
            <div v-if="isParentExpanded(pEntry.parent.id) && pEntry.children.length" class="kb-parent__children">
              <KbChunkCard
                v-for="cEntry in pEntry.children"
                :key="cEntry.chunk.id"
                card-class="kb-chunk--child"
                :seq-text="'#' + cEntry.chunk.seq"
                :tag-text="chunkTypeText(cEntry.chunk.chunkType)"
                :tag-class="chunkTagClass(cEntry.chunk.chunkType)"
                :meta-badges="cEntry.chunk.noInSection
                  ? ['第 ' + cEntry.chunk.noInSection + ' 块 / 共 ' + cEntry.chunk.sectionTotal + ' 块']
                  : []"
                :char-count="(cEntry.chunk.content || '').length"
                :content="cEntry.chunk.content"
                :blocks="cEntry.blocks"
                :has-table="cEntry.hasTable"
                :mode="effectiveChunkMode(cEntry.chunk.id)"
                toggle-aria-label="切换本子块表格展示方式"
                @update:mode="setSingleChunkMode(cEntry.chunk.id, $event)"
              />
            </div>
          </KbChunkCard>
        </div>
        <el-pagination
          v-if="parentPage.total > 0"
          v-model:current-page="parentPage.current"
          :page-size="parentPage.size"
          :page-sizes="PAGE_SIZES"
          :total="parentPage.total"
          :layout="PAGE_LAYOUT"
          background
          style="margin-top: 12px"
          @current-change="loadParentBlocks"
          @size-change="onParentSize"
        />
      </template>
      <template v-else>
        <div v-if="!chunkEntries.length" class="a-empty">
          {{ chunkPage.total ? '本页没有切片' : '这份文档还没有切片' }}
        </div>
        <div v-else class="kb-chunks">
          <KbChunkCard
            v-for="entry in chunkEntries"
            :key="entry.chunk.id"
            :seq-text="'#' + entry.chunk.seq"
            :tag-text="chunkTypeText(entry.chunk.chunkType)"
            :tag-class="chunkTagClass(entry.chunk.chunkType)"
            :show-title="true"
            :title="entry.chunk.title"
            :meta-badges="flatChunkBadges(entry.chunk)"
            :char-count="isTitleChunk(entry.chunk) ? null : (entry.chunk.content || '').length"
            :show-body="!isTitleChunk(entry.chunk)"
            :content="entry.chunk.content"
            :blocks="entry.blocks"
            :has-table="entry.hasTable"
            :mode="effectiveChunkMode(entry.chunk.id)"
            toggle-aria-label="切换本片表格展示方式"
            @update:mode="setSingleChunkMode(entry.chunk.id, $event)"
          />
        </div>
        <el-pagination
          v-if="chunkPage.total > 0"
          v-model:current-page="chunkPage.current"
          :page-size="chunkPage.size"
          :page-sizes="PAGE_SIZES"
          :total="chunkPage.total"
          :layout="PAGE_LAYOUT"
          background
          style="margin-top: 12px"
          @current-change="loadChunks"
          @size-change="onChunkSize"
        />
      </template>
    </el-drawer>
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Close, Document, Setting, UploadFilled } from '@element-plus/icons-vue'
import { PAGE_LAYOUT, PAGE_SIZES, applySizeChange } from '../../utils/pager'
import { parseChunkBlocks } from '../../utils/markdownTable'
import KbChunkCard from './KbChunkCard.vue'
import {
  pageKbDocs, uploadKbDoc, getKbChunks, getKbParentBlocks, reprocessKbDoc, deleteKbDoc,
  listKbDepts, getKbParams
} from '../../api/admin'

const route = useRoute()
const router = useRouter()

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

function fmtDateTime(s) {
  return s ? String(s).replace('T', ' ').slice(0, 16) : ''
}

function goKbConfig() {
  router.push('/admin/config/kb')
}

// —— 科室选项（筛选下拉与上传表单使用）——
const depts = ref([])

async function loadDepts() {
  try {
    depts.value = await listKbDepts()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

// —— 术语提取开关口径（仅用于 split 阶段进度文案展示）——
const termExtractEnabled = ref(true)

async function loadTermExtractFlag() {
  try {
    const params = await getKbParams()
    const item = (params || []).find((p) => p.key === 'term.extract.enabled')
    if (item) termExtractEnabled.value = item.value !== 'false'
  } catch {
    // 读取失败时保留默认值，不阻断文档列表
  }
}

// —— 文档入库 ——
const docs = ref([])
const docLoading = ref(false)
const docQuery = reactive({ deptId: '', status: '', keyword: '' })
const docPage = reactive({ current: 1, size: 10, total: 0 })
const uploadVisible = ref(false)
const uploading = ref(false)
const uploadRef = ref(null)
const uploadFile = ref(null)
const uploadForm = reactive({ deptId: '', title: '' })
const ACCEPT = '.pdf,.docx,.png,.txt,.md,.html,.htm'
const MAX_BYTES = 50 * 1024 * 1024

let timer = null
let parsingIds = new Set()

function syncTimer() {
  const busy = docs.value.some((d) => d.status === 'parsing')
  if (busy && !timer) timer = setInterval(loadDocs, 3000)
  if (!busy && timer) {
    clearInterval(timer)
    timer = null
  }
}

function notifyFinished() {
  const nowParsing = new Set(docs.value.filter((d) => d.status === 'parsing').map((d) => d.id))
  for (const doc of docs.value) {
    if (parsingIds.has(doc.id) && !nowParsing.has(doc.id)) {
      if (doc.status === 'done') ElMessage.success(`《${doc.title}》入库完成，共 ${doc.chunkTotal} 片`)
      else if (doc.status === 'failed') ElMessage.error(`《${doc.title}》入库失败：${doc.failReason}`)
    }
  }
  parsingIds = nowParsing
}

async function loadDocs() {
  docLoading.value = true
  try {
    const data = await pageKbDocs({
      page: docPage.current,
      size: docPage.size,
      deptId: docQuery.deptId || undefined,
      status: docQuery.status || undefined,
      keyword: docQuery.keyword || undefined
    })
    docs.value = data.records || []
    docPage.total = data.total || 0
    notifyFinished()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    docLoading.value = false
    syncTimer()
  }
}

function searchDocs() {
  docPage.current = 1
  loadDocs()
}

function onDocSize(size) {
  applySizeChange(docPage, size, loadDocs)
}

function resetDocQuery() {
  docQuery.deptId = ''
  docQuery.status = ''
  docQuery.keyword = ''
  searchDocs()
}

function progressOf(row) {
  const task = row.task
  if (row.status === 'done') {
    return { text: `已完成 · ${row.chunkTotal || 0} 片`, ratio: 100, tone: 'a-progress__fill--ok' }
  }
  if (row.status === 'failed') {
    return { text: row.failReason || '入库失败', ratio: null, tone: 'a-progress__fill--warn' }
  }
  if (!task) {
    return { text: '排队中…', ratio: null }
  }
  if (task.stage === 'parse') {
    const pct = Math.max(0, Math.min(99, task.done || 0))
    return { text: `解析中 ${pct}%`, ratio: pct, tone: '' }
  }
  if (task.stage === 'split') {
    return {
      text: termExtractEnabled.value ? '正在切分与提取术语' : '正在切分文档',
      ratio: null
    }
  }
  if (task.stage === 'embed') {
    const total = task.total || 0
    const done = task.done || 0
    return {
      text: `写入 ${done} / ${total}`,
      ratio: total ? Math.round((done / total) * 100) : null,
      tone: ''
    }
  }
  return { text: '处理中…', ratio: null }
}

function statusTag(row) {
  if (row.status === 'done') return { label: '已完成', type: 'success', effect: 'plain' }
  if (row.status === 'failed') return { label: '失败', type: 'danger', effect: 'plain' }
  return { label: '解析中', type: 'primary', effect: 'plain' }
}

function openUpload() {
  uploadForm.deptId = docQuery.deptId || (depts.value.find((d) => d.enabled === 1) || {}).id || ''
  uploadForm.title = ''
  uploadFile.value = null
  uploadRef.value?.clearFiles()
  uploadVisible.value = true
}

function onFileChange(file) {
  uploadFile.value = file.raw || null
  if (file.size > MAX_BYTES) {
    ElMessage.warning(`文件大小 ${(file.size / 1024 / 1024).toFixed(1)}MB，超过 50MB 上限`)
  }
}

const uploadFileSize = computed(() => {
  const file = uploadFile.value
  if (!file) return ''
  const mb = file.size / 1024 / 1024
  return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.max(1, Math.round(file.size / 1024))} KB`
})

function removeUploadFile() {
  uploadFile.value = null
  uploadRef.value?.clearFiles()
}

function onFileExceed(files) {
  uploadRef.value.clearFiles()
  uploadRef.value.handleStart(files[0])
}

async function submitUpload() {
  if (!uploadForm.deptId) {
    ElMessage.warning('请选择所属科室')
    return
  }
  if (!uploadFile.value) {
    ElMessage.warning('请选择要上传的文件')
    return
  }
  uploading.value = true
  try {
    await uploadKbDoc(uploadFile.value, uploadForm.deptId, uploadForm.title)
    uploadVisible.value = false
    docPage.current = 1
    await loadDocs()
    ElMessage.success('已开始后台入库，请勿重复上传')
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    uploading.value = false
  }
}

async function onReprocess(row) {
  try {
    await ElMessageBox.confirm(
      '将清除原切片并重新解析，期间该文档暂不可检索。如需更换文件，请删除后重新上传。',
      '重新处理',
      { confirmButtonText: '重新处理', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await reprocessKbDoc(row.id)
    ElMessage.success('已提交重新处理')
    await loadDocs()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function onDelete(row) {
  try {
    await ElMessageBox.confirm(
      `确认删除「${row.title}」？将一并清除原文件与切片数据，不可撤销。`,
      '删除文档',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await deleteKbDoc(row.id)
    ElMessage.success('已删除')
    await loadDocs()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

// —— 查看切片 ——
const chunksVisible = ref(false)
const chunksLoading = ref(false)
const parentsLoading = ref(false)
const chunks = ref([])
const parentBlocks = ref([])
const hasParentBlocks = ref(false)
const chunkViewMode = ref('parent')
const expandedParentIds = ref({})
const chunksTitle = ref('切片')
const chunksDocId = ref('')
const chunkPage = reactive({ current: 1, size: 10, total: 0 })
const parentPage = reactive({ current: 1, size: 10, total: 0 })
const chunkTableMode = ref('table')
const chunkViewOverrides = ref({})

const drawerLoading = computed(() =>
  chunkViewMode.value === 'parent' && hasParentBlocks.value ? parentsLoading.value : chunksLoading.value
)

function clearChunkOverrides() {
  chunkViewOverrides.value = {}
}

function setChunkTableMode(mode) {
  chunkTableMode.value = mode
  clearChunkOverrides()
}

function effectiveChunkMode(id) {
  return chunkViewOverrides.value[id] || chunkTableMode.value
}

function setSingleChunkMode(id, mode) {
  chunkViewOverrides.value = { ...chunkViewOverrides.value, [id]: mode }
}

function isParentExpanded(id) {
  return Boolean(expandedParentIds.value[id])
}

function toggleParentChildren(id) {
  expandedParentIds.value = { ...expandedParentIds.value, [id]: !expandedParentIds.value[id] }
}

function toRenderEntry(chunk) {
  const blocks = isTitleChunk(chunk) ? [] : parseChunkBlocks(chunk.content)
  const hasTable = blocks.some((b) => b.type === 'table')
  return { chunk, blocks, hasTable }
}

const chunkEntries = computed(() => chunks.value.map(toRenderEntry))

const parentEntries = computed(() =>
  parentBlocks.value.map((parent) => {
    const blocks = parseChunkBlocks(parent.content)
    const hasTable = blocks.some((b) => b.type === 'table')
    const children = (parent.children || []).map(toRenderEntry)
    return { parent, blocks, hasTable, children }
  })
)

const hasAnyTableInView = computed(() => {
  if (chunkViewMode.value === 'parent' && hasParentBlocks.value) {
    return parentEntries.value.some(
      (p) => p.hasTable || (isParentExpanded(p.parent.id) && p.children.some((c) => c.hasTable))
    )
  }
  return chunkEntries.value.some((entry) => entry.hasTable)
})

const CHUNK_TYPE_TEXT = {
  title: '标题',
  text: '正文',
  table: '表格',
  figure: '图表',
  image: '图片',
  formula: '公式',
  code: '代码',
  header: '页眉',
  footer: '页脚',
  unknown: '未识别'
}
const ANOMALY_TYPES = new Set(['header', 'footer', 'unknown'])

function chunkTypeText(type) {
  return CHUNK_TYPE_TEXT[type] || CHUNK_TYPE_TEXT.unknown
}

function chunkTagClass(type) {
  if (!type || type === 'title') return ''
  if (type === 'table') return 'a-tag--ok'
  if (ANOMALY_TYPES.has(type)) return 'a-tag--warn'
  return 'a-tag--plain'
}

function flatChunkBadges(chunk) {
  const badges = []
  if (chunk.noInSection) {
    badges.push(`第 ${chunk.noInSection} 块 / 共 ${chunk.sectionTotal} 块`)
  }
  if (chunk.parentSeq) {
    badges.push(`父块 #P${chunk.parentSeq}`)
  }
  return badges
}

function isTitleChunk(c) {
  return (c.chunkType || '') === 'title'
}

async function loadChunks(pageNo = chunkPage.current) {
  chunksLoading.value = true
  clearChunkOverrides()
  try {
    const data = await getKbChunks(chunksDocId.value, pageNo, chunkPage.size)
    chunks.value = data.records || []
    chunkPage.total = data.total || 0
    chunkPage.current = pageNo
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    chunksLoading.value = false
  }
}

async function loadParentBlocks(pageNo = parentPage.current) {
  parentsLoading.value = true
  clearChunkOverrides()
  try {
    const data = await getKbParentBlocks(chunksDocId.value, pageNo, parentPage.size)
    parentBlocks.value = data.records || []
    parentPage.total = data.total || 0
    parentPage.current = pageNo
    return parentPage.total
  } catch (e) {
    ElMessage.error(errText(e))
    return 0
  } finally {
    parentsLoading.value = false
  }
}

function onChunkSize(size) {
  applySizeChange(chunkPage, size, () => loadChunks(1))
}

function onParentSize(size) {
  applySizeChange(parentPage, size, () => loadParentBlocks(1))
}

async function setChunkViewMode(mode) {
  chunkViewMode.value = mode
  if (mode === 'parent' && !parentBlocks.value.length) {
    await loadParentBlocks(1)
  } else if (mode === 'flat' && !chunks.value.length) {
    await loadChunks(1)
  }
}

async function openChunks(row) {
  chunksDocId.value = row.id
  chunksTitle.value = `${row.title} · 切片`
  chunks.value = []
  parentBlocks.value = []
  hasParentBlocks.value = false
  expandedParentIds.value = {}
  chunkPage.current = 1
  chunkPage.total = 0
  parentPage.current = 1
  parentPage.total = 0
  chunkViewMode.value = 'parent'
  chunkTableMode.value = 'table'
  clearChunkOverrides()
  chunksVisible.value = true
  const parentTotal = await loadParentBlocks(1)
  if (parentTotal > 0) {
    hasParentBlocks.value = true
    chunkViewMode.value = 'parent'
  } else {
    hasParentBlocks.value = false
    chunkViewMode.value = 'flat'
    await loadChunks(1)
  }
}

function resolveDeptId(raw) {
  if (!raw) return ''
  const hit = depts.value.find((d) => String(d.id) === String(raw))
  return hit ? hit.id : String(raw)
}

watch(
  () => route.query.deptId,
  (targetDeptId) => {
    docQuery.deptId = targetDeptId ? resolveDeptId(targetDeptId) : ''
    docPage.current = 1
    loadDocs()
  }
)

onMounted(async () => {
  await loadDepts()
  if (route.query.deptId) {
    docQuery.deptId = resolveDeptId(route.query.deptId)
  }
  await loadDocs()
  loadTermExtractFlag()
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.kb-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.kb-toolbar__right {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
}
.kb-settings-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.kb-fail {
  color: var(--err);
}
.a-upload { display: block; width: 100%; }
.a-upload :deep(.el-upload) {
  display: block;
  width: 100%;
}
.a-upload :deep(.el-upload-dragger) {
  box-sizing: border-box;
  width: 100%;
  padding: 28px 16px;
}
.a-upload__file {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  padding: 0 12px;
}
.a-upload__file-icon { flex: none; color: var(--el-color-primary); }
.a-upload__file-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  color: var(--el-text-color-primary);
}
.a-upload__file-size { flex: none; font-size: 11px; color: var(--el-text-color-secondary); }
.a-upload__file-remove {
  flex: none;
  cursor: pointer;
  color: var(--el-text-color-secondary);
}
.a-upload__file-remove:hover { color: var(--el-color-danger); }
.a-upload__swap { font-size: 11px; color: var(--el-text-color-secondary); margin-top: 8px; }
.kb-chunks {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.kb-drawer-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  min-width: 0;
  padding-right: 8px;
}
.kb-drawer-hd__title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
}
.kb-chunk__mode {
  display: inline-flex;
  align-items: center;
  padding: 2px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--wash);
  flex-shrink: 0;
}
.kb-chunk__mode-btn {
  height: 24px;
  padding: 0 10px;
  border: none;
  border-radius: 4px;
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  color: var(--ink-2);
  cursor: pointer;
  transition: background .18s ease, color .18s ease;
}
.kb-chunk__mode-btn:hover {
  color: var(--ink);
}
.kb-chunk__mode-btn.is-on {
  background: var(--card);
  color: var(--accent);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(15, 23, 42, .06);
}
.kb-parent__foot {
  margin-top: 8px;
  display: flex;
  align-items: center;
}
.kb-parent__toggle {
  padding: 0;
  border: none;
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  color: var(--accent);
  cursor: pointer;
}
.kb-parent__toggle:hover {
  text-decoration: underline;
}
.kb-parent__children {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
</style>
