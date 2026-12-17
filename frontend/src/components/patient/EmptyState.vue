<template>
  <div class="p-studio__wrap">
    <!-- 顶部居中引导抬头：一眼看清当前第几步与操作指引 -->
    <header class="p-studio__head">
      <span class="p-studio__steppill">第 1 步 · 描述不适</span>
      <h2 class="p-studio__title">{{ headingText }}</h2>
      <p class="p-studio__lead">{{ leadText }}</p>
    </header>

    <!-- 极简双区引导卡：左选症状与感受，右看干净人体图 -->
    <section class="p-studio" aria-label="描述不适引导卡">
      <div class="p-studio__left">
        <!-- 状态 A：未选部位 → 5 颗清晰单行常见症状胶囊 + 1 句自由输入入口 -->
        <div v-if="!locations.length" class="p-studio__guide">
          <div class="p-studio__sechead">常见症状 · 点一下快速开始</div>
          <div class="p-studio__chips">
            <button
              v-for="item in quickStarters"
              :key="item.word"
              type="button"
              class="p-studio__starter"
              @pointerenter="onStarterEnter(item)"
              @pointerleave="onStarterLeave"
              @focus="onStarterEnter(item)"
              @blur="onStarterLeave"
              @click="onStarterPick(item)"
            >
              <span class="p-studio__starterdot" aria-hidden="true" />
              <span>{{ item.label }}</span>
            </button>
          </div>
          <button
            type="button"
            class="p-studio__freebtn"
            @click="emit('focus-input')"
          >
            发热、乏力或说不清位置？直接打字描述 →
          </button>
        </div>

        <!-- 状态 B：已选部位 → 部位摘要 + 可选感受/时长 + 明确下一步提示 -->
        <div v-else class="p-studio__guide">
          <div class="p-studio__picked">
            <div class="p-studio__pickedlist">
              <span v-for="(loc, idx) in locations" :key="`${loc}-${idx}`" class="p-studio__pill">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" aria-hidden="true"><path d="M4 12.5l5 5L20 6.5" /></svg>
                <span>{{ loc }}</span>
                <button
                  type="button"
                  class="p-studio__pillx"
                  :aria-label="`移除 ${loc}`"
                  @click="removeWordAt(picked[idx])"
                >×</button>
              </span>
              <button
                v-if="canCycleSide"
                type="button"
                class="p-studio__sidebtn"
                title="切换左 / 右 / 两侧"
                @click="onCycleSide"
              >
                {{ activeSide ? `${sideLabel(activeSide)} · 换` : '标左/右侧' }}
              </button>
            </div>
            <button type="button" class="p-studio__clear" @click="emit('clear')">重选</button>
          </div>

          <div class="p-studio__followup">
            <div class="p-studio__sechead">补充感受或时间（选填，点一下自动填入）</div>
            <div class="p-studio__chips">
              <button
                v-for="f in suggestedFeelings"
                :key="f"
                type="button"
                class="p-studio__chip"
                :class="{ 'is-on': feelings.includes(f) }"
                :aria-pressed="feelings.includes(f)"
                @click="toggleFeeling(f)"
              >{{ f }}</button>
              <button
                v-for="d in durationOptions"
                :key="d"
                type="button"
                class="p-studio__chip"
                :class="{ 'is-on': duration === d }"
                :aria-pressed="duration === d"
                @click="toggleDuration(d)"
              >{{ d }}</button>
            </div>
          </div>

          <p class="p-studio__nextcue">
            <span aria-hidden="true">↓</span>
            <span>已填入下方输入框，点右下角 ↑ 按钮即可开始</span>
          </p>
        </div>
      </div>

      <!-- 右翼：纯净留白人体图，无杂乱热点/网格干扰 -->
      <div class="p-studio__canvas">
        <div class="p-studio__top">
          <span class="p-studio__readout" :class="{ 'is-active': Boolean(pointedLabel) }">
            {{ readoutText }}
          </span>
          <div class="p-studio__faces" role="tablist" aria-label="人体图正反面">
            <button
              v-for="f in FACES"
              :key="f.id"
              type="button"
              role="tab"
              class="p-studio__facebtn"
              :class="{ 'is-on': face === f.id }"
              :aria-selected="face === f.id"
              @click="face = f.id"
            >{{ f.label }}</button>
          </div>
        </div>

        <div class="p-studio__stage">
          <div class="p-studio__figure">
            <HumanBodyFigure
              :face="face"
              :active="actRegion"
              :selected="isRegionSelected"
              :enabled="() => true"
              :side-of="regionSide"
              :preview="isRegionPreview"
              :show-sides="false"
              @select="onFigureSelect"
              @point="onFigurePoint"
            />
            <div class="p-studio__pins" role="group" aria-label="快捷部位标注">
              <div
                v-for="pin in calloutPins"
                :key="pin.id"
                class="p-studio__pin"
                :class="[`is-${pin.side}`, { 'is-on': isRegionSelected(pin.id), 'is-hov': isPinHovered(pin) }]"
                :style="{ '--pin-top': `${(pin.y / 420) * 100}%`, '--pin-shift': `${(pin.dx / 200) * 100}%` }"
              >
                <button
                  type="button"
                  class="p-studio__pinpill"
                  :aria-pressed="isRegionSelected(pin.id)"
                  @pointerenter="onPinEnter(pin)"
                  @pointerleave="onPinLeave"
                  @focus="onPinEnter(pin)"
                  @blur="onPinLeave"
                  @click="onFigureSelect(pin.id, { side: null })"
                >{{ pin.label }}</button>
                <i class="p-studio__pinline" aria-hidden="true" />
                <b class="p-studio__pindot" aria-hidden="true" />
              </div>
            </div>
          </div>
        </div>

        <div class="p-studio__bot">
          <button type="button" class="p-studio__zoom" @click="emit('open-detail')">
            细分部位（五官 / 上下腹等）→
          </button>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import HumanBodyFigure from './HumanBodyFigure.vue'
