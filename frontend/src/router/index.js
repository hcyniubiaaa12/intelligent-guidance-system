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
        meta: { title: '数据看板' }
      },
      {
        path: 'depts',
        name: 'depts',
        component: () => import('../views/admin/DeptManage.vue'),
        meta: { title: '科室管理' }
      },
      {
        path: 'kb',
        name: 'kb',
        component: () => import('../views/admin/KbManage.vue'),
        meta: { title: '知识库管理' },
        beforeEnter: (to) => {
          const t = to.query.tab
          if (t === 'dept') return { path: '/admin/depts', replace: true }
          if (t === 'term') return { path: '/admin/terms', replace: true }
          if (t === 'doc') {
            const { tab: _ignored, ...rest } = to.query
            return { path: '/admin/kb', query: rest, replace: true }
          }
        }
      },
      {
        path: 'terms',
        name: 'terms',
        component: () => import('../views/admin/TermManage.vue'),
        meta: { title: '术语管理' }
      },
      {
        path: 'users',
        name: 'users',
        component: () => import('../views/admin/UserManage.vue'),
        meta: { title: '用户管理' }
      },
      {
        path: 'sensitive-words',
        name: 'sensitive-words',
        component: () => import('../views/admin/SensitiveWordManage.vue'),
        meta: { title: '敏感词库' }
      },
      { path: 'config', redirect: '/admin/config/model' },
      {
        path: 'config/model',
        name: 'config-model',
        component: () => import('../views/admin/ConfigModel.vue'),
        meta: { parentTitle: '系统配置', title: '模型与导诊' }
      },
      {
        path: 'config/kb',
        name: 'config-kb',
        component: () => import('../views/admin/ConfigKb.vue'),
        meta: { parentTitle: '系统配置', title: '知识库入库' }
      },
      {
        path: 'config/sensitive',
        name: 'config-sensitive',
        component: () => import('../views/admin/ConfigSensitive.vue'),
        meta: { parentTitle: '系统配置', title: '敏感词风控' }
      },
      { path: 'llm', redirect: '/admin/config/model' }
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
