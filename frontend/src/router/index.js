import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '../stores/user'

const routes = [
  { path: '/login', name: 'login', component: () => import('../views/common/Login.vue') },
  { path: '/preview', name: 'preview', component: () => import('../components/patient/BodyMapPreview.vue'), meta: { public: true } },
  // —— 患者端（手写 CSS，手机与桌面）——
  // 公开路由：游客可看接诊卡（不发任何 /api 请求，靠前端不请求实现，后端鉴权不放宽）
  { path: '/', name: 'chat', component: () => import('../views/patient/Chat.vue'), meta: { public: true } },
  { path: '/register', name: 'sim-register', component: () => import('../views/patient/SimRegister.vue') },
  // 就诊记录已并入首页左侧栏（点会话即只读回放）；老链接重定向回首页，不留 404
  { path: '/records', redirect: '/' },
  // —— 管理端（Element Plus，PC，校验 ROLE_ADMIN）——
  {
    path: '/admin',
    component: () => import('../views/admin/AdminLayout.vue'),
    meta: { requiresAdmin: true },
    children: [
      { path: '', redirect: '/admin/dashboard' },
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('../views/admin/Dashboard.vue'),
        meta: { title: '数据看板', sub: '导诊运行 · 推荐采纳 · 知识库健康度（区间由顶栏切换）' }
      },
      {
        path: 'kb',
        name: 'kb',
        component: () => import('../views/admin/KbManage.vue'),
        meta: { title: '知识库管理', sub: '科室 / 文档 / 术语白名单' }
      },
      {
        path: 'users',
        name: 'users',
        component: () => import('../views/admin/UserManage.vue'),
        meta: { title: '用户管理', sub: '账号状态 · 敏感词库' }
      },
      {
        path: 'llm',
        name: 'llm-config',
        component: () => import('../views/admin/LlmConfig.vue'),
        meta: { title: 'LLM 配置', sub: 'DeepSeek 对话 / 阿里 embedding / rerank' }
      }
    ]
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

// 路由守卫：未登录跳登录；admin 路由校验 ROLE_ADMIN
router.beforeEach((to) => {
  const user = useUserStore()
  if (to.path !== '/login' && !to.meta.public && user.isGuest) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (to.meta.requiresAdmin && !user.isAdmin) {
    return { path: '/' }
  }
})

export default router
