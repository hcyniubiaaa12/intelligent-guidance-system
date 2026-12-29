import router from '../router'
import { useUserStore } from '../stores/user'
import { useChatStore } from '../stores/chat'

// 同时覆盖普通请求和导诊流。公开页的游客无需清理，过期的个人会话不能跨账号恢复。
export function onUnauthorized(authorization) {
  const route = router.currentRoute.value
  const user = useUserStore()

  // 旧请求迟到时不能注销刚刚登录的新账号。
  if (authorization && authorization !== 'Bearer ' + user.token) return
  if (route.meta.public && user.isGuest) return
  const loginPath = route.meta.requiresAdmin ? '/admin/login' : '/login'
  const chat = useChatStore()
  chat.reset()
  chat.clearSessionParts()
  chat.consumeReplay()
  user.logout()
  if (route.name !== 'login' && route.name !== 'admin-login') {
    router.replace({ path: loginPath, query: { redirect: route.fullPath.split('#', 1)[0] } })
  }
}
