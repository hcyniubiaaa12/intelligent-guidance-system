<template>
  <aside ref="root" class="pet-float"
    :class="{ 'is-dragging': dragging, 'is-docked': !position, 'has-panel': mode === 'home', 'is-beside': box.beside }"
    :style="floatStyle" :aria-label="companion.name + '悬浮伙伴'" @keydown.esc.stop.prevent="collapse">
    <button ref="sprite" type="button" class="pet-float__sprite"
      :aria-label="(mode === 'closed' ? '展开' : '收起') + companion.name + '气泡'"
      aria-controls="pet-float-panel" :aria-expanded="mode !== 'closed'"
      @pointerdown="startDrag" @pointermove="moveDrag" @pointerup="endDrag"
      @pointercancel="endDrag" @lostpointercapture="endDrag"
      @click="toggle" @contextmenu.prevent="showMenu" @keydown.shift.f10.prevent="showMenu">
      <CompanionSprite :companion="companion" :thinking="chat.streaming" :dragging="dragging" />
    </button>
    <button type="button" class="pet-float__close" title="隐藏智能伙伴" aria-label="隐藏悬浮伙伴"
      @click="settings.toggleCompanion(false)">
      <Icon name="X" :size="13" />
    </button>

    <div v-show="mode !== 'closed'" id="pet-float-panel" ref="panel" class="pet-float__panel" :style="panelStyle">
      <div v-if="mode === 'menu'" role="group" aria-label="伙伴操作" class="pet-menu">
        <button type="button" @click="openSettings"><Icon name="Settings" :size="16" />设置</button>
        <button type="button" @click="settings.toggleCompanion(false)"><Icon name="EyeOff" :size="16" />隐藏智能伙伴</button>
      </div>

      <div v-if="mode === 'home'" class="pet-home">
        <header>
          <strong :title="companion.name">{{ companion.name }}</strong>
          <button type="button" class="pet-new" :disabled="chat.streaming" @click="compose">
            <Icon name="SquarePen" :size="15" />{{ draft ? '继续编辑' : '新对话' }}
          </button>
          <button type="button" aria-label="收起伙伴面板" @click="collapse"><Icon name="Minus" :size="16" /></button>
        </header>
        <div v-if="chat.streaming" class="pet-progress" role="status">
          <Icon name="AudioLines" :size="17" />{{ chat.sessionId ? '正在思考…' : '正在创建对话…' }}
        </div>
        <button v-else-if="!cards.length" type="button" class="pet-float__bubble"
          title="点击切换问候语" @click="greetIndex++">{{ greeting }}</button>
        <div v-if="cards.length" class="pet-replies" aria-live="polite">
          <article v-for="card in shownCards" :key="card.sessionId" class="pet-reply">
            <button type="button" class="pet-open" :disabled="chat.streaming || opening" :title="card.summary"
              @click="openCard(card)">
              <span class="pet-status"><i />{{ status[card.kind] || '已回复' }}<Icon name="ArrowUpRight" :size="14" /></span>
              <span class="pet-summary">{{ card.summary }}</span>
            </button>
            <button type="button" class="pet-dismiss" aria-label="关闭回复卡片"
              @click="settings.dismissCompanionCard(card.sessionId)"><Icon name="X" :size="14" /></button>
          </article>
          <button v-if="cards.length > 1" type="button" class="pet-expand" :aria-expanded="expanded"
            @click="expanded = !expanded">
            {{ expanded ? '收起' : '展开 ' + cards.length + ' 条回复' }}<Icon name="ChevronDown" :size="15" />
          </button>
        </div>
        <p v-if="error" role="status">{{ error }}</p>
      </div>

      <div v-if="draft" v-show="mode === 'compose'">
        <CompanionComposer v-model="draft" :active="mode === 'compose'" :enter-chat="enterChat" @close="mode = 'home'"
          @map="setMap" @submitted="submitted" />
      </div>
    </div>
  </aside>
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useChatStore } from '../../stores/chat'
import { useSettingsStore } from '../../stores/settings'
import { companionLayout } from '../../utils/companionLayout'
import { emptyParts } from '../../utils/consultDraft'
import CompanionSprite from './CompanionSprite.vue'
import { Icon } from './visit/Icon'

