<template>
  <div v-if="open && !suspended && !nativeDialogOpen" class="p-tour" aria-live="polite">
    <template v-if="hasSpot">
      <div class="p-tour__mask" :style="maskStyles.top" aria-hidden="true" />
      <div class="p-tour__mask" :style="maskStyles.bottom" aria-hidden="true" />
      <div class="p-tour__mask" :style="maskStyles.left" aria-hidden="true" />
      <div class="p-tour__mask" :style="maskStyles.right" aria-hidden="true" />
      <div class="p-tour__ring" :style="ringStyle" aria-hidden="true" />
    </template>
    <div v-else class="p-tour__mask p-tour__mask--full" aria-hidden="true" />

    <div
      ref="cardEl"
      class="p-tour__card"
      :style="cardStyle"
      role="dialog"
      aria-modal="false"
      :aria-labelledby="`p-tour-title-${step}`"
    >
      <div class="p-tour__head">
        <span class="p-tour__badge">步骤 {{ step + 1 }} / {{ STEPS.length }}</span>
        <button type="button" class="p-tour__skip" @click="$emit('skip')">跳过引导</button>
      </div>

      <h2 :id="`p-tour-title-${step}`" class="p-tour__title">{{ current.title }}</h2>
      <p class="p-tour__desc">{{ current.desc }}</p>

      <div v-if="step === 0" class="p-tour__try">
        <span v-if="hasLocation" class="p-tour__done">
          <Icon name="Check" size="15" />已选好部位，点「下一步」继续
        </span>
        <button v-else type="button" class="p-tour__trybtn" @click="$emit('try-sample')">
          帮我点选「饭后胃胀」试试
        </button>
      </div>
      <div v-else-if="step === 2" class="p-tour__try">
        <button type="button" class="p-tour__trybtn" @click="$emit('try-profile')">
          打开健康档案看看
        </button>
      </div>
      <div v-else-if="step === 3" class="p-tour__try">
        <button type="button" class="p-tour__trybtn" @click="$emit('try-hospital')">
          体验 3D 医院导览
        </button>
      </div>

      <div class="p-tour__foot">
        <div class="p-tour__dots" aria-hidden="true">
          <span
            v-for="(_, i) in STEPS"
            :key="i"
            class="p-tour__dot"
            :class="{ 'is-on': i === step, 'is-done': i < step }"
          />
        </div>
        <div class="p-tour__acts">
          <button v-if="step > 0" type="button" class="p-tour__btn" @click="go(step - 1)">
            上一步
          </button>
          <button
            ref="nextBtn"
            type="button"
            class="p-tour__btn p-tour__btn--primary"
            @click="isLast ? $emit('finish') : go(step + 1)"
          >
            {{ isLast ? '开始使用' : '下一步' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Icon } from './visit/Icon'

const props = defineProps({
  open: { type: Boolean, default: false },
  suspended: { type: Boolean, default: false },
  hasLocation: { type: Boolean, default: false },
  phone: { type: Boolean, default: false },
  step: { type: Number, default: 0 }
})

const emit = defineEmits(['update:step', 'try-sample', 'try-profile', 'try-hospital', 'skip', 'finish'])

const STEPS = [
  {
    selectors: ['.quick-list', '.p-composer__box.write'],
    title: '先选一下身体哪里不舒服',
    desc: '每次咨询前先选个部位。您可以直接点框里的常见症状（如“头痛”“饭后胃胀”），也可以点下方人体图选位置——现在就可以直接点一个试试！'
  },
  {
    selectors: ['.p-composer__box.write'],
    title: '选持续时间，像平时说话一样补充细节',
    desc: '点「持续时间」选大概不舒服了几天，也可以点「修改部位」调整位置；在输入框补充具体感受后，点右下角箭头就能发送（引导期间不会真的提交）。'
  },
  {
    selectors: ['#patient-side [aria-label="健康档案"]'],
    title: '填好健康档案，导诊更安全贴心',
    desc: '提前记下过敏药、正在吃的药或做过的手术，助手会自动帮您留意风险；平时对话里提到的新情况，也会先放进「待确认」等您核对。'
  },
  {
    selectors: ['#patient-side .rail-map'],
    title: '推荐科室后，3D 实景带您找诊室',
    desc: '不知道门诊楼和急诊楼怎么走、诊室在几层？点这里就能打开 3D 医院实景模型，支持自动带路、坐电梯直达对应楼层诊室。'
  },
  {
    selectors: ['#patient-side .rail-actions'],
    title: '历史记录和我的挂号随时翻看',
    desc: '每次咨询给出的科室建议和挂好的号都会自动保存在这里，到医院后随时能打开核对位置。引导结束啦，现在开始正式使用吧！'
  }
]

const PAD = 8
const cardEl = ref(null)
const nextBtn = ref(null)
const spot = ref(null)
const vp = ref({ w: 1280, h: 800 })
const cardSize = ref({ w: 360, h: 240 })
const nativeDialogOpen = ref(false)

const current = computed(() => STEPS[props.step] || STEPS[0])
const isLast = computed(() => props.step >= STEPS.length - 1)
const hasSpot = computed(() => !!spot.value && spot.value.width > 0 && spot.value.height > 0)

let rafId = 0
let measureTimerA = null
let measureTimerB = null
let dialogObserver = null

function syncNativeDialog() {
  nativeDialogOpen.value = Boolean(document.querySelector('dialog[open]'))
}

function go(next) {
  const clamped = Math.max(0, Math.min(STEPS.length - 1, next))
  emit('update:step', clamped)
}

function isVisible(el) {
  if (!el) return false
  const rect = el.getBoundingClientRect()
  if (rect.width <= 0 || rect.height <= 0) return false
  const style = getComputedStyle(el)
  return style.display !== 'none' && style.visibility !== 'hidden' && Number(style.opacity) !== 0
}

function findTarget() {
  for (const sel of current.value.selectors) {
    const el = document.querySelector(sel)
    if (isVisible(el)) return el
  }
  return null
}

function measure(scroll = false) {
  if (!props.open || props.suspended || nativeDialogOpen.value) return
  vp.value = { w: window.innerWidth, h: window.innerHeight }
  const target = findTarget()
  if (!target) {
    spot.value = null
    return
  }
  if (scroll) {
    target.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  }
  const r = target.getBoundingClientRect()
  const left = Math.max(4, r.left - PAD)
  const top = Math.max(4, r.top - PAD)
  const right = Math.min(vp.value.w - 4, r.right + PAD)
  const bottom = Math.min(vp.value.h - 4, r.bottom + PAD)
  spot.value = {
    top,
    left,
    right,
    bottom,
    width: Math.max(0, right - left),
    height: Math.max(0, bottom - top)
  }
  nextTick(() => {
    const rect = cardEl.value?.getBoundingClientRect()
    if (rect && rect.width > 0 && rect.height > 0) {
      cardSize.value = { w: rect.width, h: rect.height }
    }
  })
}

function scheduleMeasure(scroll = false) {
  cancelAnimationFrame(rafId)
  rafId = requestAnimationFrame(() => measure(scroll))
}

function scheduleDelayedMeasures() {
  // 首次渲染前先开出聚光灯，避免画出一帧全屏遮罩和居中的引导卡。
  cancelAnimationFrame(rafId)
  measure(true)
  clearTimeout(measureTimerA)
  clearTimeout(measureTimerB)
  measureTimerA = setTimeout(() => scheduleMeasure(false), 140)
  measureTimerB = setTimeout(() => scheduleMeasure(false), 340)
}

const maskStyles = computed(() => {
  const s = spot.value
  if (!s) return {}
  return {
    top: { top: '0px', left: '0px', width: '100vw', height: `${s.top}px` },
    bottom: { top: `${s.bottom}px`, left: '0px', width: '100vw', height: `${Math.max(0, vp.value.h - s.bottom)}px` },
    left: { top: `${s.top}px`, left: '0px', width: `${s.left}px`, height: `${s.height}px` },
    right: { top: `${s.top}px`, left: `${s.right}px`, width: `${Math.max(0, vp.value.w - s.right)}px`, height: `${s.height}px` }
  }
})

const ringStyle = computed(() => {
  const s = spot.value
  if (!s) return {}
  return {
    top: `${s.top}px`,
    left: `${s.left}px`,
    width: `${s.width}px`,
    height: `${s.height}px`
  }
})

const cardStyle = computed(() => {
  const { w: vw, h: vh } = vp.value
  const cw = Math.min(360, vw - 24)
  const ch = Math.min(cardSize.value.h, vh - 24)
  const s = spot.value

  if (!s) {
    return {
      width: `${cw}px`,
      left: `${Math.max(12, (vw - cw) / 2)}px`,
      top: `${Math.max(12, (vh - ch) / 2)}px`
    }
  }

  // 桌面侧栏目标：卡片优先停靠在目标右侧
  if (props.step >= 2 && !props.phone && s.right < vw - cw - 30) {
    const left = s.right + 18
    const top = Math.max(16, Math.min(s.top, vh - ch - 16))
    return { width: `${cw}px`, left: `${left}px`, top: `${top}px` }
  }

  // 其余情况（主区目标或手机窄屏）：优先放目标下方，空间不足放上方，再不足贴底
  let top
  if (vh - s.bottom >= ch + 22) {
    top = s.bottom + 14
  } else if (s.top >= ch + 22) {
    top = s.top - ch - 14
  } else {
    top = Math.max(12, vh - ch - 12)
  }
  const center = s.left + s.width / 2 - cw / 2
  const left = Math.max(12, Math.min(center, vw - cw - 12))
  return { width: `${cw}px`, left: `${left}px`, top: `${top}px` }
})

function onKeydown(e) {
  if (!props.open || props.suspended || nativeDialogOpen.value) return
  if (document.querySelector('dialog[open]')) return
  if (e.key === 'Escape') {
    e.preventDefault()
    e.stopPropagation()
    emit('skip')
  }
}

function onViewportChange() {
  scheduleMeasure(false)
}

watch(
  () => [props.open, props.suspended, nativeDialogOpen.value, props.step, props.hasLocation, props.phone],
  ([isOpen, isSuspended, isNativeOpen], prev) => {
    if (!isOpen || isSuspended || isNativeOpen) return
    scheduleDelayedMeasures()
    if (!prev || !prev[0] || prev[1] || prev[2]) {
      nextTick(() => nextBtn.value?.focus({ preventScroll: true }))
    }
  },
  { immediate: true, flush: 'post' }
)

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      syncNativeDialog()
      window.addEventListener('keydown', onKeydown, true)
      window.addEventListener('resize', onViewportChange)
      window.addEventListener('scroll', onViewportChange, true)
      if (typeof MutationObserver !== 'undefined') {
        dialogObserver?.disconnect()
        dialogObserver = new MutationObserver(syncNativeDialog)
        dialogObserver.observe(document.body, {
          subtree: true,
          attributes: true,
          attributeFilter: ['open'],
          childList: true
        })
      }
    } else {
      window.removeEventListener('keydown', onKeydown, true)
      window.removeEventListener('resize', onViewportChange)
      window.removeEventListener('scroll', onViewportChange, true)
      dialogObserver?.disconnect()
      dialogObserver = null
      nativeDialogOpen.value = false
      clearTimeout(measureTimerA)
      clearTimeout(measureTimerB)
      cancelAnimationFrame(rafId)
      spot.value = null
    }
  },
  { immediate: true }
)

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown, true)
  window.removeEventListener('resize', onViewportChange)
  window.removeEventListener('scroll', onViewportChange, true)
  dialogObserver?.disconnect()
  dialogObserver = null
  clearTimeout(measureTimerA)
  clearTimeout(measureTimerB)
  cancelAnimationFrame(rafId)
})
</script>

