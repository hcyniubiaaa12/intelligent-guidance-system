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

// 仅恢复角色可访问的站内入口。忽略重复参数、登录页自身和无效的来源。
export function loginDestination(role, redirect) {
  const target = typeof redirect === 'string' ? redirect : ''
  const path = target.split(/[?#]/, 1)[0]
  if (role === 'admin') {
    return path === '/admin' || path.startsWith('/admin/') ? target : '/admin/dashboard'
  }
  return ['/', '/chat', '/clinic', '/departments', '/register', '/records', '/preview'].includes(path) ? target : '/'
}
