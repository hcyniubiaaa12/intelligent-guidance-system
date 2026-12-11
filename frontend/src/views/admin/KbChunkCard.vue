<template>
  <div class="kb-chunk" :class="cardClass">
    <div class="kb-chunk__head">
      <span class="kb-chunk__seq">{{ seqText }}</span>
      <span class="a-tag" :class="tagClass">{{ tagText }}</span>
      <span v-if="showTitle" class="kb-chunk__title">{{ title || '（无标题）' }}</span>
      <span v-for="(badge, bi) in metaBadges" :key="bi" class="kb-chunk__no">{{ badge }}</span>
      <span v-if="charCount !== null" class="a-panel__hint">{{ charCount }} 字</span>
      <div
        v-if="hasTable"
        class="kb-chunk__mode kb-chunk__mode--item"
        role="group"
        :aria-label="toggleAriaLabel"
      >
        <button
          type="button"
          class="kb-chunk__mode-btn"
          :class="{ 'is-on': mode === 'table' }"
          @click="$emit('update:mode', 'table')"
        >表格</button>
        <button
          type="button"
          class="kb-chunk__mode-btn"
          :class="{ 'is-on': mode === 'raw' }"
          @click="$emit('update:mode', 'raw')"
        >原文</button>
      </div>
    </div>
    <KbChunkContent
      v-if="showBody"
      :content="content"
      :blocks="blocks"
      :has-table="hasTable"
      :mode="mode"
    />
    <slot />
  </div>
</template>

<script setup>
import KbChunkContent from './KbChunkContent.vue'

defineProps({
  seqText: { type: String, required: true },
  tagText: { type: String, required: true },
  tagClass: { type: String, default: '' },
  showTitle: { type: Boolean, default: false },
  title: { type: String, default: '' },
  metaBadges: { type: Array, default: () => [] },
  charCount: { type: Number, default: null },
  showBody: { type: Boolean, default: true },
  content: { type: String, default: '' },
  blocks: { type: Array, default: () => [] },
  hasTable: { type: Boolean, default: false },
  mode: { type: String, default: 'table' },
  toggleAriaLabel: { type: String, default: '切换本条表格展示方式' },
  cardClass: { type: String, default: '' }
})

defineEmits(['update:mode'])
</script>

<style scoped>
.kb-chunk {
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 12px;
  background: var(--card);
}
.kb-chunk--child {
  background: var(--bg);
}
.kb-chunk__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}
.kb-chunk__seq {
  font-size: 11px;
  color: var(--ink-2);
}
.kb-chunk__title {
  font-size: 13px;
  color: var(--ink);
  font-weight: 700;
}
.kb-chunk__no {
  font-size: 11px;
  color: var(--ink-2);
}
.kb-chunk__mode {
  display: inline-flex;
  align-items: center;
  padding: 2px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--wash);
  flex-shrink: 0;
}
.kb-chunk__mode--item {
  margin-left: auto;
}
.kb-chunk__mode-btn {
  height: 24px;
  padding: 0 10px;
  border: none;
  border-radius: 4px;
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  color: var(--ink-2);
  cursor: pointer;
  transition: background .18s ease, color .18s ease;
}
.kb-chunk__mode-btn:hover {
  color: var(--ink);
}
.kb-chunk__mode-btn.is-on {
  background: var(--card);
  color: var(--accent);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(15, 23, 42, .06);
}
</style>