const CompanionComposer = defineAsyncComponent(() => import('./CompanionComposer.vue'))
const props = defineProps({ enterChat: { type: Function, required: true } })
const emit = defineEmits(['map', 'panel-height'])
const router = useRouter()
const route = useRoute()
const settings = useSettingsStore()
const chat = useChatStore()
const root = ref(null)
const sprite = ref(null)
const panel = ref(null)
const mode = ref('closed')
const mapOpen = ref(false)
const draft = defineModel('draft', { type: Object, default: null })
const expanded = ref(false)
const opening = ref(false)
const error = ref('')
const greetIndex = ref(0)
const companion = computed(() => settings.companion)
const greeting = computed(() => companion.value.greets[greetIndex.value % companion.value.greets.length])
const status = { reply: '已回复', booking: '已完成挂号', card: '已生成导诊建议', followup: '等待补充' }
const cards = computed(() => settings.companionCards)
const shownCards = computed(() => expanded.value ? cards.value : cards.value.slice(0, 1))
const alerts = computed(() => settings.state.notifyCompanion && settings.state.turnDoneNotify !== 'off')

const view = window.visualViewport
const visibleRect = () => ({
  left: view?.offsetLeft ?? 0, top: view?.offsetTop ?? 0,
  width: view?.width ?? innerWidth, height: view?.height ?? innerHeight
})
const viewport = ref(visibleRect())
const position = ref(null)
const size = computed(() => settings.state.companionSize)
const box = computed(() => companionLayout(viewport.value, size.value, position.value, route.name, mode.value))
const floatStyle = computed(() => ({
  left: box.value.left + 'px', top: box.value.top + 'px', width: size.value + 'px', height: size.value + 'px'
}))
const panelStyle = computed(() => {
  const { panelWidth, panelHeight, panelLeft, panelTop } = box.value
  return {
    left: panelLeft + 'px', width: panelWidth + 'px', maxHeight: panelHeight + 'px',
    ...(panelTop == null ? { bottom: 'calc(100% + 8px)' } : { top: panelTop + 'px' })
  }
})
function resize() { viewport.value = visibleRect() }

let drag = null
let moved = false
const dragging = ref(false)
function startDrag(event) {
  if (event.button !== 0 || !event.isPrimary || drag) return
  moved = false
  drag = { id: event.pointerId, x: event.clientX, y: event.clientY, left: box.value.left, top: box.value.top }
  event.currentTarget.setPointerCapture(drag.id)
}
function moveDrag(event) {
  if (drag?.id !== event.pointerId) return
  const dx = event.clientX - drag.x
  const dy = event.clientY - drag.y
  if (!moved && Math.hypot(dx, dy) < 5) return
  dragging.value = moved = true
  position.value = { left: drag.left + dx, top: drag.top + dy }
}
function endDrag(event) {
  if (drag?.id !== event.pointerId) return
  if (moved) position.value = { left: box.value.left, top: box.value.top }
  dragging.value = false
  drag = null
}

function focus() { sprite.value?.focus({ preventScroll: true }) }
defineExpose({ focus })
function collapse() {
  mode.value = 'closed'
  focus()
}
function toggle(event) {
  if (moved && event.detail) return
  if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
    sprite.value.animate([0, -13, 9, -5, 0].map(angle => ({ transform: 'rotate(' + angle + 'deg)' })),
      { duration: 460, easing: 'ease-in-out' })
  }
  mode.value = mode.value === 'closed' ? 'home' : 'closed'
}
async function showMenu() {
  if (dragging.value) return
  mode.value = 'menu'
  await nextTick()
  panel.value?.querySelector('button')?.focus({ preventScroll: true })
}
function openSettings() {
  collapse()
  router.push('/settings/companion')
}
function compose() {
  draft.value ??= { text: '', sample: '', parts: emptyParts() }
  mode.value = 'compose'
}
function submitted() {
  draft.value = null
  mode.value = alerts.value ? 'home' : 'closed'
}
function setMap(open) {
  mapOpen.value = open
  emit('map', open)
}
async function openCard(card) {
  opening.value = true
  try {
    error.value = await props.enterChat({ sessionId: card.sessionId })
    if (!error.value) mode.value = 'closed'
  } catch {
    error.value = '暂时无法打开对话，请重试'
  } finally {
    opening.value = false
  }
}
function outside(event) {
  if (!mapOpen.value && !root.value?.contains(event.target)) mode.value = 'closed'
}
watch(mode, () => {
  error.value = ''
  if (panel.value) panel.value.scrollTop = 0
})
watch(() => companion.value.id, () => { greetIndex.value = 0 })
watch(() => chat.streaming, active => {
  if (active && alerts.value && mode.value === 'closed') mode.value = 'home'
})
watch(() => cards.value[0], latest => {
  if (!latest || cards.value.length <= 1) expanded.value = false
  if (latest && mode.value === 'closed') mode.value = 'home'
})
const observer = new ResizeObserver(() => emit('panel-height', panel.value?.offsetHeight || 0))
onMounted(() => {
  observer.observe(panel.value)
  // 等用户按下的控件收到完整点击再收起，避免布局先移动导致发送或挂号按钮点空。
  document.addEventListener('click', outside, true)
  window.addEventListener('resize', resize)
  view?.addEventListener('resize', resize)
  view?.addEventListener('scroll', resize)
})
onBeforeUnmount(() => {
  observer.disconnect()
  if (mapOpen.value) emit('map', false)
  document.removeEventListener('click', outside, true)
  window.removeEventListener('resize', resize)
  view?.removeEventListener('resize', resize)
  view?.removeEventListener('scroll', resize)
})
</script>

