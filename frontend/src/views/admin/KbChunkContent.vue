<template>
  <div v-if="hasRich" class="kb-chunk__blocks">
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
      <figure v-else-if="blk.type === 'image'" class="kb-mdimg">
        <img
          v-if="resolvedSrc(blk.src)"
          :src="resolvedSrc(blk.src)"
          :alt="blk.alt || '切片图片'"
          loading="lazy"
        />
        <span v-else class="kb-mdimg__hint">{{ imageErrors[blk.src] || '正在加载图片…' }}</span>
        <figcaption v-if="blk.alt" class="kb-mdimg__cap">{{ blk.alt }}</figcaption>
      </figure>
      <pre v-else class="kb-chunk__body">{{ blk.text }}</pre>
    </template>
  </div>
  <pre v-else class="kb-chunk__body">{{ content }}</pre>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, watch } from 'vue'
import { getKbDocImage } from '../../api/admin'

const props = defineProps({
  content: { type: String, default: '' },
  blocks: { type: Array, default: () => [] },
  hasTable: { type: Boolean, default: false },
  hasImage: { type: Boolean, default: false }
})

const hasRich = computed(() => props.hasTable || props.hasImage)
const blobUrls = reactive({})
const imageErrors = reactive({})

function needsAuthBlob(src) {
  return typeof src === 'string' && src.startsWith('/api/admin/kb/docs/')
}

function isSafeDirectSrc(src) {
  return typeof src === 'string' && (/^(?:https?:\/\/|data:image\/)/i.test(src))
}

function resolvedSrc(src) {
  if (needsAuthBlob(src)) return blobUrls[src] || ''
  return isSafeDirectSrc(src) ? src : ''
}

function clearBlobs() {
  for (const key of Object.keys(blobUrls)) {
    URL.revokeObjectURL(blobUrls[key])
    delete blobUrls[key]
  }
  for (const key of Object.keys(imageErrors)) {
    delete imageErrors[key]
  }
}

watch(
  () => props.blocks,
  (list) => {
    for (const blk of list || []) {
      if (blk.type !== 'image' || !needsAuthBlob(blk.src)) continue
      if (blobUrls[blk.src] || imageErrors[blk.src]) continue
      getKbDocImage(blk.src)
        .then((blob) => {
          blobUrls[blk.src] = URL.createObjectURL(blob)
        })
        .catch(() => {
          imageErrors[blk.src] = '图片加载失败'
        })
    }
  },
  { immediate: true }
)

onBeforeUnmount(clearBlobs)
</script>

<style scoped>
.kb-chunk__blocks {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.kb-mdimg {
  margin: 0;
  padding: 10px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--card);
  text-align: center;
}
.kb-mdimg img {
  display: block;
  margin: 0 auto;
  max-width: 100%;
  max-height: 360px;
  height: auto;
  border-radius: 4px;
}
.kb-mdimg__hint {
  display: inline-block;
  padding: 16px 8px;
  color: var(--ink-3);
  font-size: 13px;
}
.kb-mdimg__cap {
  margin-top: 8px;
  color: var(--ink-3);
  font-size: 13px;
  line-height: 1.5;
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
