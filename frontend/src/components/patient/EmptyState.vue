<template>
  <section class="p-studio" aria-label="画布直选导诊台">
    <!-- 左翼：导诊伙伴迎宾 + 上下文二拍引导 -->
    <div class="p-studio__left">
      <div class="p-studio__welcome">
        <div class="p-studio__portrait">
          <img :src="guideArt" alt="导诊员" width="104" height="136">
        </div>
        <div class="p-studio__greet">
          <span class="p-studio__kicker">
            <span class="p-studio__dot" aria-hidden="true" />导诊伙伴 · 第一步定位症状
          </span>
          <h2 class="p-studio__title">{{ headingText }}</h2>
          <p class="p-studio__lead">{{ leadText }}</p>
        </div>
      </div>

      <!-- 等待态：5 颗常见不适起步胶囊（悬停实时预览右侧部位，点击直接锁部位并带入高频感受） -->
      <div v-if="stage === 'awaiting'" class="p-studio__guide">
        <div class="p-studio__sechead">
          <strong>常见不适快速起步</strong>
          <span>悬停可预览位置 · 点击即选</span>
        </div>
        <div class="p-studio__chips">
          <button
            v-for="item in quickStarters"
            :key="item.word"
            type="button"
            class="p-studio__chip"
            @pointerenter="onStarterEnter(item)"
            @pointerleave="onStarterLeave"
            @focus="onStarterEnter(item)"
            @blur="onStarterLeave"
            @click="onStarterPick(item)"
          >
            <svg v-if="item.region === 'abd'" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="8" /><path d="M9.5 11.5c1-1.2 4-1.2 5 0M9.5 15c1.5 1 3.5 1 5 0" /></svg>
            <svg v-else-if="item.region === 'head'" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="10.5" r="6.5" /><path d="M9 19.5h6" /></svg>
            <svg v-else-if="item.region === 'chest'" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 20s-7-4.5-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.5-7 10-7 10z" /></svg>
            <svg v-else-if="item.region === 'waist'" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M7 5c1.2 4 1.2 10 0 14M17 5c-1.2 4-1.2 10 0 14M8.5 12h7" /></svg>
            <svg v-else width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><circle cx="12" cy="12" r="8" /><circle cx="9.5" cy="10.5" r="1" fill="currentColor" /><circle cx="14.5" cy="13.5" r="1" fill="currentColor" /></svg>
            <span>{{ item.label }}</span>
          </button>
        </div>
      </div>

      <!-- 已锁定态：已选位置胶囊（支持逐条删与方位切换）+ 部位专属高频感受与时长快选 -->
      <div v-else class="p-studio__guide">
        <div class="p-studio__picked">
          <div class="p-studio__pickedlist">
            <template v-if="locations.length">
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
                {{ activeSide ? `方位：${sideLabel(activeSide)}` : '+ 标左右侧' }}
              </button>
            </template>
            <span v-else class="p-studio__pill">
              <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" aria-hidden="true"><path d="M4 12.5l5 5L20 6.5" /></svg>
              <span>已切换为直接描述模式</span>
            </span>
          </div>
          <button type="button" class="p-studio__clear" @click="emit('clear')">清空重选</button>
        </div>

        <div v-if="locations.length" class="p-studio__followup">
          <div class="p-studio__sechead">
            <strong>顺便点选感受与时长（自动拼入主诉，选填）</strong>
            <span>可继续点右图多选</span>
          </div>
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
      </div>
    </div>

    <!-- 右翼：高审美「画布直选」空间人体舞台 -->
    <div class="p-studio__canvas">
      <div class="p-studio__rings" aria-hidden="true" />

      <div class="p-studio__top">
        <span class="p-studio__readout" :class="{ 'is-active': Boolean(pointedLabel || locations.length) }">
          <span class="p-studio__rdot" aria-hidden="true" />
          <span class="p-studio__rtext">{{ readoutText }}</span>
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
        <button
          v-for="spot in visibleHotspots"
          :key="spot.id"
          type="button"
          class="p-studio__spot"
          :class="[`p-studio__spot--${spot.pos}`, { 'is-on': isHotspotActive(spot) }]"
          @pointerenter="onSpotEnter(spot)"
          @pointerleave="onSpotLeave"
          @focus="onSpotEnter(spot)"
          @blur="onSpotLeave"
          @click="onHotspotClick(spot)"
        >
          <i aria-hidden="true" />
          <span>{{ spot.label }}</span>
        </button>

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
        </div>
      </div>

      <div class="p-studio__bot">
        <span>可多选 · 点哪半边记哪侧</span>
        <button type="button" class="p-studio__zoom" @click="emit('open-detail')">细分部位 ⤢</button>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import guideArt from '../../assets/patient/guide-assistant.png'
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
 * 首屏（空状态）：「画布直选」交互引导工作台。
 *
 * 左翼以温和陪伴的导诊员形象配合上下文二拍引导（未选时给常见不适起步，点中部位后自动切换该部位专属高频感受与时长）；
 * 右翼为同心解剖标尺环托起的交互式人体画布，患者可直接点选多处、切换正反面并自动识别左右侧；
 * 也可随时点击右下角「细分部位」唤起完整双栏浮层处理上腹/下腹/五官等细分或直接描述出口。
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
const emit = defineEmits(['change', 'clear', 'open-detail'])