import {
  PARTS,
  FEELINGS,
  QUICK_PICKS,
  GUIDED_DURATIONS,
  quickPickMeta,
  suggestedFeelingsFor,
  buildGuidedSentence,
  cycleRegionSide,
  regionById,
  regionOfWord,
  isGlobalWord,
  faceOfRegion,
  pickedWordsOf,
  sideOfRegion,
  sideLabel,
  clickOutcome,
  landingWord,
  declarationLocations,
  stateFromLocations
} from '../../utils/bodyMap'

/**
 * 首屏（空状态）：极简强引导的第 1 步接诊卡。
 *
 * 居中问候语直白说明动作，卡片左半区只放常见症状或补充感受，
 * 右半区只留干净交互式人体图＋「细分部位」入口，避免视觉过载，让焦点始终落在下一步动作上。
 */
const props = defineProps({
  stage: {
    type: String,
    default: 'awaiting',
    validator: (v) => ['awaiting', 'locked'].includes(v)
  },
  parts: {
    type: Object,
    default: () => ({ locations: [], sentence: '', feelings: [], duration: '' })
  }
})
const emit = defineEmits(['change', 'clear', 'open-detail', 'focus-input'])

const FACES = Object.freeze([
  { id: 'front', label: '正面' },
  { id: 'back', label: '背面' }
])
const SIDE_ELIGIBLE_REGIONS = new Set(['shoulder', 'arm', 'hand', 'leg', 'knee', 'foot', 'abd', 'waist', 'hip'])

const face = ref('front')
const actRegion = ref(null)
const pointedLabel = ref(null)
const previewRegion = ref(null)
const preHoverFace = ref(null)

const restored = computed(() => stateFromLocations(props.parts?.locations || [], []))
const picked = computed(() => restored.value.picked)
const sides = computed(() => restored.value.sides)
const feelings = computed(() => (Array.isArray(props.parts?.feelings) ? props.parts.feelings : []))
const duration = computed(() => (typeof props.parts?.duration === 'string' ? props.parts.duration : ''))
const locations = computed(() => declarationLocations(picked.value, sides.value))

