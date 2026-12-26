<template>
  <section v-if="items.length" class="p-visits" aria-label="近期就诊记录">
    <header class="p-visits__hd">
      <span class="p-visits__title">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <circle cx="12" cy="12" r="9" />
          <path d="M12 7v5l3 2" />
        </svg>
        近期就诊记录
      </span>
      <span class="p-visits__meta">共 {{ items.length }} 条 · 未归档</span>
    </header>

    <ul class="p-visits__list">
      <li v-for="(v, idx) in items" :key="`${v.sessionId || idx}-${v.time}`" class="p-visits__item">
        <button
          v-if="canOpen(v)"
          type="button"
          class="p-visits__row p-visits__row--link"
          @click="emit('openSession', v.sessionId)"
        >
          <span class="p-visits__dot" :class="{ 'is-followed': v.followedRecommendation }" aria-hidden="true" />
          <span class="p-visits__main">
            <span class="p-visits__dept">{{ v.actualDept }}</span>
            <span
              v-if="badgeOf(v)"
              class="p-visits__badge"
              :class="`p-visits__badge--${badgeOf(v).kind}`"
            >{{ badgeOf(v).text }}</span>
          </span>
          <span class="p-visits__right">
            <span v-if="v.time" class="p-visits__time">{{ v.time }}</span>
            <span class="p-visits__go" aria-hidden="true">查看 →</span>
          </span>
        </button>

        <div v-else class="p-visits__row">
          <span class="p-visits__dot" :class="{ 'is-followed': v.followedRecommendation }" aria-hidden="true" />
          <span class="p-visits__main">
            <span class="p-visits__dept">{{ v.actualDept }}</span>
            <span
              v-if="badgeOf(v)"
              class="p-visits__badge"
              :class="`p-visits__badge--${badgeOf(v).kind}`"
            >{{ badgeOf(v).text }}</span>
          </span>
          <span class="p-visits__right">
            <span v-if="v.time" class="p-visits__time">{{ v.time }}</span>
          </span>
        </div>
      </li>
    </ul>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { normalizeVisits, visitBadge } from '../../utils/recentVisits'

const props = defineProps({
  visits: { type: Array, default: () => [] },
  currentSessionId: { type: String, default: '' }
})
const emit = defineEmits(['openSession'])

const items = computed(() => normalizeVisits(props.visits))
const badgeOf = (v) => visitBadge(v)
const canOpen = (v) => Boolean(v.sessionId && v.sessionId !== props.currentSessionId)
</script>

<style scoped>
.p-visits {
  margin-left: 46px;
  max-width: 620px;
  padding: 16px 18px 10px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  box-shadow: var(--sh-card);
}
.p-visits__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--border-subtle);
}
.p-visits__title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12.5px;
  font-weight: 700;
  letter-spacing: .04em;
  color: var(--leaf-deep);
}
.p-visits__meta {
  font-size: 11.5px;
  font-variant-numeric: tabular-nums;
  color: var(--ink-3);
}
.p-visits__list {
  list-style: none;
  margin: 6px 0 0;
  padding: 0;
}
.p-visits__item + .p-visits__item {
  border-top: 1px solid var(--border-subtle);
}
.p-visits__row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 44px;
  padding: 8px 8px;
  border: 0;
  border-radius: var(--r-sm);
  background: transparent;
  font-family: var(--sans);
  text-align: left;
  color: var(--ink);
}
.p-visits__row--link {
  cursor: pointer;
  transition: background .18s ease, color .18s ease;
}
.p-visits__row--link:hover {
  background: var(--surface-soft);
}
.p-visits__row--link:hover .p-visits__go {
  color: var(--leaf-deep);
  transform: var(--hover-nudge);
}
.p-visits__dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: var(--r-full);
  border: 2px solid var(--line-2);
  background: var(--surface);
}
.p-visits__dot.is-followed {
  border-color: var(--leaf);
  background: var(--leaf);
  box-shadow: 0 0 0 3px var(--leaf-glow);
}
.p-visits__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.p-visits__dept {
  font-size: 14px;
  font-weight: 700;
  color: var(--ink);
}
.p-visits__badge {
  font-size: 11.5px;
  line-height: 1.5;
}
.p-visits__badge--followed {
  padding: 2px 9px;
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  border: 1px solid var(--leaf-line);
  color: var(--leaf-deep);
  font-weight: 600;
}
.p-visits__badge--switched {
  color: var(--ink-3);
}
.p-visits__right {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 10px;
}
.p-visits__time {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  color: var(--ink-3);
}
.p-visits__go {
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-2);
  transition: color .18s ease, transform .18s var(--ease-out);
}

@media (max-width: 520px) {
  .p-visits {
    margin-left: 0;
    padding: 14px;
  }
  .p-visits__row {
    flex-wrap: wrap;
    row-gap: 4px;
  }
  .p-visits__right {
    width: 100%;
    padding-left: 18px;
    justify-content: space-between;
  }
}
</style>
