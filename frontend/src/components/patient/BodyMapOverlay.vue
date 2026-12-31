<template>
  <Transition name="p-fade">
    <div v-if="open" class="p-overlay p-overlay--xl p-overlay--tall" @click.self="close">
      <div
        ref="dialogEl"
        class="p-overlay__box p-map__box"
        role="dialog"
        tabindex="-1"
        aria-modal="true"
        aria-labelledby="body-map-title"
        aria-describedby="body-map-sub"
        @keydown="onDialogKeydown"
      >
        <header class="p-overlay__head">
          <div>
            <div id="body-map-title" ref="titleEl" class="p-overlay__title" tabindex="-1">选择不适部位</div>
            <p id="body-map-sub" class="p-overlay__sub">请至少选择一处，感受可以稍后补充。</p>
          </div>
          <button type="button" class="p-overlay__close" aria-label="关闭人体图" @click="close">×</button>
        </header>

        <div class="p-map__bd">
          <div class="p-map__fig">
            <div class="p-map__figurehead">
              <!-- 悬停/聚焦/按触某一块时，这里显示**这块的命名**（图上写什么，这里就报什么）；
                   没指向时回落引导语。刻意**不加 aria-live**：区域按钮本身已经播报了区域名，
                   加上会让聚焦某块时被重复播报一遍。 -->
              <span class="p-map__pointer" :class="{ 'is-on': !!pointedLabel }">{{ pointedLabel || '点一下不舒服的位置' }}</span>
              <span class="p-map__count" aria-live="polite">{{ state.picked.length ? `已选 ${state.picked.length} 个部位` : '可多选' }}</span>
            </div>
            <div v-if="isMobile" class="p-switch p-map__tabs" :class="{ 'is-second': state.view === 'back' }" role="tablist" aria-label="人体图正反面">
              <button v-for="face in FACES" :key="face.id" type="button" role="tab" :aria-selected="state.view === face.id" :tabindex="state.view === face.id ? 0 : -1" @click="state = { ...state, view: face.id }" @keydown="onFaceTabKey($event, face.id)">{{ face.label }}</button>
            </div>
            <div class="p-map__canvas">
              <figure v-for="face in visibleFaces" :key="face.id" class="p-map__face">
                <HumanBodyFigure
                  :face="face.id"
                  :active="state.view === face.id ? state.act : null"
                  :selected="isRegionSelected"
                  :enabled="isRegionEnabled"
                  :side-of="regionSide"
                  @select="(id, meta) => activate(id, face.id, meta)"
                  @point="onPoint"
                />
                <figcaption :class="{ 'is-on': state.view === face.id && state.act }">{{ face.label }}</figcaption>
              </figure>
            </div>
            <div class="p-map__legend" aria-hidden="true">
              <span><i />未选</span><span><i class="is-selected" />已选</span><span><i class="is-active" />正在编辑</span><span><i class="is-disabled" />暂不可选</span>
            </div>
            <div class="p-map__global">
              <span>其他部位</span>
              <div class="p-map__chips">
                <button v-for="w in globalWords" :key="w" type="button" class="p-map__chip" :class="{ 'is-on': state.picked.includes(w) }" :aria-pressed="state.picked.includes(w)" @click="pick(w)">{{ w }}</button>
              </div>
            </div>
          </div>

          <div class="p-map__pick">
            <div v-if="pickedItems.length" class="p-map__pickedbox" aria-label="已选部位与感觉">
              <h3 class="p-map__lb">已选 <em>{{ pickedItems.length }} 项 · 点 × 逐条删</em></h3>
              <div class="p-map__picked">
                <span v-for="item in pickedItems" :key="item.key" class="p-map__pill" :class="`p-map__pill--${item.kind}`">
                  {{ item.text }}<button type="button" class="p-map__x" :aria-label="`移除 ${item.text}`" @click="item.remove()">×</button>
                </span>
                <button type="button" class="p-map__clear" @click="clearState">全部清空</button>
              </div>
            </div>
            <section ref="locationEl" class="p-map__sec" :class="{ 'is-pulse': locationPulse }">
              <button class="p-map__mobilehead" type="button" :aria-expanded="mobileOpen.location" aria-controls="body-map-location" @click="toggleSection('location')">
                <span>具体位置 <em>{{ recordedLabel }}</em></span><span aria-hidden="true">{{ mobileOpen.location ? '−' : '+' }}</span>
              </button>
              <!-- 标题写的是**这块实际会记下的词**（不是区域展示名）：图上写「腿」、这里就报「腿」，
                   患者不必去猜"下肢"和"腿"是不是一回事。 -->
              <h3 class="p-map__lb">具体位置 <em>{{ recordedLabel }}</em></h3>
              <div id="body-map-location" v-show="!isMobile || mobileOpen.location" class="p-map__sectionbody">
                <div v-if="!activeRegion" class="p-map__hintbox">
                  <svg width="24" height="28" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><ellipse cx="12" cy="4.6" rx="2.6" ry="2.9"/><path d="M8.2 8.6c1.1-.6 2.4-.9 3.8-.9s2.7.3 3.8.9c1 .5 1.5 1.5 1.5 2.6v4.2c0 .6-.5 1-1 1h-.6l-.5 5.6c-.1.6-.6 1-1.2 1h-4c-.6 0-1.1-.4-1.2-1l-.5-5.6h-.6c-.5 0-1-.4-1-1v-4.2c0-1.1.5-2.1 1.5-2.6z"/></svg>
                  <span>请先在图上点选不适部位</span>
                </div>
                <div v-else-if="!subWords.length" class="p-map__hint">这个部位暂时不可选，请选择其他不适部位。</div>
                <div v-else class="p-map__chips"><button v-for="w in subWords" :key="w" type="button" class="p-map__chip" :class="{ 'is-on': state.picked.includes(w), 'is-current': recordedWords.includes(w) }" :aria-pressed="state.picked.includes(w)" @click="pick(w)">{{ w }}</button></div>
              </div>
            </section>
            <section class="p-map__sec">
              <button class="p-map__mobilehead" type="button" :aria-expanded="mobileOpen.side" aria-controls="body-map-side" @click="toggleSection('side')"><span>哪一侧 <em>{{ sideTarget }}</em></span><span aria-hidden="true">{{ mobileOpen.side ? '−' : '+' }}</span></button>
              <h3 class="p-map__lb">哪一侧 <em>{{ sideTarget }}</em></h3>
              <div id="body-map-side" v-show="!isMobile || mobileOpen.side" class="p-map__sectionbody">
                <!-- 三颗常驻：作用于**正在编辑的那一块**（标题报"哪一块 · 哪一侧"），
                     实心那颗就是它现在的方位；点实心那颗 = 改回"不标"。
                     三颗都在才保证 右侧 / 两侧 永远一点可达（工单 10 的"只显示一颗"已由工单 12 退回）。 -->
                <div class="p-map__chips"><button v-for="s in SIDES" :key="s" type="button" class="p-map__chip" :class="{ 'is-on': actSide === s }" :aria-pressed="actSide === s" :disabled="!state.act" @click="setSide(s)">{{ sideLabel(s) }}</button></div>
                <p class="p-map__hint">{{ sideHint }}</p>
              </div>
            </section>
            <section class="p-map__sec">
              <button class="p-map__mobilehead" type="button" :aria-expanded="mobileOpen.feeling" aria-controls="body-map-feeling" @click="toggleSection('feeling')"><span>什么感觉 <em>选填 · 可多选</em></span><span aria-hidden="true">{{ mobileOpen.feeling ? '−' : '+' }}</span></button>
              <h3 class="p-map__lb">什么感觉 <em>选填 · 可多选</em></h3>
              <div id="body-map-feeling" v-show="!isMobile || mobileOpen.feeling" class="p-map__sectionbody">
                <div class="p-map__chips"><button v-for="f in FEELINGS" :key="f" type="button" class="p-map__chip" :class="{ 'is-on': state.feelings.includes(f), 'is-unsure': f === '说不上来' }" :aria-pressed="state.feelings.includes(f)" @click="state = selectFeeling(state, f)">{{ f }}</button></div>
                <p class="p-map__hint">没有合适的感觉，可以稍后补充。</p>
              </div>
            </section>
          </div>
        </div>

        <footer class="p-overlay__foot p-map__ft">
          <p class="p-map__preview" aria-live="polite"><span class="p-map__previewk">您的描述</span><b>{{ previewText }}</b></p>
          <div class="p-map__acts">
            <button type="button" class="p-map__prime" :disabled="!canFill" @click="fill">确认部位 <span aria-hidden="true">→</span></button>
          </div>
        </footer>
      </div>
    </div>
  </Transition>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { trapDialogTab } from '../../utils/dialogFocus'
