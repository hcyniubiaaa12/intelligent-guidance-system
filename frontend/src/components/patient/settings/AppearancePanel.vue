<template>
  <section class="s-panel" aria-labelledby="appearance-heading">
    <header class="s-head">
      <div>
        <h1 id="appearance-heading">外观</h1>
        <p>选择应用中显示的颜色、字体与字号</p>
      </div>
    </header>

    <h2 class="s-group-title">视觉风格</h2>
    <div class="s-list">
      <div class="s-row" :class="{ 'is-dimmed': isDimmed('colorMode') }">
        <div class="s-meta">
          <h3>颜色模式</h3>
          <p>使用浅色或深色模式，或跟随系统设置</p>
        </div>
        <div class="s-control">
          <div class="mode-grid" role="radiogroup" aria-label="颜色模式">
            <button
              v-for="item in COLOR_MODES"
              :key="item.value"
              type="button"
              role="radio"
              :aria-checked="settings.state.colorMode === item.value"
              :tabindex="settings.state.colorMode === item.value ? 0 : -1"
              :aria-label="item.label"
              class="mode-item"
              :class="{ 'is-active': settings.state.colorMode === item.value }"
              @click="settings.update({ colorMode: item.value })"
              @keydown="moveMode"
            >
              <span class="mode-card">
                <span v-if="item.value === 'system'" class="mini-split" aria-hidden="true">
                  <span class="mini-half is-light"><i /><i /><i /></span>
                  <span class="mini-half is-dark"><i /><i /><i /></span>
                </span>
                <span v-else class="mini-ui" :class="'is-' + item.value" aria-hidden="true">
                  <span class="mini-rail" />
                  <span class="mini-body"><i class="is-short" /><i /><i class="is-accent" /></span>
                </span>
              </span>
              <span class="mode-label">{{ item.label }}</span>
            </button>
          </div>
        </div>
      </div>

      <div class="s-row" :class="{ 'is-dimmed': isDimmed('fontFamily') }">
        <div class="s-meta">
          <h3>字体</h3>
          <p>用于菜单和对话。设备未安装所选字体时，将使用备用字体。</p>
        </div>
        <div class="s-control">
          <SettingsDropdown
            :model-value="settings.state.fontFamily"
            :options="FONT_FAMILIES"
            aria-label="界面字体"
            @update:model-value="settings.update({ fontFamily: $event })"
          />
        </div>
      </div>

      <div class="s-row" :class="{ 'is-dimmed': isDimmed('uiFontSize') }">
        <div class="s-meta">
          <h3>界面字号</h3>
          <p>调整医向导菜单与控件的基础字号（{{ UI_FONT_RANGE.min }}–{{ UI_FONT_RANGE.max }} px）</p>
        </div>
        <div class="s-control">
          <div class="px-stepper">
            <div class="px-box">
              <button
                type="button"
                aria-label="减小界面字号"
                :disabled="settings.state.uiFontSize <= UI_FONT_RANGE.min"
                @click="stepUi(-1)"
              >
                <Icon name="Minus" :size="14" />
              </button>
              <input
                type="text"
                inputmode="numeric"
                aria-label="界面字号像素值"
                :value="settings.state.uiFontSize"
                @change="onUiInput"
              />
              <button
                type="button"
                aria-label="增大界面字号"
                :disabled="settings.state.uiFontSize >= UI_FONT_RANGE.max"
                @click="stepUi(1)"
              >
                <Icon name="Plus" :size="14" />
              </button>
            </div>
            <span class="px-unit">px</span>
          </div>
        </div>
      </div>

      <div class="s-row" :class="{ 'is-dimmed': isDimmed('contentFontSize') }">
        <div class="s-meta">
          <h3>内容字体大小</h3>
          <p>调整导诊对话与阅读区使用的基础字号（{{ CONTENT_FONT_RANGE.min }}–{{ CONTENT_FONT_RANGE.max }} px）</p>
        </div>
        <div class="s-control">
          <div class="px-stepper">
            <div class="px-box">
              <button
                type="button"
                aria-label="减小内容字体大小"
                :disabled="settings.state.contentFontSize <= CONTENT_FONT_RANGE.min"
                @click="stepContent(-1)"
              >
                <Icon name="Minus" :size="14" />
              </button>
              <input
                type="text"
                inputmode="numeric"
                aria-label="内容字体大小像素值"
                :value="settings.state.contentFontSize"
                @change="onContentInput"
              />
              <button
                type="button"
                aria-label="增大内容字体大小"
                :disabled="settings.state.contentFontSize >= CONTENT_FONT_RANGE.max"
                @click="stepContent(1)"
              >
                <Icon name="Plus" :size="14" />
              </button>
            </div>
            <span class="px-unit">px</span>
          </div>
        </div>
      </div>
    </div>

    <div class="typo-preview" aria-label="字号实时预览">
      <div class="typo-preview__meta">
        <span>实时排版预览 · {{ fontLabel }}</span>
        <span>界面 {{ settings.state.uiFontSize }}px · 内容 {{ settings.state.contentFontSize }}px</span>
      </div>
      <p class="typo-preview__body">
        您好，今天哪里不舒服？<br />
        可以描述不适的部位和持续时间，例如<strong>从早上 8:30 开始</strong>。您也可以在「我的挂号」查看科室位置。
      </p>
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { useSettingsStore } from '../../../stores/settings'
import {
  COLOR_MODES,
  CONTENT_FONT_RANGE,
  FONT_FAMILIES,
  UI_FONT_RANGE,
  clampFontSize
} from '../../../utils/patientSettings'
import { Icon } from '../visit/Icon'
import SettingsDropdown from './SettingsDropdown.vue'

