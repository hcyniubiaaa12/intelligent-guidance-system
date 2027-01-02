<template>
  <article class="kb-chunk" :class="{ 'kb-chunk--nested': nested }">
    <header class="kb-chunk__head">
      <strong>{{ heading }}</strong>
      <span class="kb-chunk__type" :class="'kb-chunk__type--' + typeTone">{{ typeText }}</span>
      <span class="kb-chunk__meta">{{ charCount }} 字</span>
    </header>
    <KbChunkContent
      v-if="chunk.chunkType !== 'title'"
      :content="chunk.content || ''"
      :blocks="entry.blocks"
      :has-table="entry.hasTable"
      :has-image="entry.hasImage"
    />
    <slot />
  </article>
</template>

<script setup>
import { computed } from 'vue'
import KbChunkContent from './KbChunkContent.vue'

const props = defineProps({ entry: { type: Object, required: true }, nested: Boolean })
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
const CHUNK_TYPE_TONE = {
  title: 'title',
  text: 'text',
  table: 'table',
  figure: 'media',
  image: 'media',
  formula: 'media',
  code: 'media'
}
const chunk = computed(() => props.entry.chunk)
const typeText = computed(() => props.entry.parent ? '父块' : CHUNK_TYPE_TEXT[chunk.value.chunkType] || '未识别')
const typeTone = computed(() => props.entry.parent ? 'parent' : CHUNK_TYPE_TONE[chunk.value.chunkType] || 'other')
const charCount = computed(() => (chunk.value.content ?? chunk.value.title ?? '').length)
const heading = computed(() => {
  const seq = (props.entry.parent ? '#P' : '#') + chunk.value.seq
  if (props.nested) return seq
  return chunk.value.title ? seq + '　' + chunk.value.title : seq
})
</script>

<style scoped>
.kb-chunk {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 10px;
  border-bottom: 1px solid var(--line);
  padding-bottom: 16px;
}
.kb-chunk--nested { background: var(--wash); border: 0; border-radius: 6px; padding: 12px 16px; }
.kb-chunk__head { display: flex; align-items: center; gap: 8px; min-width: 0; }
.kb-chunk__head strong { color: var(--ink); font-size: var(--a-text-size); min-width: 0; overflow-wrap: anywhere; }
.kb-chunk__type {
  flex: none;
  padding: 1px 8px;
  border-radius: 4px;
  font-size: 13px;
  line-height: 20px;
  font-weight: 500;
  white-space: nowrap;
}
.kb-chunk__type--parent { color: #5b46d6; background: #f1effd; }
.kb-chunk__type--text { color: var(--blue); background: var(--wash-accent); }
.kb-chunk__type--title { color: var(--warn); background: var(--coral-soft); }
.kb-chunk__type--table { color: var(--moss); background: #e8f6f0; }
.kb-chunk__type--media { color: #0e7490; background: #ecfeff; }
.kb-chunk__type--other { color: var(--ink-3); background: var(--wash); }
.kb-chunk__meta {
  flex: none;
  margin-left: auto;
  color: var(--dis-text);
  font-size: 13px;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
</style>
