<template>
  <form class="mini-consult" aria-label="伙伴新对话" @submit.prevent="submit">
    <div class="mini-header">
      <strong>新对话</strong>
      <button type="button" aria-label="收起输入栏" @click="emit('close')"><Icon name="Minus" :size="17" /></button>
    </div>
    <textarea ref="field" v-model="choice.text" aria-label="向智能伙伴描述症状" rows="2" maxlength="500"
      placeholder="选好部位，再描述你的症状…" :disabled="sending" @input="edited" @compositionend="edited"
      @keydown.enter.exact="enter" />
    <div v-if="more" class="mini-choices" role="group" aria-label="常见症状">
      <button v-for="item in quickSymptoms" :key="item" type="button" :aria-pressed="choice.sample === item"
        @click="pick(item)">{{ item }}</button>
    </div>
    <div v-if="more" class="mini-choices mini-durations" role="group" aria-label="持续时间">
      <button v-for="item in durations" :key="item" type="button" :aria-pressed="choice.parts.duration === item"
        @click="setDuration(item)">{{ item }}</button>
    </div>
    <div v-else-if="choice.parts.duration" class="mini-choices">
      <button type="button" aria-label="清除持续时间" @click="setDuration('')">
        <Icon name="Clock3" :size="14" />{{ choice.parts.duration }}<Icon name="X" :size="13" />
      </button>
    </div>
    <div v-if="places.length" class="mini-choices" role="group" aria-label="选择不适部位">
      <button v-for="place in places" :key="place.name" type="button"
        @click="choosePlace(place)">{{ place.name }}</button>
    </div>
    <div class="mini-tools">
      <button type="button" title="添加症状或持续时间" aria-label="添加问诊信息" :aria-expanded="more" @click="more = !more">
        <Icon :name="more ? 'X' : 'Plus'" :size="17" />
      </button>
      <button ref="locationButton" type="button" class="mini-map" aria-haspopup="dialog" @click="openMap">
        <Icon name="PersonStanding" :size="16" /><span>{{ location || '选部位' }}</span>
      </button>
      <button type="button" class="mini-voice" :aria-pressed="listening"
        :aria-label="listening ? '停止语音输入' : '本地语音输入'" title="本地语音输入" @click="toggleVoice">
        <Icon name="AudioLines" :size="17" />
      </button>
      <button class="mini-send" type="submit" aria-label="发送新对话" :disabled="!ready">
        <Icon name="ArrowUp" :size="18" />
      </button>
    </div>
    <p v-if="tooLong" role="status">描述和持续时间合计不能超过 500 字</p>
    <p v-else-if="hint" role="status">{{ hint }}</p>
    <p v-else-if="choice.text && !location" role="status">请先选择不适部位</p>
  </form>
  <Teleport to=".patient-root">
    <BodyMapOverlay v-if="mapOpen" v-model:open="mapOpen" :initial="choice.parts"
      :describe="describe" @submit="applyMap" />
  </Teleport>
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Icon } from './visit/Icon'
import { changeChoice, durations, editedParts, locationLabels, messageWithDuration, quickSymptoms, selectQuick } from '../../utils/consultDraft'
import { symptoms } from '../../utils/visitIndex'

const BodyMapOverlay = defineAsyncComponent(() => import('./BodyMapOverlay.vue'))
const props = defineProps({ enterChat: { type: Function, required: true }, active: Boolean })
const emit = defineEmits(['submitted', 'close', 'map'])
const field = ref(null)
const choice = defineModel({ type: Object, required: true })
const locationButton = ref(null)
const sending = ref(false)
const more = ref(false)
const mapOpen = ref(false)
const hint = ref('')
const listening = ref(false)
const location = computed(() => locationLabels(choice.value.parts).join('、'))
const places = computed(() => location.value ? [] : symptoms[choice.value.sample]?.places || [])
const tooLong = computed(() => messageWithDuration(choice.value.text, choice.value.parts.duration).length > 500)
const ready = computed(() => !sending.value && !listening.value && !!location.value && !!choice.value.text.trim() && !tooLong.value)

function focusField() {
  nextTick(() => {
    const target = matchMedia('(pointer: coarse)').matches ? locationButton.value : field.value
    target?.focus({ preventScroll: true })
  })
}
function setDuration(item) {
  const parts = choice.value.parts
  parts.duration = parts.duration === item ? '' : item
  more.value = false
  focusField()
}
function choosePlace(place) {
  choice.value.parts.locations = [...place.words]
  focusField()
}
function edited(event) {
  if (event?.isComposing) return
  hint.value = ''
  const current = choice.value
  const text = event?.target?.value ?? current.text
  const parts = editedParts(text, current.parts, current.sample)
  if (parts !== current.parts) {
    current.parts = parts
    if (!text.includes(current.sample)) current.sample = ''
  }
}
function pick(name) {
  const { text, sample, parts } = choice.value
  const next = selectQuick(text, parts, sample, name)
  if (next.text.length > 500) {
    hint.value = '请将描述缩短到 500 字以内'
    return
  }
  choice.value = next
  more.value = false
  hint.value = ''
  focusField()
}
function openMap() {
  stopVoice()
  more.value = false
  mapOpen.value = true
}
function mapChoice(result) {
  const { text, parts, sample } = choice.value
  return changeChoice(text, parts, result, sample)
}
function describe(result) {
  const { text, parts } = mapChoice(result)
  return messageWithDuration(text, parts.duration)
}
function applyMap(result) {
  choice.value = mapChoice(result)
  hint.value = ''
}
function enter(event) {
  if (event.isComposing) return
  event.preventDefault()
  if (!location.value) openMap()
  else submit()
}
async function submit() {
  if (!ready.value) return
  sending.value = true
  try {
    hint.value = await props.enterChat({ choice: choice.value })
    if (!hint.value) emit('submitted')
  } catch {
    hint.value = '暂时无法打开对话，请重试'
  } finally {
    sending.value = false
  }
}