import HumanBodyFigure from './HumanBodyFigure.vue'
import {
  PARTS, GLOBAL_WORDS, FEELINGS, SIDES, NO_LOCATION_HINT, regionById, regionOfWord,
  buildGuidedSentence, relevantFeelings, sideLabel, declarationLocations, visibleWords,
  regionHasWords, landingWord, faceOfRegion, pickedWordsOf, sideOfRegion, setRegionSide,
  clickOutcome, emptyState, selectWord, selectFeeling, removeWord, removeFeeling, clearAll, stateFromLocations
} from '../../utils/bodyMap'

const props = defineProps({
  open: { type: Boolean, default: false },
  preset: { type: Object, default: null },
  /** 上次已提交的声明（{ locations, feelings }）：重开时回显，避免患者看到空白图 */
  initial: { type: Object, default: null },
  /** 对话中复用确认操作的草稿拼接规则，独立预览页仍显示图上的选择。 */
  describe: Function
})
const emit = defineEmits(['update:open', 'submit'])
const FACES = [{ id: 'front', label: '正面' }, { id: 'back', label: '背面' }]
// 词表由人体图自己持有（`PARTS`）：**不调后端、没有加载态**——它跟术语表没有关系，
// 也就没有"加载中 / 取不到 / 全被停用"这三种状态要照顾。
const state = ref(emptyState())
// 时长由对话输入区管理。打开人体图补选或重选部位时沿用草稿里的时长。
const duration = computed(() => props.preset?.word ? '' : (props.initial?.duration || ''))
const isMobile = ref(false)
const locationPulse = ref(false)
const pointedLabel = ref(null)
const locationEl = ref(null)
const mobileOpen = ref({ location: true, side: false, feeling: false })
const dialogEl = ref(null)
const titleEl = ref(null)
const restoreFocus = ref(null)
let previousOverflow = ''
let locked = false
let returnRoot = null
let openSeq = 0
let resizeObserver = null
let pulseTimer = null
const activeRegion = computed(() => state.value.act ? regionById(state.value.act) : null)
const subWords = computed(() => visibleWords(activeRegion.value, PARTS))
// 「具体位置」栏的标题要报**这块实际记下的词**，而不是一个书面区域名（书上叫"下肢"、图上是"腿"）。
// 注意与 landingWord 的区别：landingWord 是"点了会**将要**落下的词"，recorded 是"**已经**记下的词"。
const recordedWords = computed(() => pickedWordsOf(state.value.act, state.value.picked))
// 方位是**每块一份**（`sideOfRegion(区域id)`），「哪一侧」那三颗作用于**正在编辑的那一块**：
// 这样中心块（腹 / 胸 / 头…没有左右半边）也能带方位——点腹部、再点「左侧」⇒ 左腹部。
const actSide = computed(() => sideOfRegion(state.value.act, state.value.sides))
const sideTarget = computed(() => {
  if (!state.value.act) return '选填'
  const word = recordedWords.value[0] || ''
  return `${word} · ${actSide.value ? sideLabel(actSide.value) : '选填'}`
})
const sideHint = computed(() => state.value.act
  ? '点图上哪半边就记哪一侧；两边都点就是「两侧」'
  : '先在图上点一块位置，再来标方位')
