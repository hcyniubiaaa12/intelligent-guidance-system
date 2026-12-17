<template>
  <div class="p-studio__wrap">
    <section class="p-studio" aria-label="画布直选导诊台">
    <!-- 左翼：编辑式欢迎抬头 + 零阻断 Bento 症状工坊 -->
    <div class="p-studio__left">
      <header class="p-studio__hero">
        <div class="p-studio__badge-row">
          <span class="p-studio__kicker">
            <span class="p-studio__dot" aria-hidden="true" />AI 智能导诊 · 循证科室匹配
          </span>
        </div>
        <div class="p-studio__headline">
          <span class="p-studio__emblem" aria-hidden="true">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
              <path
                d="M12 3.5c4.7 0 8.5 3.8 8.5 8.5s-3.8 8.5-8.5 8.5S3.5 16.7 3.5 12 7.3 3.5 12 3.5Z"
                stroke="currentColor"
                stroke-width="1.6"
                opacity=".25"
              />
              <path
                d="M4.5 12h3.4l2.1-4.2 3.6 8.4 2.1-4.2h3.8"
                stroke="currentColor"
                stroke-width="1.9"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </span>
          <div>
            <h2 class="p-studio__title">{{ headingText }}</h2>
            <p class="p-studio__lead">{{ leadText }}</p>
          </div>
        </div>
      </header>

      <!-- 状态 A：尚未定位部位 → 2×3 Bento 常见不适起步卡 + 全身直接输入入口 -->
      <div v-if="!locations.length" class="p-studio__guide">
        <div class="p-studio__sechead">
          <strong>常见不适快速起步</strong>
          <span class="p-studio__hovertip">点击或悬停人体图预览</span>
        </div>
        <div class="p-studio__bento">
          <button
            v-for="item in quickStarters"
            :key="item.word"
            type="button"
            class="p-studio__card"
            @pointerenter="onStarterEnter(item)"
            @pointerleave="onStarterLeave"
            @focus="onStarterEnter(item)"
            @blur="onStarterLeave"
            @click="onStarterPick(item)"
          >
            <span class="p-studio__cardic" aria-hidden="true">
              <svg v-if="item.region === 'abd'" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><circle cx="12" cy="12" r="8" /><path d="M9.5 11.5c1-1.2 4-1.2 5 0M9.5 15c1.5 1 3.5 1 5 0" /></svg>
              <svg v-else-if="item.region === 'head'" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><circle cx="12" cy="10.5" r="6.5" /><path d="M9 19.5h6" /></svg>
              <svg v-else-if="item.region === 'chest'" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M12 20s-7-4.5-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.5-7 10-7 10z" /></svg>
              <svg v-else-if="item.region === 'waist'" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M7 5c1.2 4 1.2 10 0 14M17 5c-1.2 4-1.2 10 0 14M8.5 12h7" /></svg>
              <svg v-else width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9"><circle cx="12" cy="12" r="8" /><circle cx="9.5" cy="10.5" r="1" fill="currentColor" /><circle cx="14.5" cy="13.5" r="1" fill="currentColor" /></svg>
            </span>
            <span class="p-studio__cardbd">
              <span class="p-studio__cardt">{{ item.label }}</span>
              <span class="p-studio__cards">{{ quickPickMeta(item.word) || item.word }}</span>
            </span>
            <span class="p-studio__cardarr" aria-hidden="true">→</span>
          </button>

          <button
            type="button"
            class="p-studio__card p-studio__card--free"
            @click="emit('focus-input')"
          >
            <span class="p-studio__cardic" aria-hidden="true">
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                <path d="M4 19.5h16M5.5 14.5 15 5l4 4-9.5 9.5H5.5v-4Z" />
              </svg>
            </span>
            <span class="p-studio__cardbd">
              <span class="p-studio__cardt">发热 / 说不清位置</span>
              <span class="p-studio__cards">直接输入症状描述</span>
            </span>
            <span class="p-studio__cardarr" aria-hidden="true">↘</span>
          </button>
        </div>
      </div>

      <!-- 状态 B：已定位部位 → 已选标签 + 一键左右侧切换 + 细分部位 + 感受/时长拼装 -->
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
          </div>
          <button type="button" class="p-studio__clear" @click="emit('clear')">清空重选</button>
        </div>

        <!-- 方位直选分段条（有对称/腹腰属性时直接呈现：不标 / 左侧 / 右侧 / 两侧） -->
        <div v-if="canSelectSide" class="p-studio__rowgroup">
          <span class="p-studio__rowlabel">{{ activeRegionLabel }}方位</span>
          <div class="p-studio__seg" role="group" :aria-label="`${activeRegionLabel}方位选择`">
            <button
              v-for="opt in SIDE_OPTIONS"
              :key="opt.value || 'none'"
              type="button"
              class="p-studio__segbtn"
              :class="{ 'is-on': activeSide === opt.value }"
              :aria-pressed="activeSide === opt.value"
              @click="setRegionSideDirect(opt.value)"
            >{{ opt.label }}</button>
          </div>
        </div>

        <!-- 细分部位直选（如头→眼/鼻/耳/咽/喉，腹→上腹/腹部/下腹） -->
        <div v-if="activeSubWords.length > 1" class="p-studio__rowgroup">
          <span class="p-studio__rowlabel">细分部位</span>
          <div class="p-studio__chips">
            <button
              v-for="w in activeSubWords"
              :key="w"
              type="button"
              class="p-studio__chip"
              :class="{ 'is-on': picked.includes(w) }"
              :aria-pressed="picked.includes(w)"
              @click="pickSubWord(w)"
            >{{ w }}</button>
          </div>
        </div>

        <!-- 感受与时长分层拼句（同步写入下方输入框） -->
        <div class="p-studio__followup">
          <div class="p-studio__sechead">
            <strong>伴随感受（选填 · 自动拼入主诉）</strong>
            <span>可继续点图多选</span>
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
          </div>
        </div>

        <div class="p-studio__followup">
          <div class="p-studio__sechead">
            <strong>持续时间</strong>
          </div>
          <div class="p-studio__chips">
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

    <!-- 右翼：高精密「画布直选」空间人体扫描舞台 -->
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
        <div class="p-studio__globals" aria-label="全身性不适">
          <button
            v-for="w in globalWords"
            :key="w"
            type="button"
            class="p-studio__globalbtn"
            :class="{ 'is-on': picked.includes(w) }"
            :aria-pressed="picked.includes(w)"
            @click="toggleGlobalWord(w)"
          >{{ w }}</button>
        </div>
        <button type="button" class="p-studio__zoom" @click="emit('open-detail')">全景细分图 ⤢</button>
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
  GLOBAL_WORDS,
  QUICK_PICKS,
  GUIDED_DURATIONS,
  quickPickMeta,
  suggestedFeelingsFor,
  buildGuidedSentence,
  regionById,
  regionOfWord,
  isGlobalWord,
  faceOfRegion,
  pickedWordsOf,
  sideOfRegion,
  visibleWords,
  clickOutcome,
  landingWord,
  declarationLocations,
  stateFromLocations
} from '../../utils/bodyMap'

