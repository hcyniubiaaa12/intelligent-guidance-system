// 登录弹窗和旧 /login 入口共用的请求与跳转规则。无需浏览器或真实账号。
import assert from 'node:assert/strict'
import { accessRedirect, loginDestination, loginRequest } from '../src/utils/loginForm.js'

const credentials = { username: '示例账号', password: '  abcdef  ' }
const form = { ...credentials, nickname: '', gender: '', birthParts: {} }
const signup = (values) => loginRequest({ ...form, ...values }, true)

// 登录只提交凭据。切回登录时，未完成的注册选项不应阻止登录或一起发送。
assert.deepEqual(loginRequest({ ...form, nickname: '测试', gender: 'male', birthParts: { day: 3 } }, false),
  { data: credentials })
assert.deepEqual(loginRequest({ username: 'x', password: 'y' }, false), { data: { username: 'x', password: 'y' } })
for (const registering of [true, false]) {
  assert.equal(loginRequest({ ...form, username: '  ' }, registering).field, 'u')
  assert.equal(loginRequest({ ...form, password: '       ' }, registering).field, 'p')
}

// 与 AuthDTO.Register 的长度边界保持一致。
for (const [key, field, min, max] of [['username', 'u', 2, 32], ['password', 'p', 6, 64], ['nickname', 'n', 0, 64]]) {
  if (min) assert.equal(signup({ [key]: 'x'.repeat(min - 1) }).field, field)
  for (const length of [min, max]) assert.ok(signup({ [key]: 'x'.repeat(length) }).data)
  assert.equal(signup({ [key]: 'x'.repeat(max + 1) }).field, field)
}

assert.deepEqual(signup({ nickname: '   ' }), { data: credentials })
assert.deepEqual(signup({ birthParts: { year: '1990' } }).data, { ...credentials, birthYear: 1990 })
assert.deepEqual(signup({ birthParts: { year: '1990', month: '03' } }).data,
  { ...credentials, birthYear: 1990, birthMonth: 3 })
assert.deepEqual(signup({ nickname: ' 小雨 ', gender: 'female', birthParts: { year: '2000', month: '02', day: '29' } }).data,
  { ...credentials, nickname: '小雨', gender: 'female', birthYear: 2000, birthMonth: 2, birthDay: 29 })
for (const birthParts of [{ month: 1 }, { year: 1990, day: 1 }, { year: 2001, month: 2, day: 29 }]) {
  assert.equal(signup({ birthParts }).field, 'birth')
}

const booking = '/register?recordId=123#detail'
const dashboard = '/admin/dashboard'
assert.equal(loginDestination('patient', booking), booking)
for (const path of ['/chat', '/chat#hospital', '/records', '/register?recordId=5', '/settings', '/settings/appearance', '/settings/notifications', '/settings/companion']) {
  assert.equal(loginDestination('patient', path), path)
}
assert.equal(loginDestination('patient', '/settings/unknown'), '/chat')
for (const path of ['/', '/?from=chat', '/#symptoms', '/clinic#spaces', '/departments?building=emergency', '/preview', dashboard]) {
  assert.equal(loginDestination('patient', path), '/chat')
}
assert.equal(loginDestination('admin', booking), dashboard)
assert.equal(loginDestination('admin', '/admin/kb?tab=doc'), '/admin/kb?tab=doc')
for (const invalid of [null, undefined, [], [booking, dashboard], '/login?redirect=/', '/admin/login', '/admin/login/',
  '/admin/../clinic', '/admin/not-a-page', '//example.invalid', 'https://example.invalid', '/administer']) {
  assert.equal(loginDestination('patient', invalid), '/chat')
  assert.equal(loginDestination('admin', invalid), dashboard)
}

const guest = { isGuest: true }
const patient = { role: 'patient', isAdmin: false }
const admin = { role: 'admin', isAdmin: true }
const consult = { meta: { workspace: true }, fullPath: '/chat', query: {} }
const backend = { meta: { requiresAdmin: true }, fullPath: '/admin/kb?tab=doc', query: {} }
for (const name of ['home', 'departments', 'clinic', 'preview', 'login']) {
  const route = { name, meta: { public: true }, query: {} }
  assert.equal(accessRedirect(route, guest), undefined)
  assert.deepEqual(accessRedirect(route, patient), { path: '/chat', replace: true })
  assert.deepEqual(accessRedirect(route, admin), { path: dashboard, replace: true })
}
assert.equal(accessRedirect(consult, patient), undefined)
assert.equal(accessRedirect(backend, admin), undefined)
assert.deepEqual(accessRedirect(consult, guest), { path: '/login', query: { redirect: '/chat' }, replace: true })
assert.deepEqual(accessRedirect(backend, guest), { path: '/login', query: { redirect: backend.fullPath }, replace: true })
assert.deepEqual(accessRedirect(backend, patient), { path: '/chat', replace: true })
assert.deepEqual(accessRedirect(consult, admin), { path: dashboard, replace: true })
console.log('登录与注册请求、角色隔离、登录回跳与导航页拦截校验通过')
