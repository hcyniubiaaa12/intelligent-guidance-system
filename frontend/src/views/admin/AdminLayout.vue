<template>
  <AnimateUIProvider :tempo="0.85" reduced-motion="user">
    <div class="admin-root">
      <AdminSidebar :pages="pages" :collapsed="collapsed" />

      <div class="a-main">
        <header class="a-header">
          <div class="a-topbar">
            <Button
              type="button"
              class="a-icon-btn"
              :title="toggleLabel"
              :aria-label="toggleLabel"
              :aria-expanded="!collapsed"
              @click="collapsed = !collapsed"
            ><AdminIcon :icon="collapsed ? PanelLeftOpen : PanelLeftClose" :size="21" /></Button>
            <nav class="a-crumbs" aria-label="面包屑">
              <router-link to="/admin/dashboard">首页</router-link>
              <span v-if="route.meta.parentTitle">{{ route.meta.parentTitle }}</span>
              <span aria-current="page">{{ route.meta.title }}</span>
            </nav>
            <div class="a-topbar__ops">
              <Button type="button" class="a-icon-btn" title="搜索菜单 (Ctrl + K)" aria-label="搜索菜单" @click="openSearch">
                <AdminIcon :icon="Search" :size="21" />
              </Button>
              <Button
                v-if="canFullscreen"
                type="button"
                class="a-icon-btn"
                :title="fullscreen ? '退出全屏' : '全屏显示'"
                :aria-label="fullscreen ? '退出全屏' : '全屏显示'"
                @click="toggleFullscreen"
              ><AdminIcon :icon="fullscreen ? Minimize : Maximize" :size="20" /></Button>
              <AdminMenu
                class="a-side__user-btn"
                :items="[{ key: 'logout', label: '退出登录', icon: LogOut }]"
                :aria-label="account + '，账号菜单'"
                @select="onLogout"
              >
                <span class="a-avatar" aria-hidden="true">{{ account[0] }}</span>
                <span class="a-account-name">{{ account }}</span>
                <AdminIcon :icon="ChevronDown" :size="16" />
              </AdminMenu>
            </div>
          </div>
          <AdminTabs :refreshing="refreshing" @refresh="refreshPage" @closed="views.delete($event)" />
        </header>

        <main class="a-content">
          <router-view v-slot="{ Component }">
            <div :key="route.path" class="a-page">
              <component :is="Component" ref="page" />
            </div>
          </router-view>
        </main>
      </div>

      <el-dialog v-model="searchOpen" title="搜索菜单" width="500px" top="12vh" destroy-on-close @open-auto-focus="focusSearch">
        <div class="a-search" @keydown.up.prevent="move(-1)" @keydown.down.prevent="move(1)">
          <el-input
            ref="searchInput"
            v-model="keyword"
            clearable
            placeholder="输入菜单名称"
            aria-label="菜单名称"
            role="combobox"
            aria-expanded="true"
            aria-controls="admin-search-list"
            :aria-activedescendant="matches.length ? 'admin-option-' + highlighted : undefined"
            @keydown.enter.prevent="selectPage($event)"
          />
          <div id="admin-search-list" role="listbox" aria-label="管理页面" class="a-search__list">
            <button
              v-for="(item, index) in matches"
              :id="'admin-option-' + index"
              :key="item.path"
              type="button"
              role="option"
              :aria-selected="index === highlighted"
              @pointermove="highlighted = index"
              @click="go(item)"
            >
              <AdminIcon :icon="item.icon" />{{ item.parent ? item.parent + ' / ' : '' }}{{ item.title }}
              <AdminIcon v-if="index === highlighted" :icon="CornerDownLeft" :size="16" />
            </button>
            <div v-if="!matches.length" class="a-empty">未找到匹配的菜单</div>
          </div>
        </div>
      </el-dialog>
    </div>
  </AnimateUIProvider>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from '../../plugins/adminElements'