/**
 * 首屏（空状态）：「空间瓷白 Bento」交互导诊台。
 *
 * 取消拦截型设计：患者既可以直接在下方输入任何症状直接开聊，
 * 也可以点选 2×3 Bento 起步卡或右侧交互式人体图，在工作台内直接完成部位、左右侧、
 * 细分器官（如眼/鼻/咽/上腹/下腹）及伴随感受/时长组合，实时同步进全能输入框。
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
const SIDE_OPTIONS = Object.freeze([
  { value: '', label: '不标' },
  { value: '左', label: '左侧' },
  { value: '右', label: '右侧' },
  { value: '两侧', label: '两侧' }
])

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
const globalWords = GLOBAL_WORDS
const durationOptions = GUIDED_DURATIONS
const suggestedFeelings = computed(() => suggestedFeelingsFor(locations.value))
const visibleHotspots = computed(() => (face.value === 'back' ? BACK_HOTSPOTS : FRONT_HOTSPOTS))

const activeRegionObj = computed(() => (actRegion.value ? regionById(actRegion.value) : null))
const activeRegionLabel = computed(() => {
  const words = pickedWordsOf(actRegion.value, picked.value)
  return words[0] || activeRegionObj.value?.label || '该部位'
})
const activeSubWords = computed(() => visibleWords(activeRegionObj.value, PARTS))

const headingText = computed(() => {
  if (!locations.value.length) return '您好，今天哪里不舒服？'
  return '已定位不适区域，可补充细节或直接发送'
})
const leadText = computed(() => {
  if (!locations.value.length) {
    return '点选身体部位或下方常见症状快速组合主诉，也可直接在底部输入框自由描述。'
  }
  return '已将选定部位同步至下方输入框；补充细分位置、感受与时长，可帮我更快帮您匹配科室。'
})

const readoutText = computed(() => {
  if (pointedLabel.value) return `点击选定：${pointedLabel.value}`
  if (locations.value.length) return `已选 ${locations.value.length} 处：${locations.value.join('、')}`
  return '点击身体部位定位'
})

const activeSide = computed(() => sideOfRegion(actRegion.value, sides.value))
const canSelectSide = computed(() =>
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

function pickSubWord(word) {
  const region = activeRegionObj.value
  if (!region || !word) return
  const currentWords = pickedWordsOf(region.id, picked.value)
  let nextPicked
  if (currentWords.includes(word)) {
    if (currentWords.length === 1) return
    nextPicked = picked.value.filter((w) => w !== word)
  } else {
    const firstIdx = picked.value.findIndex((w) => region.words.includes(w))
    const stripped = picked.value.filter((w) => !region.words.includes(w))
    if (firstIdx >= 0) {
      nextPicked = [...stripped.slice(0, firstIdx), word, ...stripped.slice(firstIdx)]
    } else {
      nextPicked = [...stripped, word]
    }
  }
  const nextFeelings = retainRelevantFeelings(nextPicked, feelings.value)
  emitUpdate(nextPicked, sides.value, nextFeelings, duration.value)
}

function toggleGlobalWord(word) {
  const exists = picked.value.includes(word)
  const nextPicked = exists
    ? picked.value.filter((w) => w !== word)
    : [...picked.value, word]
  const nextFeelings = retainRelevantFeelings(nextPicked, feelings.value)
  const nextDuration = nextPicked.length ? duration.value : ''
  emitUpdate(nextPicked, sides.value, nextFeelings, nextDuration)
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

function setRegionSideDirect(side) {
  const rid = actRegion.value
  if (!rid || isGlobalWord(pickedWordsOf(rid, picked.value)[0])) return
  const nextSides = { ...sides.value }
  if (side) nextSides[rid] = side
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
/* ---------- 首屏「空间瓷白 Bento」导诊工作台（全部颜色走 .patient-root 令牌） ---------- */
.p-studio__wrap {
  container-type: inline-size;
  width: 100%;
  max-width: 900px;
  margin: 0 auto;
}
.p-studio {
  display: grid;
  grid-template-columns: 1.28fr 0.92fr;
  width: 100%;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--r-2xl);
  box-shadow: var(--sh-studio);
  overflow: hidden;
}

