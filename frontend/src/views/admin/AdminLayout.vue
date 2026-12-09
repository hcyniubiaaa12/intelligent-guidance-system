<template>
  <div class="admin-root">
    <div class="a-shell">
      <!-- 侧栏：曜石深青灰实底，左青色高亮条，可收折为 64px 图标轨 -->
      <aside class="a-side" :class="{ 'a-side--collapsed': collapsed }">
        <div class="a-side__brand">
          <div v-if="!collapsed" class="a-side__brand-left">
            <span class="a-side__mark">+</span>
            <div class="a-side__title">
              智能导诊
              <small>CLINICAL CONSOLE</small>
            </div>
          </div>
          <button
            class="a-side__toggle"
            :title="collapsed ? '展开侧栏' : '收起侧栏'"
            @click="collapsed = !collapsed"
          >
            <el-icon><Expand v-if="collapsed" /><Fold v-else /></el-icon>
          </button>
        </div>

        <nav class="a-nav">
          <router-link
            v-for="item in navs"
            :key="item.path"
            :to="item.path"
            class="a-nav__item"
            :class="{ 'a-nav__item--on': route.path.startsWith(item.path) }"
            :title="collapsed ? item.label : undefined"
          >
            <el-icon class="a-nav__icon"><component :is="item.icon" /></el-icon>
            <span v-if="!collapsed">{{ item.label }}</span>
          </router-link>
        </nav>

        <div class="a-side__user">
          <el-dropdown trigger="click" @command="onUserCommand">
            <button class="a-side__user-btn" :title="collapsed ? user.nickname || '管理员' : undefined">
              <span class="a-side__avatar">{{ (user.nickname || '管')[0] }}</span>
              <template v-if="!collapsed">
                <span class="a-side__user-name">{{ user.nickname || '管理员' }}</span>
                <el-icon class="a-side__caret"><ArrowUp /></el-icon>
              </template>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </aside>

      <!-- 主区 -->
      <div class="a-main">
        <header class="a-topbar">
          <div>
            <div class="a-topbar__title">{{ route.meta.title || '控制台' }}</div>
            <div v-if="route.meta.sub" class="a-topbar__sub">{{ route.meta.sub }}</div>
          </div>
          <div class="a-topbar__ops">
            <!-- 区间分段切换器：只在数据看板出现 -->
            <div v-if="isDashboard" class="a-seg" role="group" aria-label="统计时间范围">
              <button
                v-for="d in RANGES"
                :key="d"
                class="a-seg__item"
                :class="{ 'a-seg__item--on': activeDays === d }"
                @click="switchRange(d)"
              >
                近 {{ d }} 天
              </button>
            </div>
            <a
              href="/"
              target="_blank"
              rel="noopener noreferrer"
              class="a-btn a-btn--ghost a-btn--sm"
              style="text-decoration: none"
            >
              前往患者端
              <el-icon><TopRight /></el-icon>
            </a>
          </div>
        </header>

        <div class="a-content">
          <router-view />
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Fold, Expand, ArrowUp, DataAnalysis, Collection, User, Setting, TopRight
} from '@element-plus/icons-vue'
import { useUserStore } from '../../stores/user'
import { logout as apiLogout } from '../../api/auth'
import '../../styles/admin.css'

const route = useRoute()
const router = useRouter()
const user = useUserStore()

const collapsed = ref(false)

async function onLogout() {
  try {
    await ElMessageBox.confirm('确认退出当前账号？', '退出登录', {
      confirmButtonText: '退出',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await apiLogout()
  } finally {
    user.logout()
    router.push('/login')
    ElMessage.success('已退出登录')
  }
}

function onUserCommand(cmd) {
  if (cmd === 'logout') onLogout()
}

const RANGES = [7, 30]
const isDashboard = computed(() => route.name === 'dashboard')
const activeDays = computed(() => Number(route.query.days) || 7)

function switchRange(days) {
  if (days !== activeDays.value) {
    router.replace({ path: route.path, query: { ...route.query, days } })
  }
}

const navs = [
  { path: '/admin/dashboard', label: '数据看板', icon: DataAnalysis },
  { path: '/admin/kb', label: '知识库管理', icon: Collection },
  { path: '/admin/users', label: '用户管理', icon: User },
  { path: '/admin/llm', label: 'LLM 配置', icon: Setting }
]
</script>