import { AnimateUIProvider } from '@animate-ui/vue/provider'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import {
  BookOpen, ChartNoAxesColumn, ChevronDown, CornerDownLeft, Hospital, LogOut, Maximize,
  Minimize, PanelLeftClose, PanelLeftOpen, Search, Settings, ShieldCheck, UserRound
} from 'lucide'
import AdminIcon from './AdminIcon'
import AdminMenu from './AdminMenu.vue'
import AdminSidebar from './AdminSidebar.vue'
import AdminTabs from './AdminTabs.vue'
import { ADMIN_VIEWS } from './adminView'
import { useUserStore } from '../../stores/user'
import { logout as apiLogout } from '../../api/auth'
import '../../styles/admin.css'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const account = computed(() => user.nickname || '管理员')
const views = new Map()
provide(ADMIN_VIEWS, views)

const icons = {
  dashboard: ChartNoAxesColumn, depts: Hospital, kb: BookOpen, users: UserRound,
  'sensitive-words': ShieldCheck, 'config-model': Settings, 'config-kb': Settings, 'config-sensitive': Settings
}
const pages = Object.entries(icons).map(([name, icon]) => {
  const { path, meta } = router.resolve({ name })
  return { path, icon, title: meta.title, parent: meta.parentTitle }
})

const collapsed = ref(false)
const toggleLabel = computed(() => collapsed.value ? '展开侧栏' : '收起侧栏')

const page = ref(null)
const refreshing = ref(false)
async function refreshPage() {
  if (refreshing.value || !page.value?.refresh) return
  refreshing.value = true
  try {
    await page.value.refresh()
  } finally {
    refreshing.value = false
  }
}

const searchOpen = ref(false)
watch(() => route.path, (path, previous) => {
  if (!route.meta.requiresAdmin) return
  document.title = route.meta.title + ' · 智能导诊'
  searchOpen.value = false
  if (previous) window.scrollTo(0, 0)
}, { immediate: true })
const searchInput = ref(null)
const keyword = ref('')
const highlighted = ref(0)
const matches = computed(() => pages.filter(item => ((item.parent || '') + item.title).includes(keyword.value.trim())))
watch(keyword, () => { highlighted.value = 0 })
function openSearch() {
  keyword.value = ''
  highlighted.value = 0
  searchOpen.value = true
}
function focusSearch() {
  // 等弹窗的焦点陷阱完成首次定位，快捷键打开后可以直接输入。
  requestAnimationFrame(() => searchInput.value?.focus())
}
function searchShortcut(e) {
  if (!(e.metaKey || e.ctrlKey) || e.key.toLowerCase() !== 'k' || e.isComposing) return
  if (Array.from(document.querySelectorAll('.el-overlay')).some(el => el.getClientRects().length)) return
  e.preventDefault()
  openSearch()
}
function move(step) {
  if (!matches.value.length) return
  highlighted.value = (highlighted.value + step + matches.value.length) % matches.value.length
  nextTick(() => document.getElementById('admin-option-' + highlighted.value)?.scrollIntoView({ block: 'nearest' }))
}
function selectPage(e) {
  if (!e.isComposing && matches.value.length) go(matches.value[highlighted.value])
}
function go(item) {
  searchOpen.value = false
  router.push(item.path)
}

const canFullscreen = document.fullscreenEnabled
const fullscreen = ref(Boolean(document.fullscreenElement))
function syncFullscreen() { fullscreen.value = Boolean(document.fullscreenElement) }
async function toggleFullscreen() {
  try {
    if (document.fullscreenElement) await document.exitFullscreen()
    else await document.documentElement.requestFullscreen()
  } catch {
    ElMessage.warning('浏览器未允许切换全屏')
  }
}

async function onLogout() {
  try {
    await ElMessageBox.confirm('确认退出当前账号？', '退出登录', {
      confirmButtonText: '退出', cancelButtonText: '取消', type: 'warning'
    })
  } catch {
    return
  }
  try {
    await apiLogout()
  } catch {
    ElMessage.warning('未能通知服务器，已清除本地登录信息')
  } finally {
    user.logout()
    router.replace('/login')
  }
}

onMounted(() => {
  document.addEventListener('fullscreenchange', syncFullscreen)
  window.addEventListener('keydown', searchShortcut)
})
onBeforeUnmount(() => {
  document.removeEventListener('fullscreenchange', syncFullscreen)
  window.removeEventListener('keydown', searchShortcut)
})
</script>
