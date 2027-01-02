<template>
  <el-drawer v-model="visible" :title="title" size="min(980px, 94vw)" destroy-on-close>
    <div v-if="stats" class="kb-stats">
      <div class="kb-stat"><span>父块</span><strong>{{ stats.parentCount }}</strong></div>
      <div class="kb-stat"><span>子块</span><strong>{{ stats.chunkCount }}</strong></div>
      <div class="kb-stat"><span>标题</span><strong>{{ stats.titleCount }}</strong></div>
      <div class="kb-stat"><span>表格</span><strong>{{ stats.tableCount }}</strong></div>
      <div class="kb-stat"><span>图片/图表</span><strong>{{ stats.mediaCount }}</strong></div>
      <div class="kb-stat"><span>总字符</span><strong>{{ stats.totalChars }}</strong></div>
      <div class="kb-stat"><span>估算 Token</span><strong>{{ stats.totalTokens }}</strong></div>
    </div>

    <div class="kb-toolbar">
      <AdminSegments
        v-if="parentAvailable"
        label="切片展示方式"
        :model-value="mode"
        :options="viewOptions"
        @update:model-value="switchMode"
      />
      <div v-if="parentAvailable && mode === 'parent' && entries.length" class="kb-toolbar__actions">
        <button type="button" class="a-btn a-btn--ghost" @click="setAllExpanded(true)">展开全部</button>
        <button type="button" class="a-btn a-btn--ghost" @click="setAllExpanded(false)">折叠全部</button>
      </div>
    </div>

    <div v-if="loading" class="a-empty">正在读取切片…</div>
    <div v-else-if="error" class="a-empty">
      <p>{{ error }}</p>
      <button type="button" class="a-btn a-btn--ghost" @click="loadPage()">重新加载</button>
    </div>
    <div v-else-if="!entries.length" class="a-empty">这份文档还没有切片</div>

    <!-- 按父块分组（对齐参考项目：P# 头部条 + 紧凑子块表 + 可展开父块上下文） -->
    <div v-else-if="mode === 'parent'" class="kb-groups">
      <article v-for="entry in entries" :key="entry.key" class="kb-group">
        <header class="kb-group__head">
          <div class="kb-group__title">
            <span class="kb-pbadge">P#{{ entry.chunk.seq }}</span>
            <strong>{{ entry.chunk.title || '未归属章节' }}</strong>
            <span class="kb-group__meta">
              {{ entry.children.length }} 个子块
              <template v-if="entry.chunk.startSeq != null"> · C#{{ entry.chunk.startSeq }}–C#{{ entry.chunk.endSeq }}</template>
              · {{ entry.chunk.charCount ?? 0 }} 字 · {{ entry.chunk.tokenCount ?? 0 }} Token
            </span>
          </div>
          <div class="kb-group__actions">
            <button type="button" class="a-btn a-btn--ghost" @click="toggleContext(entry.key)">
              {{ contextOpen[entry.key] ? '收起上下文' : '父块上下文' }}
            </button>
            <button type="button" class="a-btn a-btn--ghost" @click="toggleGroup(entry.key)">
              {{ expanded[entry.key] ? '折叠子块' : '展开子块' }}
            </button>
          </div>
        </header>

        <div v-if="contextOpen[entry.key]" class="kb-group__context">
          <KbChunkContent
            :content="entry.chunk.content || ''"
            :blocks="entry.blocks"
            :has-table="entry.hasTable"
            :has-image="entry.hasImage"
          />
        </div>

        <div v-if="expanded[entry.key] && entry.children.length" class="kb-table-wrap">
          <table class="kb-table">
            <thead>
              <tr>
                <th class="col-seq">子块</th>
                <th class="col-type">类型</th>
                <th class="col-sec">节内位置</th>
                <th class="col-num">字符</th>
                <th class="col-num">Token</th>
                <th>内容预览</th>
                <th class="col-op">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="sub in entry.children" :key="sub.key">
                <td class="col-seq"><strong>C#{{ sub.chunk.seq }}</strong></td>
                <td class="col-type">
                  <span class="kb-type" :class="'kb-type--' + typeTone(sub.chunk.chunkType)">
                    {{ typeLabel(sub.chunk.chunkType) }}
                  </span>
                </td>
                <td class="col-sec">
                  {{ sub.chunk.noInSection ? `${sub.chunk.noInSection} / ${sub.chunk.sectionTotal}` : '—' }}
                </td>
                <td class="col-num">{{ sub.chunk.charCount ?? 0 }}</td>
                <td class="col-num">{{ sub.chunk.tokenCount ?? 0 }}</td>
                <td class="col-preview">
                  <div v-if="sub.hasImage" class="kb-preview-media">
                    <KbChunkContent
                      :content="sub.chunk.content || ''"
                      :blocks="sub.blocks"
                      :has-table="sub.hasTable"
                      :has-image="sub.hasImage"
                    />
                  </div>
                  <p v-else class="kb-clamp">{{ previewText(sub.chunk.content) }}</p>
                </td>
                <td class="col-op">
                  <button type="button" class="a-text-link" @click="openDetail(sub.chunk.id)">查看详情</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>
    </div>

    <!-- 平铺子块（含所属父块徽标 + 查看详情） -->
    <div v-else class="kb-table-wrap">
      <table class="kb-table">
        <thead>
          <tr>
            <th class="col-seq">子块</th>
            <th class="col-type">类型</th>
            <th class="col-sec">所属父块</th>
            <th class="col-num">字符</th>
            <th class="col-num">Token</th>
            <th>章节与内容预览</th>
            <th class="col-op">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="entry in entries" :key="entry.key">
            <td class="col-seq"><strong>C#{{ entry.chunk.seq }}</strong></td>
            <td class="col-type">
              <span class="kb-type" :class="'kb-type--' + typeTone(entry.chunk.chunkType)">
                {{ typeLabel(entry.chunk.chunkType) }}
              </span>
            </td>
            <td class="col-sec">
              <span v-if="entry.chunk.parentSeq != null" class="kb-pbadge kb-pbadge--sm">P#{{ entry.chunk.parentSeq }}</span>
              <span v-else>—</span>
            </td>
            <td class="col-num">{{ entry.chunk.charCount ?? 0 }}</td>
            <td class="col-num">{{ entry.chunk.tokenCount ?? 0 }}</td>
            <td class="col-preview">
              <strong v-if="entry.chunk.title" class="kb-flat-title">{{ entry.chunk.title }}</strong>
              <div v-if="entry.hasImage" class="kb-preview-media">
                <KbChunkContent
                  :content="entry.chunk.content || ''"
                  :blocks="entry.blocks"
                  :has-table="entry.hasTable"
                  :has-image="entry.hasImage"
                />
              </div>
              <p v-else class="kb-clamp">{{ previewText(entry.chunk.content) }}</p>
            </td>
            <td class="col-op">
              <button type="button" class="a-text-link" @click="openDetail(entry.chunk.id)">查看详情</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <Pager v-if="page.total > 0" :page="page" @go="loadPage" />
  </el-drawer>

  <KbChunkDetailDialog ref="detailDialogRef" />
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { getKbChunkStats, getKbChunks, getKbParentBlocks } from '../../api/admin'
import { parseChunkBlocks } from '../../utils/markdownTable'
import { useLatestRequest } from './adminView'
import AdminSegments from './AdminSegments.vue'
import Pager from './Pager.vue'
import KbChunkContent from './KbChunkContent.vue'
import KbChunkDetailDialog from './KbChunkDetailDialog.vue'

