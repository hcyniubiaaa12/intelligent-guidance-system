import http from './http'

// 鉴权接口（链路 D）：登录 / 注册（默认患者角色）/ 登出
// resolve 值 = LoginVO：{ token, userId, username, nickname, role }

export async function login(data, expectedRole = 'patient') {
  const account = await http.post('/auth/login', data)
  if (account.role === expectedRole) return account

  // 两个入口共享同一认证接口。凭证与入口不符时先撤销，不写入本机登录态。
  await logout(account.token).catch(() => {})
  throw new Error(expectedRole === 'admin'
    ? '该账号没有管理权限，请使用管理员账号。'
    : '此处仅供患者登录，请使用管理端入口登录管理员账号。')
}

export function register(data) {
  return http.post('/auth/register', data)
}

// 登出：后端删 Redis 登录态（按 tokenId），登出即时失效。
// `skipAuthRedirect`：token 已失效时这个接口**必然** 401，但那正是最该清干净的时候——
// 交给拦截器接管就会把人踹去登录页，与「退出登录后留在游客态」直接打架（见 `http.js` 那段注释）。
export function logout(issuedToken) {
  const headers = issuedToken ? { Authorization: 'Bearer ' + issuedToken } : undefined
  return http.post('/auth/logout', null, { skipAuthRedirect: true, headers })
}
