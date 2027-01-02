import http from './http'

// 患者端个性化设置（外观、通知与智能伙伴）：一人一份，按登录态自动隔离。
export function getUserSettings(signal) {
  return http.get('/settings', { signal })
}

export function saveUserSettings(data, signal) {
  return http.patch('/settings', data, { signal })
}