const recordedLabel = computed(() => {
  const recorded = recordedWords.value
  if (!recorded.length) return '尚未选择'
  return recorded.join('、')
})
const globalWords = computed(() => visibleWords({ words: [...GLOBAL_WORDS] }, PARTS))
const choice = computed(() => ({
  locations: declarationLocations(state.value.picked, state.value.sides),
  duration: duration.value,
  feelings: [...state.value.feelings]
}))
const previewText = computed(() => {
  if (!state.value.picked.length) return NO_LOCATION_HINT
  if (props.describe) return props.describe(choice.value)
  return buildGuidedSentence(state.value.picked, state.value.feelings, state.value.sides, duration.value)
})
const canFill = computed(() => state.value.picked.length > 0)
const visibleFaces = computed(() => isMobile.value ? FACES.filter(face => face.id === state.value.view) : FACES)
function isRegionEnabled(id) { return regionHasWords(regionById(id), PARTS) }
function isRegionSelected(id) { return pickedWordsOf(id, state.value.picked).length > 0 }
const pickedItems = computed(() => {
  const s = state.value
  const locations = declarationLocations(s.picked, s.sides)
  // 方位**不单列一条胶囊**：它已经长在部位那一条里了（「左上肢」/「两侧上肢」），再列一条是同一份事实写两遍。
  return [
    ...s.picked.map((word, i) => ({ key: `part:${word}`, kind: 'part', text: locations[i], remove: () => { state.value = removeWord(state.value, word) } })),
    ...s.feelings.map(f => ({ key: `feel:${f}`, kind: 'feel', text: f, remove: () => { state.value = removeFeeling(state.value, f) } }))
  ]
})
// 图上的每一块按**它自己的**方位渲染（另一半边画虚框的 `is-soft` 也走这条）。
function regionSide(id) { return sideOfRegion(id, state.value.sides) }
function activate(id, face = faceOfRegion(id), meta = {}) {
  if (!isRegionEnabled(id)) return
  const region = regionById(id)
  const wasSelected = isRegionSelected(id)
  // 这一块该怎样，**由 bodyMap 的 clickOutcome 一处说了算**（纯函数，`npm run check` 钉着它的每一个分支）：
  // 未选 ⇒ 选中并按点的那半边定方位；同一侧再点一次 ⇒ 直接取消；
  // 点另一半边 ⇒ 这块记「两侧」；从「两侧」点任一半边 ⇒ 只剩另一半边。
  const outcome = clickOutcome({ selected: wasSelected, current: sideOfRegion(id, state.value.sides), clicked: meta.side || null })
  if (!outcome.keep) {
    // 取消这块：**词与它的方位一起收走**（removeWord 负责）
    state.value = removeWord(state.value, pickedWordsOf(id, state.value.picked)[0])
  } else {
    const word = wasSelected ? pickedWordsOf(id, state.value.picked)[0] : landingWord(id, PARTS)
    const picked = wasSelected ? state.value.picked : [...state.value.picked, word]
    let next = { ...state.value, view: face, act: id, picked }
    if (outcome.side !== undefined) next = setRegionSide(next, id, outcome.side)
    state.value = next
  }
  mobileOpen.value = { ...mobileOpen.value, location: true }
  locationPulse.value = false
  nextTick(() => {
    locationPulse.value = true
    clearTimeout(pulseTimer)
    pulseTimer = setTimeout(() => { locationPulse.value = false }, 1200)
    // 只有需要进一步细分时才滚到选项，单一位置和取消操作应保留当前人体图视野。
    if (isMobile.value && outcome.keep && subWords.value.length > 1) {
      locationEl.value?.scrollIntoView({ block: 'nearest' })
    }
  })
}
function pick(word) {
  const region = activeRegion.value
  const regionPicks = pickedWordsOf(region?.id, state.value.picked)
  const preferred = landingWord(region?.id, PARTS)
  const base = !state.value.picked.includes(word) && regionPicks.length === 1 && regionPicks[0] === preferred && region?.words.includes(word) ? { ...state.value, picked: state.value.picked.filter(w => w !== preferred) } : state.value
  // 换细分词（腹部→上腹）时方位跟着走：`sides` 以区域 id 为键，不需要额外照顾。
  state.value = selectWord(base, word)
}
// 两条「取消之后必须一起收走」的状态，统一挂在**这块还记不记得住词**上：
//   ① sides：只保留"这块还在已选里"的条目。留孤儿的话，患者重新选中这块时会**带着旧方位**回来。
//   ② act：图上那圈「正在编辑」绿描边是按 act 画的——取消掉这块（图上再点一次 / 已选里点 × /
//      细分词里点掉它）之后若还留着 act，一块什么都没选的区域会继续亮着绿框，看起来像"取消没生效"
//      （实测：取消后描边反而从 1 个变 2 个——方位一并清掉后 matchesSide 不再过滤，正反面两块都画上）。
// 口径：「正在编辑」只在一块**真的记着词**的时候成立，act 与"这块有落词"是同一件事。
watch(() => state.value.picked, (picked) => {
  const alive = new Set(picked.map((w) => regionOfWord(w)?.id).filter(Boolean))
  const sides = Object.fromEntries(Object.entries(state.value.sides).filter(([rid]) => alive.has(rid)))
  const patch = {}
  const remaining = relevantFeelings(picked, state.value.feelings)
  if (remaining.length !== state.value.feelings.length) patch.feelings = remaining
  if (Object.keys(sides).length !== Object.keys(state.value.sides).length) patch.sides = sides
  if (state.value.act && !pickedWordsOf(state.value.act, picked).length) patch.act = null
  if (Object.keys(patch).length) state.value = { ...state.value, ...patch }
})
// 「哪一侧」那三颗作用于**正在编辑的那一块**；点生效那颗 = 改回"不标"。
function setSide(s) {
  const id = state.value.act
  state.value = setRegionSide(state.value, id, sideOfRegion(id, state.value.sides) === s ? '' : s)
}
function onPoint(label) { pointedLabel.value = label || null }
function toggleSection(key) { mobileOpen.value = { ...mobileOpen.value, [key]: !mobileOpen.value[key] } }
function clearState() { state.value = clearAll(); mobileOpen.value = { location: true, side: false, feeling: false } }
function fill() {
  if (!canFill.value) return
  emit('submit', { ...choice.value, sentence: previewText.value })
  close()
}
function close() { emit('update:open', false) }
function onDialogKeydown(e) {
  if (e.key === 'Escape') { e.preventDefault(); close(); return }
  trapDialogTab(e)
}
function onFaceTabKey(e, id) {
  if (!['ArrowLeft', 'ArrowRight'].includes(e.key)) return
  e.preventDefault()
  const next = id === 'front' ? 'back' : 'front'
  state.value = { ...state.value, view: next }
  nextTick(() => dialogEl.value?.querySelector(`[role="tab"][aria-selected="true"]`)?.focus())
}
watch(dialogEl, el => {
  resizeObserver?.disconnect()
  if (!el) return
  returnRoot = el.closest('.patient-root')
  isMobile.value = el.clientWidth <= 700
  resizeObserver = new ResizeObserver(entries => { isMobile.value = entries[0].contentRect.width <= 700 })
  resizeObserver.observe(el)
})
function releaseScroll() {
  if (!locked) return
  document.body.style.overflow = previousOverflow
  locked = false
}
// 删除已选项或切换横竖屏时，当前焦点所在的控件可能被卸载。
watch([pickedItems, isMobile], async () => {
  if (!dialogEl.value?.contains(document.activeElement)) return
  await nextTick()
  if (props.open && document.activeElement === document.body) {
    titleEl.value?.focus({ preventScroll: true })
  }
})
function returnFocus() {
  const opener = restoreFocus.value
  // 确认后「其他部位」会被「修改部位」替换。
  const target = opener?.isConnected && opener.getClientRects().length && opener !== document.body ? opener
    : returnRoot?.querySelector('.write-location, .quick-list [aria-haspopup="dialog"]')
      || returnRoot?.querySelector('.writer-tool[aria-haspopup="dialog"], .body-map-preview__content .p-btn')
  target?.focus({ preventScroll: true })
  restoreFocus.value = null
}
watch(() => props.open, async open => {
  const seq = ++openSeq
  if (open) {
    restoreFocus.value = document.activeElement
    previousOverflow = document.body.style.overflow
    locked = true
    document.body.style.overflow = 'hidden'
    state.value = emptyState()
    mobileOpen.value = { location: true, side: false, feeling: false }
    const preset = props.preset
    if (preset?.word) state.value = { ...state.value, view: faceOfRegion(preset.region), act: preset.region || null, picked: [preset.word] }
    // 快捷词是一次性预选，优先于回显；否则把上次已提交的声明还原出来
    else if (props.initial) state.value = stateFromLocations(props.initial.locations, props.initial.feelings)
    await nextTick()
    if (seq === openSeq && props.open) titleEl.value?.focus({ preventScroll: true })
  } else {
    releaseScroll()
    await nextTick()
    if (seq === openSeq) returnFocus()
  }
}, { immediate: true })
onBeforeUnmount(() => {
  openSeq += 1
  resizeObserver?.disconnect()
  clearTimeout(pulseTimer)
  releaseScroll()
})
</script>

