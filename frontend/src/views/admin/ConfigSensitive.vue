<template>
  <section class="a-panel">
    <div class="a-panel__head">
      <div class="a-panel__ops">
        <div class="a-panel__title">违规统计与自动处置阈值</div>
        <span class="a-panel__hint">保存后即时生效，禁言阈值须大于警告阈值</span>
      </div>
      <span v-if="dirtyCount > 0" class="a-tag a-tag--warn">{{ dirtyCount }} 项未保存</span>
    </div>

    <div v-if="loading" class="a-empty">加载中…</div>
    <div v-else-if="loadError" class="a-empty">{{ loadError }}</div>
    <template v-else>
      <div class="a-form-grid">
        <div
          v-for="p in params"
          :key="p.key"
          class="a-field cfg-field"
          :class="{ 'cfg-field--dirty': isDirty(p) }"
        >
          <div class="cfg-field__head">
            <div class="a-field__label-row" style="margin-bottom: 0">
              <label class="a-field__label">{{ p.label }}</label>
              <el-tooltip v-if="paramTip(p)" :content="paramTip(p)" placement="top">
                <el-icon class="a-help"><QuestionFilled /></el-icon>
              </el-tooltip>
            </div>
            <span v-if="isDirty(p)" class="cfg-field__dot" title="已修改，待保存" />
          </div>
          <input v-model="p.value" class="a-field__input" type="number" step="1" />
          <div v-if="paramConstraint(p)" class="a-field__hint">{{ paramConstraint(p) }}</div>
        </div>
      </div>

      <div class="cfg-actions">
        <button
          type="button"
          class="a-btn"
          :disabled="saving || dirtyCount === 0"
          @click="saveConfig"
        >
          {{ saving ? '保存中…' : dirtyCount > 0 ? `保存风控配置（${dirtyCount}）` : '已同步最新配置' }}
        </button>
        <button
          v-if="dirtyCount > 0"
          type="button"
          class="a-btn a-btn--ghost"
          :disabled="saving"
          @click="revertConfig"
        >
          放弃修改
        </button>
        <span class="a-panel__hint">保存后即时生效（禁言阈值须大于警告阈值）</span>
      </div>
    </template>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { QuestionFilled } from '@element-plus/icons-vue'
import { getSensitiveRules, saveSensitiveRules } from '../../api/admin'
import { paramTip, paramConstraint } from '../../utils/adminParamHelp'

const params = ref([])
const snapshot = ref({})
const loading = ref(true)
const loadError = ref('')
const saving = ref(false)

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

function syncSnapshot(list) {
  const map = {}
  for (const p of list || []) {
    map[p.key] = String(p.value ?? '')
  }
  snapshot.value = map
}

function isDirty(p) {
  if (!(p.key in snapshot.value)) return false
  return String(p.value ?? '') !== snapshot.value[p.key]
}

const dirtyCount = computed(() => params.value.filter(isDirty).length)

async function loadConfig() {
  loading.value = true
  loadError.value = ''
  try {
    params.value = (await getSensitiveRules()) || []
    syncSnapshot(params.value)
  } catch (e) {
    loadError.value = errText(e)
  } finally {
    loading.value = false
  }
}

async function saveConfig() {
  saving.value = true
  try {
    await saveSensitiveRules(params.value.map((p) => ({ key: p.key, value: String(p.value) })))
    ElMessage.success('风控配置已保存')
    params.value = (await getSensitiveRules()) || []
    syncSnapshot(params.value)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    saving.value = false
  }
}

function revertConfig() {
  for (const p of params.value) {
    if (p.key in snapshot.value) {
      p.value = snapshot.value[p.key]
    }
  }
  ElMessage.info('已还原风控配置修改')
}

onMounted(loadConfig)
</script>

<style scoped>
.cfg-field {
  margin-bottom: 4px;
  padding: 8px 10px;
  border-radius: var(--r-md);
  border: 1px solid transparent;
  transition: border-color .15s, background .15s;
}

.cfg-field--dirty {
  background: var(--wash-accent);
  border-color: rgba(14, 116, 144, .25);
}

.cfg-field__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 5px;
}

.cfg-field__dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: var(--warn);
  flex-shrink: 0;
}

.cfg-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
</style>
