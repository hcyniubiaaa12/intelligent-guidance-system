<template>
  <section class="s-panel" aria-labelledby="notify-heading">
    <header class="s-head">
      <div>
        <h1 id="notify-heading">通知</h1>
        <p>选择在医向导打开时接收哪些提醒</p>
      </div>
    </header>

    <h2 class="s-group-title">桌面通知</h2>
    <div class="s-list">
      <div class="s-row" :class="{ 'is-dimmed': isDimmed('desktopPermission') }">
        <div class="s-meta">
          <h3>浏览器通知</h3>
          <p role="status">{{ receipt || permissionHint }}</p>
        </div>
        <div class="s-control">
          <button v-if="permission === 'default'" type="button" class="sound-btn" @click="requestPermission">
            开启桌面通知
          </button>
          <button type="button" class="sound-btn" @click="notify('test')">
            <Icon name="Bell" :size="15" />测试通知
          </button>
        </div>
      </div>
      <div class="s-row" :class="{ 'is-dimmed': isDimmed('turnDoneNotify') }">
        <div class="s-meta">
          <h3>轮次完成通知</h3>
          <p>助手回完话时的提醒总开关。关闭后，追问、代挂和伙伴也不会提醒。</p>
        </div>
        <div class="s-control">
          <SettingsDropdown
            :model-value="settings.state.turnDoneNotify"
            :options="TURN_NOTIFY_OPTIONS"
            aria-label="轮次完成通知"
            @update:model-value="settings.update({ turnDoneNotify: $event })"
          />
        </div>
      </div>

      <div class="s-row" :class="{ 'is-dimmed': isDimmed('notifyBookingConfirm'), 'is-paused': turnOff }">
        <div class="s-meta">
          <h3>启用代挂确认通知</h3>
          <p v-if="turnOff">先开启上方的「轮次完成通知」后生效</p>
          <p v-else>对话代挂完成时，提醒您查看挂号结果</p>
        </div>
        <div class="s-control">
          <button
            type="button"
            role="switch"
            class="s-switch"
            :aria-checked="settings.state.notifyBookingConfirm"
            aria-label="启用代挂确认通知"
            @click="settings.update({ notifyBookingConfirm: !settings.state.notifyBookingConfirm })"
          />
        </div>
      </div>

      <div class="s-row" :class="{ 'is-dimmed': isDimmed('notifyFollowup'), 'is-paused': turnOff }">
        <div class="s-meta">
          <h3>启用追问提醒通知</h3>
          <p v-if="turnOff">先开启上方的「轮次完成通知」后生效</p>
          <p v-else>当导诊需要您补充症状细节或确认部位时显示提醒</p>
        </div>
        <div class="s-control">
          <button
            type="button"
            role="switch"
            class="s-switch"
            :aria-checked="settings.state.notifyFollowup"
            aria-label="启用追问提醒通知"
            @click="settings.update({ notifyFollowup: !settings.state.notifyFollowup })"
          />
        </div>
      </div>

      <div class="s-row" :class="{ 'is-dimmed': isDimmed('notifyCompanion'), 'is-paused': turnOff }">
        <div class="s-meta">
          <h3>启用智能伙伴通知</h3>
          <p v-if="turnOff">先开启上方的「轮次完成通知」后生效</p>
          <p v-else-if="!settings.state.companionVisible">显示智能伙伴后，可在角色旁查看进度和回复摘要</p>
          <p v-else>在悬浮伙伴旁显示问诊进度和回复摘要</p>
        </div>
        <div class="s-control">
          <button
            type="button"
            role="switch"
            class="s-switch"
            :aria-checked="settings.state.notifyCompanion"
            aria-label="启用智能伙伴通知"
            @click="settings.update({ notifyCompanion: !settings.state.notifyCompanion })"
          />
        </div>
      </div>

      <div class="s-row" :class="{ 'is-dimmed': isDimmed('notifySound') }">
        <div class="s-meta">
          <h3>通知提示音</h3>
          <p>导诊完成、确认挂号与追问提醒时的提示音</p>
        </div>
        <div class="s-control">
          <button
            type="button"
            class="sound-btn"
            :disabled="settings.state.notifySound === 'mute'"
            :aria-label="settings.state.notifySound === 'mute' ? '当前已静音' : '试听当前提示音'"
            @click="playNotifySound(settings.state.notifySound)"
          >
            <Icon :name="settings.state.notifySound === 'mute' ? 'VolumeX' : 'Volume2'" :size="15" />
            <span>试听</span>
          </button>
          <SettingsDropdown
            :model-value="settings.state.notifySound"
            :options="SOUND_OPTIONS"
            aria-label="通知提示音"
            @update:model-value="onSelectSound"
          />
        </div>
      </div>
    </div>

    <h2 class="s-group-title is-spaced">导诊通知</h2>
    <div class="s-list">
      <div class="s-row" :class="{ 'is-dimmed': isDimmed('notifyProfileCandidate') }">
        <div class="s-meta">
          <h3>健康档案候选更新</h3>
          <p>出现新的待确认项时提醒您，确认后才会写入档案</p>
        </div>
        <div class="s-control">
          <SettingsDropdown
            :model-value="settings.state.notifyProfileCandidate"
            :options="PROFILE_NOTIFY_OPTIONS"
            aria-label="健康档案候选更新通知方式"
            @update:model-value="settings.update({ notifyProfileCandidate: $event })"
          />
        </div>
      </div>

      <div class="s-row" :class="{ 'is-dimmed': isDimmed('notifyVisitCare') }">
        <div class="s-meta">
          <h3>挂号与诊前关怀</h3>
          <p>挂号或改科成功后，提醒您核对科室和院区路线</p>
        </div>
        <div class="s-control">
          <SettingsDropdown
            :model-value="settings.state.notifyVisitCare"
            :options="VISIT_CARE_OPTIONS"
            aria-label="挂号与诊前关怀通知方式"
            @update:model-value="settings.update({ notifyVisitCare: $event })"
          />
        </div>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { useSettingsStore } from '../../../stores/settings'