const quickStarters = QUICK_PICKS
const durationOptions = GUIDED_DURATIONS.slice(0, 3)
const suggestedFeelings = computed(() => suggestedFeelingsFor(locations.value).slice(0, 4))
const calloutPins = computed(() => {
  const specs = face.value === 'front'
    ? [
        { id: 'head', side: 'west', y: 26, dx: 16 },
        { id: 'neck', side: 'east', y: 58, dx: 11 },
        { id: 'chest', side: 'west', y: 96, dx: 22 },
        { id: 'arm', side: 'east', y: 148, dx: 56 },
        { id: 'abd', side: 'west', y: 168, dx: 18 },
        { id: 'leg', side: 'east', y: 262, dx: 24 }
      ]
    : [
        { id: 'head', side: 'west', y: 26, dx: 16 },
        { id: 'neck', side: 'east', y: 58, dx: 11 },
        { id: 'back', side: 'west', y: 96, dx: 22 },
        { id: 'arm', side: 'east', y: 148, dx: 56 },
        { id: 'waist', side: 'west', y: 168, dx: 18 },
        { id: 'leg', side: 'east', y: 262, dx: 24 }
      ]
  return specs.map((s) => ({ ...s, label: regionById(s.id)?.label || s.id }))
})

const headingText = computed(() => {
  if (!locations.value.length) return '您好，今天哪里不舒服？'
  return `已选「${locations.value.join('、')}」，补充症状后点击下方发送`
})
const leadText = computed(() => {
  if (!locations.value.length) {
    return '点选常见症状或身体部位，也可以直接在底部输入框打字'
  }
  return '可点选感受或时长快速拼句，或在输入框补充细节'
})

const readoutText = computed(() => {
  if (pointedLabel.value) return `点击选择：${pointedLabel.value}`
  if (locations.value.length) return '可继续点图多选'
  return '点身体部位定位'
})

const activeSide = computed(() => sideOfRegion(actRegion.value, sides.value))
const canCycleSide = computed(() =>
  Boolean(actRegion.value && SIDE_ELIGIBLE_REGIONS.has(actRegion.value) && pickedWordsOf(actRegion.value, picked.value).length)
)

watch(picked, (next) => {
  const regIds = next.map((w) => regionOfWord(w)?.id).filter(Boolean)
  if (!regIds.length) {
    actRegion.value = null
    return
  }
  if (!actRegion.value || !regIds.includes(actRegion.value)) {
    actRegion.value = regIds[regIds.length - 1]
  }
  if (regIds.every((id) => faceOfRegion(id) === 'back')) {
    face.value = 'back'
  }
}, { immediate: true })

function isRegionSelected(id) {
  return pickedWordsOf(id, picked.value).length > 0
}
function isRegionPreview(id) {
  return previewRegion.value === id
}
function regionSide(id) {
  return sideOfRegion(id, sides.value)
}

function retainRelevantFeelings(nextPicked, curFeelings) {
  if (!nextPicked.length) return []
  const allowed = new Set([...FEELINGS])
  for (const w of nextPicked) {
    for (const f of suggestedFeelingsFor([w])) allowed.add(f)
  }
  return curFeelings.filter((f) => allowed.has(f))
}

function emitUpdate(nextPicked, nextSides, nextFeelings, nextDuration) {
  const nextLocations = declarationLocations(nextPicked, nextSides)
  emit('change', {
    locations: nextLocations,
    sentence: buildGuidedSentence(nextPicked, nextFeelings, nextSides, nextDuration),
    feelings: nextFeelings,
    duration: nextDuration
  })
}

function onFigureSelect(id, meta = {}) {
  const region = regionById(id)
  if (!region) return
  const wasSelected = isRegionSelected(id)
  const outcome = clickOutcome({
    selected: wasSelected,
    current: sideOfRegion(id, sides.value),
    clicked: meta.side || null
  })

  let nextPicked
  const nextSides = { ...sides.value }
  if (!outcome.keep) {
    nextPicked = picked.value.filter((w) => !region.words.includes(w))
    delete nextSides[id]
  } else {
    if (wasSelected) {
      nextPicked = [...picked.value]
    } else {
      const word = landingWord(id, PARTS)
      if (!word) return
      nextPicked = [...picked.value, word]
    }
    if (outcome.side !== undefined) nextSides[id] = outcome.side
    actRegion.value = id
  }

  const nextFeelings = retainRelevantFeelings(nextPicked, feelings.value)
  const nextDuration = nextPicked.length ? duration.value : ''
  emitUpdate(nextPicked, nextSides, nextFeelings, nextDuration)
}

function onFigurePoint(label) {
  pointedLabel.value = label || null
}

function isPinHovered(pin) {
  if (previewRegion.value === pin.id) return true
  if (!pointedLabel.value) return false
  const bare = pointedLabel.value.replace(/^(左|右|两侧)/, '')
  return regionOfWord(bare)?.id === pin.id
}