<style scoped>
.p-tour {
  position: fixed;
  inset: 0;
  z-index: 40;
  min-height: 0;
  background: transparent;
  pointer-events: none;
}
.p-tour__mask {
  position: fixed;
  background: var(--mask);
  pointer-events: auto;
  transition: top .22s var(--ease), left .22s var(--ease), width .22s var(--ease), height .22s var(--ease);
}
.p-tour__mask--full {
  inset: 0;
}
.p-tour__ring {
  position: fixed;
  z-index: 41;
  border: 2px solid var(--consult-gold);
  border-radius: 18px;
  box-shadow: var(--sh-raised);
  pointer-events: none;
  transition: top .22s var(--ease), left .22s var(--ease), width .22s var(--ease), height .22s var(--ease);
}
.p-tour__card {
  position: fixed;
  z-index: 42;
  padding: 18px 20px 16px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--r-xl);
  background: var(--surface);
  box-shadow: var(--sh-overlay);
  font-family: var(--sans);
  color: var(--ink);
  pointer-events: auto;
  transition: top .22s var(--ease), left .22s var(--ease);
}
.p-tour__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.p-tour__badge {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  font-size: 11.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.p-tour__skip {
  min-height: 32px;
  padding: 0 6px;
  border: 0;
  border-radius: var(--r-sm);
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  color: var(--ink-muted);
  cursor: pointer;
  transition: color .18s ease, background .18s ease;
}
.p-tour__skip:hover {
  color: var(--ink);
  background: var(--surface-soft);
}
.p-tour__title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.4;
  color: var(--ink);
}
.p-tour__desc {
  margin: 8px 0 0;
  font-size: 13px;
  font-weight: 400;
  line-height: 1.7;
  color: var(--ink-2);
}
.p-tour__try {
  margin-top: 12px;
}
.p-tour__trybtn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 36px;
  padding: 0 14px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--r-full);
  background: var(--consult-gold);
  color: var(--consult-navy);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background .18s ease, transform .18s var(--ease);
}
.p-tour__trybtn:hover {
  background: var(--consult-gold-hover);
  transform: var(--hover-lift);
}
.p-tour__done {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--leaf-deep);
}
.p-tour__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid var(--border-subtle);
}
.p-tour__dots {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.p-tour__dot {
  width: 6px;
  height: 6px;
  border-radius: var(--r-full);
  background: var(--line);
  transition: width .2s var(--ease), background .2s ease;
}
.p-tour__dot.is-done {
  background: var(--leaf-line);
}
.p-tour__dot.is-on {
  width: 16px;
  background: var(--leaf);
}
.p-tour__acts {
  display: flex;
  align-items: center;
  gap: 8px;
}
.p-tour__btn {
  min-height: 36px;
  padding: 0 14px;
  border: 1px solid var(--line);
  border-radius: var(--r-full);
  background: var(--surface);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .18s ease, color .18s ease, background .18s ease;
}
.p-tour__btn:hover {
  border-color: var(--line-2);
  color: var(--ink);
}
.p-tour__btn--primary {
  border-color: transparent;
  background: var(--leaf-grad);
  color: var(--on-accent);
  font-weight: 600;
  box-shadow: var(--sh-primary);
}
.p-tour__btn--primary:hover {
  background: var(--leaf-grad-hover);
  color: var(--on-accent);
}
@media (prefers-reduced-motion: reduce) {
  .p-tour__mask,
  .p-tour__ring,
  .p-tour__card,
  .p-tour__dot,
  .p-tour__trybtn {
    transition: none;
  }
}
@media (max-width: 480px) {
  .p-tour__card {
    padding: 15px 16px 14px;
  }
  .p-tour__btn,
  .p-tour__trybtn {
    min-height: 40px;
  }
}
</style>
