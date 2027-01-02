<template>
  <ParameterPanel
    ref="panel"
    title="切分策略与父块参数"
    help="仅对后续上传或重新处理的文档生效。支持结构切、语义切、递归切（兜底）与大模型智能切四类策略；跨页表格合并与超长表按行重复表头始终保留。"
    :read="getKbParams"
    :write="saveKbParams"
    :group-by="groupKbParams"
  />
</template>

<script setup>
import { ref } from 'vue'
import { getKbParams, saveKbParams } from '../../api/admin'
import ParameterPanel from './ParameterPanel.vue'

const GROUP_DEFS = [
  {
    title: '策略开关',
    keys: ['chunk.structure.enabled', 'chunk.semantic.enabled', 'chunk.llm.enabled']
  },
  {
    title: '递归分块（兜底）',
    keys: ['chunk.target.length', 'chunk.max.length', 'chunk.recursive.overlap_chars']
  },
  {
    title: '语义分块',
    keys: [
      'chunk.semantic.min_chars',
      'chunk.semantic.max_chars',
      'chunk.semantic.similarity_threshold',
      'chunk.parent.semantic_min_chars',
      'chunk.parent.semantic_max_chars'
    ]
  },
  {
    title: '父块与智能切块',
    keys: ['kb.parent.max_length', 'chunk.parent.overlap_chars', 'chunk.model.min.length', 'chunk.llm.max_chars']
  }
]

function groupKbParams(items) {
  const byKey = new Map(items.map(p => [p.key, p]))
  const used = new Set()
  const groups = []
  for (const def of GROUP_DEFS) {
    const groupItems = def.keys.map(k => byKey.get(k)).filter(Boolean)
    if (groupItems.length) {
      groupItems.forEach(p => used.add(p.key))
      groups.push({ title: def.title, items: groupItems })
    }
  }
  const rest = items.filter(p => !used.has(p.key))
  if (rest.length) groups.push({ title: '其他参数', items: rest })
  return groups
}

const panel = ref(null)
defineExpose({ refresh: () => panel.value.refresh() })
</script>
