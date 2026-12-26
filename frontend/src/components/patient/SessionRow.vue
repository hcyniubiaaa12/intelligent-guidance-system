<template>
  <div class="p-irow" :class="{ 'is-current': active, 'is-arch': archived }">
    <button type="button" class="p-i" :aria-current="active || undefined" @click="$emit('select', session.id)">
      <span class="p-i__x">{{ session.firstComplaint || '（无内容）' }}</span>
      <span class="p-i__meta">
        <time v-if="session.startedAt" :datetime="session.startedAt">{{ session.startedAt.slice(11, 16) }}</time>
        <span>{{ session.questionCount }} 问</span>
        <span v-if="session.booked" class="p-i__booked">{{ session.actualDept || '已挂号' }}</span>
      </span>
    </button>
    <button type="button" class="p-irow__act" :disabled="disabled"
      :title="archived ? '取回主区' : '归档后可以随时取回'"
      :aria-label="(archived ? '取回' : '归档') + ' ' + (session.firstComplaint || '这次咨询')"
      @click="$emit('archive', session, !archived)">
      {{ archived ? '取回' : '归档' }}
    </button>
  </div>
</template>

<script setup>
defineProps({
  session: { type: Object, required: true },
  active: Boolean,
  archived: Boolean,
  disabled: Boolean
})
defineEmits(['select', 'archive'])
</script>

<style scoped>
/* 回放和归档是两个独立触控区。长标题只占左栏，时间和提问数另起一行。 */
.p-irow {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 48px;
  align-items: center;
  margin-block: 2px;
  padding-right: 3px;
  border: 1px solid transparent;
  border-radius: var(--r-sm);
  transition: background .16s ease, box-shadow .16s ease;
}
.p-irow.is-current {
  background: var(--surface);
  border-color: var(--line);
  box-shadow: var(--sh-rest);
}
.p-i {
  position: relative;
  display: grid;
  gap: 3px;
  padding: 10px 10px 10px 14px;
  border: none;
  border-radius: inherit;
  background: transparent;
  text-align: left;
  line-height: 1.45;
  cursor: pointer;
}
.p-i__x, .p-i__booked {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.p-i__x {
  font-size: 14px;
  color: var(--ink);
  font-weight: 500;
}
.p-i__meta {
  display: flex;
  align-items: center;
  min-width: 0;
  font-size: 12px;
  color: var(--ink-3);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.p-i__meta > * + *::before {
  content: '·';
  margin: 0 6px;
  color: var(--ink-3);
}
.p-i__booked { color: var(--leaf-deep); }
.is-arch .p-i__x { color: var(--ink-2); }
.is-current .p-i__x { color: var(--leaf-deep); font-weight: 650; }
.is-current .p-i::before {
  content: '';
  position: absolute;
  left: 0;
  top: 14px;
  bottom: 14px;
  width: 3px;
  border-radius: var(--r-full);
  background: var(--leaf);
}
.p-irow__act {
  position: relative;
  min-height: 44px;
  border: none;
  border-radius: var(--r-xs);
  background: transparent;
  color: var(--ink-3);
  cursor: pointer;
  font-size: 12px;
  font-weight: 500;
  transition: color .16s, background .16s;
}
.p-irow__act::before {
  content: '';
  position: absolute;
  left: 0;
  inset-block: 12px;
  width: 1px;
  background: var(--line);
}
.p-irow__act:disabled { opacity: .55; cursor: wait; }
@media (hover: hover) {
  .p-irow:not(.is-current):hover { background: var(--hover-rail); }
  .p-irow__act:enabled:hover { color: var(--leaf-deep); background: var(--leaf-soft); }
}
@media (min-width: 768px) {
  .p-i { padding: 8px 7px 8px 11px; }
  .p-i__x { font-size: 13px; }
  .p-i__meta { font-size: 11px; }
}
</style>
