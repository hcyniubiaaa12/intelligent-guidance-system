<template>
  <section class="a-panel parameters">
    <div class="a-panel__head">
      <h2 class="a-panel__title">{{ title }}</h2>
      <el-popover v-if="help" trigger="click" :width="340" :content="help" placement="bottom-end">
        <template #reference>
          <button type="button" class="a-icon-btn" aria-label="查看生效规则" title="查看生效规则">
            <AdminIcon :icon="CircleHelp" :size="20" />
          </button>
        </template>
      </el-popover>
    </div>

    <div v-if="loading" class="a-empty">正在读取配置…</div>
    <div v-else-if="error || !params.length" class="a-empty">
      <p>{{ error || '暂无可用配置' }}</p>
      <Button type="button" class="a-btn a-btn--ghost" @click="load">重新加载</Button>
    </div>
    <template v-else>
      <section v-for="group in groups" :key="group.title" class="parameters__group">
        <h3 v-if="group.title">{{ group.title }}</h3>
        <div class="parameters__fields">
          <div
            v-for="param in group.items"
            :key="param.key"
            class="param"
            :class="{ 'param--changed': isDirty(param) }"
          >
            <div class="param__head">
              <label :for="'param-' + param.key">{{ param.label }}</label>
              <el-popover v-if="paramTip(param) || paramConstraint(param)" trigger="click" placement="top" :width="310">
                <template #reference>
                  <button type="button" class="param__help" :aria-label="param.label + '的说明'">
                    <AdminIcon :icon="CircleHelp" :size="17" />
                  </button>
                </template>
                <p>{{ paramTip(param) }}</p>
                <p v-if="paramConstraint(param)" class="param__constraint">{{ paramConstraint(param) }}</p>
              </el-popover>
            </div>
            <AdminSwitch
              v-if="param.type === 'bool'"
              :label="param.label"
              :disabled="saving"
              :model-value="String(param.value).toLowerCase() === 'true'"
              @update:model-value="param.value = String($event)"
            />
            <el-input
              v-else
              :id="'param-' + param.key"
              v-model="param.value"
              type="number"
              :step="param.type === 'decimal' ? '0.01' : '1'"
              :disabled="saving"
              :aria-label="param.label"
            />
          </div>
        </div>
      </section>

      <footer class="a-actions parameters__footer">
        <Button class="a-btn" type="button" :disabled="saving || !dirty" @click="submit">
          <AdminIcon :icon="Save" :size="17" />
          {{ saving ? '保存中…' : dirty ? '保存配置（' + dirty + '）' : '保存配置' }}
        </Button>
        <Button v-if="dirty" class="a-btn a-btn--ghost" type="button" :disabled="saving" @click="revert">
          <AdminIcon :icon="RotateCcw" :size="16" />放弃修改
        </Button>
      </footer>
    </template>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from '../../plugins/adminElements'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { CircleHelp, RotateCcw, Save } from 'lucide'
import { paramTip, paramConstraint } from '../../utils/adminParamHelp'
import { errText, useLatestRequest } from './adminView'
import AdminIcon from './AdminIcon'
import AdminSwitch from './AdminSwitch.vue'

const props = defineProps({
  title: { type: String, required: true },
  help: String,
  read: { type: Function, required: true },
  write: { type: Function, required: true },
  groupBy: Function
})

const params = ref([])
const snapshot = ref(new Map())
const saving = ref(false)
const groups = computed(() => props.groupBy ? props.groupBy(params.value) : [{ title: '', items: params.value }])
const isDirty = param => String(param.value ?? '') !== snapshot.value.get(param.key)
const dirty = computed(() => params.value.filter(isDirty).length)

function takeSnapshot() {
  snapshot.value = new Map(params.value.map(p => [p.key, String(p.value ?? '')]))
}
const { loading, error, load } = useLatestRequest(() => props.read(), data => {
  params.value = data || []
  takeSnapshot()
})

function revert() {
  for (const param of params.value) param.value = snapshot.value.get(param.key)
  ElMessage.info('已放弃修改')
}

async function submit() {
  if (saving.value || !dirty.value) return
  if (params.value.some(p => p.value == null || String(p.value).trim() === '')) {
    ElMessage.warning('请填完所有配置项')
    return
  }
  saving.value = true
  try {
    await props.write(params.value.map(p => ({ key: p.key, value: String(p.value) })))
    takeSnapshot()
    ElMessage.success('配置已保存')
    await load()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    saving.value = false
  }
}

async function allowDiscard() {
  if (saving.value) {
    ElMessage.info('正在保存配置，请稍候')
    return false
  }
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(`还有 ${dirty.value} 项配置未保存，继续将丢失这些修改。`, '放弃未保存的修改？', {
      confirmButtonText: '放弃修改', cancelButtonText: '继续编辑', type: 'warning'
    })
    return true
  } catch {
    return false
  }
}

async function refresh() {
  if (!(await allowDiscard())) return false
  await load()
  return true
}

// 只拦截管理端内部跳转，退出登录或身份过期时必须正常离开。
onBeforeRouteLeave(to => to.meta.requiresAdmin ? allowDiscard() : true)
onMounted(load)
defineExpose({ refresh })
</script>

<style scoped>
.parameters { display: flex; flex-direction: column; }
.parameters .a-panel__title { display: flex; align-items: center; gap: 10px; }
.parameters .a-panel__title::before {
  content: '';
  background: var(--accent);
  height: 20px;
  width: 4px;
  border-radius: 2px;
}
.parameters__group { margin-bottom: 24px; }
.parameters__group h3 {
  padding: 8px 12px;
  margin-bottom: 16px;
  background: var(--wash-accent);
  border-radius: var(--r-sm);
  font-size: var(--a-text-size);
  font-weight: 600;
}
.parameters__fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 20px 28px; }
.param__head { display: flex; align-items: center; gap: 6px; margin-bottom: 7px; }
.param__head label { font-size: var(--a-text-size); color: var(--ink); }
.param__help {
  display: inline-grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border: 0;
  background: none;
  color: var(--ink-3);
  cursor: pointer;
}
.param__help:hover, .param--changed label { color: var(--blue); }
.param__constraint { margin-top: 8px; font-weight: 600; color: var(--ink); }
.param :deep(.el-input__wrapper) { min-height: 38px; }
.param :deep(.el-input__inner) { color: var(--ink); font-size: var(--a-text-size); }
.param--changed :deep(.el-input__wrapper) { background: var(--wash-accent); box-shadow: inset 0 0 0 1px var(--accent); }
.parameters__footer { border-top: 1px solid var(--line); margin-top: auto; padding-top: 18px; }
</style>