<style scoped>
.p-map__box { container-type: inline-size; overflow: hidden; }
/* 小屏与横屏给图和选项保留同一块滚动区。 */
.p-overlay--tall .p-map__box { max-height: calc(100vh - 48px); max-height: min(840px, 100dvh - 48px); }
.p-map__box .p-overlay__head { align-items: center; flex: none; padding: 16px 22px; }
.p-map__box .p-overlay__title { font-size: 19px; font-weight: 600; color: var(--ink); letter-spacing: 0; }
.p-map__box .p-overlay__sub { font-size: 12.5px; color: var(--ink-2); }
.p-map__box .p-overlay__close { justify-content: center; width: 44px; padding: 0; font-size: 28px; line-height: 1; letter-spacing: 0; }
.p-map__bd { flex: 1; min-height: 0; display: flex; overflow: hidden; }
.p-map__fig { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 10px; padding: 14px 22px 18px; overflow-y: auto; }
.p-map__figurehead { display: flex; justify-content: space-between; align-items: center; flex: none; font-size: 15px; font-weight: 600; color: var(--ink-2); }
/* 图外那一行：悬停 / 聚焦 / 按触某块时显示它的命名——提示永远不压在人身上，也不必推算尺寸。 */
.p-map__pointer { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; transition: color .15s ease; }
.p-map__pointer.is-on { color: var(--leaf-deep); }
.p-map__count { font-size: 12px; font-weight: 600; color: var(--leaf-deep); background: var(--leaf-soft); padding: 2px 10px; border-radius: var(--r-full); border: 1px solid var(--leaf-line); }
/* 选择前后图高保持稳定，适配窄屏时只显示一个方向。 */
.p-map__canvas { flex: 1 0 280px; width: 100%; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); grid-template-rows: minmax(0, 1fr); gap: 12px; padding: 16px; background: var(--navy); border-radius: var(--r-md); border: 1px solid var(--line); overflow: hidden; }
.p-map__face { display: flex; flex-direction: column; align-items: center; min-width: 0; min-height: 0; gap: 8px; }
.p-map__face .p-body { flex: 1; width: 100%; min-height: 0; }
.p-map__fig > :not(.p-map__canvas) { flex-shrink: 0; }
.p-map__box:focus, .p-map__box .p-overlay__title:focus { outline: none; }
.p-map__pick .p-map__sec:last-child { border-bottom: 0; }
.p-map__face figcaption { flex: none; padding: 4px 24px; border-radius: var(--r-full); border: 1px solid var(--muted); color: var(--mist); font-size: 12px; font-weight: 600; transition: background .2s ease, color .2s ease; }
.p-map__face figcaption.is-on { background: var(--consult-gold); border-color: var(--consult-gold); color: var(--navy); }
.p-map__legend { display: flex; justify-content: center; flex-wrap: wrap; gap: 12px 20px; color: var(--ink-2); font-size: 12px; }
.p-map__legend span { display: inline-flex; align-items: center; gap: 8px; }
.p-map__legend i { width: 10px; height: 10px; border-radius: var(--r-full); background: var(--ivory); border: 1px solid var(--leaf-line); }
.p-map__legend i.is-selected { background: var(--body-sel); border-color: var(--body-sel); }
.p-map__legend i.is-active { background: var(--body-sel); border: 2px solid var(--gold); }
.p-map__legend i.is-disabled { border-radius: 2px; background: repeating-linear-gradient(135deg, var(--body-skin) 0 3px, var(--line-2) 3px 4px); }
.p-map__global { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; padding-top: 10px; border-top: 1px solid var(--line); font-size: 12px; color: var(--ink-2); }
.p-map__global .p-map__hint { width: 100%; margin: 0; }
.p-map__pick { width: 300px; flex: none; border-left: 1px solid var(--line); background: var(--surface); overflow-y: auto; }
.p-map__sec { padding: 10px 16px; border-bottom: 1px solid var(--line); scroll-margin-top: 88px; }
/* 点选后把视线引到这一段：**只用颜色与左侧色条**，不碰 transform——
   点一下图就位移/缩放，会让人以为图在动、以为自己点错了。 */
