<template>
  <div class="model-layout">
    <section class="a-panel">
      <div class="a-panel__head">
        <h2 class="a-panel__title">模型接入</h2>
        <Button
          type="button"
          class="a-btn a-btn--soft"
          :disabled="probing || loading || !!error"
          @click="runProbe"
        >
          <AdminIcon :icon="Link" :size="16" />
          {{ probing ? '探测中…' : '连通性测试' }}
        </Button>
      </div>
      <div v-if="loading" class="a-empty">正在读取模型信息…</div>
      <div v-else-if="error" class="a-empty">
        <p>{{ error }}</p>
        <Button type="button" class="a-btn a-btn--ghost" @click="load">重新加载</Button>
      </div>
      <template v-else>
        <section v-for="card in modelCards" :key="card.kind" class="model-service">
          <AdminIcon :icon="card.icon" :size="24" class="a-emphasis" />
          <div>
            <h3>{{ card.title }}</h3>
            <p>{{ card.model || '—' }}</p>
            <p v-if="card.meta">{{ card.meta }}</p>
            <p :class="card.configured == null ? 'a-muted' : card.configured ? 'a-success' : 'a-warning'">
              {{ card.configured == null ? '密钥状态未知' : card.configured ? '密钥已配置' : '密钥未配置' }}
            </p>
            <template v-if="card.probe">
              <p v-if="card.probe.ok" class="a-success">连通正常　{{ card.probe.latencyMs }} ms</p>
              <p v-else class="a-danger">连通失败　{{ card.probe.detail }}</p>
            </template>
          </div>
        </section>
      </template>
    </section>
    <ParameterPanel
      ref="panel"
      title="运行参数"
      :read="getLlmParams"
      :write="saveLlmParams"
      :group-by="groupParams"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from '../../plugins/adminElements'
import { Layers, Link, MessageCircleMore, SlidersVertical } from 'lucide'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { getLlmModels, getLlmParams, probeLlm, saveLlmParams } from '../../api/admin'
import { errText, useLatestRequest } from './adminView'
import AdminIcon from './AdminIcon'
import ParameterPanel from './ParameterPanel.vue'

const panel = ref(null)
const models = ref({})
const probes = ref([])
const probing = ref(false)
const { loading, error, load } = useLatestRequest(getLlmModels, data => {
  models.value = data
  probes.value = []
})
const modelCards = computed(() => [
  {
    kind: 'chat', title: '对话模型 · DeepSeek', icon: MessageCircleMore,
    model: models.value.chatModel, meta: models.value.chatBaseUrl, configured: models.value.chatKeySet
  },
  {
    kind: 'embedding', title: '向量模型 · 阿里', icon: Layers,
    model: models.value.embeddingModel, configured: models.value.embeddingKeySet,
    meta: models.value.embeddingDim == null ? '' : `维度 ${models.value.embeddingDim}`
  },
  {
    kind: 'rerank', title: '重排模型 · 阿里', icon: SlidersVertical,
    model: models.value.rerankModel, meta: models.value.rerankBaseUrl, configured: models.value.rerankKeySet
  }
].map(card => ({ ...card, probe: probes.value.find(p => p.kind === card.kind) })))

function groupParams(params) {
  return [
    { title: '检索与导诊', items: params.filter(p => !p.key.startsWith('profile.')) },
    { title: '健康档案', items: params.filter(p => p.key.startsWith('profile.')) }
  ].filter(group => group.items.length)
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

async function refresh() {
  if (!probing.value && await panel.value.refresh()) await load()
}
onMounted(load)
defineExpose({ refresh })
</script>

<style scoped>
.model-layout { display: grid; grid-template-columns: minmax(320px, 4fr) minmax(450px, 7fr); gap: 16px; }
.model-service {
  display: flex;
  gap: 15px;
  padding: 22px 0;
  border-top: 1px solid var(--line);
}
.model-service:last-child { padding-bottom: 0; }
.model-service h3 { font-weight: 600; font-size: var(--a-text-size); }
.model-service p { margin-top: 5px; overflow-wrap: anywhere; font-size: var(--a-text-size); }
.model-service p:not([class]) { color: var(--ink-2); }
@media (max-width: 1120px) { .model-layout { grid-template-columns: minmax(285px, 4fr) minmax(0, 6fr); } }
</style>