const FACES = Object.freeze([
  { id: 'front', label: '正面' },
  { id: 'back', label: '背面' }
])
const SIDE_ELIGIBLE_REGIONS = new Set(['shoulder', 'arm', 'hand', 'leg', 'knee', 'foot', 'abd', 'waist', 'hip'])

const FRONT_HOTSPOTS = Object.freeze([
  { id: 'head', label: '头部', pos: 'head', matchIds: ['head'] },
  { id: 'chest', label: '胸口', pos: 'chest', matchIds: ['chest'] },
  { id: 'abd', label: '腹部', pos: 'abd', matchIds: ['abd'] },
  { id: 'arm', label: '上肢', pos: 'arm', matchIds: ['arm'] },
  { id: 'leg', label: '腿膝', pos: 'leg', matchIds: ['leg', 'knee'] }
])
const BACK_HOTSPOTS = Object.freeze([
  { id: 'neck', label: '后颈', pos: 'head', matchIds: ['neck'] },
  { id: 'back', label: '后背', pos: 'back', matchIds: ['back'] },
  { id: 'waist', label: '腰部', pos: 'waist', matchIds: ['waist'] },
  { id: 'leg', label: '下肢', pos: 'leg', matchIds: ['leg'] }
])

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
const suggestedFeelings = computed(() => suggestedFeelingsFor(locations.value))
const visibleHotspots = computed(() => (face.value === 'back' ? BACK_HOTSPOTS : FRONT_HOTSPOTS))

const headingText = computed(() => {
  if (props.stage === 'awaiting') return '您好，今天哪里不舒服？'
  return locations.value.length ? '收到位置，补充两句感受就能开始' : '收到，可以直接用文字描述'
})
const leadText = computed(() => {
  if (props.stage === 'awaiting') return '直接在右侧人体图上点一下不舒服的位置，我来帮您判断更适合挂哪个科。'
  return locations.value.length
    ? '点选下方标签可快速拼好第一句话，剩下来的伴随细节我会顺着问您。'
    : '直接在下方输入发热、乏力或说不清位置的不适感受，我边听边为您判断；也可随时点击右侧人体图补充部位。'
})

const readoutText = computed(() => {
  if (pointedLabel.value) return `点击选定：${pointedLabel.value}`
  if (locations.value.length) return `已选 ${locations.value.length} 处：${locations.value.join('、')}`
  return '直接点身体部位'
})

