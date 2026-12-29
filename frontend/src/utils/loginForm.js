import { parseBirthParts } from './datePicker.js'

// 账号、密码按输入原文发送。登录兼容已有账号，长度限制只用于注册。
export function loginRequest({ username, password, nickname, gender, birthParts }, signup) {
  if (!username.trim()) return { field: 'u', message: '请输入用户名' }
  if (signup && (username.length < 3 || username.length > 32)) {
    return { field: 'u', message: '用户名长度需在 3–32 位之间' }
  }
  if (!password.trim()) return { field: 'p', message: '请输入密码' }
  const data = { username, password }
  if (!signup) return { data }
  if (password.length < 6 || password.length > 64) {
    return { field: 'p', message: '密码长度需在 6–64 位之间' }
  }
  if (nickname.length > 64) return { field: 'n', message: '昵称不能超过 64 个字符' }
  const birth = parseBirthParts(birthParts)
  if (!birth.ok) return { field: 'birth', message: birth.error }
  if (nickname.trim()) data.nickname = nickname.trim()
  if (gender) data.gender = gender
  if (birth.year != null) data.birthYear = birth.year
  if (birth.month != null) data.birthMonth = birth.month
  if (birth.day != null) data.birthDay = birth.day
  return { data }
}

// 登录只允许回到本角色的功能页，公共导航和登录页不能作为成功后的落点。
export function loginDestination(role, redirect) {
  const target = typeof redirect === 'string' ? redirect : ''
  const path = target.split(/[?#]/, 1)[0]
  if (role === 'admin') {
    const adminPage = /^\/admin\/(dashboard|depts|kb|users|sensitive-words|config(?:\/(model|kb|sensitive))?|llm)\/?$/
    return adminPage.test(path) ? target : '/admin/dashboard'
  }
  return ['/chat', '/records', '/register'].includes(path) ? target : '/chat'
}

export function accessRedirect(to, user) {
  if (user.isGuest) {
    if (to.meta.public) return
    const path = to.meta.requiresAdmin ? '/admin/login' : '/login'
    return { path, query: { redirect: to.fullPath }, replace: true }
  }
  if (user.isAdmin ? to.meta.requiresAdmin : to.meta.workspace) return
  const origin = to.name === 'login' || to.name === 'admin-login' ? to.query.redirect : undefined
  const target = loginDestination(user.role, origin)
  // Vue Router 的对象 path 不解析查询串和锚点，保留带参数的受保护深链接。
  return target.includes('?') || target.includes('#') ? target : { path: target, replace: true }
}
