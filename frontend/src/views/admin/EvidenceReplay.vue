<template>
  <div class="ev">
    <template v-if="parsed.ok">
      <!-- 结论行放最上面：先知道"答了什么、引用了谁"，再看依据 -->
      <p v-if="parsed.model" class="ev__model">
        <span v-if="parsed.model.verdict" class="a-emphasis">{{ parsed.model.verdict }}</span>
        <span v-if="parsed.model.dept" class="ev__dept">{{ parsed.model.dept }}</span>
        <span v-if="parsed.model.confidence !== null" class="ev__conf">
          置信度 {{ fmtScore(parsed.model.confidence) }}
        </span>
        <span v-if="citedSummary" class="ev__citedsum">{{ citedSummary }}</span>
      </p>

      <p v-if="hint" class="ev__hint" :class="'ev__hint--' + hint.level">{{ hint.text }}</p>

      <template v-if="parsed.retrieved.length">
        <div class="ev__label">参考证据（{{ parsed.retrieved.length }}）</div>
        <CollapsibleRoot v-for="item in parsed.retrieved" :key="item.index">
          <CollapsibleTrigger class="ev__row" :class="{ 'ev__row--cited': isCited(parsed, item) }">
            <AdminIcon class="ev__chev" :icon="ChevronRight" :size="16" />
            <span class="ev__no">{{ item.rank === null ? '注?' : '注' + item.rank }}</span>
            <span class="ev__title">{{ item.title || '（无标题）' }}</span>
            <span v-if="isCited(parsed, item)" class="ev__cited">已引用</span>
            <span class="ev__score">{{ fmtScore(item.score) }}</span>
          </CollapsibleTrigger>
          <CollapsibleContent>
            <div class="ev__body">
              <pre class="ev__pre">{{ item.content || '（无正文）' }}</pre>
              <p>片段编号　{{ item.chunkId || '—' }}</p>
            </div>
          </CollapsibleContent>
        </CollapsibleRoot>
      </template>

      <p v-if="parsed.profile" class="ev__profile">
        <span class="ev__profile-label">当时健康档案</span>{{ parsed.profile.text || '（无内容）' }}
      </p>

      <div class="ev__folds">
        <CollapsibleRoot v-for="section in sections" :key="section.title">
          <CollapsibleTrigger class="ev__row">
            <AdminIcon class="ev__chev" :icon="ChevronRight" :size="16" />
            {{ section.title }}
          </CollapsibleTrigger>
          <CollapsibleContent>
            <pre class="ev__pre">{{ section.text || '（空）' }}</pre>
          </CollapsibleContent>
        </CollapsibleRoot>
      </div>
    </template>

    <!-- 解析不了就原样摊开，不猜结构。老记录、坏 JSON 都走这条路 -->
    <template v-else>
      <p class="ev__hint ev__hint--warn">无法解析的证据快照，按原文展示</p>
      <pre class="ev__pre">{{ parsed.raw || '（空）' }}</pre>
    </template>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { ChevronRight } from 'lucide'
import { CollapsibleRoot, CollapsibleContent, CollapsibleTrigger } from '@animate-ui/vue/primitives/reka-ui/collapsible'
import AdminIcon from './AdminIcon'
import { evidenceHint, fmtScore, isCited, parseEvidence, prettySnapshot } from '../../utils/evidenceReplay'

const props = defineProps({
  evidence: { type: String, default: '' }
})

const parsed = computed(() => parseEvidence(props.evidence))
const hint = computed(() => evidenceHint(parsed.value))
const sections = computed(() => [
  { title: '检索内容', text: parsed.value.retrievedQuery },
  { title: '模型原始输出', text: parsed.value.modelOutputRaw },
  { title: '原始快照', get text() { return prettySnapshot(parsed.value) } }
])

const citedSummary = computed(() => {
  if (!parsed.value.cited.length) return '未引用'
  return '引用 ' + parsed.value.cited.map((no) => `注${no}`).join('、')
})

</script>

<style scoped>
.ev {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.ev__model {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0;
  color: var(--ink);
}
.ev__dept {
  font-weight: 700;
}
.ev__conf,
.ev__citedsum {
  color: var(--ink-2);
}
.ev__hint {
  margin: 0;
  padding: 5px 9px;
  border-left: 2px solid var(--line);
  line-height: 1.7;
  color: var(--ink-2);
}
.ev__hint--warn {
  border-left-color: var(--coral);
  background: var(--coral-soft);
  color: var(--ink);
}
.ev__hint--info {
  border-left-color: var(--accent);
  background: var(--wash-accent);
}
.ev__label {
  margin-top: 4px;
  font-weight: 700;
  color: var(--ink);
}
.ev__row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 8px 9px;
  border: 0;
  border-left: 2px solid transparent;
  background: transparent;
  font: inherit;
  color: var(--ink-2);
  text-align: left;
  cursor: pointer;
}
.ev__row:hover {
  background: var(--wash-accent);
  border-radius: 6px;
}
.ev__row--cited {
  border-left-color: var(--accent);
  color: var(--ink);
}
.ev__row[aria-expanded="true"] {
  background: var(--wash-accent);
  color: var(--ink);
  border-radius: 6px;
}
.ev__chev { transition: transform .18s; }
.ev__row[aria-expanded="true"] .ev__chev { transform: rotate(90deg); }
.ev__no {
  flex: none;
  min-width: 32px;
}
.ev__row--cited .ev__no {
  color: var(--blue);
}
.ev__title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ev__cited {
  flex: none;
  color: var(--blue);
}
.ev__score {
  flex: none;
  min-width: 54px;
  text-align: right;
  color: var(--ink-2);
}
.ev__body {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-left: 2px;
  padding-left: 9px;
  border-left: 2px solid var(--wash);
}
.ev__profile {
  margin: 0;
  line-height: 1.7;
  color: var(--ink-2);
}
.ev__profile-label {
  font-weight: 700;
  color: var(--ink);
  margin-right: 8px;
}

.ev__folds {
  margin-top: 8px;
  border-top: 1px solid var(--line);
  padding-top: 8px;
}
.ev__pre {
  margin: 0;
  padding: 10px 12px;
  background: var(--wash);
  border-radius: 6px;
  font-family: var(--mono);
  line-height: 1.65;
  color: var(--ink-2);
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 240px;
  overflow: auto;
}
</style>
