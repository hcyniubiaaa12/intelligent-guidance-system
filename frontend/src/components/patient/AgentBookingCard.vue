<template>
  <section v-if="item" class="p-booking" aria-label="代挂成功信息">
    <header class="p-booking__hd">
      <span class="p-booking__title">
        <span class="p-booking__icon" aria-hidden="true">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
            <path d="M20 6 9 17l-5-5" />
          </svg>
        </span>
        挂号登记已完成
      </span>
      <span
        class="p-source-pill"
        :class="item.modifiable ? 'p-source-pill--agent' : 'p-source-pill--locked'"
      >
        {{ item.modifiable ? '助手代挂' : '已改科' }}
      </span>
    </header>

    <div class="p-booking__body">
      <div class="p-booking__dept">
        {{ item.deptName }}
        <button type="button" class="p-map-link" aria-haspopup="dialog"
          @click="emit('locate', { booked: true, candidates: [{ deptId: item.deptId, name: item.deptName }] })">
          <LocationMark />查看 3D 位置
        </button>
      </div>
      <p v-if="item.location" class="p-booking__loc">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
          <path d="M12 21s-6-5.2-6-10a6 6 0 1 1 12 0c0 4.8-6 10-6 10Z" />
          <circle cx="12" cy="11" r="2.2" />
        </svg>
        <span>{{ item.location }}</span>
      </p>

      <div v-if="item.alerts.length" class="p-booking__alerts" role="note" aria-label="就诊安全提醒">
        <p v-for="(text, idx) in item.alerts.slice(0, 3)" :key="idx" class="p-booking__alert">
          {{ text }}
        </p>
      </div>
      <p class="p-booking__disclaimer">本次登记仅用于系统内演示，不能作为医院就诊凭证。</p>
    </div>

    <footer class="p-booking__foot">
      <template v-if="item.modifiable">
        <span class="p-booking__note">您还可以修改一次科室</span>
        <button type="button" class="p-btn-outline p-booking__modify" @click="emit('modify', item)">
          修改科室
        </button>
      </template>
      <span v-else class="p-booking__locked">已修改过一次科室，无法再次修改。</span>
    </footer>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import LocationMark from './LocationMark.vue'
import { normalizeBookingCard } from '../../utils/agentBooking'

const props = defineProps({
  booking: { type: Object, required: true }
})
const emit = defineEmits(['modify', 'locate'])

const item = computed(() => normalizeBookingCard(props.booking))
</script>

<style scoped>
.p-booking {
  margin-left: 46px;
  max-width: 620px;
  padding: 18px 22px;
  background: var(--surface);
  border: 1px solid var(--line-2);
  border-radius: var(--r-lg);
  box-shadow: var(--sh-card);
}
.p-booking__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--border-subtle);
}
.p-booking__title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 700;
  letter-spacing: .02em;
  color: var(--leaf-deep);
}
.p-booking__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: var(--r-full);
  background: var(--leaf-grad);
  color: var(--on-accent);
  box-shadow: var(--sh-chip-on);
}
.p-booking__body {
  padding-top: 14px;
}
.p-booking__dept {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 12px;
  font-size: 21px;
  font-weight: 700;
  letter-spacing: -.01em;
  line-height: 1.35;
  color: var(--ink);
}
.p-booking__loc {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin: 6px 0 0;
  padding: 3px 10px;
  border-radius: var(--r-full);
  background: var(--surface-soft);
  font-size: 12px;
  font-weight: 500;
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
  padding: 10px 14px;
  border: 1px solid var(--alert-line);
  border-left: 3.5px solid var(--alert);
  border-radius: var(--r-sm);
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
  border-top: 1px solid var(--border-subtle);
}
.p-booking__note {
  font-size: 12px;
  line-height: 1.65;
  color: var(--ink-2);
}
.p-booking__disclaimer { margin: 12px 0 0; }
.p-booking__disclaimer,
.p-booking__locked {
  font-size: 12px;
  line-height: 1.65;
  color: var(--ink-3);
}

@media (max-width: 520px) {
  .p-booking {
    margin-left: 0;
    padding: 16px;
  }
  .p-booking__modify {
    width: 100%;
  }
}
</style>
