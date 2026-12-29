<script setup>
import { computed } from 'vue'
const props = defineProps({ rows: { type: Array, required: true } })
const glyphs = computed(() => {
  let index = 0
  const length = Array.from(props.rows.join('')).length
  return props.rows.map((row) =>
    Array.from(row).map((char) => {
      const progress = index / (length - 1 || 1)
      return {
        char,
        weight: length < 3 ? 420 : Math.round(220 + 390 * progress ** 1.44),
        delay: index++ * 36
      }
    })
  )
})
</script>
<template>
  <h1 class="display" :aria-label="rows.join('')">
    <span v-for="(line, i) of glyphs" :key="i" class="display-row" aria-hidden="true">
      <span
        v-for="(item, j) of line"
        :key="j"
        :style="{ fontWeight: item.weight, animationDelay: item.delay + 'ms' }"
        >{{ item.char }}</span
      >
    </span>
  </h1>
</template>
