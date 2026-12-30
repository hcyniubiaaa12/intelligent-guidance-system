<template>
  <SettingsLink to="/admin/config/sensitive" label="前往配置" />
  <AdminMenu
    v-if="items.length"
    class="a-icon-btn"
    aria-label="更多操作"
    title="更多操作"
    :items="[...items, rulesItem]"
    @select="select"
  >
    <AdminIcon :icon="Ellipsis" />
  </AdminMenu>
  <Button v-else class="a-icon-btn" type="button" aria-label="查看规则" title="查看规则" @click="rulesOpen = true">
    <AdminIcon :icon="ListChecks" />
  </Button>
  <el-dialog v-model="rulesOpen" width="400px" title="当前处置规则" align-center>
    <dl v-if="rules.length" class="risk-rules">
      <div v-for="rule in rules" :key="rule.key">
        <dt>{{ rule.label }}</dt><dd>{{ rule.value ?? '—' }}</dd>
      </div>
    </dl>
    <div v-else>{{ loading ? '正在加载规则…' : '暂时无法读取规则' }}</div>
  </el-dialog>
</template>

<script setup>
import { ref } from 'vue'
import { Ellipsis, ListChecks } from 'lucide'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import AdminIcon from './AdminIcon'
import AdminMenu from './AdminMenu.vue'
import SettingsLink from './SettingsLink.vue'

defineProps({
  rules: { type: Array, required: true },
  loading: Boolean,
  items: { type: Array, default: () => [] }
})
const emit = defineEmits(['select'])
const rulesOpen = ref(false)
const rulesItem = { key: 'rules', label: '查看规则', icon: ListChecks }
function select(key) {
  if (key === rulesItem.key) rulesOpen.value = true
  else emit('select', key)
}
</script>

<style scoped>
.risk-rules > div { display: flex; justify-content: space-between; align-items: center; gap: 16px; }
.risk-rules > div + div { margin-top: 14px; }
.risk-rules dd { font-weight: 600; color: var(--ink); }
</style>