.p-map__sec.is-pulse { background: var(--leaf-soft); box-shadow: inset 3px 0 0 var(--leaf); animation: p-map-pulse 1.2s ease; }
.p-map__lb { margin-bottom: 8px; font-size: 15px; font-weight: 600; color: var(--ink); padding-left: 10px; border-left: 2.5px solid var(--leaf); }
.p-map__lb em, .p-map__mobilehead em { font-style: normal; font-weight: 400; margin-left: 8px; font-size: 12px; color: var(--ink-2); }
.p-map__mobilehead { display: none; }
.p-map__hint { margin-top: 8px; font-size: 12px; line-height: 1.7; color: var(--ink-2); }
.p-map__hintbox { display: flex; align-items: center; gap: 10px; padding: 12px; border: 1px solid var(--line); border-radius: var(--r-sm); color: var(--ink-2); font-size: 12px; }
.p-map__hintbox svg { flex: none; color: var(--leaf); }
.p-map__chips { display: flex; flex-wrap: wrap; gap: 8px; }
.p-map__chip { min-height: 36px; padding: 4px 14px; border: 1px solid var(--leaf-line); border-radius: var(--r-full); background: var(--surface); font-family: var(--sans); font-size: 13px; color: var(--ink-2); cursor: pointer; transition: border-color .18s ease, color .18s ease, background .18s ease, transform .18s var(--ease-out); }
.p-map__chip:hover, .p-map__chip:focus-visible { border-color: var(--leaf); color: var(--leaf-deep); background: var(--leaf-soft); transform: var(--hover-lift); }
.p-map__chip.is-on { background: var(--leaf-grad); border-color: transparent; color: var(--on-accent); font-weight: 600; box-shadow: var(--sh-chip-on); }
/* 「当前生效的那一颗」——它同时也是"已选"，所以标记必须是**追加**的，不能只靠反色：
   ✓ 前缀把"系统实际记下的就是这个词"与"另外还选了别的"分开。 */
