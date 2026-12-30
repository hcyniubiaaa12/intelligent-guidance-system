<template>
  <div class="a-tabs">
    <nav ref="rail" class="a-tabs__rail" aria-label="已打开页面" @wheel="scrollTabs">
      <div v-for="tab in tabs" :key="tab.path" class="a-tab" :class="{ 'is-current': tab.path === route.path }">
        <router-link :to="tab.fullPath" @auxclick.middle.prevent="close(tab)">{{ tab.title }}</router-link>
        <button
          v-if="tab.path !== home"
          type="button"
          class="a-tab__close"
          :aria-label="'关闭' + tab.title"
          @click="close(tab)"
        ><AdminIcon :icon="X" :size="15" /></button>
      </div>
    </nav>
    <AdminMenu class="a-icon-btn" aria-label="页签操作" title="页签操作" :items="commands" @select="run">
      <AdminIcon :icon="ChevronDown" />
    </AdminMenu>
    <Button
      type="button"
      class="a-icon-btn"
      aria-label="刷新当前页面"
      title="刷新当前页面"
      :disabled="refreshing"
      @click="$emit('refresh')"
    ><AdminIcon :icon="RotateCw" :class="{ 'is-spinning': refreshing }" /></Button>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ChevronDown, RotateCw, X } from 'lucide'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import AdminIcon from './AdminIcon'
import AdminMenu from './AdminMenu.vue'

defineProps({ refreshing: Boolean })
const emit = defineEmits(['refresh', 'closed'])
const router = useRouter()
const route = useRoute()
const home = '/admin/dashboard'
const tabs = ref([{ path: home, fullPath: home, title: '数据看板' }])
const rail = ref(null)
const commands = computed(() => [
  { key: 'current', label: '关闭当前', disabled: route.path === home },
  { key: 'others', label: '关闭其他', disabled: !tabs.value.some(t => t.path !== home && t.path !== route.path) },
  { key: 'all', label: '全部关闭', disabled: tabs.value.length === 1 }
])

// 一条路由只保留一个页签。以最后一次访问的完整地址恢复时间窗口和科室筛选。
watch(() => route.fullPath, async () => {
  if (!route.meta.requiresAdmin) return
  const tab = tabs.value.find(t => t.path === route.path)
  if (tab) tab.fullPath = route.fullPath
  else tabs.value.push({ path: route.path, fullPath: route.fullPath, title: route.meta.title })
  await nextTick()
  rail.value?.querySelector('.is-current')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
}, { immediate: true })

function scrollTabs(event) {
  const el = rail.value
  if (el.scrollWidth <= el.clientWidth || !event.deltaY) return
  el.scrollLeft += event.deltaY
  event.preventDefault()
}

async function close(tab) {
  if (!tab || tab.path === home) return
  if (tab.path === route.path) {
    const index = tabs.value.indexOf(tab)
    const next = tabs.value[index + 1] || tabs.value[index - 1]
    if (await router.push(next.fullPath)) return
  }
  tabs.value = tabs.value.filter(t => t.path !== tab.path)
  emit('closed', tab.path)
}

async function run(key) {
  if (key === 'current') return close(tabs.value.find(t => t.path === route.path))
  if (key === 'all' && route.path !== home && await router.push(tabs.value[0].fullPath)) return
  for (const tab of tabs.value) {
    if (tab.path !== home && tab.path !== route.path) await close(tab)
  }
}
</script>

<style scoped>
.a-tabs {
  display: flex;
  align-items: center;
  height: 44px;
  padding: 0 12px;
  gap: 4px;
  border-top: 1px solid var(--line);
}
.a-tabs__rail {
  flex: 1;
  display: flex;
  align-items: stretch;
  height: 100%;
  overflow-x: auto;
  scrollbar-width: none;
  gap: 6px;
}
.a-tab {
  display: flex;
  align-items: center;
  padding: 0 9px 0 13px;
  gap: 5px;
  white-space: nowrap;
  border-bottom: 2px solid transparent;
}
.a-tab:first-child { padding-right: 13px; }
.a-tab:hover { background: var(--wash); }
.a-tab.is-current { color: var(--blue); font-weight: 600; border-color: var(--accent); }
.a-tab a { display: flex; align-items: center; height: 100%; text-decoration: none; color: inherit; }
.a-tab__close {
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  border: none;
  border-radius: 4px;
  background: none;
  color: inherit;
  cursor: pointer;
}
.a-tab__close:hover { color: var(--ink); background: #203e6517; }
</style>
