<template>
  <section aria-labelledby="companion-heading" class="companion-panel">
    <header class="c-head">
      <h1 id="companion-heading">智能伙伴</h1>
      <button class="c-btn" type="button" @click="settings.toggleCompanion()">
        {{ visible ? '隐藏智能伙伴' : '显示智能伙伴' }}
        <kbd aria-hidden="true">Alt+Shift+P</kbd>
      </button>
    </header>

    <div class="c-stage">
      <button class="c-preview" type="button" :style="{ '--preview-size': size * 1.35 + 'px' }"
        :aria-label="current.name + (editing ? '，预览' : '，换句问候')" :disabled="editing" @click="nextGreet">
        <CompanionSprite :key="current.id" :companion="current" />
      </button>
      <strong>{{ current.name }}</strong>
      <div class="c-greeting">
        <p aria-live="polite">{{ current.greets[greetIndex % current.greets.length] }}</p>
        <button v-if="!editing" type="button" aria-label="换句问候" title="换句问候" @click="nextGreet">
          <Icon name="RefreshCw" :size="14" />
        </button>
      </div>
    </div>

    <div class="c-bar">
      <h2>我的智能伙伴</h2>
      <button class="link" type="button" :aria-expanded="editing" @click="edit">
        <Icon :name="custom ? 'Pencil' : 'Plus'" :size="15" />
        {{ custom ? '编辑智能伙伴' : '创建智能伙伴' }}
      </button>
    </div>
    <div ref="group" class="c-grid" role="radiogroup" aria-label="选择智能伙伴"
      :style="{ '--count': choices.length }" @keydown="move">
      <button v-for="item in choices" :key="item.id" type="button" role="radio" class="c-card"
        :aria-label="item.name" :aria-checked="selected === item.id" :tabindex="selected === item.id ? 0 : -1"
        @click="select(item.id)">
        <span v-if="selected === item.id" class="c-check"><Icon name="Check" :size="13" /></span>
        <span class="c-art">
          <Icon v-if="item.id === 'none'" name="EyeOff" :size="32" />
          <img v-else :src="COMPANION_IMAGES[item.base || item.id]" alt="" draggable="false" />
        </span>
        <span class="c-name">{{ item.name }}</span>
      </button>
    </div>

    <form v-if="editing" class="c-editor" @submit.prevent="saveCustom" @keydown.esc.prevent="editing = false">
      <h2>{{ custom ? '编辑智能伙伴' : '创建智能伙伴' }}</h2>
      <div class="c-bases" role="group" aria-label="选择伙伴形象">
        <button v-for="item in COMPANIONS" :key="item.id" type="button"
          :aria-label="'使用' + item.name + '形象'" :aria-pressed="draft.base === item.id" @click="draft.base = item.id">
          <img :src="COMPANION_IMAGES[item.id]" alt="" />{{ item.name }}
        </button>
      </div>
      <label>名称<input ref="nameField" v-model="draft.name" required maxlength="12" autocomplete="off" /></label>
      <label>问候语<input v-model="draft.greeting" required maxlength="60" autocomplete="off" /></label>
      <div class="c-editor-actions">
        <button type="button" class="link" @click="editing = false">取消</button>
        <button type="submit" class="c-btn" :disabled="!draft.name.trim() || !draft.greeting.trim()">保存并使用</button>
      </div>
    </form>

    <div class="c-bar"><h2>自定义</h2></div>
    <div class="c-scale">
      <label for="companion-size">伙伴大小</label>
      <input id="companion-size" type="range" :min="COMPANION_SIZE_RANGE.min" :max="COMPANION_SIZE_RANGE.max"
        :value="size" :aria-valuetext="size + ' 像素'" @input="settings.update({ companionSize: $event.target.valueAsNumber })" />
      <output for="companion-size">{{ size }} px</output>
      <button type="button" class="link" :disabled="size === DEFAULT_SETTINGS.companionSize"
        @click="settings.update({ companionSize: DEFAULT_SETTINGS.companionSize })">
        <Icon name="RotateCcw" :size="14" />重置
      </button>
    </div>
  </section>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { useSettingsStore } from '../../../stores/settings'
