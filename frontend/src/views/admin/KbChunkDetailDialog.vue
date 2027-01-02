<template>
  <el-dialog
    v-model="visible"
    :title="dialogTitle"
    width="min(880px, 94vw)"
    destroy-on-close
    class="kb-detail-dialog"
  >
    <div v-if="loading" class="a-empty">正在读取切块详情…</div>
    <div v-else-if="error" class="a-empty">
      <p>{{ error }}</p>
      <button type="button" class="a-btn a-btn--ghost" @click="reload">重新加载</button>
    </div>
    <div v-else-if="!detail?.chunk" class="a-empty">未找到该切块</div>
    <div v-else class="kd-stack">
      <div class="kd-summary">
        <span class="kd-chip">当前子块 <strong>C#{{ detail.chunk.seq }}</strong></span>
        <span v-if="detail.parentBlock" class="kd-chip kd-chip--parent">
          所属父块 <strong>P#{{ detail.parentBlock.seq }}</strong>
        </span>
        <span v-if="detail.siblingChunks?.length" class="kd-chip">
          同父子块 <strong>{{ detail.siblingChunks.length }}</strong>
        </span>
        <span v-if="detail.chunk.noInSection" class="kd-chip">
          本节位置 <strong>{{ detail.chunk.noInSection }} / {{ detail.chunk.sectionTotal }}</strong>
        </span>
        <span class="kd-chip">字符 <strong>{{ detail.chunk.charCount ?? 0 }}</strong></span>
        <span class="kd-chip">Token <strong>{{ detail.chunk.tokenCount ?? 0 }}</strong></span>
      </div>

      <section class="kd-card kd-card--child">
        <header class="kd-card__head">
          <div class="kd-card__title">
            <span class="kd-pill kd-pill--child">当前子块</span>
            <strong>C#{{ detail.chunk.seq }}</strong>
            <span class="kb-type" :class="'kb-type--' + typeTone(detail.chunk.chunkType)">
              {{ typeLabel(detail.chunk.chunkType) }}
            </span>
          </div>
          <span class="kd-card__meta">
            {{ detail.chunk.title || '未归属章节' }}
          </span>
        </header>

        <KbChunkContent
          v-if="detail.chunk.chunkType !== 'title'"
          :content="detail.chunk.content || ''"
          :blocks="currentBlocks"
          :has-table="currentBlocks.some(b => b.type === 'table')"
          :has-image="currentBlocks.some(b => b.type === 'image')"
        />
        <p v-else class="kd-title-only">{{ detail.chunk.content || detail.chunk.title }}</p>
      </section>

      <section v-if="detail.parentBlock" class="kd-card kd-card--parent">
        <header class="kd-card__head">
          <div class="kd-card__title">
            <span class="kd-pill kd-pill--parent">所属父块</span>
            <strong>P#{{ detail.parentBlock.seq }}</strong>
            <span v-if="detail.parentBlock.startSeq != null" class="kd-range">
              C#{{ detail.parentBlock.startSeq }} – C#{{ detail.parentBlock.endSeq }}
            </span>
          </div>
          <span class="kd-card__meta">
            {{ detail.parentBlock.title || '未归属章节' }} · {{ detail.parentBlock.charCount ?? 0 }} 字 · {{ detail.parentBlock.tokenCount ?? 0 }} Token
          </span>
        </header>
        <KbChunkContent
          :content="detail.parentBlock.content || ''"
          :blocks="parentBlocks"
          :has-table="parentBlocks.some(b => b.type === 'table')"
          :has-image="parentBlocks.some(b => b.type === 'image')"
        />
      </section>

      <section v-if="detail.siblingChunks?.length" class="kd-card kd-card--siblings">
        <header class="kd-card__head">
          <div class="kd-card__title">
            <strong>同父子块关系</strong>
          </div>
          <span class="kd-card__meta">点击任意节点切换查看</span>
        </header>

        <div class="kd-track">
          <template v-for="(item, idx) in detail.siblingChunks" :key="'node-' + item.id">
            <button
              type="button"
              class="kd-node"
              :class="{ 'is-active': item.id === detail.chunk.id }"
              @click="switchChunk(item.id)"
            >
              <strong>C#{{ item.seq }}</strong>
              <span>{{ typeLabel(item.chunkType) }}</span>
            </button>
            <span v-if="idx < detail.siblingChunks.length - 1" class="kd-link" aria-hidden="true"></span>
          </template>
        </div>

        <div class="kd-sib-grid">
          <button
            v-for="item in detail.siblingChunks"
            :key="'card-' + item.id"
            type="button"
            class="kd-sib-card"
            :class="{ 'is-active': item.id === detail.chunk.id }"
            @click="switchChunk(item.id)"
          >
            <div class="kd-sib-card__head">
              <strong>C#{{ item.seq }}</strong>
              <span>{{ item.id === detail.chunk.id ? '当前命中' : typeLabel(item.chunkType) }}</span>
            </div>
            <p class="kd-sib-card__text">{{ previewText(item.content) }}</p>
          </button>
        </div>
      </section>
    </div>
  </el-dialog>
