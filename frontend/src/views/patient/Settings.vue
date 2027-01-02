<template>
  <div class="settings-page">
    <aside class="settings-rail" aria-label="设置导航">
      <button type="button" class="settings-back" aria-label="返回应用" @click="goBack">
        <Icon name="ArrowLeft" :size="16" />
        <span>返回应用</span>
      </button>

      <div class="settings-search">
        <Icon name="Search" :size="15" class="settings-search__icon" />
        <input
          v-model="query"
          type="search"
          autocomplete="off"
          placeholder="搜索设置…"
          aria-label="搜索设置项"
        />
      </div>

      <div class="settings-group">
        <div class="settings-group__label">个人资料</div>
        <button type="button" class="settings-profile" :aria-label="displayName + '，个人资料'" aria-haspopup="dialog" @click="activityOpen = true">
          <span class="settings-avatar" aria-hidden="true">{{ initial }}</span>
          <span class="settings-profile__name">{{ displayName }}</span>
          <Icon name="ArrowUpRight" :size="15" class="settings-profile__ext" />
        </button>
      </div>

      <nav class="settings-group" aria-label="应用设置">
        <div class="settings-group__label">应用</div>
        <button
          v-for="item in navItems"
          :key="item.section"
          type="button"
          class="settings-nav"
          :class="{ 'is-active': section === item.section }"
          :aria-current="section === item.section ? 'page' : undefined"
          @click="goSection(item.section)"
        >
          <Icon :name="item.icon" :size="17" />
          <span>{{ item.label }}</span>
        </button>
      </nav>
    </aside>

    <div class="settings-body">
      <div class="settings-inner">
        <div v-if="settings.syncError" class="settings-error" role="alert">
          {{ settings.syncError }}<button type="button" @click="settings.flushSave()">重试</button>
        </div>
        <AppearancePanel v-if="section === 'appearance'" :search="searchResult" />
        <NotificationsPanel v-else-if="section === 'notifications'" :search="searchResult" />
        <CompanionPanel v-else />
      </div>
    </div>

    <PatientActivityDialog v-if="activityOpen && !user.isGuest" @close="activityOpen = false" />
  </div>
</template>

<script setup>
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { useSettingsStore } from '../../stores/settings'
import { resolveSettingsSection, searchSettings } from '../../utils/patientSettings'
import { Icon } from '../../components/patient/visit/Icon'
import AppearancePanel from '../../components/patient/settings/AppearancePanel.vue'
import NotificationsPanel from '../../components/patient/settings/NotificationsPanel.vue'
import CompanionPanel from '../../components/patient/settings/CompanionPanel.vue'

const PatientActivityDialog = defineAsyncComponent(() => import('../../components/patient/PatientActivityDialog.vue'))

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const settings = useSettingsStore()

const query = ref('')
const activityOpen = ref(false)

const navItems = [
  { section: 'appearance', label: '外观', icon: 'Sun' },
  { section: 'notifications', label: '通知', icon: 'Bell' },
  { section: 'companion', label: '智能伙伴', icon: 'Bot' }
]

const section = computed(() => resolveSettingsSection(route.params.section))
const searchResult = computed(() => searchSettings(query.value))
const displayName = computed(() => user.nickname || user.username || '我的就诊')
const initial = computed(() => Array.from(displayName.value.trim() || '我')[0])

watch(searchResult, (res) => {
  if (res.active && res.firstSection && res.firstSection !== section.value) {
    router.replace({ name: 'settings', params: { section: res.firstSection } })
  }
})

function goSection(target) {
  if (target === section.value) return
  router.push({ name: 'settings', params: { section: target } })
}

function goBack() {
  router.push('/chat')
}
</script>