import { COMPANIONS, COMPANION_SIZE_RANGE, DEFAULT_SETTINGS, getCompanionMeta } from '../../../utils/patientSettings'
import { Icon } from '../visit/Icon'
import CompanionSprite from '../CompanionSprite.vue'
import { COMPANION_IMAGES } from './companionAssets'

const settings = useSettingsStore()
const greetIndex = ref(0)
const group = ref(null)
const editing = ref(false)
const nameField = ref(null)
const draft = ref(null)
const visible = computed(() => settings.state.companionVisible)
const size = computed(() => settings.state.companionSize)
const selected = computed(() => visible.value ? settings.state.companionId : 'none')
const custom = computed(() => settings.state.customCompanionName ? getCompanionMeta('custom', settings.state) : null)
const choices = computed(() => [{ id: 'none', name: '无' }, ...COMPANIONS, ...(custom.value ? [custom.value] : [])])
const current = computed(() => {
  if (!editing.value) return settings.companion
  const item = draft.value
  const base = getCompanionMeta(item.base)
  return { ...base, name: item.name.trim() || base.name, greets: [item.greeting.trim() || base.greets[0]] }
})
watch(() => settings.state.companionId, () => { greetIndex.value = 0 })

function nextGreet() {
  if (!editing.value) greetIndex.value++
}
function select(id) {
  editing.value = false
  if (id === 'none') settings.toggleCompanion(false)
  else settings.update({ companionId: id, companionVisible: true })
}
function move(event) {
  const index = choices.value.findIndex(item => item.id === selected.value)
  const count = choices.value.length
  const next = { ArrowLeft: index - 1, ArrowRight: index + 1, ArrowUp: index - 1, ArrowDown: index + 1, Home: 0, End: count - 1 }
  if (!Object.hasOwn(next, event.key)) return
  event.preventDefault()
  const i = (next[event.key] + count) % count
  select(choices.value[i].id)
  group.value.children[i].focus()
}
async function edit() {
  if (editing.value) {
    editing.value = false
    return
  }
  const item = custom.value || settings.companion
  draft.value = {
    base: item.base || item.id,
    name: custom.value?.name || '',
    greeting: custom.value?.greets[0] || '你好，我会陪你一起整理这次就诊。'
  }
  editing.value = true
  await nextTick()
  nameField.value?.focus()
}
function saveCustom() {
  const { base, name, greeting } = draft.value
  if (!name.trim() || !greeting.trim()) return
  settings.update({
    companionId: 'custom', companionVisible: true, customCompanionBase: base,
    customCompanionName: name.trim(), customCompanionGreeting: greeting.trim()
  })
  greetIndex.value = 0
  editing.value = false
}
</script>