// 仅在用户点击且浏览器能明确启用本地识别时工作，不申请云端识别或自动发送。
let speech = null
function stopVoice() {
  const current = speech
  speech = null
  listening.value = false
  current?.abort()
}
function toggleVoice() {
  if (speech) return stopVoice()
  const Recognition = window.SpeechRecognition || window.webkitSpeechRecognition
  if (!Recognition || !('processLocally' in Recognition.prototype)) {
    hint.value = '当前浏览器不支持本地语音识别，可使用输入法语音输入。'
    return
  }
  try {
    const recognizer = new Recognition()
    recognizer.lang = 'zh-CN'
    recognizer.processLocally = true
    if (recognizer.processLocally !== true) throw new Error('本地识别未启用')
    recognizer.onresult = event => {
      if (speech !== recognizer) return
      const result = event.results[0]?.[0]?.transcript?.trim()
      if (!result) return
      if (choice.value.text.length + result.length > 500) {
        hint.value = '识别结果超过 500 字，请缩短后再试'
        return
      }
      choice.value.text += result
      edited()
    }
    recognizer.onerror = () => {
      if (speech === recognizer) hint.value = '本地语音输入不可用，请检查中文语音包和麦克风权限。'
    }
    recognizer.onend = () => {
      if (speech !== recognizer) return
      listening.value = false
      speech = null
    }
    hint.value = ''
    speech = recognizer
    listening.value = true
    recognizer.start()
  } catch {
    speech = null
    listening.value = false
    hint.value = '本地语音输入暂不可用，请使用文字输入。'
  }
}

watch(mapOpen, open => {
  emit('map', open)
  if (!open) focusField()
}, { flush: 'sync' })
watch(() => props.active, active => {
  if (!active) stopVoice()
  else focusField()
}, { immediate: true })
function stopWhenHidden() { if (document.hidden) stopVoice() }
onMounted(() => document.addEventListener('visibilitychange', stopWhenHidden))
onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', stopWhenHidden)
  stopVoice()
})
</script>

<style scoped>
.mini-consult { display: grid; gap: 10px; padding: 10px 12px 12px; }
.mini-header, .mini-tools, .mini-choices { display: flex; align-items: center; gap: 6px; }
.mini-header { justify-content: space-between; padding-left: 3px; }
.mini-header strong { font-size: 14px; font-weight: 580; }
button {
  min-width: 30px;
  height: 30px;
  border: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  padding: 0;
  background: transparent;
  color: var(--ink-2);
  font: inherit;
  cursor: pointer;
}
button:is(:hover, [aria-pressed=true], [aria-expanded=true]) { background: var(--leaf-wash); color: var(--leaf); }
textarea {
  width: 100%;
  max-height: 110px;
  border: 0;
  border-radius: 6px;
  padding: 3px 5px;
  font: inherit;
  font-size: var(--patient-content-size);
  line-height: 1.5;
  resize: vertical;
  color: var(--ink);
  background: transparent;
}
textarea::placeholder, p { color: var(--ink-3); }
p { padding: 0 4px; font-size: 12px; }
.mini-tools { min-width: 0; }
.mini-tools button, .mini-choices button { border: 1px solid var(--line); }
.mini-map { gap: 3px; padding: 0 8px; max-width: 48%; border-radius: var(--r-full); }
.mini-map span { white-space: nowrap; text-overflow: ellipsis; overflow: hidden; }
.mini-choices { flex-wrap: wrap; }
.mini-choices button { padding: 0 9px; border-radius: 9px; gap: 4px; }
.mini-durations { border-top: 1px solid var(--line); padding-top: 10px; }
.mini-voice { margin-left: auto; }
.mini-voice[aria-pressed=true] { color: var(--alert); background: var(--alert-soft); }
.mini-tools .mini-send { background: var(--rail-action); color: var(--rail-action-text); }
.mini-tools .mini-send:disabled { opacity: .45; cursor: default; }
@media (pointer: coarse) {
  button { min-width: 36px; height: 36px; }
  textarea { font-size: max(16px, var(--patient-content-size)); }
}
</style>