const activeSide = computed(() => sideOfRegion(actRegion.value, sides.value))
const canCycleSide = computed(() => Boolean(actRegion.value && SIDE_ELIGIBLE_REGIONS.has(actRegion.value)))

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
function isHotspotActive(spot) {
  return spot.matchIds.some((id) => isRegionSelected(id))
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

function onHotspotClick(spot) {
  onFigureSelect(spot.id, { part: 'c', side: null })
}

function onFigurePoint(label) {
  pointedLabel.value = label || null
}

function onSpotEnter(spot) {
  previewRegion.value = spot.id
  pointedLabel.value = spot.label
}

function onSpotLeave() {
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
/* ---------- 首屏「画布直选」导诊工作台（全部视觉色值走 .patient-root 令牌） ---------- */
.p-studio {
  display: grid;
  grid-template-columns: 1.24fr 0.96fr;
  width: 100%;
  max-width: 800px;
  margin: 0 auto;
  background: var(--surface);
  border: 1px solid var(--border-subtle);
  border-radius: var(--r-xl);
  box-shadow: var(--sh-studio);
  overflow: hidden;
}

.p-studio__left {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 22px;
  min-width: 0;
  padding: 26px 28px;
}

.p-studio__welcome {
  display: flex;
  align-items: flex-end;
  gap: 18px;
}

.p-studio__portrait {
  position: relative;
  flex: none;
  width: 108px;
  height: 136px;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}

.p-studio__portrait::before {
  content: '';
  position: absolute;
  left: 4px;
  right: 4px;
  bottom: 0;
  height: 104px;
  border-radius: var(--r-full) var(--r-full) var(--r-md) var(--r-md);
  background: var(--arch-bg);
  border: 1px solid var(--border-arch);
}

.p-studio__portrait img {
  position: relative;
  z-index: 1;
  width: 104px;
  height: 136px;
  object-fit: contain;
  object-position: bottom center;
  display: block;
  filter: drop-shadow(var(--sh-avatar));
}

.p-studio__greet {
  flex: 1;
  min-width: 0;
  padding-bottom: 4px;
}

.p-studio__kicker {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: .04em;
  color: var(--leaf-deep);
}

.p-studio__dot {
  width: 6px;
  height: 6px;
  border-radius: var(--r-full);
  background: var(--leaf);
  box-shadow: 0 0 0 3px var(--leaf-glow);
}

.p-studio__title {
  margin-top: 6px;
  font-size: 22px;
  font-weight: 600;
  line-height: 1.35;
  color: var(--ink);
}

.p-studio__lead {
  margin-top: 6px;
  font-size: 13.5px;
  line-height: 1.68;
  color: var(--ink-2);
}

.p-studio__guide {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.p-studio__sechead {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: var(--ink-3);
}

.p-studio__sechead strong {
  color: var(--ink-2);
  font-weight: 600;
}

.p-studio__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.p-studio__chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 36px;
  padding: 5px 13px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-full);
  background: var(--surface);
  color: var(--ink-2);
  font-family: var(--sans);
  font-size: 12.5px;
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease, color .18s ease, transform .18s ease, box-shadow .18s ease;
}

.p-studio__chip svg {
  flex: none;
  color: var(--leaf);
}

.p-studio__chip:hover {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  transform: translateY(-1px);
}

.p-studio__chip.is-on {
  border-color: var(--leaf);
  background: var(--leaf);
  color: var(--on-accent);
  font-weight: 600;
  box-shadow: var(--sh-chip-on);
}

.p-studio__chip.is-on svg {
  color: var(--on-accent);
}

/* 已选部位状态横幅 */
.p-studio__picked {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 13px;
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
  padding: 3px 8px 3px 10px;
  border-radius: var(--r-full);
  background: var(--surface);
  color: var(--leaf-deep);
  font-size: 12.5px;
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
  padding: 2px 6px;
  border: 0;
  background: none;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 600;
  color: var(--leaf-deep);
  cursor: pointer;
  white-space: nowrap;
}

.p-studio__sidebtn:hover,
.p-studio__clear:hover {
  text-decoration: underline;
}

.p-studio__followup {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

/* ---------- 右翼：空间人体画布舞台 ---------- */
.p-studio__canvas {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: space-between;
  padding: 16px 18px 14px;
  background: var(--canvas-bg);
  border-left: 1px solid var(--line);
  overflow: hidden;
  user-select: none;
}

.p-studio__rings {
  position: absolute;
  top: 50%;
  left: 50%;
  width: 224px;
  height: 224px;
  transform: translate(-50%, -50%);
  border-radius: var(--r-full);
  border: 1px solid var(--ring-line);
  pointer-events: none;
}

.p-studio__rings::after {
  content: '';
  position: absolute;
  inset: -34px;
  border-radius: var(--r-full);
  border: 1px dashed var(--ring-line-dash);
}

.p-studio__top {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
}

.p-studio__readout {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  max-width: 196px;
  padding: 4px 11px;
  border-radius: var(--r-full);
  background: var(--glass-chip);
  border: 1px solid var(--line);
  box-shadow: var(--sh-pill);
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-2);
  transition: border-color .18s ease, background .18s ease, color .18s ease;
}

.p-studio__readout.is-active {
  border-color: var(--leaf-line);
  background: var(--surface);
  color: var(--leaf-deep);
}

.p-studio__rdot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: var(--r-full);
  background: var(--leaf);
}