<style scoped>
.companion-panel { color: var(--settings-fg); }
.c-head, .c-bar, .c-editor-actions, .c-bases, .c-greeting { display: flex; align-items: center; gap: 12px; }
.c-head, .c-bar { justify-content: space-between; flex-wrap: wrap; }
.c-head { margin-bottom: 24px; }
.c-head h1 { font-size: calc(var(--patient-ui-size) + 10px); font-weight: 620; line-height: 1.35; }
h2 { font-size: calc(var(--patient-ui-size) + 1px); font-weight: 580; }
button {
  display: inline-flex;
  justify-content: center;
  align-items: center;
  gap: 6px;
  font: inherit;
  font-size: calc(var(--patient-ui-size) - .5px);
  color: inherit;
  border: none;
  cursor: pointer;
  background: transparent;
  border-radius: 9px;
  transition: background-color .16s, border-color .16s, box-shadow .16s;
}
button:disabled { opacity: .5; cursor: default; }
.c-btn {
  border: 1px solid var(--settings-border-strong);
  padding: 7px 12px;
  background: var(--settings-card);
  white-space: nowrap;
  gap: 10px;
}
.c-btn:hover:not(:disabled) { border-color: var(--settings-accent); }
kbd { font: 11px/1.5 ui-monospace, Consolas, monospace; color: var(--ink-3); }
.c-stage {
  background: var(--settings-stage);
  border: 1px solid var(--settings-border);
  border-radius: 20px;
  display: grid;
  justify-items: center;
  padding: 6px 20px 22px;
  text-align: center;
  overflow-wrap: anywhere;
}
.c-preview { --preview-size: 97px; width: 164px; height: 172px; padding: 0; }
.c-preview:disabled { opacity: 1; }
.c-preview :deep(.companion-sprite) { width: var(--preview-size); height: var(--preview-size); filter: drop-shadow(0 6px 8px var(--leaf-glow)); }
.c-stage strong { font-size: calc(var(--patient-ui-size) + 2px); font-weight: 600; }
.c-greeting { color: var(--ink-2); margin-top: 4px; font-size: calc(var(--patient-ui-size) - 1px); gap: 4px; }
.c-greeting button { flex: none; width: 28px; height: 28px; }
.c-greeting button:hover, .link:hover:not(:disabled) { background: var(--settings-rail-hover); }
.c-bar { margin: 24px 0 12px; min-height: 32px; }
.link { padding: 6px 8px; color: var(--settings-accent); }
.c-grid { --count: 4; display: grid; grid-template-columns: repeat(var(--count), minmax(0, 1fr)); gap: 12px; }
.c-card {
  position: relative;
  border: 1px solid var(--settings-border);
  border-radius: 15px;
  background: var(--settings-card);
  padding: 17px 7px 14px;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.c-card:hover, .c-bases button:hover { border-color: var(--settings-border-strong); background: var(--settings-card-hover); }
.c-card[aria-checked=true], .c-bases button[aria-pressed=true] {
  border-color: var(--settings-accent);
  box-shadow: 0 0 0 2px var(--settings-accent-soft), inset 0 0 0 .5px var(--settings-accent);
}
.c-check {
  position: absolute;
  top: 9px;
  right: 9px;
  width: 19px;
  height: 19px;
  display: grid;
  place-items: center;
  background: var(--rail-action);
  color: var(--rail-action-text);
  border-radius: 50%;
}
.c-art { height: 78px; width: 78px; display: grid; place-items: center; color: var(--ink-3); }
.c-art img { width: 100%; height: 100%; object-fit: contain; }
.c-name { max-width: 100%; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.c-scale, .c-editor {
  padding: 18px;
  background: var(--settings-card);
  border: 1px solid var(--settings-border);
  border-radius: 15px;
  display: grid;
  gap: 16px;
}
.c-scale { grid-template-columns: auto minmax(74px, 1fr) 54px auto; align-items: center; }
.c-scale input { width: 100%; cursor: pointer; accent-color: var(--settings-accent); }
.c-scale output { color: var(--ink-2); white-space: nowrap; font-variant-numeric: tabular-nums; text-align: right; }
.c-editor { margin-top: 16px; }
.c-editor label { display: grid; gap: 6px; }
.c-editor input {
  min-width: 0;
  border-radius: 9px;
  background: var(--settings-input);
  border: 1px solid var(--settings-border-strong);
  padding: 9px 11px;
  font: inherit;
  color: inherit;
}
.c-editor-actions { justify-content: flex-end; }
.c-bases { flex-wrap: wrap; }
.c-bases button { border: 1px solid var(--settings-border); padding: 6px 12px; }
.c-bases img { width: 32px; }
@media (max-width: 960px) {
  .c-grid { gap: 9px; }
  .c-art { width: 68px; height: 68px; }
}
@media (max-width: 680px) {
  .c-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .c-scale { grid-template-columns: 1fr auto auto; gap: 8px 12px; padding: 12px 14px; }
  .c-scale input { grid-row: 2; grid-column: 1 / -1; }
  .c-head { margin-bottom: 17px; }
  .c-head kbd { display: none; }
  .c-stage { padding-inline: 10px; }
  .c-bases { gap: 6px; }
  .c-bases button { padding: 6px; }
  .c-bases img { width: 24px; }
}
</style>