.p-studio__left {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 20px;
  min-width: 0;
  padding: 28px 30px;
}

.p-studio__hero {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.p-studio__badge-row {
  display: flex;
  align-items: center;
}

.p-studio__kicker {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 4px 12px;
  border-radius: var(--r-full);
  background: var(--leaf-soft);
  border: 1px solid var(--leaf-line);
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: .03em;
  color: var(--leaf-deep);
}

.p-studio__dot {
  width: 6px;
  height: 6px;
  border-radius: var(--r-full);
  background: var(--leaf);
  box-shadow: 0 0 0 3px var(--leaf-glow);
}

.p-studio__headline {
  display: flex;
  align-items: flex-start;
  gap: 14px;
}

.p-studio__emblem {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  margin-top: 2px;
  border-radius: 14px;
  background: var(--leaf-grad);
  color: var(--on-accent);
  box-shadow: var(--sh-primary);
}

.p-studio__title {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -.02em;
  line-height: 1.28;
  color: var(--ink);
}

.p-studio__lead {
  margin-top: 5px;
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--ink-2);
}

.p-studio__guide {
  display: flex;
  flex-direction: column;
  gap: 14px;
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

/* 2×3 Bento 起步卡 */
.p-studio__bento {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.p-studio__card {
  display: flex;
  align-items: center;
  gap: 11px;
  min-height: 58px;
  padding: 10px 13px;
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  background: var(--surface-soft);
  text-align: left;
  font-family: var(--sans);
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease, box-shadow .18s ease, transform .18s var(--ease-out);
}

.p-studio__card:hover,
.p-studio__card:focus-visible {
  border-color: var(--leaf);
  background: var(--surface);
  box-shadow: var(--sh-raised);
  transform: translateY(-1px);
}

.p-studio__card--free {
  border-style: dashed;
  background: var(--surface);
}

.p-studio__cardic {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  background: var(--surface);
  border: 1px solid var(--border-subtle);
  color: var(--leaf);
  box-shadow: var(--sh-rest);
  transition: background .18s ease, color .18s ease, border-color .18s ease;
}

.p-studio__card:hover .p-studio__cardic {
  background: var(--leaf-soft);
  border-color: var(--leaf-line);
  color: var(--leaf-deep);
}

.p-studio__cardbd {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.p-studio__cardt {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--ink);
  line-height: 1.3;
}

.p-studio__cards {
  font-size: 11.5px;
  color: var(--ink-3);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.p-studio__cardarr {
  flex: none;
  font-size: 13px;
  color: var(--ink-3);
  transition: transform .18s var(--ease-out), color .18s ease;
}

.p-studio__card:hover .p-studio__cardarr {
  color: var(--leaf-deep);
  transform: translateX(2px);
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

.p-studio__clear {
  flex: none;
  min-height: 30px;
  padding: 2px 8px;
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

.p-studio__clear:hover {
  background: var(--surface);
}

/* 方位直选分段条 + 细分部位 */
.p-studio__rowgroup {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
}

.p-studio__rowlabel {
  flex: none;
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-2);
}

.p-studio__seg {
  display: inline-flex;
  padding: 3px;
  border-radius: var(--r-full);
  background: var(--rail-pill);
  gap: 2px;
}

.p-studio__segbtn {
  min-height: 30px;
  padding: 0 12px;
  border: 0;
  border-radius: var(--r-full);
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  font-weight: 500;
  color: var(--ink-2);
  cursor: pointer;
  transition: background .16s ease, color .16s ease, box-shadow .16s ease;
}

.p-studio__segbtn:hover { color: var(--leaf-deep); }

.p-studio__segbtn.is-on {
  background: var(--surface);
  color: var(--leaf-deep);
  font-weight: 700;
  box-shadow: var(--sh-pill);
}

.p-studio__followup {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.p-studio__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}

.p-studio__chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 36px;
  padding: 5px 13px;
  border: 1px solid var(--line);
  border-radius: var(--r-full);
  background: var(--surface-soft);
  color: var(--ink-2);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease, color .18s ease, transform .18s var(--ease-out), box-shadow .18s ease;
}

.p-studio__chip:hover {
  border-color: var(--leaf);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  transform: translateY(-1px);
}

.p-studio__chip.is-on {
  border-color: transparent;
  background: var(--leaf-grad);
  color: var(--on-accent);
  font-weight: 600;
  box-shadow: var(--sh-chip-on);
}

/* ---------- 右翼：空间人体扫描画布舞台 ---------- */
.p-studio__canvas {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: space-between;
  padding: 16px 18px 14px;
  background-image: var(--canvas-grid), var(--canvas-bg);
  background-size: 20px 20px, auto;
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
  backdrop-filter: blur(10px);
  -webkit-backdrop-filter: blur(10px);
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

/* 环绕人体的悬浮毛玻璃热点胶囊 */
.p-studio__spot {
  position: absolute;
  z-index: 3;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 28px;
  padding: 3px 10px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--r-full);
  background: var(--glass-chip);
  backdrop-filter: blur(10px);
  -webkit-backdrop-filter: blur(10px);
  box-shadow: var(--sh-pill);
  font-family: var(--sans);
  font-size: 11.5px;
  font-weight: 500;
  color: var(--ink-2);
  cursor: pointer;
  transition: background .18s ease, border-color .18s ease, color .18s ease, transform .18s var(--ease-out), box-shadow .18s ease;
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
  background: var(--leaf-grad);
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
}

.p-studio__globals {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.p-studio__globalbtn {
  min-height: 30px;
  padding: 0 11px;
  border: 1px solid var(--line);
  border-radius: var(--r-full);
  background: var(--glass-chip);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
  font-family: var(--sans);
  font-size: 11.5px;
  font-weight: 600;
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease, color .18s ease;
}

.p-studio__globalbtn:hover {
  border-color: var(--leaf);
  color: var(--leaf-deep);
  background: var(--surface);
}

.p-studio__globalbtn.is-on {
  border-color: transparent;
  background: var(--leaf);
  color: var(--on-accent);
}

.p-studio__zoom {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 32px;
  padding: 0 12px;
  border: 1px solid var(--line-2);
  border-radius: var(--r-full);
  background: var(--glass-chip);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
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

@container (max-width: 720px) {
  .p-studio {
    grid-template-columns: 1fr;
    border-radius: var(--r-xl);
  }
  .p-studio__left {
    padding: 22px 20px;
    gap: 16px;
  }
  .p-studio__canvas {
    border-left: 0;
    border-top: 1px solid var(--line);
    padding: 16px;
  }
  .p-studio__stage {
    min-height: 236px;
  }
  .p-studio__figure {
    width: 96px;
    height: 234px;
  }
}

@media (max-width: 760px) {
  .p-studio {
    grid-template-columns: 1fr;
    border-radius: var(--r-xl);
  }
  .p-studio__left {
    padding: 22px 20px;
    gap: 16px;
  }
  .p-studio__canvas {
    border-left: 0;
    border-top: 1px solid var(--line);
    padding: 16px;
  }
  .p-studio__stage {
    min-height: 236px;
  }
  .p-studio__figure {
    width: 96px;
    height: 234px;
  }
  .p-studio__hovertip {
    display: none;
  }
}

@media (max-width: 480px) {
  .p-studio__left {
    padding: 18px 14px;
    gap: 14px;
  }
  .p-studio__emblem {
    width: 38px;
    height: 38px;
    border-radius: 12px;
  }
  .p-studio__title {
    font-size: 20px;
  }
  .p-studio__bento {
    grid-template-columns: 1fr;
  }
  .p-studio__chip {
    min-height: 44px;
    padding: 6px 14px;
  }
  .p-studio__segbtn,
  .p-studio__facebtn,
  .p-studio__globalbtn,
  .p-studio__zoom,
  .p-studio__clear {
    min-height: 44px;
  }
  .p-studio__pillx {
    width: 32px;
    height: 32px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .p-studio__card,
  .p-studio__cardarr,
  .p-studio__chip,
  .p-studio__segbtn,
  .p-studio__readout,
  .p-studio__facebtn,
  .p-studio__spot,
  .p-studio__zoom {
    transition: none;
  }
}
</style>
