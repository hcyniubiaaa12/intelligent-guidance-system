<template>
  <el-popover trigger="click" placement="bottom-start" :width="350" title="当前处置规则">
    <template #reference>
      <button type="button" class="a-btn a-btn--ghost"><AdminIcon :icon="ListChecks" />查看规则</button>
    </template>
    <dl v-if="rules.length" class="risk-rules">
      <div v-for="rule in rules" :key="rule.key">
        <dt>{{ rule.label }}</dt><dd>{{ rule.value ?? '—' }}</dd>
      </div>
    </dl>
    <div v-else>{{ loading ? '正在加载规则…' : '暂时无法读取规则' }}</div>
  </el-popover>
  <router-link class="a-btn a-btn--ghost" to="/admin/config/sensitive"><AdminIcon :icon="Settings" />前往配置</router-link>
</template>

<script setup>
import { ListChecks, Settings } from 'lucide'
import AdminIcon from './AdminIcon'
defineProps({ rules: { type: Array, required: true }, loading: Boolean })
</script>

<style scoped>
.risk-rules > div { display: flex; justify-content: space-between; padding: 6px 0; }
.risk-rules dd { font-weight: 600; color: var(--ink); }
</style>