.p-studio__rtext {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.p-studio__faces {
  flex: none;
  display: inline-flex;
  padding: 2.5px;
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
  font-weight: 600;
  box-shadow: var(--sh-pill);
}

.p-studio__stage {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  flex: 1;
  min-height: 274px;
  margin: 4px 0;
}

.p-studio__figure {
  position: relative;
  z-index: 2;
  width: 114px;
  height: 278px;
}

/* 环绕人体的悬浮热点胶囊 */
.p-studio__spot {
  position: absolute;
  z-index: 3;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 28px;
  padding: 3px 9px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--r-full);
  background: var(--glass-chip);
  box-shadow: var(--sh-pill);
  font-family: var(--sans);
  font-size: 11.5px;
  color: var(--ink-2);
  cursor: pointer;
  transition: background .18s ease, border-color .18s ease, color .18s ease, transform .18s ease, box-shadow .18s ease;
}

.p-studio__spot i {
  width: 5px;
  height: 5px;
  border-radius: var(--r-full);
  background: var(--leaf-line);
  transition: background .18s ease;
}

.p-studio__spot:hover,
.p-studio__spot.is-on {
  border-color: var(--leaf);
  background: var(--leaf);
  color: var(--on-accent);
  font-weight: 600;
  transform: scale(1.04);
  box-shadow: var(--sh-chip-on);
}

.p-studio__spot:hover i,
.p-studio__spot.is-on i {
  background: var(--on-accent);
}

.p-studio__spot--head { top: 8%; left: 6px; }
.p-studio__spot--chest { top: 27%; right: 6px; }
.p-studio__spot--abd { top: 43%; left: 4px; }
.p-studio__spot--arm { top: 47%; right: 4px; }
.p-studio__spot--leg { bottom: 15%; left: 8px; }
.p-studio__spot--back { top: 28%; left: 6px; }
.p-studio__spot--waist { top: 44%; right: 6px; }

.p-studio__bot {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  font-size: 11.5px;
  color: var(--ink-3);
}

.p-studio__zoom {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 32px;
  padding: 0 11px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-full);
  background: var(--glass-chip);
  color: var(--leaf-deep);
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease, box-shadow .18s ease;
}

.p-studio__zoom:hover {
  border-color: var(--leaf);
  background: var(--surface);
  box-shadow: var(--sh-pill);
}

@media (max-width: 720px) {
  .p-studio {
    grid-template-columns: 1fr;
  }
  .p-studio__left {
    padding: 20px 18px;
    gap: 16px;
  }
  .p-studio__canvas {
    border-left: 0;
    border-top: 1px solid var(--line);
    padding: 14px 16px;
  }
  .p-studio__stage {
    min-height: 232px;
  }
  .p-studio__figure {
    width: 96px;
    height: 234px;
  }
}

@media (max-width: 480px) {
  .p-studio__left {
    padding: 18px 14px;
    gap: 14px;
  }
  .p-studio__welcome {
    gap: 12px;
  }
  .p-studio__portrait {
    width: 84px;
    height: 108px;
  }
  .p-studio__portrait::before {
    height: 82px;
  }
  .p-studio__portrait img {
    width: 80px;
    height: 108px;
  }
  .p-studio__title {
    font-size: 19px;
  }
  .p-studio__chip {
    min-height: 44px;
    padding: 6px 14px;
  }
  .p-studio__facebtn,
  .p-studio__zoom,
  .p-studio__sidebtn,
  .p-studio__clear {
    min-height: 44px;
  }
  .p-studio__pillx {
    width: 32px;
    height: 32px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .p-studio__chip,
  .p-studio__readout,
  .p-studio__facebtn,
  .p-studio__spot,
  .p-studio__zoom {
    transition: none;
  }
}
</style>