const TYPE_LABEL = {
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
const TYPE_TONE = {
  title: 'title',
  text: 'text',
  table: 'table',
  figure: 'media',
  image: 'media',
  formula: 'media',
  code: 'media'
}

const viewOptions = [{ key: 'parent', label: '按父块分组' }, { key: 'flat', label: '平铺子块' }]
const visible = ref(false)
const title = ref('')
const docId = ref('')
const parentAvailable = ref(false)
const mode = ref('parent')
const expanded = ref({})
const contextOpen = ref({})
const stats = ref(null)
const detailDialogRef = ref(null)
const pages = reactive({
  parent: { current: 1, size: 10, total: 0 },
  flat: { current: 1, size: 10, total: 0 }
})
const page = computed(() => pages[mode.value])
const entries = ref([])

function typeLabel(code) {
  return TYPE_LABEL[code] || '未识别'
}
function typeTone(code) {
  return TYPE_TONE[code] || 'other'
}
function previewText(raw) {
  const s = String(raw || '').replace(/!\[([^\]]*)\]\([^)]+\)/g, '[图片] $1').replace(/\s+/g, ' ').trim()
  return s || '（空）'
}

function renderEntry(chunk, parent = false) {
  const blocks = chunk.chunkType === 'title' ? [] : parseChunkBlocks(chunk.content)
  return {
    key: (parent ? 'parent:' : 'chunk:') + chunk.id,
    parent,
    chunk,
    blocks,
    hasTable: blocks.some(b => b.type === 'table'),
    hasImage: blocks.some(b => b.type === 'image'),
    children: parent ? (chunk.children || []).map(sub => renderEntry(sub)) : []
  }
}

const { loading, error, load } = useLatestRequest(
  async (current, parent) => {
    const request = parent ? getKbParentBlocks : getKbChunks
    const data = await request(docId.value, current, page.value.size)
    return { ...data, current, parent }
  },
  data => {
    if (data.parent) parentAvailable.value = data.total > 0
    const list = (data.records || []).map(item => renderEntry(item, data.parent))
    entries.value = list
    page.value.current = data.current
    page.value.total = data.total
    if (data.parent) {
      const next = {}
      for (const item of list) next[item.key] = true
      expanded.value = next
    }
  }
)

