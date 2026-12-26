// 用内存中的 Response 走完实际 fetch 客户端。与 UI 守卫相同，只替换浏览器和路由依赖。
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { buildChatBody } from '../src/utils/chatBody.js'

const source = readFileSync(new URL('../src/utils/sse.js', import.meta.url), 'utf8')
  .replace(/^import .+$/gm, '')
  .replace('export async function streamChat', 'async function streamChat')
const makeClient = new Function('fetch', 'localStorage', 'onUnauthorized', 'buildChatBody', source + '\nreturn streamChat')

async function run(body, { status = 200, type = 'text/event-stream', abort = false } = {}) {
  const calls = []
  const controller = new AbortController()
  const mock = async (url, options) => {
    assert.equal(url, '/api/chat/message')
    assert.equal(options.signal, controller.signal)
    assert.deepEqual(JSON.parse(options.body), { content: '测试', parts: ['腹部'] })
    if (abort) controller.abort()
    return new Response(body, { status, headers: { 'content-type': type } })
  }
  const client = makeClient(mock, { getItem: () => null }, () => calls.push(['401']), buildChatBody)
  const handlers = {}
  for (const name of ['Session', 'Delta', 'Result', 'Paused', 'Error', 'Done', 'Muted', 'Question']) {
    handlers['on' + name] = payload => calls.push([name, payload])
  }
  await client({ content: '测试', parts: ['腹部'] }, handlers, controller.signal)
  return calls
}

const done = 'event: done\ndata: {}'
const error = 'event: error\ndata: {"message":"请稍后重试"}'
const bytes = new TextEncoder().encode([
  ': heartbeat', '', 'event: session', 'data: {"sessionId":', 'data: "s1"}', '',
  'event: delta', 'data: ' + JSON.stringify(JSON.stringify({ text: '继续补充' })), '',
  'event: future', 'data: ignored', '', 'event: status', 'data: {}', '', 'event: done', 'data: {}', '', ''
].join('\r\n'))
assert.deepEqual(await run(new ReadableStream({
  start(controller) {
    for (const byte of bytes) controller.enqueue(Uint8Array.of(byte))
    controller.close()
  }
})), [['Session', { sessionId: 's1' }], ['Delta', { text: '继续补充' }], ['Done', {}]])

for (const suffix of ['', '\n', '\r\n', '\n\n']) {
  assert.deepEqual(await run(done + suffix), [['Done', {}]], '终态最后一行只分发一次')
}
assert.deepEqual(await run(error + '\n\n' + done), [['Error', { message: '请稍后重试' }]])
assert.deepEqual(await run('event: paused\ndata: {"checkpointId":"c1"}\n'), [['Paused', { checkpointId: 'c1' }]])
assert.deepEqual(await run('event: muted\ndata: {"remainingSeconds":20}\n\n' + done),
  [['Muted', { remainingSeconds: 20 }], ['Done', {}]])
for (const frame of ['', 'event: done\ndata: {', 'event: paused\ndata: null',
  'event: error\ndata: {bad}\n\n' + done, 'event: result\ndata: not-json\n\n' + done]) {
  const events = await run(frame)
  assert.equal(events.length, 1, '缺失或损坏的关键事件只报错一次')
  assert.equal(events[0][0], 'Error')
  assert.ok(events[0][1].message)
}
assert.deepEqual(await run('  请稍后重试  ', { status: 503, type: 'text/plain' }),
  [['Error', { message: '请稍后重试' }]])
const invalid = await run('<h1>Proxy Error</h1>', { status: 502, type: 'text/html' })
assert.equal(invalid[0][0], 'Error')
assert.doesNotMatch(invalid[0][1].message, /Proxy|<h1>/)
const empty = await run('', { type: 'application/json' })
assert.doesNotMatch(empty[0][1].message, /HTTP 200/)

const auth = '{"code":2000,"message":"请登录"}'
for (const status of [200, 401]) {
  assert.deepEqual(await run(auth, { status, type: 'application/json' }), [['401'], ['Error', { message: '请登录' }]])
  assert.deepEqual(await run(auth, { status, type: 'application/json', abort: true }), [])
}
assert.deepEqual(await run(done, { abort: true }), [])
console.log('✓ SSE 分片、终态、断连、错误响应、401 及取消请求检查全部通过')
