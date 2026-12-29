<script setup>
import { Icon } from './Icon'
import campus from '../../../assets/patient/visit/waterCare.webp'
defineProps({ registration: Boolean, allowMap: Boolean, disabled: Boolean })
defineEmits(['map'])
</script>
<template>
  <aside class="consult-steps" aria-label="挂号步骤与院区">
    <img class="consult-campus" :src="campus" width="1774" height="887" alt="门诊楼与急诊楼水彩示意图" />
    <h2>预约挂号</h2>
    <slot />
    <div class="consult-links site-ui">
      <RouterLink v-if="!registration" to="/departments" class="line-link light"
        >按名称查科室 <Icon name="MoveRight" size="17"
      /></RouterLink>
      <button
        v-if="!registration || allowMap"
        type="button"
        class="line-link light"
        :class="registration ? 'p-reg__map' : 'p-chat__tour'"
        aria-haspopup="dialog"
        :disabled="disabled"
        :aria-label="registration ? '3D 位置' : '3D 医院导览'"
        @click="$emit('map')"
      >
        <span
          >3D<span class="p-chat__tour-label">{{ registration ? ' 位置' : ' 医院' }}</span></span
        ><Icon name="ArrowUpRight" size="16" />
      </button>
    </div>
  </aside>
</template>
<style scoped>
.consult-steps {
  --aside-gap: clamp(16px, 2.75vw, 64px);
  grid-area: progress;
  align-self: start;
  max-height: 100%;
  overflow-y: auto;
  padding-bottom: var(--aside-gap);
  border-radius: 24px;
  color: var(--ivory);
  background: var(--navy);
}
.consult-campus {
  display: block;
  width: calc(100% - 16px);
  margin: 8px auto 0;
  object-fit: cover;
  height: auto;
  max-height: 30cqh;
  border-radius: 17px;
}
.consult-steps h2 {
  margin: clamp(15px, 4cqh, 40px) var(--aside-gap) clamp(13px, 3cqh, 36px);
  font-size: clamp(19px, 1.54vw, 33px);
  letter-spacing: 0.16em;
  font-weight: 510;
}
.consult-links {
  display: flex;
  align-items: center;
  gap: clamp(13px, 1.4vw, 28px);
  margin: clamp(14px, 3.2cqh, 38px) var(--aside-gap) 0;
  flex-wrap: wrap;
}
.consult-links .line-link {
  font-size: clamp(13px, 1vw, 20px);
  letter-spacing: 0.055em;
  gap: 7px;
}
@media (min-width: 961px) {
  .consult-steps :deep(.p-steps) {
    flex-direction: column;
    align-items: stretch;
    padding: 0 var(--aside-gap);
    color: var(--moon);
    font-size: clamp(16px, 1.18vw, 26px);
    font-weight: 370;
  }
  .consult-steps :deep(.p-steps__item) {
    gap: 16px;
    border-bottom: 1px solid color-mix(in srgb, var(--ivory) 24%, transparent);
    border-radius: 0;
    padding: 0;
    min-height: clamp(46px, 8.9cqh, 88px);
    letter-spacing: 0.065em;
  }
  .consult-steps :deep(.p-steps__link) {
    display: none;
  }
  .consult-steps :deep(.p-steps__item--now),
  .consult-steps :deep(.p-steps__item--btn:hover) {
    color: var(--ivory);
    background: none;
    font-weight: 520;
  }
  .consult-steps :deep(.p-steps__item--done) {
    color: var(--moon);
  }
  .consult-steps :deep(.p-steps__no) {
    display: inline-flex;
    justify-content: center;
    min-width: 18px;
    height: auto;
    width: auto;
    padding: 0;
    background: transparent;
    border: 0;
    color: currentColor;
    font-size: 0.78em;
    font-weight: 440;
    box-shadow: none;
  }
  .consult-steps :deep(.p-steps__item--now .p-steps__no) {
    color: var(--gold);
  }
  .consult-steps :deep(.p-steps__item:not(.p-steps__item--done) .p-steps__no::before) {
    content: '0';
  }
}
@media (max-width: 1120px) {
  .consult-links {
    gap: 12px;
  }
}
@media (max-width: 960px) {
  .consult-steps {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    border-bottom: 1px solid var(--line);
    border-radius: 0;
    padding-bottom: 5px;
    color: var(--navy);
    background: none;
    overflow: visible;
  }
  .consult-campus,
  .consult-steps h2,
  .consult-links a {
    display: none;
  }
  .consult-links {
    margin: 0;
  }
  .consult-links button.line-link {
    min-height: 40px;
    color: var(--navy);
  }
  .consult-links button.line-link::after {
    display: none;
  }
  .consult-steps :deep(.p-steps) {
    padding: 0;
    min-height: 42px;
    font-size: 14px;
  }
  .consult-steps :deep(.p-steps__link) {
    flex: none;
    width: clamp(9px, 3vw, 36px);
    margin: 0 10px;
  }
  .consult-steps :deep(.p-steps__item) {
    padding: 0;
    gap: 6px;
    min-height: 42px;
  }
  .consult-steps :deep(.p-steps__no) {
    width: 24px;
    height: 24px;
    font-size: 13px;
  }
}
@media (max-width: 560px) {
  .p-chat__tour-label {
    display: none;
  }
  .consult-steps :deep(.p-steps) {
    font-size: 13px;
  }
  .consult-steps :deep(.p-steps__link) {
    width: 10px;
    margin: 0 5px;
  }
  .consult-steps :deep(.p-steps__item) {
    gap: 4px;
  }
  .consult-steps :deep(.p-steps__no) {
    width: 20px;
    height: 20px;
    font-size: 12px;
  }
  .consult-links button.line-link {
    gap: 3px;
  }
}
@media (max-width: 374px) {
  .consult-steps :deep(.p-steps) {
    font-size: 12px;
  }
  .consult-steps :deep(.p-steps__link) {
    width: 5px;
    margin: 0 3px;
  }
  .consult-links button.line-link {
    min-width: 38px;
  }
}
@container chat-stage (max-height: 400px) {
  .consult-steps .consult-campus,
  .consult-steps h2 {
    display: none;
  }
  .consult-steps :deep(.p-steps) {
    min-height: 40px;
  }
}
</style>