const props = defineProps({
  search: { type: Object, required: true }
})

const settings = useSettingsStore()
const fontLabel = computed(() => FONT_FAMILIES.find(item => item.value === settings.state.fontFamily)?.label)

function isDimmed(key) {
  return props.search.active && !props.search.matchedKeys.has(key)
}

function moveMode(event) {
  const step = { ArrowLeft: -1, ArrowUp: -1, ArrowRight: 1, ArrowDown: 1 }[event.key]
  if (!step) return
  event.preventDefault()
  const buttons = [...event.currentTarget.parentElement.querySelectorAll('[role="radio"]')]
  const next = buttons[(buttons.indexOf(event.currentTarget) + step + buttons.length) % buttons.length]
  next.focus()
  next.click()
}

function stepUi(delta) {
  settings.update({ uiFontSize: settings.state.uiFontSize + delta })
}

function stepContent(delta) {
  settings.update({ contentFontSize: settings.state.contentFontSize + delta })
}

function onUiInput(e) {
  const next = clampFontSize(e.target.value, UI_FONT_RANGE, settings.state.uiFontSize)
  settings.update({ uiFontSize: next })
  e.target.value = String(next)
}

function onContentInput(e) {
  const next = clampFontSize(e.target.value, CONTENT_FONT_RANGE, settings.state.contentFontSize)
  settings.update({ contentFontSize: next })
  e.target.value = String(next)
}
</script>

<style scoped>
.s-head {
  margin-bottom: 28px;
}
.s-head h1 {
  font-size: calc(var(--patient-ui-size) + 10px);
  font-weight: 620;
  line-height: 1.3;
  color: var(--settings-fg);
}
.s-head p {
  margin-top: 6px;
  font-size: calc(var(--patient-ui-size) - 0.5px);
  color: var(--settings-muted);
}
.s-group-title {
  font-size: calc(var(--patient-ui-size) + 0.5px);
  font-weight: 600;
  margin-bottom: 8px;
  color: var(--settings-fg);
}
.s-list {
  border-top: 1px solid var(--settings-border);
}
.s-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 18px 0;
  border-bottom: 1px solid var(--settings-border);
  transition: opacity .18s var(--ease);
}
.s-row.is-dimmed {
  opacity: .32;
}
.s-meta {
  min-width: 0;
  flex: 1;
}
.s-meta h3 {
  font-size: var(--patient-ui-size);
  font-weight: 560;
  color: var(--settings-fg);
}
.s-meta p {
  margin-top: 3px;
  font-size: calc(var(--patient-ui-size) - 1.5px);
  color: var(--settings-muted);
}
.s-control {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
}