async function loadStats(targetDocId) {
  stats.value = null
  try {
    const res = await getKbChunkStats(targetDocId)
    if (docId.value === targetDocId) stats.value = res
  } catch {
    // 统计条属辅助信息，失败不阻塞主列表
  }
}

async function loadPage(current = page.value.current) {
  contextOpen.value = {}
  const data = await load(current, mode.value === 'parent')
  if (data?.parent && !data.total && visible.value) switchMode('flat')
}
function switchMode(next) {
  mode.value = next
  entries.value = []
  loadPage()
}
function toggleGroup(key) {
  expanded.value = { ...expanded.value, [key]: !expanded.value[key] }
}
function toggleContext(key) {
  contextOpen.value = { ...contextOpen.value, [key]: !contextOpen.value[key] }
}
function setAllExpanded(openState) {
  const next = {}
  for (const item of entries.value) next[item.key] = openState
  expanded.value = next
}
function openDetail(chunkId) {
  detailDialogRef.value?.open(docId.value, chunkId)
}
function open(row) {
  docId.value = row.id
  title.value = row.title + ' · 切片'
  parentAvailable.value = false
  expanded.value = {}
  contextOpen.value = {}
  for (const p of Object.values(pages)) {
    p.current = 1
    p.total = 0
  }
  visible.value = true
  loadStats(row.id)
  switchMode('parent')
}
defineExpose({ open })
</script>

<style scoped>
.kb-stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(92px, 1fr));
  gap: 8px;
  margin-bottom: 14px;
}
.kb-stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 12px;
  border-radius: 6px;
  border: 1px solid var(--line);
  background: var(--wash);
}
.kb-stat span { font-size: 12px; color: var(--ink-3); }
.kb-stat strong { font-size: 15px; color: var(--ink); font-variant-numeric: tabular-nums; }

.kb-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}
.kb-toolbar__actions { display: flex; gap: 8px; }

.kb-groups { display: flex; flex-direction: column; gap: 14px; }
.kb-group {
  border: 1px solid var(--line);
  border-radius: 8px;
  overflow: hidden;
  background: var(--card);
}
.kb-group__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 14px;
  background: #f5f3ff;
  border-bottom: 1px solid #e4ddfe;
}
.kb-group__title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
  color: var(--ink);
}
.kb-group__meta { font-size: 12px; color: var(--ink-3); font-variant-numeric: tabular-nums; }
.kb-group__actions { display: flex; gap: 6px; }
.kb-group__context {
  padding: 12px 14px;
  background: #faf9ff;
  border-bottom: 1px solid var(--line);
}

.kb-pbadge {
  display: inline-block;
  padding: 1px 7px;
  border-radius: 4px;
  background: #5b46d6;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}
.kb-pbadge--sm { padding: 0 6px; font-size: 11px; }

.kb-table-wrap { width: 100%; overflow-x: auto; border: 1px solid var(--line); border-radius: 6px; }
.kb-group .kb-table-wrap { border: 0; border-radius: 0; }
.kb-table { width: 100%; min-width: 680px; border-collapse: collapse; font-size: 13px; }
.kb-table th {
  padding: 8px 10px;
  text-align: left;
  font-weight: 600;
  color: var(--ink-3);
  background: var(--wash);
  border-bottom: 1px solid var(--line);
  white-space: nowrap;
}
.kb-table td {
  padding: 9px 10px;
  vertical-align: top;
  border-bottom: 1px solid var(--line);
  color: var(--ink-2);
}
.kb-table tbody tr:last-child td { border-bottom: 0; }
.kb-table tbody tr:hover td { background: var(--wash-accent); }

.col-seq { width: 72px; white-space: nowrap; font-variant-numeric: tabular-nums; }
.col-type { width: 68px; white-space: nowrap; }
.col-sec { width: 82px; white-space: nowrap; color: var(--ink-3); font-variant-numeric: tabular-nums; }
.col-num { width: 64px; white-space: nowrap; font-variant-numeric: tabular-nums; }
.col-op { width: 80px; white-space: nowrap; text-align: right; }
.col-preview { min-width: 240px; }

.kb-flat-title { display: block; margin-bottom: 4px; color: var(--ink); font-size: 13px; }
.kb-clamp {
  margin: 0;
  line-height: 1.55;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
}
.kb-preview-media { max-width: 340px; }

.kb-type {
  display: inline-block;
  padding: 1px 7px;
  border-radius: 4px;
  font-size: 12px;
  line-height: 18px;
  font-weight: 500;
  white-space: nowrap;
}
.kb-type--text { color: var(--blue); background: var(--wash-accent); }
.kb-type--title { color: var(--warn); background: var(--coral-soft); }
.kb-type--table { color: var(--moss); background: #e8f6f0; }
.kb-type--media { color: #0e7490; background: #ecfeff; }
.kb-type--other { color: var(--ink-3); background: var(--wash); }
</style>
