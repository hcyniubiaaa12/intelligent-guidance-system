<template>
  <section class="a-grid llm-layout">
    <!-- 模型接入：三路服务卡片化展示，连通性测试收进面板头 -->
    <div class="a-panel">
      <div class="a-panel__head">
        <div>
          <div class="a-panel__title">模型接入</div>
          <div class="a-panel__hint">密钥存 application-local.yml，仅作只读状态核验</div>
        </div>
        <button
          class="a-btn a-btn--soft a-btn--sm"
          :disabled="probing || loading || !!loadError"
          @click="runProbe"
        >
          {{ probing ? '探测中…' : '连通性测试' }}
        </button>
      </div>

      <div v-if="loading" class="a-empty">加载中…</div>
      <div v-else-if="loadError" class="a-empty">{{ loadError }}</div>
      <div v-else class="llm-cards">
        <div v-for="card in modelCards" :key="card.kind" class="llm-card">
          <div class="llm-card__top">
            <div>
              <div class="llm-card__title">{{ card.title }}</div>
              <div class="llm-card__model">{{ card.model || '—' }}</div>
            </div>
            <div class="llm-card__tags">
              <span
                v-if="card.kind === 'chat'"
                class="a-tag"
                :class="models.chatKeySet ? 'a-tag--ok' : 'a-tag--warn'"
              >
                {{ models.chatKeySet ? '密钥已配置' : '密钥未配置' }}
              </span>
              <span v-if="probeOf(card.kind)" class="a-tag" :class="probeClass(card.kind)">
                {{ probeStatus(card.kind) }}
              </span>
            </div>
          </div>
          <div class="llm-card__meta">{{ card.meta }}</div>
          <div v-if="probeFailed(card.kind)" class="llm-card__err">
            失败原因：{{ probeOf(card.kind).detail }}
          </div>
        </div>
      </div>

      <div class="a-panel__hint" style="margin-top: 12px">
        点击右上角「连通性测试」对三路各发一次最小请求，只测通不通、不写入业务数据
      </div>
    </div>

    <!-- 检索与对话参数（sys_config 运行时字典表） -->
    <div class="a-panel">
      <div class="a-panel__head">
        <div>
          <div class="a-panel__title">检索与导诊参数</div>
          <div class="a-panel__hint">存 sys_config，保存后即时失效缓存生效</div>
        </div>
        <span v-if="dirtyCount > 0" class="a-tag a-tag--warn">{{ dirtyCount }} 项未保存</span>
      </div>

      <div v-if="loading" class="a-empty">加载中…</div>
      <div v-else-if="loadError" class="a-empty">{{ loadError }}</div>
      <template v-else>
        <div v-for="group in paramGroups" :key="group.title" class="llm-group">
          <div class="llm-group__title">{{ group.title }}</div>
          <div class="a-form-grid">
            <div
              v-for="p in group.items"
              :key="p.key"
              class="a-field llm-field"
              :class="{ 'llm-field--dirty': isDirty(p) }"
            >
              <div class="llm-field__head">
                <label class="a-field__label">{{ p.label }}</label>
                <span v-if="isDirty(p)" class="llm-field__dot" title="已修改，待保存" />
              </div>
              <el-switch
                v-if="p.type === 'bool'"
                :model-value="isTrue(p.value)"
                inline-prompt
                active-text="开启"
                inactive-text="关闭"
                @change="(val) => (p.value = val ? 'true' : 'false')"
              />
              <input
                v-else
                v-model="p.value"
                class="a-field__input"
                type="number"
                :step="p.type === 'decimal' ? '0.01' : '1'"
              />
              <div class="a-field__hint">
                {{ p.remark }}
                <template v-if="p.range"> · 范围 {{ p.range }}</template>
                · 默认 {{ p.defaultValue }}
              </div>
            </div>
          </div>
        </div>

        <div class="llm-actions">
          <button class="a-btn" :disabled="saving || loading || dirtyCount === 0" @click="save">
            {{ saving ? '保存中…' : dirtyCount > 0 ? `保存配置（${dirtyCount}）` : '已同步最新配置' }}
          </button>
          <button
            v-if="dirtyCount > 0"
            class="a-btn a-btn--ghost"
            :disabled="saving"
            @click="revertParams"
          >
            放弃修改
          </button>
          <span class="a-panel__hint">保存后立即生效，不用重启服务</span>
        </div>
      </template>
    </div>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getLlmModels, getLlmParams, probeLlm, saveLlmParams } from '../../api/admin'

const models = ref({})
const params = ref([])
const originalValues = ref({})
const probes = ref([])
const loading = ref(true)
const loadError = ref('')
const probing = ref(false)
const saving = ref(false)

const PROFILE_KEYS = new Set(['profile.tag.max', 'profile.text.max', 'profile.text.total.max'])