function onPinEnter(pin) {
  previewRegion.value = pin.id
  pointedLabel.value = pin.label
}

function onPinLeave() {
  previewRegion.value = null
  pointedLabel.value = null
}

function onStarterEnter(item) {
  if (!item.region) return
  previewRegion.value = item.region
  pointedLabel.value = item.word
  const targetFace = faceOfRegion(item.region)
  if (targetFace !== face.value) {
    preHoverFace.value = face.value
    face.value = targetFace
  }
}

function onStarterLeave() {
  previewRegion.value = null
  pointedLabel.value = null
  if (preHoverFace.value) {
    face.value = preHoverFace.value
    preHoverFace.value = null
  }
}

function onStarterPick(item) {
  previewRegion.value = null
  pointedLabel.value = null
  preHoverFace.value = null
  if (item.region) {
    face.value = faceOfRegion(item.region)
    actRegion.value = item.region
  } else {
    actRegion.value = null
  }
  const defaultFeel = quickPickMeta(item.word)
  const nextFeelings = defaultFeel ? [defaultFeel] : []
  emitUpdate([item.word], {}, nextFeelings, '')
}

function removeWordAt(word) {
  if (!word) return
  const reg = regionOfWord(word)
  const nextPicked = picked.value.filter((w) => w !== word)
  const nextSides = { ...sides.value }
  if (reg && !pickedWordsOf(reg.id, nextPicked).length) delete nextSides[reg.id]
  const nextFeelings = retainRelevantFeelings(nextPicked, feelings.value)
  const nextDuration = nextPicked.length ? duration.value : ''
  emitUpdate(nextPicked, nextSides, nextFeelings, nextDuration)
}

function onCycleSide() {
  const rid = actRegion.value
  if (!rid || isGlobalWord(pickedWordsOf(rid, picked.value)[0])) return
  const nextSides = { ...sides.value }
  const nextSide = cycleRegionSide(nextSides[rid] || '')
  if (nextSide) nextSides[rid] = nextSide
  else delete nextSides[rid]
  emitUpdate(picked.value, nextSides, feelings.value, duration.value)
}

function toggleFeeling(f) {
  const next = feelings.value.includes(f)
    ? feelings.value.filter((x) => x !== f)
    : [...feelings.value, f]
  emitUpdate(picked.value, sides.value, next, duration.value)
}

function toggleDuration(d) {
  const next = duration.value === d ? '' : d
  emitUpdate(picked.value, sides.value, feelings.value, next)
}
</script>

<style scoped>
/* ---------- 首屏：极简强引导接诊卡（全部色值走 .patient-root 令牌） ---------- */
.p-studio__wrap {
  container-type: inline-size;
  width: 100%;
  max-width: 740px;
  margin: 0 auto;
}

.p-studio__head {
  text-align: center;
  margin-bottom: 20px;
  padding: 0 8px;
}

.p-studio__steppill {
  display: inline-flex;
  align-items: center;
  padding: 4px 12px;
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  border: 1px solid var(--leaf-line);
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: .04em;
  color: var(--leaf-deep);
}

.p-studio__title {
  margin-top: 10px;
  font-size: 26px;
  font-weight: 700;
  letter-spacing: -.02em;
  line-height: 1.3;
  color: var(--ink);
}

.p-studio__lead {
  margin-top: 6px;
  font-size: 14px;
  line-height: 1.65;
  color: var(--ink-2);
}

.p-studio {
  display: grid;
  grid-template-columns: 1.08fr 0.92fr;
  width: 100%;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--r-xl);
  box-shadow: var(--sh-studio);
  overflow: hidden;
}

.p-studio__left {
  display: flex;
  flex-direction: column;
  justify-content: center;
  min-width: 0;
  padding: 28px 28px;
}

.p-studio__guide {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.p-studio__sechead {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-2);
}

.p-studio__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 9px;
}

/* 常见症状单行胶囊：克制留白，悬停即预览对应部位 */
.p-studio__starter {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 40px;
  padding: 0 16px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-full);
  background: var(--surface);
  color: var(--ink);
  font-family: var(--sans);
  font-size: 13.5px;
  font-weight: 500;
  box-shadow: var(--sh-rest);
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease, color .18s ease, transform .18s var(--ease-out);
}

