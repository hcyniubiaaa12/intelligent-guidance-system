<template>
  <div class="cfg-stack">
    <!-- 切分与父块参数 -->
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

    <!-- 术语处理开关 -->
    <section id="kb-term" class="a-panel cfg-term-panel" :class="{ 'cfg-term-panel--flash': termFlash }">
      <div class="a-panel__head">
        <div class="a-panel__ops">
          <div class="a-panel__title">术语处理开关</div>
          <span class="a-panel__hint">立即生效，父子块切分默认开启</span>
        </div>
      </div>

      <div v-if="loading" class="a-empty">加载中…</div>
      <div v-else-if="loadError" class="a-empty">{{ loadError }}</div>
      <div v-else class="cfg-switch-list">
        <div class="cfg-switch-row">
          <div class="cfg-switch-row__info">
            <div class="cfg-switch-row__label">
              入库自动提取医学术语
              <el-tooltip v-if="termExtractRule && paramTip(termExtractRule)" :content="paramTip(termExtractRule)" placement="top">
                <el-icon class="a-help"><QuestionFilled /></el-icon>
              </el-tooltip>
            </div>
            <div class="cfg-switch-row__desc">
              {{ termExtractRule?.value === 'false'
                ? '已关闭，新入库或重新处理的文档将跳过术语提取以加快入库'
                : '文档切分完成时自动提取医学术语（开启后入库耗时较长）' }}
            </div>
          </div>
          <el-switch
            v-if="termExtractRule"
            :model-value="termExtractRule.value === 'true'"
            :loading="termExtractSaving"
            inline-prompt
            active-text="开启"
            inactive-text="关闭"
            @change="toggleTermExtract"
          />
        </div>

        <div class="cfg-switch-row">
          <div class="cfg-switch-row__info">
            <div class="cfg-switch-row__label">
              新抽取术语需人工确认
              <el-tooltip v-if="termRule && paramTip(termRule)" :content="paramTip(termRule)" placement="top">
                <el-icon class="a-help"><QuestionFilled /></el-icon>
              </el-tooltip>
            </div>
            <div class="cfg-switch-row__desc">
              {{ termRule?.value === 'true'
                ? '开启后新抽取术语须在术语管理页面确认才生效'
                : '已关闭，新抽取术语提取后立即生效' }}
            </div>
          </div>
          <el-switch
            v-if="termRule"
            :model-value="termRule.value === 'true'"
            :loading="termRuleSaving"
            inline-prompt
            active-text="需确认"
            inactive-text="直通"
            @change="toggleTermRule"
          />
        </div>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { QuestionFilled } from '@element-plus/icons-vue'
import { getKbParams, saveKbParams } from '../../api/admin'
import { paramTip, paramConstraint } from '../../utils/adminParamHelp'

const route = useRoute()

const SPLIT_KEYS = ['chunk.target.length', 'chunk.max.length', 'chunk.model.min.length', 'kb.parent.max_length']
const splitParams = ref([])
const splitSnapshot = ref({})
const termRule = ref(null)
const termExtractRule = ref(null)

const loading = ref(true)
const loadError = ref('')
const splitSaving = ref(false)
const termRuleSaving = ref(false)
const termExtractSaving = ref(false)
const termFlash = ref(false)
let flashTimer = null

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
  termRule.value = list.find((p) => p.key === 'term.manual.review') || null
  termExtractRule.value = list.find((p) => p.key === 'term.extract.enabled') || null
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

async function saveKbToggle(targetRef, savingRef, enabled, { onMsg, offMsg }) {
  if (!targetRef.value) return
  const prev = targetRef.value.value
  const key = targetRef.value.key
  targetRef.value.value = enabled ? 'true' : 'false'
  savingRef.value = true
  try {
    await saveKbParams([{ key, value: String(targetRef.value.value) }])
    ElMessage.success(enabled ? onMsg : offMsg)
    const fresh = await getKbParams()
    const latest = (fresh || []).find((p) => p.key === key)
    if (latest) targetRef.value = latest
  } catch (e) {
    targetRef.value.value = prev
    ElMessage.error(errText(e))
  } finally {
    savingRef.value = false
  }
}

function toggleTermRule(enabled) {
  return saveKbToggle(termRule, termRuleSaving, enabled, {
    onMsg: '已开启人工确认',
    offMsg: '已切换自动生效'
  })
}

function toggleTermExtract(enabled) {
  return saveKbToggle(termExtractRule, termExtractSaving, enabled, {
    onMsg: '已开启入库术语提取',
    offMsg: '已关闭入库术语提取（加快入库）'
  })
}

function highlightTermSection() {
  if (route.hash !== '#kb-term') return
  const el = document.getElementById('kb-term')
  if (!el) return
  el.scrollIntoView({ behavior: 'smooth', block: 'start' })
  termFlash.value = true
  if (flashTimer) clearTimeout(flashTimer)
  flashTimer = setTimeout(() => {
    termFlash.value = false
  }, 1500)
}

watch(
  () => route.hash,
  async () => {
    await nextTick()
    highlightTermSection()
  }
)

onMounted(async () => {
  await loadKbConfig()
  if (route.hash === '#kb-term') {
    await nextTick()
    highlightTermSection()
  }
})
</script>

<style scoped>
.cfg-stack {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.cfg-term-panel {
  scroll-margin-top: 76px;
  transition: border-color .25s ease, box-shadow .25s ease;
}

.cfg-term-panel--flash {
  border-color: var(--accent);
  box-shadow: 0 0 0 3px rgba(14, 116, 144, .12);
}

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

.cfg-switch-list {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.cfg-switch-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  background: var(--bg);
}

.cfg-switch-row__info {
  min-width: 0;
  flex: 1;
}

.cfg-switch-row__label {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
  margin-bottom: 3px;
}

.cfg-switch-row__desc {
  font-size: 12px;
  line-height: 1.5;
  color: var(--ink-2);
}

.cfg-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}

@media (max-width: 960px) {
  .cfg-switch-list {
    grid-template-columns: 1fr;
  }
}
</style>
