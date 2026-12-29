import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import { useUserStore } from './stores/user'
import { useChatStore } from './stores/chat'
import router from './router'
import { ensureElement } from './plugins/element'
import { installPatientScrollbar } from './utils/scrollbar'
import './styles/base.css'

installPatientScrollbar()

const app = createApp(App)
app.use(createPinia())
// router 模块中的鉴权守卫先注册；安装 router 前加后续守卫，首次直达管理端也能等到组件库。
router.beforeEach(async to => {
  if (to.meta.requiresAdmin || to.name === 'admin-login') await ensureElement(app)
})
app.use(router)
app.mount('#app')

// 其他标签页更换账号，或浏览器从缓存恢复旧页面时，丢弃旧会话并重新走角色守卫。
// 重新加载也会销毁未发送的输入与在途请求，不将旧账号的状态带进新账号。
function reconcileSession() {
  if ((localStorage.getItem('token') || '') === useUserStore().token) return
  const chat = useChatStore()
  chat.reset()
  chat.clearSessionParts()
  const route = router.currentRoute.value
  window.location.replace(route.meta.requiresAdmin || route.name === 'admin-login' ? '/admin' : '/')
}
window.addEventListener('storage', event => {
  if (event.key === 'token' || event.key === null) reconcileSession()
})
window.addEventListener('pageshow', event => {
  if (event.persisted) reconcileSession()
})