.p-studio__starterdot {
  width: 6px;
  height: 6px;
  border-radius: var(--r-full);
  background: var(--leaf-line);
  transition: background .18s ease;
}

.p-studio__starter:hover,
.p-studio__starter:focus-visible {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  transform: translateY(-1px);
}

.p-studio__starter:hover .p-studio__starterdot,
.p-studio__starter:focus-visible .p-studio__starterdot {
  background: var(--leaf);
}

.p-studio__freebtn {
  align-self: flex-start;
  min-height: 36px;
  padding: 4px 2px;
  border: 0;
  background: transparent;
  font-family: var(--sans);
  font-size: 13px;
  font-weight: 500;
  color: var(--ink-2);
  cursor: pointer;
  text-decoration: underline dashed var(--line-2);
  text-underline-offset: 4px;
  transition: color .18s ease;
}

.p-studio__freebtn:hover {
  color: var(--leaf-deep);
}

/* 已选部位状态横幅 */
.p-studio__picked {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 12px;
  border-radius: var(--r-md);
  background: var(--leaf-soft);
  border: 1px solid var(--leaf-line);
}

.p-studio__pickedlist {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.p-studio__pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 8px 4px 11px;
  border-radius: var(--r-full);
  background: var(--surface);
  color: var(--leaf-deep);
  font-size: 13px;
  font-weight: 600;
  box-shadow: var(--sh-rest);
}

.p-studio__pillx {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  padding: 0;
  border: 0;
  border-radius: var(--r-full);
  background: none;
  color: var(--ink-3);
  font-size: 15px;
  line-height: 1;
  cursor: pointer;
}

.p-studio__pillx:hover {
  background: var(--hover-soft);
  color: var(--ink);
}

.p-studio__sidebtn,
.p-studio__clear {
  flex: none;
  min-height: 30px;
  padding: 2px 9px;
  border: 0;
  border-radius: var(--r-full);
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 600;
  color: var(--leaf-deep);
  cursor: pointer;
  white-space: nowrap;
  transition: background .15s ease;
}

.p-studio__sidebtn:hover,
.p-studio__clear:hover {
  background: var(--surface);
}

.p-studio__followup {
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.p-studio__chip {
  display: inline-flex;
  align-items: center;
  min-height: 36px;
  padding: 0 14px;
  border: 1px solid var(--line);
  border-radius: var(--r-full);
  background: var(--surface-soft);
  color: var(--ink-2);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease, color .18s ease;
}

.p-studio__chip:hover {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}

.p-studio__chip.is-on {
  border-color: transparent;
  background: var(--leaf-grad);
  color: var(--on-accent);
  font-weight: 600;
  box-shadow: var(--sh-chip-on);
}

.p-studio__nextcue {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 12px;
  border-radius: var(--r-sm);
  background: var(--surface-soft);
  font-size: 12.5px;
  font-weight: 600;
  color: var(--leaf-deep);
}

/* ---------- 右翼：纯净留白人体图画布 ---------- */
.p-studio__canvas {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: space-between;
  padding: 18px 20px 16px;
  background: var(--surface-soft);
  border-left: 1px solid var(--border-subtle);
  user-select: none;
}

.p-studio__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
}

.p-studio__readout {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-2);
  transition: color .18s ease;
}

.p-studio__readout.is-active {
  color: var(--leaf-deep);
}

.p-studio__faces {
  flex: none;
  display: inline-flex;
  padding: 3px;
  border-radius: var(--r-full);
  background: var(--glass-pill-bg);
}

.p-studio__facebtn {
  min-height: 28px;
  padding: 0 11px;
  border: 0;
  border-radius: var(--r-full);
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  color: var(--ink-2);
  cursor: pointer;
  transition: background .18s ease, color .18s ease, box-shadow .18s ease;
}

.p-studio__facebtn.is-on {
  background: var(--surface);
  color: var(--leaf-deep);
  font-weight: 700;
  box-shadow: var(--sh-pill);
}

.p-studio__stage {
  position: relative;
  isolation: isolate;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  flex: 1;
  min-height: 296px;
  margin: 8px 0;
}

.p-studio__stage::before {
  content: '';
  position: absolute;
  inset: -4px 4%;
  z-index: -1;
  background: var(--diagram-halo);
  pointer-events: none;
}