.mode-grid {
  display: flex;
  gap: 10px;
}
.mode-item {
  border: 0;
  padding: 0;
  background: transparent;
  font: inherit;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 5px;
}
.mode-card {
  width: 78px;
  height: 54px;
  padding: 0;
  border-radius: 12px;
  border: 2px solid var(--settings-border);
  background: transparent;
  overflow: hidden;
  cursor: pointer;
  display: block;
  transition: transform .16s var(--ease), border-color .18s, box-shadow .18s;
}
.mode-item:hover .mode-card {
  transform: translateY(-2px);
}
.mode-item.is-active .mode-card {
  border-color: var(--settings-accent);
  box-shadow: 0 0 0 3px var(--settings-accent-soft);
}
.mode-label {
  font-size: max(12px, var(--patient-ui-size) - 2px);
  color: var(--settings-muted);
}
.mode-item.is-active .mode-label {
  color: var(--settings-fg);
  font-weight: 600;
}

.mini-ui {
  width: 100%;
  height: 100%;
  display: grid;
  grid-template-columns: 24% 76%;
}
.mini-ui.is-light .mini-rail { background: var(--settings-preview-light-rail); border-right: 1px solid var(--settings-preview-light-line); }
.mini-ui.is-light .mini-body {
  background: var(--settings-preview-light-bg);
  padding: 8px 7px;
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.mini-ui.is-light .mini-body i { display: block; height: 4px; border-radius: 3px; background: var(--settings-preview-light-line); }
.mini-ui.is-light .mini-body i.is-short { width: 58%; background: var(--navy); opacity: .72; }
.mini-ui.is-light .mini-body i.is-accent { width: 44%; height: 6px; background: var(--consult-gold); }

.mini-ui.is-dark .mini-rail { background: var(--settings-preview-dark-rail); border-right: 1px solid color-mix(in srgb, var(--white) 10%, transparent); }
.mini-ui.is-dark .mini-body {
  background: var(--settings-preview-dark-bg);
  padding: 8px 7px;
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.mini-ui.is-dark .mini-body i { display: block; height: 4px; border-radius: 3px; background: var(--settings-preview-dark-line); }
.mini-ui.is-dark .mini-body i.is-short { width: 58%; background: var(--activity-muted); opacity: .8; }
.mini-ui.is-dark .mini-body i.is-accent { width: 44%; height: 6px; background: var(--activity-high); }

.mini-split {
  width: 100%;
  height: 100%;
  display: grid;
  grid-template-columns: 1fr 1fr;
}
.mini-half {
  padding: 8px 5px;
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.mini-half i { display: block; height: 4px; border-radius: 3px; }
.mini-half.is-light { background: var(--settings-preview-light-bg); border-right: 1px solid var(--settings-border); }
.mini-half.is-light i { background: var(--settings-preview-light-line); }
.mini-half.is-light i:first-child { width: 70%; background: var(--navy); opacity: .68; }
.mini-half.is-dark { background: var(--settings-preview-dark-bg); }
.mini-half.is-dark i { background: var(--settings-preview-dark-line); }
.mini-half.is-dark i:first-child { width: 70%; background: var(--activity-high); }

.px-stepper {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.px-box {
  display: inline-flex;
  align-items: center;
  height: 36px;
  border-radius: 10px;
  border: 1px solid var(--settings-border-strong);
  background: var(--settings-input);
  overflow: hidden;
}
.px-box button {
  width: 30px;
  height: 100%;
  border: 0;
  background: transparent;
  color: var(--settings-muted);
  display: grid;
  place-items: center;
  cursor: pointer;
}
.px-box button:hover:not(:disabled) {
  background: var(--settings-card-hover);
  color: var(--settings-fg);
}
.px-box button:disabled {
  opacity: .35;
  cursor: not-allowed;
}
.px-box input {
  width: 42px;
  border: 0;
  background: transparent;
  color: var(--settings-fg);
  text-align: center;
  font: inherit;
  font-weight: 560;
  font-variant-numeric: tabular-nums;
  outline: none;
}
.px-unit {
  font-size: 13px;
  color: var(--settings-muted);
}

.typo-preview {
  margin-top: 20px;
  padding: 16px 18px;
  border-radius: 14px;
  background: var(--settings-card);
  border: 1px solid var(--settings-border);
  box-shadow: var(--settings-shadow);
}
.typo-preview__meta {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 12px;
  font-size: max(12px, var(--patient-ui-size) - 2px);
  color: var(--settings-muted);
  margin-bottom: 8px;
}
.typo-preview__body {
  font-size: var(--patient-content-size);
  line-height: 1.72;
  color: var(--settings-fg);
}

@media (max-width: 640px) {
  .s-row {
    flex-direction: column;
    align-items: flex-start;
  }
  .mode-grid {
    width: 100%;
  }
}
</style>
