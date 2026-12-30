<template>
  <ParameterPanel
    ref="panel"
    title="切分与父块参数"
    help="仅对后续上传或重新处理的文档生效。目标切片长度不能超过单切片上限，单切片上限不能超过模型切分触发长度。"
    :read="getKbParams"
    :write="saveKbParams"
  />
</template>

<script setup>
import { ref } from 'vue'
import { getKbParams, saveKbParams } from '../../api/admin'
import ParameterPanel from './ParameterPanel.vue'

const panel = ref(null)
defineExpose({ refresh: () => panel.value.refresh() })
</script>
