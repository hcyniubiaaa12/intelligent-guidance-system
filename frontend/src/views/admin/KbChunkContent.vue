<template>
  <div v-if="hasTable && mode === 'table'" class="kb-chunk__blocks">
    <template v-for="(blk, bi) in blocks" :key="bi">
      <div v-if="blk.type === 'table'" class="kb-mdtable-wrap">
        <table class="kb-mdtable">
          <thead v-if="blk.headers.length">
            <tr>
              <th v-for="(h, hi) in blk.headers" :key="hi">{{ h }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, ri) in blk.rows" :key="ri">
              <td v-for="(cell, ci) in row" :key="ci">{{ cell }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <pre v-else class="kb-chunk__body">{{ blk.text }}</pre>
    </template>
  </div>
  <pre v-else class="kb-chunk__body">{{ content }}</pre>
</template>

<script setup>
defineProps({
  content: { type: String, default: '' },
  blocks: { type: Array, default: () => [] },
  hasTable: { type: Boolean, default: false },
  mode: { type: String, default: 'table' }
})
</script>

<style scoped>
.kb-chunk__blocks {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.kb-mdtable-wrap {
  width: 100%;
  overflow-x: auto;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--card);
}
.kb-mdtable {
  width: 100%;
  border-collapse: collapse;
  font-family: var(--sans);
  font-size: var(--a-text-size);
  line-height: 1.6;
  color: var(--ink);
}
.kb-mdtable th,
.kb-mdtable td {
  padding: 8px 10px;
  border-bottom: 1px solid var(--line);
  border-right: 1px solid var(--line);
  text-align: left;
  vertical-align: top;
  word-break: break-word;
}
.kb-mdtable th:last-child,
.kb-mdtable td:last-child {
  border-right: none;
}
.kb-mdtable tbody tr:last-child td {
  border-bottom: none;
}
.kb-mdtable thead th {
  background: var(--wash);
  color: var(--ink-2);
  font-size: var(--a-text-size);
  font-weight: 600;
}
.kb-mdtable tbody tr:hover td {
  background: var(--wash-accent);
}
.kb-chunk__body {
  margin: 0;
  font-family: var(--sans);
  font-size: var(--a-text-size);
  line-height: 1.7;
  color: var(--ink-2);
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
