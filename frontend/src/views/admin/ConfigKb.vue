<template>
  <section class="a-panel">
    <div class="a-panel__head">
      <div class="a-panel__ops">
        <div class="a-panel__title">切分与父块参数</div>
        <span class="a-panel__hint">仅对后续上传或重新处理的文档生效</span>
      </div>
      <span v-if="splitDirtyCount > 0" class="a-tag a-tag--warn">{{ splitDirtyCount }} 项未保存</span>
    </div>

    <div v-if="loading" class="a-empty">加载中…</div>
    <div v-else-if="loadError" class="a-empty">{{ loadError }}</div>
    <template v-else>
      <div class="a-form-grid">
        <div
          v-for="p in splitParams"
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
          :disabled="splitSaving || splitDirtyCount === 0"
          @click="saveSplitConfig"
        >
          {{ splitSaving ? '保存中…' : splitDirtyCount > 0 ? `保存切分参数（${splitDirtyCount}）` : '已同步最新配置' }}
        </button>
        <button
          v-if="splitDirtyCount > 0"
          type="button"
          class="a-btn a-btn--ghost"
          :disabled="splitSaving"
          @click="revertSplitConfig"
        >
          放弃修改
        </button>
        <span class="a-panel__hint">目标 ≤ 上限 ≤ 模型触发；父块上限 400–2000</span>
      </div>
    </template>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { QuestionFilled } from '@element-plus/icons-vue'
import { getKbParams, saveKbParams } from '../../api/admin'
import { paramTip, paramConstraint } from '../../utils/adminParamHelp'

const SPLIT_KEYS = ['chunk.target.length', 'chunk.max.length', 'chunk.model.min.length', 'kb.parent.max_length']
const splitParams = ref([])
const splitSnapshot = ref({})

const loading = ref(true)
const loadError = ref('')
const splitSaving = ref(false)

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

function snapValues(list) {
  const map = {}
  for (const p of list || []) {
    map[p.key] = String(p.value ?? '')
  }
  return map
}

function isDirty(p) {
  if (!(p.key in splitSnapshot.value)) return false
  return String(p.value ?? '') !== splitSnapshot.value[p.key]
}

const splitDirtyCount = computed(() => splitParams.value.filter(isDirty).length)

function applyKbParams(params) {
  const list = params || []
  splitParams.value = SPLIT_KEYS.map((k) => list.find((p) => p.key === k)).filter(Boolean)
  splitSnapshot.value = snapValues(splitParams.value)
}

async function loadKbConfig() {
  loading.value = true
  loadError.value = ''
  try {
    applyKbParams(await getKbParams())
  } catch (e) {
    loadError.value = errText(e)
  } finally {
    loading.value = false
  }
}

async function saveSplitConfig() {
  if (!splitParams.value.length) return
  splitSaving.value = true
  try {
    await saveKbParams(splitParams.value.map((p) => ({ key: p.key, value: String(p.value) })))
    ElMessage.success('切分与父块参数已保存')
    applyKbParams(await getKbParams())
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    splitSaving.value = false
  }
}

function revertSplitConfig() {
  for (const p of splitParams.value) {
    if (p.key in splitSnapshot.value) {
      p.value = splitSnapshot.value[p.key]
    }
  }
  ElMessage.info('已还原切分参数修改')
}

onMounted(loadKbConfig)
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