.p-map__chip.is-current { outline: 2px solid var(--leaf-deep); outline-offset: 1px; }
.p-map__chip.is-current::before { content: '✓ '; font-weight: 700; }
.p-map__chip.is-unsure { border-style: dashed; }
.p-map__chip:disabled { cursor: default; opacity: .55; }
.p-map__ft { flex: none; display: flex; justify-content: space-between; align-items: center; gap: 16px; }
/* 「已选」收编进侧栏——原来这行在页脚里，点选后页脚一变高就把图挤矮（"点一下就缩一圈"的根源）。
   贴顶吸住：滚侧栏时"我选了哪些"也一直看得见，不必额外滚动去找。 */
.p-map__pickedbox { position: sticky; top: 0; z-index: 1; max-height: min(30dvh, 180px); overflow-y: auto; padding: 10px 16px; border-bottom: 1px solid var(--line); background: var(--surface-glass-strong); backdrop-filter: blur(12px); -webkit-backdrop-filter: blur(12px); }
.p-map__picked { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; color: var(--leaf-deep); font-size: 12px; }
.p-map__pill { flex: none; display: inline-flex; align-items: center; gap: 6px; padding: 2px 4px 2px 10px; border: 1px solid var(--leaf-line); border-radius: var(--r-full); background: var(--leaf-soft); color: var(--leaf-deep); }
.p-map__pill--side { background: var(--rail); color: var(--ink-2); border-color: var(--line-2); }
.p-map__pill--feel { background: var(--apricot-soft); color: var(--apricot-deep); border-color: var(--line-2); }
.p-map__x { width: 28px; height: 28px; padding: 0; border: 0; border-radius: var(--r-full); background: none; color: inherit; font-size: 18px; cursor: pointer; }
.p-map__x:hover { background: var(--hover-soft); }
.p-map__clear { flex: none; padding: 4px 8px; border: 0; background: none; color: var(--ink-2); font: inherit; cursor: pointer; }
/* 描述预览的高度**钉死**（正文里 1 行、窄屏 2 行），不跟着文字长短变——
   否则"还没选…"的引导语与选完后的句子行数不同，页脚仍会在点选那一下变高。 */
