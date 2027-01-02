import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '../stores/user'
import { accessRedirect } from '../utils/loginForm'

const routes = [
  { path: '/preview', name: 'preview', component: () => import('../components/patient/BodyMapPreview.vue'), meta: { public: true } },
  // 入口允许游客浏览，导诊工作区须登录。父布局只共享内存选择与 3D 导览。
  {
    path: '/',
    name: 'patient',
    component: () => import('../views/patient/PatientLayout.vue'),
    children: [
      { path: '', name: 'home', component: () => import('../views/patient/Home.vue'), meta: { public: true } },
      { path: 'clinic', name: 'clinic', component: () => import('../views/patient/Clinic.vue'), meta: { public: true } },
      { path: 'departments', name: 'departments', component: () => import('../views/patient/Departments.vue'), meta: { public: true } },
      { path: 'login', name: 'login', component: () => import('../views/patient/Home.vue'), meta: { public: true } },
      { path: 'chat', name: 'chat', component: () => import('../views/patient/Chat.vue'), meta: { workspace: true } },
      { path: 'records', name: 'records', redirect: { name: 'chat', hash: '#history' } },
      { path: 'register', name: 'sim-register', component: () => import('../views/patient/SimRegister.vue'), meta: { workspace: true } },
      { path: 'settings', redirect: '/settings/appearance' },
      {
        path: 'settings/:section(appearance|notifications|companion)',
        name: 'settings',
        component: () => import('../views/patient/Settings.vue'),
        meta: { workspace: true }
      }
    ]
  },
  // 兼容旧收藏链接。redirect 由公共登录页按服务端返回的角色校验。
  { path: '/admin/login', redirect: '/login' },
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
          if (t === 'doc') {
            const { tab: _ignored, ...rest } = to.query
            return { path: '/admin/kb', query: rest, replace: true }
          }
        }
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

// 所有入口共用同一角色判断，包含浏览器前进、后退和刷新。站外历史仍由浏览器管理。
router.beforeEach((to) => {
  const redirect = accessRedirect(to, useUserStore())
  if (redirect) return redirect
  if (to.name === 'home' && ['#chat', '#departments', '#records'].includes(to.hash)) {
    return { name: to.hash.slice(1), replace: true }
  }
})

export default router