.p-studio__figure {
  position: relative;
  width: auto;
  height: 288px;
  aspect-ratio: 200 / 420;
}

.p-studio__pins {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.p-studio__pin {
  --pin-top: 0%;
  --pin-shift: 0%;
  position: absolute;
  top: var(--pin-top);
  transform: translateY(-50%);
  width: calc(50% - var(--pin-shift) + 52px);
  min-height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: flex-start;
  gap: 0;
  pointer-events: none;
}

.p-studio__pin.is-west {
  right: calc(50% + var(--pin-shift));
}

.p-studio__pin.is-east {
  left: calc(50% + var(--pin-shift));
  flex-direction: row-reverse;
}

.p-studio__pinpill {
  flex: none;
  padding: 5px 8px;
  border: 1px solid transparent;
  border-radius: var(--r-xs);
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  color: var(--ink-2);
  white-space: nowrap;
  cursor: pointer;
  pointer-events: auto;
  transition: background .15s ease, border-color .15s ease, color .15s ease, box-shadow .15s ease;
}

.p-studio__pinline {
  flex: 1;
  min-width: 10px;
  height: 1px;
  background: var(--pin-line);
  transition: background .15s ease;
}

.p-studio__pindot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: var(--r-full);
  border: 1.5px solid var(--surface);
  background: var(--pin-dot);
  box-shadow: var(--pin-dot-ring);
  transition: background .15s ease, box-shadow .15s ease, transform .15s ease;
}

.p-studio__pinpill:hover,
.p-studio__pinpill:focus-visible,
.p-studio__pin.is-hov:not(.is-on) .p-studio__pinpill {
  background: var(--pin-pill-bg);
  color: var(--leaf-deep);
  font-weight: 600;
  box-shadow: var(--sh-rest);
}

.p-studio__pin.is-hov:not(.is-on) .p-studio__pinline {
  background: var(--pin-line-on);
}

.p-studio__pin.is-hov:not(.is-on) .p-studio__pindot {
  background: var(--pin-dot-on);
  box-shadow: var(--pin-dot-ring-on);
}

.p-studio__pin.is-on .p-studio__pinpill {
  background: var(--body-sel-soft);
  border-color: var(--body-sel-line);
  color: var(--body-sel-deep);
  font-weight: 700;
  box-shadow: var(--sh-rest);
}

.p-studio__pin.is-on .p-studio__pinline {
  background: var(--pin-line-sel);
  height: 1.5px;
}

.p-studio__pin.is-on .p-studio__pindot {
  background: var(--body-sel);
  box-shadow: var(--pin-dot-sel-ring);
  transform: scale(1.12);
}

.p-studio__bot {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
}

.p-studio__zoom {
  min-height: 32px;
  padding: 4px 12px;
  border: 0;
  border-radius: var(--r-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: color .18s ease, background .18s ease;
}

.p-studio__zoom:hover {
  color: var(--leaf-deep);
  background: var(--surface);
}

@container (max-width: 680px) {
  .p-studio {
    grid-template-columns: 1fr;
  }
  .p-studio__left {
    padding: 22px 20px;
  }
  .p-studio__canvas {
    border-left: 0;
    border-top: 1px solid var(--border-subtle);
    padding: 16px 18px;
  }
  .p-studio__stage {
    min-height: 256px;
  }
  .p-studio__figure {
    width: auto;
    height: 252px;
  }
}

@media (max-width: 760px) {
  .p-studio__title {
    font-size: 22px;
  }
  .p-studio__lead {
    font-size: 13px;
  }
  .p-studio__left {
    padding: 20px 16px;
  }
  .p-studio__pin {
    min-height: 36px;
    width: calc(50% - var(--pin-shift) + 48px);
  }
  .p-studio__pinpill {
    min-height: 32px;
  }
  .p-studio__starter,
  .p-studio__chip,
  .p-studio__freebtn,
  .p-studio__facebtn,
  .p-studio__sidebtn,
  .p-studio__clear,
  .p-studio__zoom {
    min-height: 44px;
  }
  .p-studio__pillx {
    width: 32px;
    height: 32px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .p-studio__starter,
  .p-studio__chip,
  .p-studio__facebtn,
  .p-studio__zoom,
  .p-studio__pinpill,
  .p-studio__pinline,
  .p-studio__pindot {
    transition: none;
  }
}
</style>
