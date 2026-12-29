<template>
  <div class="p-studio__wrap">
    <section class="p-studio" :class="{ 'has-picks': hasPicks, 'is-expanded': expanded }" aria-label="描述不适">
      <div class="p-studio__left">
        <header :key="hasPicks" class="p-studio__head">
          <p class="p-studio__author">导诊助手</p>
          <h2 ref="titleEl" class="p-studio__title" tabindex="-1">{{ hasPicks ? '这个部位有什么感觉，持续多久了？' : sample ? '您提到“' + sample + '”，哪个部位不舒服？' : '您好，您哪里不舒服？' }}</h2>
          <p class="p-studio__lead">{{ hasPicks ? '可以点选下面的选项，也可以直接输入。' : '请先选一个部位，再补充具体情况。' }}</p>
        </header>

        <div v-if="!hasPicks" class="p-studio__guide">
          <h3 class="p-studio__sechead">{{ sample ? '不适部位' : '常见症状' }}</h3>
          <div class="p-studio__starters">
            <button
              v-for="item in quickStarters"
              :key="item.word"
              type="button"
              class="p-studio__starter"
              @pointerenter="onStarterEnter(item, $event)"
              @pointermove="moveLight"
              @pointerleave="onStarterLeave"
              @focus="onStarterEnter(item)"
              @blur="onStarterLeave"
              @click="onStarterPick(item)"
            >
              <SymptomIcon v-if="!sample" :part="item.region || 'skin'" />
              <span>{{ item.label }}</span>
            </button>
            <button type="button" class="p-studio__starter p-studio__zoom" aria-haspopup="dialog"
              @pointermove="moveLight" @click="emit('open-detail')">
              <SymptomIcon part="more" />
              <span>更多部位</span>
            </button>
          </div>
          <button type="button" class="p-studio__reveal" :aria-expanded="expanded" :aria-controls="figureId"
            @click="expanded = !expanded">
            {{ expanded ? '收起人体图' : '在人体图上选择' }}
            <svg width="16" height="16" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true">
              <path d="m4 7 6 6 6-6"/>
            </svg>
          </button>
        </div>

        <div v-else class="p-studio__followup">
          <div class="p-studio__picked">
            <div class="p-studio__pickedlist" aria-label="已选部位">
              <button
                v-for="(loc, idx) in locations"
                :key="loc"
                type="button"
                class="p-studio__pill"
                :aria-label="`移除 ${loc}`"
                @click="removeWordAt(picked[idx])"
              >
                <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m3 10 4.5 4.5L17 5" /></svg>
                {{ loc }}
                <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m5 5 10 10M15 5 5 15" /></svg>
              </button>
            </div>
            <div class="p-studio__edit">
              <button v-if="canCycleSide" type="button" class="p-studio__sidebtn"
                :aria-label="`切换${regionById(actRegion)?.label}的左右侧`" @click="onCycleSide">
                {{ activeSide ? `${sideLabel(activeSide)} · 换` : '标左右侧' }}
              </button>
              <button type="button" class="p-studio__clear" @click="emit('clear')">重选</button>
            </div>
          </div>
          <div>
            <h3 class="p-studio__sechead">有什么感觉</h3>
            <div class="p-studio__chips">
              <button v-for="f in suggestedFeelings" :key="f" type="button" class="p-studio__chip"
                :aria-pressed="feelings.includes(f)" @click="toggleFeeling(f)">{{ f }}</button>
            </div>
          </div>
          <div>
            <h3 class="p-studio__sechead">持续多久了</h3>
            <div class="p-studio__chips p-studio__times">
              <button v-for="d in durationOptions" :key="d" type="button" class="p-studio__chip"
                :aria-pressed="duration === d" @click="toggleDuration(d)">{{ d }}</button>
            </div>
          </div>
          <div class="p-studio__tools">
            <button type="button" class="p-studio__expand" :aria-expanded="expanded"
              :aria-controls="figureId" @click="expanded = !expanded">
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <circle cx="12" cy="5" r="3.4"/>
                <path d="m4 22 .7-8a4 4 0 0 1 3-3.6l2.3-.6m10 12.2-.7-8a4 4 0 0 0-3-3.6l-2.3-.6M8.5 16v6m7-6v6"/>
              </svg>
              {{ expanded ? '收起人体图' : '继续选部位' }}
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6"/></svg>
            </button>
            <button type="button" class="p-studio__zoom" aria-haspopup="dialog" @click="emit('open-detail')">
              更多部位
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 12h16m-6-6 6 6-6 6"/></svg>
            </button>
          </div>
        </div>
      </div>

      <div :id="figureId" class="p-studio__canvas">
        <div class="p-studio__faces p-switch" :class="{ 'is-second': face === 'back' }" role="tablist" aria-label="人体图正反面">
          <button
            v-for="f in FACES" :key="f.id" type="button" role="tab" class="p-studio__facebtn"
            :aria-selected="face === f.id" :tabindex="face === f.id ? 0 : -1"
            @click="switchFace(f.id)" @keydown="onFaceKey"
          >{{ f.label }}</button>
        </div>
        <div class="p-studio__stage">
          <div class="p-studio__figure">
            <HumanBodyFigure
              :face="face" :active="actRegion" :selected="isRegionSelected"
              :enabled="() => true" :side-of="regionSide" :preview="isRegionPreview"
              :show-sides="false" @select="onFigureSelect" @point="onFigurePoint"
            />
            <div class="p-studio__pins" role="group" aria-label="快捷部位标注">
              <div
                v-for="pin in calloutPins"
                :key="pin.id"
                class="p-studio__pin"
                :class="[`is-${pin.side}`, { 'is-on': isRegionSelected(pin.id), 'is-hov': isPinHovered(pin) }]"
                :style="{ '--pin-top': pin.top, '--pin-shift': `${(pin.dx / 200) * 100}%` }"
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
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, useId, watch } from 'vue'
import SymptomIcon from './SymptomIcon.vue'
import HumanBodyFigure from './HumanBodyFigure.vue'
import {
  PARTS,
  relevantFeelings,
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

const props = defineProps({
  sample: { type: String, default: '' },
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

const face = ref('front')
const figureId = useId()
const titleEl = ref(null)
const expanded = ref(false)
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

const hasPicks = computed(() => locations.value.length > 0)
// 已从首页带入症状且还没有部位时，只显示中性的部位选项，不追加快捷项的默认感受。
const locationsOnly = ['头', '咽', '喉', '胸', '腹部'].map(word => ({
  word, region: regionOfWord(word)?.id, label: word.length === 1 ? word + '部' : word
}))
const quickStarters = computed(() => props.sample ? locationsOnly : QUICK_PICKS)
const durationOptions = GUIDED_DURATIONS.slice(0, 3)
// 固定顺序，已选的其他部位感受保留在末尾，允许逐项取消。
const suggestedFeelings = computed(() => {
  const word = picked.value.at(-1)
  const quick = quickPickMeta(regionOfWord(word)?.label || word)
  return [...new Set([quick, ...suggestedFeelingsFor(locations.value), ...feelings.value])].filter(Boolean)
})
const calloutPins = computed(() => {
  const back = face.value === 'back'
  // 右侧三枚标注始终相隔至少 46px，避免短屏缩放后点中相邻部位。
  const chest = '24.5%'
  const specs = [
    { id: 'head', side: 'east', top: `min(6.4%, ${chest} - 46px)`, dx: 13 },
    { id: 'neck', side: 'west', top: '13.8%', dx: 9 },
    { id: back ? 'back' : 'chest', side: 'east', top: chest, dx: 19 },
    { id: 'arm', side: 'west', top: '36%', dx: 60 },
    { id: back ? 'waist' : 'abd', side: 'east', top: `max(39%, ${chest} + 46px)`, dx: 16 },
    { id: 'leg', side: 'west', top: '77%', dx: 27 }
  ]
  return specs.map(s => ({ ...s, label: regionById(s.id).label }))
})

function switchFace(id) {
  onPinLeave()
  preHoverFace.value = null
  face.value = id
}

function onFaceKey(event) {
  if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return
  event.preventDefault()
  const tabs = event.currentTarget.parentElement
  const target = event.key === 'Home' ? 'front' : event.key === 'End' ? 'back'
    : face.value === 'front' ? 'back' : 'front'
  switchFace(target)
  nextTick(() => tabs.querySelector('[aria-selected="true"]')?.focus())
}

// 在小屏收起选图时将焦点交还新问题，避免落到已卸载的按钮上。桌面可连续点击人体图。
watch(hasPicks, async selected => {
  expanded.value = false
  onPinLeave()
  const from = document.activeElement
  await nextTick()
  if (!from?.isConnected || !from.getClientRects().length || !selected) {
    titleEl.value?.focus({ preventScroll: true })
    titleEl.value?.scrollIntoView({ block: 'nearest' })
  }
})

function moveLight(event) {
  if (event.pointerType !== 'mouse' || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const button = event.currentTarget
  const box = button.getBoundingClientRect()
  button.style.setProperty('--spot-x', (event.clientX - box.left) + 'px')
  button.style.setProperty('--spot-y', (event.clientY - box.top) + 'px')
}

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

  const nextFeelings = relevantFeelings(nextPicked, feelings.value)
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

function onStarterEnter(item, event) {
  if (!item.region || event?.pointerType === 'touch') return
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
  const defaultFeel = props.sample ? '' : quickPickMeta(item.word)
  const nextFeelings = defaultFeel ? [defaultFeel] : []
  emitUpdate([item.word], {}, nextFeelings, '')
}

function removeWordAt(word) {
  if (!word) return
  const reg = regionOfWord(word)
  const nextPicked = picked.value.filter((w) => w !== word)
  const nextSides = { ...sides.value }
  if (reg && !pickedWordsOf(reg.id, nextPicked).length) delete nextSides[reg.id]
  const nextFeelings = relevantFeelings(nextPicked, feelings.value)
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
.p-studio__wrap {
  container-type: inline-size;
  width: 100%;
  max-width: var(--studio-width);
  margin-inline: auto;
}

.p-studio {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  align-items: center;
  gap: clamp(24px, 5cqi, 60px);
  padding-inline: 0;
}
.p-studio:not(.is-expanded) .p-studio__canvas { display: none; }
@container (min-width: 701px) {
  .p-studio.is-expanded { grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: start; }
  .p-studio.is-expanded .p-studio__starters { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
.p-studio__reveal {
  background: none;
  border: 0;
  display: inline-flex;
  gap: 8px;
  align-items: center;
  font-size: 14px;
  min-height: 44px;
  margin-top: 8px;
  letter-spacing: .05em;
  color: var(--navy);
}
.p-studio__reveal[aria-expanded="true"] svg { transform: rotate(180deg); }
.p-studio__author { margin-bottom: 9px; font-size: 13px; font-weight: 480; letter-spacing: .12em; color: var(--copper); }
.p-studio button {
  font-family: inherit;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.p-studio__left { min-width: 0; }
.p-studio__head { animation: p-arrive .36s var(--ease-out); }
.p-studio__title {
  font-size: clamp(18px, 2.55cqi, 27px);
  line-height: 1.6;
  letter-spacing: .04em;
  font-weight: 430;
  color: var(--ink);
}
.p-studio__title:focus { outline: none; }
.p-studio__lead {
  margin-top: 8px;
  font-size: clamp(15px, 1.72cqi, 18px);
  line-height: 1.65;
  color: var(--ink-2);
}
.p-studio__guide { margin-top: clamp(24px, 4dvh, 42px); }
.p-studio__sechead {
  margin-bottom: 14px;
  font-size: 15px;
  line-height: 1.45;
  font-weight: 480;
  letter-spacing: .06em;
}
.p-studio__starters {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
.p-studio__starter {
  --spot-x: 50%;
  --spot-y: 50%;
  display: flex;
  align-items: center;
  gap: clamp(10px, 1.55cqi, 16px);
  min-height: clamp(52px, 7.2dvh, 74px);
  padding: 0 clamp(14px, 2.3cqi, 26px);
  border: 1px solid var(--control-line);
  border-radius: var(--r-md);
  background: var(--surface-glass);
  color: var(--ink);
  font-size: clamp(15px, 1.75cqi, 18px);
  font-weight: 450;
  white-space: nowrap;
  transition: border-color .2s, background-color .2s, box-shadow .2s, transform .24s var(--ease-out);
}
.p-studio__starter svg {
  flex: none;
  width: clamp(24px, 3.2cqi, 32px);
  height: auto;
  color: var(--icon-accent);
  transition: transform .32s var(--spring);
}
@media (hover: hover) and (pointer: fine) {
  .p-studio__starter:hover {
    background: radial-gradient(106px circle at var(--spot-x) var(--spot-y), var(--leaf-soft), transparent), var(--surface);
    border-color: var(--leaf);
    box-shadow: var(--sh-control);
  }
  .p-studio__chip:hover { background: var(--surface-soft); border-color: var(--leaf-line); }
  .p-studio__edit button:hover, .p-studio__tools button:hover { color: var(--leaf-deep); }
}
@media (hover: hover) and (pointer: fine) and (prefers-reduced-motion: no-preference) {
  .p-studio__starter:hover { transform: translateY(-2px); }
  .p-studio__starter:hover svg { transform: scale(1.1) rotate(-4deg); }
}
@media (prefers-reduced-motion: no-preference) {
  .p-studio .p-studio__starter:active { transform: scale(.97); }
}
@media (pointer: fine) and (prefers-reduced-motion: no-preference) {
  .p-studio__chip:active { transform: scale(.97); }
}

/* 选择与输入使用同一份状态，不重复显示声明句。 */
.p-studio__followup {
  display: grid;
  gap: 20px;
  margin-top: 20px;
  animation: p-arrive .32s var(--ease-out);
}
.p-studio__followup .p-studio__sechead { margin-bottom: 10px; font-size: 16px; }
.p-studio__picked, .p-studio__pickedlist, .p-studio__chips, .p-studio__tools {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 9px;
  min-width: 0;
}
.p-studio__edit { margin-left: auto; display: flex; align-items: center; }
.p-studio__edit button, .p-studio__tools button, .p-studio__pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 40px;
  border: 0;
  background: transparent;
  color: var(--leaf);
  font-size: 14px;
  font-weight: 550;
}
.p-studio__sidebtn::after {
  content: '';
  height: 14px;
  width: 1px;
  background: var(--line-2);
  margin: 0 12px 0 5px;
}
.p-studio__pill, .p-studio__chip[aria-pressed="true"] {
  color: var(--leaf-deep);
  background: var(--leaf-soft);
  border: 1px solid var(--leaf);
  font-weight: 600;
}
.p-studio__pill {
  padding: 0 10px 0 12px;
  border-radius: var(--r-full);
  animation: p-pick .24s var(--spring);
}
.p-studio__pill svg, .p-studio__tools svg {
  width: 17px;
  height: 17px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.p-studio__chip {
  min-width: 60px;
  min-height: 40px;
  padding: 0 13px;
  border: 1px solid var(--control-line);
  border-radius: var(--r-sm);
  background: var(--surface);
  color: var(--ink);
  font-size: 14px;
  white-space: nowrap;
  transition: background-color .18s, color .18s, border-color .18s, transform .24s var(--ease-out);
}
.p-studio__times .p-studio__chip { flex: 1; max-width: 156px; }
.p-studio__tools { border-top: 1px solid var(--line); padding-top: 5px; }
.p-studio__tools .p-studio__expand { display: inline-flex; color: var(--ink); }
.p-studio__tools .p-studio__zoom { margin-left: auto; }

/* 人体图以同一纵横比和 SVG 热区缩放。标注层只让文字按钮响应点击。 */
.p-studio__canvas {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
  user-select: none;
  animation: p-arrive .4s var(--ease-out);
}
.p-studio__faces { width: 164px; }
.p-studio__stage {
  position: relative;
  isolation: isolate;
  width: 100%;
  display: grid;
  place-items: center;
}
.p-studio__stage::before, .p-studio__stage::after {
  content: '';
  position: absolute;
  z-index: -1;
  pointer-events: none;
  border-radius: 50%;
}
.p-studio__stage::before {
  width: min(104%, 54dvh);
  aspect-ratio: 1;
  background: var(--diagram-rings), var(--diagram-halo);
}
.p-studio__stage::after {
  width: 58%;
  height: 7%;
  bottom: -1%;
  background: var(--diagram-shadow);
}
.p-studio__figure {
  position: relative;
  height: clamp(298px, min(53dvh, 50cqi), 534px);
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
  width: calc(50% - var(--pin-shift) + clamp(82px, 10cqi, 108px));
  min-height: 40px;
  display: flex;
  align-items: center;
  pointer-events: none;
}
.p-studio__pin.is-west { right: calc(50% + var(--pin-shift)); }
.p-studio__pin.is-east { left: calc(50% + var(--pin-shift)); flex-direction: row-reverse; }
.p-studio__pinpill {
  flex: none;
  min-width: 54px;
  min-height: 40px;
  padding: 0 7px;
  border: 1px solid transparent;
  border-radius: var(--r-sm);
  background: transparent;
  font-size: 15px;
  font-weight: 550;
  line-height: 1;
  color: var(--ink);
  white-space: nowrap;
  cursor: pointer;
  pointer-events: auto;
  transition: background .18s, color .18s, border-color .18s;
}
.p-studio__pinline {
  flex: 1;
  height: 1px;
  background: var(--pin-line);
  transition: background .18s;
}
.p-studio__pindot {
  flex: none;
  width: 9px;
  height: 9px;
  border-radius: var(--r-full);
  border: 1.5px solid var(--surface);
  background: var(--pin-dot);
  box-shadow: var(--pin-dot-ring);
  transition: background .18s, box-shadow .18s, transform .25s var(--spring);
}
.p-studio__pin.is-hov:not(.is-on) .p-studio__pinpill {
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  border-color: var(--leaf-line);
}
.p-studio__pin.is-hov:not(.is-on) .p-studio__pinline { background: var(--pin-line-on); }
.p-studio__pin.is-hov:not(.is-on) .p-studio__pindot {
  background: var(--pin-dot-on);
  box-shadow: var(--pin-dot-ring-on);
}
.p-studio__pin.is-on .p-studio__pinpill {
  background: var(--body-sel-soft);
  border-color: var(--body-sel-line);
  color: var(--body-sel-deep);
  font-weight: 650;
}
.p-studio__pin.is-on .p-studio__pinline { background: var(--pin-line-sel); }
.p-studio__pin.is-on .p-studio__pindot {
  background: var(--body-sel);
  box-shadow: var(--pin-dot-sel-ring);
}
@media (prefers-reduced-motion: no-preference) {
  .p-studio__pin.is-hov:not(.is-on) .p-studio__pindot { transform: scale(1.2); }
  .p-studio__pin.is-on .p-studio__pindot { transform: scale(1.1); }
}
@keyframes p-pick {
  from { opacity: 0; transform: scale(.92); }
  to { opacity: 1; transform: scale(1); }
}

/* 收起人体图后把余量分给问题间距，让发送按钮保持在同一高度。 */
@media (max-width: 767px) {
  .p-studio__wrap:has(.has-picks:not(.is-expanded)) { display: grid; flex-grow: 1; }
}
@container (max-width: 700px) {
  .p-studio { grid-template-columns: 1fr; gap: clamp(12px, 2.6dvh, 24px); padding: 0; }
  .p-studio__title { font-size: clamp(16px, 4.5cqi, 21px); }
  .p-studio__lead { font-size: 14px; margin-top: 4px; }
  .p-studio__guide { margin-top: 18px; }
  .p-studio__guide .p-studio__sechead { display: none; }
  .p-studio__starters { grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 9px; }
  .p-studio__starter {
    min-height: 46px;
    font-size: 14px;
    gap: 7px;
    padding: 0 4px;
    justify-content: center;
    border-radius: var(--r-sm);
  }
  .p-studio__starter svg { width: 22px; }
  .p-studio__canvas { gap: 11px; }
  .p-studio__figure { height: clamp(240px, calc(100dvh - 553px), 372px); }
  .p-studio__stage::before { width: min(98%, 360px, max(240px, 100dvh - 542px)); }
  .p-studio__stage::after { width: min(54%, 210px); }
  .p-studio__pin { width: calc(50% - var(--pin-shift) + 57px); }
  .p-studio__pinpill { font-size: 14px; min-height: 44px; min-width: 46px; }
  .p-studio__followup { flex-grow: 1; align-content: space-between; margin-top: 16px; gap: 20px; }
  .p-studio__chip, .p-studio__pill, .p-studio__edit button, .p-studio__tools button { min-height: 44px; }
  .p-studio__tools { padding-block: 3px; border-bottom: 1px solid var(--line); }
  .p-studio__expand svg:last-child { transition: transform .22s var(--ease-out); }
  .is-expanded .p-studio__expand svg:last-child { transform: rotate(180deg); }
  .has-picks:not(.is-expanded) .p-studio__canvas { display: none; }
  .has-picks:not(.is-expanded) { align-items: stretch; }
  .has-picks:not(.is-expanded) .p-studio__left { display: flex; flex-direction: column; }
  @container chat-stage (min-height: 760px) {
    .p-studio__followup { margin-top: 22px; }
    .p-studio__followup .p-studio__sechead { font-size: 17px; margin-bottom: 14px; }
    .p-studio__followup .p-studio__chip {
      min-width: 68px;
      min-height: 48px;
      font-size: 15px;
      padding-inline: 16px;
    }
    .p-studio__tools { padding-block: 6px; }
  }
}
@container (max-width: 344px) {
  .p-studio__starters { gap: 6px; }
  .p-studio__starter { font-size: 13px; gap: 4px; }
  .p-studio__starter svg { width: 18px; }
  .p-studio__followup .p-studio__chip { padding-inline: 9px; font-size: 13px; }
  .p-studio__lead { font-size: 13px; }
  .p-studio__pin { width: calc(50% - var(--pin-shift) + 50px); }
  .p-studio__followup { gap: 14px; }
}
@container (max-width: 279px) {
  .p-studio__starters { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .p-studio__figure { height: 240px; }
}
@media (max-height: 675px) {
  .p-studio__guide { margin-top: 12px; }
  .p-studio__followup { gap: 12px; margin-top: 10px; }
  .p-studio__followup .p-studio__sechead { margin-bottom: 6px; }
}

@container chat-stage (max-height: 700px) {
  .has-picks .p-studio__lead { display: none; }
  .p-studio__followup { gap: 13px; margin-top: 12px; }
  .p-studio__followup .p-studio__sechead { margin-bottom: 7px; font-size: 15px; }
  .p-studio__author { margin-bottom: 6px; }
}
@container chat-stage (max-height: 380px) {
  .p-studio__lead, .p-studio__author { display: none; }
  .p-studio__guide { margin-top: 8px; }
}

/* 小屏选好部位后，优先留出完整的输入框和发送键。 */
@container chat-stage (max-width: 559px) and (max-height: 610px) {
  .has-picks .p-studio__lead { display: none; }
  .p-studio__followup { margin-top: 8px; gap: 8px; }
}

@media (pointer: coarse) {
  .p-studio__chip, .p-studio__pill, .p-studio__edit button, .p-studio__tools button, .p-studio__pinpill {
    min-height: 44px;
    min-width: 44px;
    justify-content: center;
  }
  .p-studio__chip { min-width: 60px; }
}
@media (max-height: 500px) {
  @container (min-width: 520px) {
    .p-studio:not(.has-picks).is-expanded {
      grid-template-columns: minmax(0, 1.08fr) minmax(236px, 1fr);
      gap: 12px;
      padding-inline: 0;
    }
    .p-studio__title { font-size: 18px; }
    .p-studio__lead { font-size: 13px; margin-top: 4px; }
    .p-studio__guide .p-studio__sechead { display: none; }
    .p-studio__starters { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
    .p-studio__starter { min-height: 46px; justify-content: center; gap: 7px; padding: 0 6px; font-size: 14px; }
    .p-studio__starter svg { width: 21px; }
    .p-studio__canvas { gap: 11px; }
    .p-studio__figure { height: clamp(240px, 100dvh - 120px, 340px); }
    .p-studio__stage::before { width: min(98%, 100dvh - 108px); }
    .p-studio__pin { width: calc(50% - var(--pin-shift) + 55px); }
    .p-studio__pinpill { min-width: 46px; font-size: 14px; }
  }
}
</style>
