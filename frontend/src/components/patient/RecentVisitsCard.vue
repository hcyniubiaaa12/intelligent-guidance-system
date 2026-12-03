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

/**
 * 近期就诊速览卡（`recent_visits` 工具的轻量结构化呈现）。
 *
 * 视觉层级刻意轻于导诊结论卡（`ConclusionCard`）：无 3px 玉绿顶边、无杏色读数、无大主按钮，
 * 避免与「本次导诊结论」抢主视觉；带 `sessionId` 且非当前会话时支持一键跳转回放。
 */
const props = defineProps({
  visits: { type: Array, default: () => [] },
  /** 当前正在查看的会话 id：避免点自己触发无意义重载 */
  currentSessionId: { type: String, default: '' }
})
const emit = defineEmits(['openSession'])

const items = computed(() => normalizeVisits(props.visits))
const badgeOf = (v) => visitBadge(v)
const canOpen = (v) => Boolean(v.sessionId && v.sessionId !== props.currentSessionId)
</script>

<style scoped>
.p-visits {
  margin-left: 42px; /* 与导诊助手正文列左缘对齐（30px 头像 + 12px 间距） */
  max-width: 620px;
  padding: 14px 16px 10px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  box-shadow: var(--sh-rest);
}
.p-visits__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--line);
}
.p-visits__title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: .06em;
  color: var(--leaf-deep);
}
.p-visits__meta {
  font-size: 11.5px;
  color: var(--ink-3);
}
.p-visits__list {
  list-style: none;
  margin: 4px 0 0;
  padding: 0;
}
.p-visits__item + .p-visits__item {
  border-top: 1px dashed var(--line);
}
.p-visits__row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 8px 6px;
  border: 0;
  border-radius: var(--r-xs);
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
  background: var(--hover-soft);
}
.p-visits__row--link:hover .p-visits__go {
  color: var(--leaf-deep);
  transform: translateX(2px);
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
  font-weight: 600;
  color: var(--ink);
}
.p-visits__badge {
  font-size: 11.5px;
  line-height: 1.5;
}
.p-visits__badge--followed {
  padding: 1px 8px;
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  font-weight: 500;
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
  font-weight: 500;
  color: var(--ink-2);
  transition: color .18s ease, transform .18s ease;
}

@media (max-width: 520px) {
  .p-visits {
    margin-left: 0;
    padding: 12px 14px 8px;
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