.p-map__preview { display: flex; align-items: baseline; gap: 12px; font-size: 13px; line-height: 1.7; color: var(--ink-2); }
.p-map__previewk { flex: none; font-weight: 600; }
.p-map__preview b { height: 23px; overflow-y: auto; font-weight: 500; color: var(--leaf-deep); overflow-wrap: anywhere; }
.p-map__acts { flex: none; }
.p-map__acts > .p-map__prime { margin-left: auto; }
.p-map__prime { display: inline-flex; justify-content: center; align-items: center; gap: 16px; min-height: 44px; padding: 8px 28px; border: 0; border-radius: var(--r-sm); background: var(--leaf-grad); color: var(--on-accent); font-family: var(--sans); font-size: 13.5px; font-weight: 600; cursor: pointer; box-shadow: var(--sh-primary); transition: background .18s ease, transform .18s var(--ease-out); }
.p-map__prime:not(:disabled):hover { background: var(--leaf-grad-hover); transform: var(--hover-lift); }
.p-map__prime:disabled { background: var(--rail); color: var(--ink-3); box-shadow: none; cursor: not-allowed; }
@keyframes p-map-pulse { 0% { background: var(--surface); } 16% { background: var(--leaf-soft); } 100% { background: var(--surface); } }
@container (max-width: 700px) {
  .p-map__bd { flex-direction: column; overflow-y: auto; overscroll-behavior: contain; }
  .p-map__fig { flex: 0 0 auto; padding: 8px 16px; gap: 8px; overflow: visible; }
  .p-map__tabs { width: 168px; align-self: center; }
  .p-map__face .p-body { flex: none; height: clamp(232px, 33dvh, 344px); }
  .p-map__canvas { flex: none; display: block; padding: 6px; }
  .p-map__face { animation: p-map-face .18s ease; }
  .p-map__face figcaption { display: none; }
  .p-map__pick { width: auto; min-height: 0; border-left: 0; border-top: 1px solid var(--line); overflow: visible; }
  .p-map__mobilehead { display: flex; min-height: 44px; justify-content: space-between; align-items: center; width: 100%; padding: 0; border: 0; background: none; font: inherit; font-size: 15px; color: var(--ink); text-align: left; cursor: pointer; }
  .p-map__mobilehead + .p-map__lb { display: none; }
  .p-map__chip { min-height: 44px; }
  .p-map__global { padding-top: 6px; }
  .p-map__pickedbox, .p-map__sec { padding-block: 6px; }
  .p-map__pickedbox .p-map__lb { margin-bottom: 4px; }
  .p-map__sectionbody { padding-block: 2px 5px; animation: p-arrive .21s var(--ease-out); }
  .p-map__x { width: 44px; height: 44px; }
  .p-map__clear { min-height: 44px; }
  .p-map__ft { flex-direction: column; align-items: stretch; gap: 6px; }
  .p-map__prime { width: 100%; }
  .p-map__preview b { height: 44px; overflow-y: auto; }
}
@keyframes p-map-face { from { opacity: 0; } to { opacity: 1; } }
@media (max-width: 767px) {
  .p-overlay { padding: max(8px, env(safe-area-inset-top)) max(8px, env(safe-area-inset-right)) max(8px, env(safe-area-inset-bottom)) max(8px, env(safe-area-inset-left)); }
  .p-overlay.p-overlay--tall .p-map__box { height: 100%; max-height: 100%; }
  .p-map__box .p-overlay__head { padding: 8px 16px; }
  .p-map__box .p-overlay__sub, .p-map__figurehead { display: none; }
  .p-map__legend { gap: 8px 14px; }
  .p-map__box .p-overlay__title { font-size: 17px; }
  .p-map__ft { padding: 10px 16px max(12px, env(safe-area-inset-bottom)); gap: 6px; }
}
@media (max-height: 680px) {
  .p-map__pickedbox { position: static; max-height: none; overflow: visible; }
  .p-map__sec { scroll-margin-top: 0; }
  .p-map__ft { flex-direction: row; align-items: center; padding-block: 8px max(8px, env(safe-area-inset-bottom)); }
}
@media (max-height: 680px) and (min-width: 601px) {
  .p-map__box .p-overlay__head { padding-block: 8px; }
  .p-map__fig { padding: 10px 16px; gap: 8px; }
  .p-map__canvas { padding: 8px; }
}
@media (max-height: 680px) and (max-width: 459px) {
  .p-map__preview { flex-direction: column; gap: 2px; min-width: 0; }
  .p-map__prime { gap: 8px; padding-inline: 12px; }
}
@media (max-height: 520px) and (min-width: 460px) {
  .p-overlay.p-overlay--tall { padding: env(safe-area-inset-top) env(safe-area-inset-right) 0 env(safe-area-inset-left); }
  .p-overlay.p-overlay--tall .p-map__box { height: 100%; max-height: 100%; border-radius: 0; }
  .p-map__box .p-overlay__head { padding: 4px 16px; }
  .p-map__box .p-overlay__sub, .p-map__figurehead { display: none; }
  .p-map__box { position: relative; }
  .p-map__tabs { position: absolute; top: 4px; left: 50%; transform: translateX(-50%); }
  .p-map__bd { flex-direction: row; }
  .p-map__fig { flex: 1; min-height: 0; padding: 6px 12px; overflow-y: auto; }
  .p-map__pick { width: min(300px, 46%); overflow-y: auto; border-left: 1px solid var(--line); border-top: 0; }
  .p-map__canvas { flex: 0 0 auto; padding: 4px; }
  .p-map__face .p-body { flex: none; height: clamp(148px, calc(100dvh - 192px), 310px); }
  .p-map__face:only-child .p-body { height: clamp(166px, calc(100dvh - 134px), 310px); }
  .p-map__legend { gap: 6px 10px; }
  .p-map__legend span { gap: 5px; }
  .p-map__sec, .p-map__pickedbox { padding: 5px 12px; }
  .p-map__ft { padding: 6px 16px max(6px, env(safe-area-inset-bottom)); }
  .p-map__preview b { height: 44px; }
  .p-map__prime { padding-inline: 16px; }
}
@media (prefers-reduced-motion: reduce) {
  .p-map__face { animation: none; }
  .p-map__chip, .p-map__prime { transition: none; }
  /* 高亮退化成**静态色块**、而不是消失——运动偏好不该把"点完该看哪儿"这条信息一起拿走。 */
  .p-map__sec.is-pulse { animation: none; background: var(--leaf-soft); box-shadow: inset 3px 0 0 var(--leaf); }
}
</style>
