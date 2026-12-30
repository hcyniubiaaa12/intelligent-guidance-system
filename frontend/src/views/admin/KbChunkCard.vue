<template>
  <article class="kb-chunk" :class="{ 'kb-chunk--nested': nested }">
    <header class="kb-chunk__head">
      <strong>{{ heading }}</strong>
      <el-popover placement="top" trigger="click" :width="260">
        <template #reference>
          <button type="button" class="a-icon-btn" aria-label="切片详情"><AdminIcon :icon="Info" :size="17" /></button>
        </template>
        <div>类型　{{ typeText }}</div>
        <div v-if="chunk.chunkType !== 'title'">字数　{{ chunk.content?.length ?? '—' }}</div>
        <div v-if="entry.parent">子块　{{ chunk.childCount ?? entry.children.length }} 个</div>
        <div v-if="chunk.noInSection != null">本节第 {{ chunk.noInSection }} 块，共 {{ chunk.sectionTotal }} 块</div>
        <div v-if="chunk.parentSeq != null">所属父块　#P{{ chunk.parentSeq }}</div>
      </el-popover>
      <button
        v-if="entry.hasTable"
        type="button"
        class="a-text-link"
        @click="$emit('update:mode', mode === 'table' ? 'raw' : 'table')"
      >{{ mode === 'table' ? '查看原文' : '查看表格' }}</button>
    </header>
    <KbChunkContent
      v-if="chunk.chunkType !== 'title'"
      :content="chunk.content || ''"
      :blocks="entry.blocks"
      :has-table="entry.hasTable"
      :mode="mode"
    />
    <slot />
  </article>
</template>

<script setup>
import { computed } from 'vue'
import { Info } from 'lucide'
import AdminIcon from './AdminIcon'
import KbChunkContent from './KbChunkContent.vue'

const props = defineProps({ entry: { type: Object, required: true }, mode: String, nested: Boolean })
defineEmits(['update:mode'])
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
const chunk = computed(() => props.entry.chunk)
const typeText = computed(() => props.entry.parent ? '父块' : CHUNK_TYPE_TEXT[chunk.value.chunkType] || '未识别')
const heading = computed(() => {
  const seq = (props.entry.parent ? '#P' : '#') + chunk.value.seq
  const title = props.nested ? typeText.value : chunk.value.title || typeText.value
  return seq + '　' + title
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
.kb-chunk__head { display: flex; align-items: center; gap: 4px; }
.kb-chunk__head strong { color: var(--ink); font-size: var(--a-text-size); }
.kb-chunk__head .a-text-link { margin-left: auto; }
.kb-chunk__head .a-icon-btn { width: 28px; height: 28px; color: var(--ink-3); }
</style>
