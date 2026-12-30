<template>
  <el-drawer v-model="visible" :title="title" size="720px" destroy-on-close>
    <div v-if="parentAvailable || hasTable" class="kb-modes">
      <AdminSegments
        v-if="parentAvailable"
        label="切片展示方式"
        :model-value="mode"
        :options="viewOptions"
        @update:model-value="switchMode"
      />
      <AdminSegments
        v-if="hasTable"
        label="本页表格展示方式"
        :model-value="tableMode"
        :options="tableOptions"
        @update:model-value="setTableMode"
      />
    </div>

    <div v-if="loading" class="a-empty">正在读取切片…</div>
    <div v-else-if="error" class="a-empty">
      <p>{{ error }}</p>
      <button type="button" class="a-btn a-btn--ghost" @click="loadPage()">重新加载</button>
    </div>
    <div v-else-if="!entries.length" class="a-empty">这份文档还没有切片</div>
    <div v-else class="kb-entries">
      <KbChunkCard
        v-for="entry in entries"
        :key="entry.key"
        :entry="entry"
        :mode="overrides[entry.key] || tableMode"
        @update:mode="overrides[entry.key] = $event"
      >
        <CollapsibleRoot v-if="entry.children.length" v-model:open="expanded[entry.key]">
          <CollapsibleTrigger class="a-text-link">
            <AdminIcon :icon="expanded[entry.key] ? ChevronUp : ChevronDown" :size="17" />
            {{ expanded[entry.key] ? '收起' : '查看' }}下属子块（{{ entry.children.length }}）
          </CollapsibleTrigger>
          <CollapsibleContent>
            <div class="kb-entries kb-entries--nested">
              <KbChunkCard
                v-for="sub in entry.children"
                :key="sub.key"
                :entry="sub"
                nested
                :mode="overrides[sub.key] || tableMode"
                @update:mode="overrides[sub.key] = $event"
              />
            </div>
          </CollapsibleContent>
        </CollapsibleRoot>
      </KbChunkCard>
    </div>
    <Pager v-if="page.total > 0" :page="page" @go="loadPage" />
  </el-drawer>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { CollapsibleContent, CollapsibleRoot, CollapsibleTrigger } from '@animate-ui/vue/primitives/reka-ui/collapsible'
import { ChevronDown, ChevronUp } from 'lucide'
import { getKbChunks, getKbParentBlocks } from '../../api/admin'
import { parseChunkBlocks } from '../../utils/markdownTable'
import { useLatestRequest } from './adminView'
import AdminSegments from './AdminSegments.vue'
import AdminIcon from './AdminIcon'
import Pager from './Pager.vue'
import KbChunkCard from './KbChunkCard.vue'

const viewOptions = [{ key: 'parent', label: '按父块分组' }, { key: 'flat', label: '平铺子块' }]
const tableOptions = [{ key: 'table', label: '表格' }, { key: 'raw', label: '原文' }]
const visible = ref(false)
const title = ref('')
const docId = ref('')
const parentAvailable = ref(false)
const mode = ref('parent')
const tableMode = ref('table')
const overrides = ref({})
const expanded = ref({})
const pages = reactive({
  parent: { current: 1, size: 10, total: 0 },
  flat: { current: 1, size: 10, total: 0 }
})
const page = computed(() => pages[mode.value])
const entries = ref([])
const hasTable = computed(() => entries.value.some(entry =>
  entry.hasTable || (expanded.value[entry.key] && entry.children.some(sub => sub.hasTable))
))

function renderEntry(chunk, parent = false) {
  const blocks = chunk.chunkType === 'title' ? [] : parseChunkBlocks(chunk.content)
  return {
    key: (parent ? 'parent:' : 'chunk:') + chunk.id,
    parent, chunk, blocks,
    hasTable: blocks.some(b => b.type === 'table'),
    children: parent ? (chunk.children || []).map(sub => renderEntry(sub)) : []
  }
}

// 父块和平铺共用请求序号，快速切换文档或展示方式也只接纳当前响应。
const { loading, error, load } = useLatestRequest(
  async (current, parent) => {
    const request = parent ? getKbParentBlocks : getKbChunks
    const data = await request(docId.value, current, page.value.size)
    return { ...data, current, parent }
  },
  data => {
    if (data.parent) parentAvailable.value = data.total > 0
    entries.value = (data.records || []).map(item => renderEntry(item, data.parent))
    page.value.current = data.current
    page.value.total = data.total
  }
)
async function loadPage(current = page.value.current) {
  overrides.value = {}
  expanded.value = {}
  const data = await load(current, mode.value === 'parent')
  // 历史文档没有父块，不把接口错误当成空列表。
  if (data?.parent && !data.total && visible.value) switchMode('flat')
}
function setTableMode(next) {
  overrides.value = {}
  tableMode.value = next
}
function switchMode(next) {
  mode.value = next
  entries.value = []
  loadPage()
}
function open(row) {
  docId.value = row.id
  title.value = row.title + ' · 切片'
  parentAvailable.value = false
  tableMode.value = 'table'
  for (const p of Object.values(pages)) {
    p.current = 1
    p.total = 0
  }
  visible.value = true
  switchMode('parent')
}
defineExpose({ open })
</script>

<style scoped>
.kb-modes { display: flex; gap: 16px; flex-wrap: wrap; margin-bottom: 18px; }
.kb-entries { display: grid; grid-template-columns: minmax(0, 1fr); gap: 18px; }
.kb-entries--nested { padding: 12px 0 0 18px; gap: 10px; }
</style>