</template>

<script setup>
import { computed, ref } from 'vue'
import { getKbChunkDetail } from '../../api/admin'
import { parseChunkBlocks } from '../../utils/markdownTable'
import KbChunkContent from './KbChunkContent.vue'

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

const visible = ref(false)
const loading = ref(false)
const error = ref('')
const docId = ref('')
const chunkId = ref('')
const detail = ref(null)
let reqSeq = 0

const dialogTitle = computed(() => {
  if (!detail.value?.chunk) return '切块详情'
  const c = `C#${detail.value.chunk.seq}`
  const p = detail.value.parentBlock ? ` · 所属父块 P#${detail.value.parentBlock.seq}` : ''
  return `切块详情（${c}${p}）`
})

const currentBlocks = computed(() =>
  detail.value?.chunk?.chunkType === 'title' ? [] : parseChunkBlocks(detail.value?.chunk?.content || '')
)
const parentBlocks = computed(() => parseChunkBlocks(detail.value?.parentBlock?.content || ''))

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

async function fetchDetail() {
  const token = ++reqSeq
  loading.value = true
  error.value = ''
  try {
    const res = await getKbChunkDetail(docId.value, chunkId.value)
    if (token === reqSeq) detail.value = res
  } catch (e) {
    if (token === reqSeq) error.value = e?.message || '读取切块详情失败'
  } finally {
    if (token === reqSeq) loading.value = false
  }
}

function reload() {
  fetchDetail()
}
function switchChunk(nextId) {
  if (!nextId || nextId === chunkId.value) return
  chunkId.value = nextId
  fetchDetail()
}
function open(targetDocId, targetChunkId) {
  docId.value = targetDocId
  chunkId.value = targetChunkId
  detail.value = null
  visible.value = true
  fetchDetail()
}

defineExpose({ open })
</script>

<style scoped>
.kd-stack { display: flex; flex-direction: column; gap: 16px; }
.kd-summary { display: flex; flex-wrap: wrap; gap: 8px; }
.kd-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 6px;
  background: var(--wash);
  border: 1px solid var(--line);
  font-size: 13px;
  color: var(--ink-3);
}
.kd-chip strong { color: var(--ink); font-variant-numeric: tabular-nums; }
.kd-chip--parent { background: #f3f0ff; border-color: #d8d0fb; }
.kd-chip--parent strong { color: #5b46d6; }

.kd-card {
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 14px 16px;
  background: var(--card);
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.kd-card--child { border-left: 4px solid var(--blue); background: var(--wash-accent); }
.kd-card--parent { border-left: 4px solid #6d5ce7; background: #faf9ff; }
.kd-card--siblings { background: var(--wash); }

.kd-card__head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; }
.kd-card__title { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; color: var(--ink); }
.kd-card__meta { font-size: 13px; color: var(--ink-3); }
.kd-range { font-size: 12px; color: #5b46d6; background: #ede9fe; padding: 1px 7px; border-radius: 4px; }

.kd-pill {
  padding: 2px 8px;
  border-radius: 4px;
  font-size: 12px;
  font-weight: 600;
  color: #fff;
}
.kd-pill--child { background: var(--blue); }
.kd-pill--parent { background: #5b46d6; }

.kd-title-only { margin: 0; font-size: 15px; font-weight: 600; color: var(--ink); }

.kd-track { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.kd-node {
  display: inline-flex;
  flex-direction: column;
  align-items: center;
  min-width: 64px;
  padding: 6px 10px;
  border-radius: 6px;
  border: 1px solid var(--line);
  background: var(--card);
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .15s, background .15s;
}
.kd-node strong { font-size: 13px; color: var(--ink); }
.kd-node span { font-size: 12px; color: var(--ink-3); }
.kd-node.is-active { border-color: var(--blue); background: var(--wash-accent); }
.kd-node.is-active strong { color: var(--blue); }
.kd-link { width: 14px; height: 2px; background: var(--line); border-radius: 2px; }

.kd-sib-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: 8px;
}
.kd-sib-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 6px;
  border: 1px solid var(--line);
  background: var(--card);
  text-align: left;
  cursor: pointer;
}
.kd-sib-card.is-active { border-color: var(--blue); background: var(--wash-accent); }
.kd-sib-card__head { display: flex; justify-content: space-between; align-items: center; font-size: 12px; color: var(--ink-3); }
.kd-sib-card__head strong { color: var(--ink); font-size: 13px; }
.kd-sib-card__text {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--ink-2);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.kb-type {
  padding: 1px 8px;
  border-radius: 4px;
  font-size: 12px;
  line-height: 20px;
  font-weight: 500;
  white-space: nowrap;
}
.kb-type--text { color: var(--blue); background: var(--wash-accent); }
.kb-type--title { color: var(--warn); background: var(--coral-soft); }
.kb-type--table { color: var(--moss); background: #e8f6f0; }
.kb-type--media { color: #0e7490; background: #ecfeff; }
.kb-type--other { color: var(--ink-3); background: var(--wash); }
</style>
