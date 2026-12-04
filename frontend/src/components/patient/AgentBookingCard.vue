<template>
  <section v-if="item" class="p-booking" aria-label="代挂成功信息">
    <header class="p-booking__hd">
      <span class="p-booking__title">
        <span class="p-booking__icon" aria-hidden="true">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
            <path d="M20 6 9 17l-5-5" />
          </svg>
        </span>
        挂号登记已完成
      </span>
      <span
        class="p-booking__badge"
        :class="item.modifiable ? 'p-booking__badge--agent' : 'p-booking__badge--locked'"
      >
        {{ item.modifiable ? '已代挂' : '代挂·已改' }}
      </span>
    </header>

    <div class="p-booking__body">
      <div class="p-booking__dept">{{ item.deptName }}</div>
      <p v-if="item.location" class="p-booking__loc">{{ item.location }}</p>

      <div v-if="item.alerts.length" class="p-booking__alerts" role="note" aria-label="就诊安全提醒">
        <p v-for="(text, idx) in item.alerts.slice(0, 3)" :key="idx" class="p-booking__alert">
          {{ text }}
        </p>
      </div>
    </div>

    <footer class="p-booking__foot">
      <template v-if="item.modifiable">
        <span class="p-booking__note">由导诊助手代挂 · 可自行修改 1 次科室</span>
        <button type="button" class="p-booking__modify" @click="emit('modify', item)">
          修改科室
        </button>
      </template>
      <span v-else class="p-booking__locked">已修改科室并锁定 · 不可再次修改</span>
    </footer>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { normalizeBookingCard } from '../../utils/agentBooking'

/**
 * 代挂成功卡（`register_dept` 工具成功后的轻量结构化呈现，同时用于实时对话流与历史回放）。
 *
 * 视觉层级与 `RecentVisitsCard` 同源（左缘对齐助手正文、白底浅边轻投影、不占杏色读数），
 * 在对话流内清晰交代已挂科室、诊区位置、硬警报提醒以及「代挂可改 1 次 / 已改锁定」权限态。
 */
const props = defineProps({
  booking: { type: Object, required: true }
})
const emit = defineEmits(['modify'])

const item = computed(() => normalizeBookingCard(props.booking))
</script>

<style scoped>
.p-booking {
  margin-left: 42px; /* 与导诊助手正文列左缘对齐（30px 头像 + 12px 间距） */
  max-width: 620px;
  padding: 16px 20px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  box-shadow: var(--sh-rest);
}
.p-booking__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--line);
}
.p-booking__title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: .04em;
  color: var(--leaf-deep);
}
.p-booking__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}
.p-booking__badge {
  flex: none;
  padding: 4px 8px;
  border-radius: var(--r-full);
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1.3;
}
.p-booking__badge--agent {
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}
.p-booking__badge--locked {
  background: var(--rail);
  color: var(--ink-2);
}
.p-booking__body {
  padding-top: 12px;
}
.p-booking__dept {
  font-size: 19px;
  font-weight: 600;
  line-height: 1.4;
  color: var(--ink);
}
.p-booking__loc {
  margin: 4px 0 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ink-2);
}
.p-booking__alerts {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 12px;
}
.p-booking__alert {
  margin: 0;
  padding: 8px 12px;
  border-left: 3px solid var(--alert);
  border-radius: var(--r-xs);
  background: var(--alert-soft);
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--alert);
}
.p-booking__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
.p-booking__note {
  font-size: 12px;
  line-height: 1.7;
  color: var(--ink-2);
}
.p-booking__locked {
  font-size: 12px;
  line-height: 1.7;
  color: var(--ink-3);
}
.p-booking__modify {
  flex: none;
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 8px 16px;
  border: 1px solid var(--leaf);
  border-radius: var(--r-sm);
  background: var(--surface);
  color: var(--leaf-deep);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background .18s ease, color .18s ease, border-color .18s ease;
}
.p-booking__modify:hover {
  background: var(--leaf-soft);
  border-color: var(--leaf-deep);
}
.p-booking__modify:focus-visible {
  outline: none;
  box-shadow: 0 0 0 4px var(--leaf-glow);
}

@media (max-width: 520px) {
  .p-booking {
    margin-left: 0;
    padding: 12px 16px;
  }
  .p-booking__modify {
    width: 100%;
  }
}
</style>