const modelCards = computed(() => [
  {
    kind: 'chat',
    title: '对话模型（DeepSeek）',
    model: models.value.chatModel,
    meta: `接入地址：${models.value.chatBaseUrl || '—'}`
  },
  {
    kind: 'embedding',
    title: '向量模型（阿里 · embedding）',
    model: models.value.embeddingModel,
    meta: `维度 ${models.value.embeddingDim || '—'} · 须与 pgvector 表结构一致，换模型需重建向量`
  },
  {
    kind: 'rerank',
    title: '重排模型（阿里 · rerank）',
    model: models.value.rerankModel,
    meta: '检索链路：双路召回 → RRF 融合 → 重排 Top-N'
  }
])

const paramGroups = computed(() => {
  const core = params.value.filter((p) => !PROFILE_KEYS.has(p.key))
  const profile = params.value.filter((p) => PROFILE_KEYS.has(p.key))
  const groups = []
  if (core.length) groups.push({ title: '检索与导诊控制', items: core })
  if (profile.length) groups.push({ title: '健康档案约束', items: profile })
  return groups
})

function syncSnapshot(list) {
  const map = {}
  for (const p of list || []) {
    map[p.key] = String(p.value ?? '')
  }
  originalValues.value = map
}

function isDirty(p) {
  if (!(p.key in originalValues.value)) return false
  return String(p.value ?? '') !== originalValues.value[p.key]
}

const dirtyCount = computed(() => params.value.filter(isDirty).length)

function revertParams() {
  for (const p of params.value) {
    if (p.key in originalValues.value) {
      p.value = originalValues.value[p.key]
    }
  }
  ElMessage.info('已恢复为当前已保存的配置')
}

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const [modelInfo, paramList] = await Promise.all([getLlmModels(), getLlmParams()])
    models.value = modelInfo
    params.value = paramList
    syncSnapshot(paramList)
  } catch (e) {
    loadError.value = errText(e)
  } finally {
    loading.value = false
  }
}

function isTrue(value) {
  return String(value).toLowerCase() === 'true'
}

function probeOf(kind) {
  return probes.value.find((r) => r.kind === kind)
}

function probeStatus(kind) {
  const r = probeOf(kind)
  if (!r) return ''
  return r.ok ? `连通正常 ${r.latencyMs}ms` : '连通失败'
}

function probeClass(kind) {
  const r = probeOf(kind)
  return r && r.ok ? 'a-tag--ok' : 'a-tag--warn'
}

function probeFailed(kind) {
  const r = probeOf(kind)
  return !!r && !r.ok
}

async function runProbe() {
  probing.value = true
  try {
    probes.value = await probeLlm()
    const failed = probes.value.filter((r) => !r.ok)
    if (failed.length === 0) {
      ElMessage.success('三路模型连通性正常')
    } else {
      ElMessage.warning(`${failed.length} 路探测失败：${failed.map((r) => r.name).join('、')}`)
    }
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    probing.value = false
  }
}

async function save() {
  saving.value = true
  try {
    await saveLlmParams(params.value.map((p) => ({ key: p.key, value: String(p.value) })))
    ElMessage.success('配置已保存，即时生效')
    // 回读一次：后端会把值规范化（如 TRUE → true），页面对齐落库结果并刷新快照
    params.value = await getLlmParams()
    syncSnapshot(params.value)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.llm-layout {
  grid-template-columns: minmax(320px, 5fr) minmax(420px, 7fr);
  align-items: start;
}

.llm-cards {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.llm-card {
  padding: 13px 14px;
  background: var(--bg);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
}

.llm-card__top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.llm-card__title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink);
}

.llm-card__model {
  margin-top: 4px;
  font-family: var(--mono);
  font-size: 12px;
  color: var(--accent);
  word-break: break-all;
}

.llm-card__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  flex-shrink: 0;
}

.llm-card__meta {
  margin-top: 8px;
  font-size: 11.5px;
  color: var(--ink-3);
  line-height: 1.5;
}

.llm-card__err {
  margin-top: 8px;
  padding: 6px 10px;
  border-radius: var(--r-sm);
  background: var(--err-bg);
  color: var(--err);
  font-size: 11.5px;
  line-height: 1.5;
}

.llm-group {
  margin-bottom: 16px;
}

.llm-group__title {
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--ink-3);
  padding-bottom: 6px;
  margin-bottom: 10px;
  border-bottom: 1px solid var(--line);
}

.llm-field {
  margin-bottom: 4px;
  padding: 8px 10px;
  border-radius: var(--r-md);
  border: 1px solid transparent;
  transition: border-color 0.15s, background 0.15s;
}

.llm-field--dirty {
  background: var(--wash-accent);
  border-color: rgba(14, 116, 144, 0.25);
}

.llm-field__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 5px;
}

.llm-field__head .a-field__label {
  margin-bottom: 0;
}

.llm-field__dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: var(--warn);
  flex-shrink: 0;
}

.llm-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}

@media (max-width: 1100px) {
  .llm-layout {
    grid-template-columns: 1fr;
  }
}
</style>