<style scoped>
.settings-page {
  height: 100vh;
  height: 100dvh;
  display: grid;
  grid-template-columns: 264px minmax(0, 1fr);
  background: var(--settings-bg);
  color: var(--settings-fg);
  font-size: var(--patient-ui-size);
  line-height: 1.55;
}
.settings-rail {
  overflow-y: auto;
  background: var(--settings-rail);
  border-right: 1px solid var(--settings-border);
  padding: 20px 14px 24px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.settings-back {
  border: 0;
  background: transparent;
  color: var(--settings-fg);
  font: inherit;
  font-weight: 540;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 10px;
  cursor: pointer;
  align-self: flex-start;
  transition: background-color .16s var(--ease);
}
.settings-back:hover {
  background: var(--settings-rail-hover);
}
.settings-search {
  position: relative;
  display: flex;
  align-items: center;
}
.settings-search__icon {
  position: absolute;
  left: 11px;
  color: var(--settings-muted);
  pointer-events: none;
}
.settings-search input {
  width: 100%;
  height: 36px;
  padding: 0 12px 0 34px;
  border-radius: 10px;
  border: 1px solid var(--settings-border);
  background: var(--settings-input);
  color: var(--settings-fg);
  font: inherit;
  font-size: calc(var(--patient-ui-size) - 0.5px);
}
.settings-search input::placeholder {
  color: var(--settings-muted);
}
.settings-group {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.settings-group__label {
  font-size: 12px;
  font-weight: 500;
  color: var(--settings-muted);
  padding: 6px 10px 4px;
  letter-spacing: .04em;
}
.settings-profile {
  border: 0;
  background: transparent;
  color: var(--settings-fg);
  font: inherit;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 11px;
  cursor: pointer;
  text-align: left;
  transition: background-color .16s var(--ease);
}
.settings-profile:hover {
  background: var(--settings-rail-hover);
}
.settings-avatar {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--paper);
  color: var(--copper);
  display: grid;
  place-items: center;
  font-size: 13px;
  font-weight: 600;
  flex: none;
}
.settings-profile__name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.settings-profile__ext {
  margin-left: auto;
  color: var(--settings-muted);
  flex: none;
}
.settings-nav {
  border: 0;
  background: transparent;
  color: var(--settings-fg);
  font: inherit;
  height: 40px;
  padding: 0 11px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  text-align: left;
  transition: background-color .16s var(--ease), box-shadow .16s var(--ease);
}
.settings-nav:hover {
  background: var(--settings-rail-hover);
}
.settings-nav :deep(svg) {
  color: var(--settings-muted);
  flex: none;
}
.settings-nav.is-active {
  background: var(--settings-rail-active);
  font-weight: 600;
  box-shadow: var(--settings-shadow);
}
.settings-nav.is-active :deep(svg) {
  color: var(--settings-accent);
}

.settings-body {
  padding: 44px clamp(22px, 6vw, 72px) 72px;
  overflow-y: auto;
}
.settings-inner {
  max-width: 720px;
  margin: 0 auto;
}
.settings-error {
  padding: 10px 14px;
  margin-bottom: 16px;
  background: var(--alert-soft);
  border-radius: var(--r-sm);
  color: var(--alert);
}
.settings-error button {
  margin-left: 10px;
  border: 0;
  color: inherit;
  background: none;
  font: inherit;
  text-decoration: underline;
  cursor: pointer;
}

@media (max-width: 820px) {
  .settings-page {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: auto minmax(0, 1fr);
  }
  .settings-rail {
    border-right: 0;
    border-bottom: 1px solid var(--settings-border);
    display: grid;
    grid-template-columns: auto minmax(0, 1fr) auto;
    align-items: center;
    padding: 10px 12px;
    gap: 6px 10px;
  }
  .page-settings:has(.pet-float.is-docked) .settings-rail {
    min-height: calc(var(--patient-pet-size) + 20px);
    padding-right: calc(var(--patient-pet-size) + 24px);
  }
  .settings-group__label, .settings-profile__ext { display: none; }
  .settings-back, .settings-profile { padding: 4px; min-height: 36px; align-self: center; }
  .settings-search input { min-width: 0; font-size: min(var(--patient-ui-size), 15px); }
  nav.settings-group { grid-column: 1 / -1; flex-direction: row; }
  .settings-nav { flex: auto; gap: 5px; padding-inline: 4px; justify-content: center; height: 35px; }
  .settings-profile__name { max-width: 128px; }
  .settings-body {
    padding: 20px 18px max(34px, env(safe-area-inset-bottom));
  }
}
@media (max-width: 560px) {
  .settings-profile__name, .settings-back span, .settings-nav :deep(svg) { display: none; }
  .settings-nav { font-size: min(var(--patient-ui-size), 15px); padding-inline: 2px; }
  .settings-back { width: 32px; justify-content: center; }
  .settings-rail { gap: 6px; }
  .settings-search input { padding-right: 4px; }
  .settings-profile { gap: 0; }
  .settings-body { padding-inline: 14px; }
}
@media (max-width: 359px) {
  .settings-rail { padding-left: 6px; }
  .settings-nav { font-size: min(var(--patient-ui-size), 14px); }
  .settings-search input { padding-left: 8px; }
  .settings-search__icon { display: none; }
  .settings-rail .settings-nav {
    white-space: nowrap;
  }
}
</style>
