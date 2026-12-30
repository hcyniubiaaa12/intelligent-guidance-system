<template>
  <ParameterPanel
    ref="panel"
    title="违规统计与自动处置阈值"
    help="保存后立即生效。禁止词禁言阈值须大于警告阈值，观察词只触发警告。"
    :read="getSensitiveRules"
    :write="saveSensitiveRules"
  />
</template>

<script setup>
import { ref } from 'vue'
import { getSensitiveRules, saveSensitiveRules } from '../../api/admin'
import ParameterPanel from './ParameterPanel.vue'

const panel = ref(null)
defineExpose({ refresh: () => panel.value.refresh() })
</script>