<style scoped>
/* 弹层、引导和手机侧栏独占焦点，伙伴保留所在位置和未发草稿。 */
.patient-root:has(.p-overlay, .p-tour, .rail.is-open, dialog[open]) .pet-float { display: none; }
.pet-float {
  position: fixed;
  z-index: 30;
  color: var(--settings-fg);
  font: var(--patient-ui-size) / 1.5 var(--patient-font-family);
}
button {
  border: 0;
  border-radius: 9px;
  color: inherit;
  background: transparent;
  padding: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 28px;
  min-height: 28px;
  font: inherit;
  cursor: pointer;
}
button:hover:not(:disabled) { background: var(--settings-rail-hover); }
button:disabled { opacity: .55; cursor: default; }
.pet-float__sprite, .pet-float__sprite:hover:not(:disabled) {
  display: block;
  width: 100%;
  height: 100%;
  cursor: grab;
  touch-action: none;
  user-select: none;
  background: transparent;
  transform-origin: 50% 88%;
}
.is-dragging .pet-float__sprite { cursor: grabbing; }
.pet-float__close {
  position: absolute;
  top: -6px;
  right: -6px;
  width: 24px;
  height: 24px;
  min-width: 0;
  min-height: 0;
  border-radius: 50%;
  border: 1px solid var(--settings-border);
  background: var(--settings-card);
  box-shadow: var(--settings-shadow);
  color: var(--settings-fg-2);
  opacity: 0;
  pointer-events: none;
  transition: opacity .15s;
}
.pet-float__close:hover:not(:disabled) { background: var(--settings-card-hover); }
.pet-float:not(.is-dragging):is(:hover, :focus-within) .pet-float__close,
.pet-float__sprite[aria-expanded=true] + .pet-float__close { opacity: 1; pointer-events: auto; }
.pet-float__panel {
  position: absolute;
  overflow: auto;
  overscroll-behavior: contain;
  border: 1px solid var(--settings-border);
  background: var(--settings-card);
  box-shadow: var(--settings-pop-shadow);
  border-radius: 18px;
  overflow-wrap: anywhere;
  animation: pet-in .18s ease-out;
}
@keyframes pet-in { from { opacity: 0; transform: translateY(3px); } }
.pet-menu, .pet-home, .pet-replies { display: grid; grid-template-columns: minmax(0, 1fr); gap: 5px; }
.pet-menu { padding: 6px; }
.pet-menu button { padding: 7px 10px; gap: 10px; justify-content: flex-start; }
.pet-home { padding: 10px; }
header, .pet-progress, .pet-status { display: flex; align-items: center; gap: 7px; }
header { min-width: 0; padding-left: 5px; }
strong { flex: 1; min-width: 0; font-weight: 600; text-overflow: ellipsis; overflow: hidden; white-space: nowrap; }
.pet-new { color: var(--settings-accent); background: var(--settings-accent-soft); padding: 4px 10px; }
.pet-progress, .pet-float__bubble, p {
  text-align: left;
  justify-content: start;
  padding: 5px 6px;
  color: var(--settings-fg-2);
}
.pet-progress svg { animation: breathing 1.3s ease-in-out infinite alternate; }
@keyframes breathing { from { opacity: .35; } }
.pet-reply {
  position: relative;
  border-radius: 12px;
  background: var(--settings-bg);
  border: 1px solid var(--settings-border);
}
.pet-open { width: 100%; display: grid; text-align: left; justify-content: stretch; gap: 4px; padding: 10px; }
.pet-dismiss { position: absolute; right: 5px; top: 5px; color: var(--settings-muted); }
.pet-status { font-size: 12px; font-weight: 550; color: var(--settings-fg-2); }
.pet-status i { width: 7px; height: 7px; border-radius: 50%; background: var(--companion-ok); }
.pet-summary { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.pet-expand { color: var(--settings-fg-2); font-size: 13px; }
.pet-expand[aria-expanded=true] svg { transform: rotate(180deg); }
@media (max-height: 500px) {
  .pet-home { padding: 6px; gap: 3px; }
  .pet-open { padding-block: 7px; }
  .pet-summary { -webkit-line-clamp: 1; }
}
@media (pointer: coarse) {
  .pet-home button, .pet-menu button { min-height: 36px; }
  .pet-dismiss { min-width: 36px; right: 2px; top: 2px; }
}
</style>