import { usePatientNotices } from '../usePatientNotices'
import {
  PROFILE_NOTIFY_OPTIONS,
  SOUND_OPTIONS,
  TURN_NOTIFY_OPTIONS,
  VISIT_CARE_OPTIONS
} from '../../../utils/patientSettings'
import { playNotifySound } from '../../../utils/notifySound'
import { Icon } from '../visit/Icon'
import SettingsDropdown from './SettingsDropdown.vue'

const props = defineProps({
  search: { type: Object, required: true }
})

const settings = useSettingsStore()
const { permission, receipt, requestPermission, notify } = usePatientNotices()
const turnOff = computed(() => settings.state.turnDoneNotify === 'off')
const permissionHint = computed(() => ({
  granted: '已允许桌面通知。系统通知不显示问诊内容。',
  default: '桌面通知尚未授权，推送将改为站内提醒。',
  denied: '浏览器已阻止桌面通知，当前使用站内提醒。可在地址栏的网站权限中更改。',
  unsupported: '当前环境不支持桌面通知，推送将改为站内提醒。'
})[permission.value])

function isDimmed(key) {
  return props.search.active && !props.search.matchedKeys.has(key)
}

function onSelectSound(kind) {
  settings.update({ notifySound: kind })
  playNotifySound(kind)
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
.s-group-title.is-spaced {
  margin-top: 30px;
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
.s-row.is-paused {
  opacity: .62;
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

.s-switch {
  width: 44px;
  height: 25px;
  border-radius: 999px;
  border: 0;
  padding: 3px;
  background: var(--settings-toggle-off);
  cursor: pointer;
  position: relative;
  transition: background-color .22s var(--ease);
}
.s-switch::after {
  content: '';
  display: block;
  width: 19px;
  height: 19px;
  border-radius: 50%;
  background: var(--white);
  box-shadow: 0 1px 4px color-mix(in srgb, var(--night) 28%, transparent);
  transform: translateX(0);
  transition: transform .22s var(--ease);
}
.s-switch[aria-checked="true"] {
  background: var(--settings-toggle-on);
}
.s-switch[aria-checked="true"]::after {
  transform: translateX(19px);
}

.sound-btn {
  height: 36px;
  padding: 0 12px;
  border-radius: 10px;
  border: 1px solid var(--settings-border-strong);
  background: var(--settings-card);
  color: var(--settings-fg);
  font: inherit;
  font-size: calc(var(--patient-ui-size) - 0.5px);
  display: inline-flex;
  align-items: center;
  gap: 6px;
  cursor: pointer;
  transition: background-color .16s var(--ease), border-color .16s;
}
.sound-btn:hover:not(:disabled) {
  background: var(--settings-card-hover);
  border-color: var(--settings-accent);
}
.sound-btn:disabled {
  opacity: .45;
  cursor: not-allowed;
}

@media (max-width: 640px) {
  .s-row {
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }
  .s-control { flex-wrap: wrap; max-width: 100%; }
}
</style>
