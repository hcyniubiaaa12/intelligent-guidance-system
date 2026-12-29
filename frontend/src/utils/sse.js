// SSE 客户端（链路 A 对话流）：fetch + ReadableStream 手写解析
// 为什么不用 EventSource：它无法携带 Authorization 头，也不支持 POST 请求体。
// 事件协议（见后端 SseEvents）：session → delta → (question | info | result) → done，异常走 error，
// notice（处置提示/警告）可出现在任意位置且不改变主流程；muted（进入禁言）是终态分支，
// 只发 session → muted → done，前端把输入区换成禁用态。每条的 data 均为 JSON；
// error 之后后端还会补一个 done，前端以 error 收尾即可。
import { onUnauthorized } from './authRedirect'
import { buildChatBody } from './chatBody'

// SSE 事件名 → handlers 回调名（未传回调时静默忽略）
const HANDLER = {
  session: 'onSession',
  status: 'onStatus',
  tool_call: 'onToolCall',
  tool_result: 'onToolResult',
  delta: 'onDelta',
  question: 'onQuestion',
  info: 'onInfo',
  result: 'onResult',
  notice: 'onNotice',
  muted: 'onMuted',
  meta: 'onMeta',
  paused: 'onPaused',
  done: 'onDone',
  error: 'onError'
}

// 401 的处置与 `api/http.js` 同一个入口：`utils/authRedirect.js`。
// 别在这里重建判据——它曾经自持一份、不看 meta.public，公开路由上游客一发消息就被踹去登录页。

// 错误响应只能读取一次。兼容 HTTP 200 的 Result 与网关返回的短纯文本。
async function readFailure(res) {
  const raw = await res.text().catch(() => '')
  const text = raw.trim()
  let code = null
  let message = ''
  try {
    const body = JSON.parse(text)
    code = body?.code ?? null
    if (typeof body?.message === 'string') message = body.message.trim()
  } catch {
    if (text.length <= 180 && !/[<>\r\n]/.test(text) && !text.startsWith('{') && !text.startsWith('[')) message = text
  }
  if (!message) message = res.status === 401 ? '请重新登录' : '暂时无法获取导诊回复，请稍后再试'
  return { code, message }
}

/**
 * 发送消息并消费 SSE 流（链路 A）。
 *
 * @param {{sessionId?: string, content: string, parts?: string[]}} payload
 *   续聊回传 sessionId；为空则后端开新会话。
 *   parts = 患者在人体图上标明的部位：**带不带由调用方按自己的状态决定**（见 `utils/chatBody.js`），
 *   **接不接纳由后端裁决**（非首轮一律丢弃）。为空或缺省则链路与今天完全一致
 * @param {object} handlers 事件回调：onSession/onDelta/onQuestion/onInfo/onResult/onNotice/onDone/onError
 *   参数为该事件的 data（JSON 已解析）；网络异常与流中断也回落到 onError({ message })
 *   `onSession` 的载荷是 `{ sessionId, firstTurn }`——`firstTurn` 是**后端对会话状态的判定**
 *   （本轮是不是该会话的首条主诉），前端据此对齐"是不是新的一次就诊"，不必自己拿 sessionId 推
 * @param {AbortSignal} [signal] 可选：离开页面时中断，不写已卸载组件
 * @returns {Promise<void>} 流结束（或异常已回落 onError）后 resolve
 */
export async function streamChat({ sessionId, content, parts, resumeCheckpointId }, handlers = {}, signal) {
  // 是否已经收到终态（done / paused / error / 本地失败）：收流时没有终态 = 连接被中断
  let settled = false
  // onError 是唯一出口：回调自身抛错也不能把异常抛出本函数（调用方是 fire-and-forget）
  const fail = (message) => {
    if (settled || signal?.aborted) return
    settled = true
    try {
      handlers.onError?.({ message })
    } catch (e) {
      console.error('[sse] onError 回调异常', e)
    }
  }

  const token = localStorage.getItem('token')
  let res
  try {
    res = await fetch('/api/chat/message', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        // 同时接受 JSON：接口 produces 是 text/event-stream，参数校验失败等错误路径返回的是
        // Result JSON——只声明 text/event-stream 会让 Spring 协商失败（406 空体），错误文案丢失
        Accept: 'text/event-stream, application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {})
      },
      // 请求体组装是纯函数（`utils/chatBody.js`）：**声明有就带，不看 sessionId**，
      // 接不接纳由后端按会话状态机裁决。曾经这里拿 sessionId 猜"是不是新会话"，
      // 猜错的那一轮（出结论后接着问 / 挂号成功后回来问）正是唯一需要声明的那一轮。
      body: JSON.stringify(buildChatBody({ sessionId, content, parts, resumeCheckpointId })),
      signal
    })
  } catch (e) {
    if (e?.name === 'AbortError') return
    fail('网络中断，请检查连接后重试')
    return
  }

  if (signal?.aborted) return
  const contentType = res.headers.get('content-type') || ''
  if (!res.ok || !contentType.toLowerCase().includes('text/event-stream')) {
    const { code, message } = await readFailure(res)
    // 已离开的旧页面不能用迟到的 401 清掉新登录态。
    if (signal?.aborted) return
    if (res.status === 401 || code === 2000) onUnauthorized(token ? 'Bearer ' + token : undefined)
    fail(message)
    return
  }
  if (!res.body) {
    fail('当前浏览器不支持流式响应，请更换浏览器后重试')
    return
  }

  const reader = res.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let eventName = ''
  let dataLines = []

  // 空行 = 一个事件结束：按 event 名分发（data 多行用 \n 拼接）
  function dispatch() {
    const name = eventName
    const raw = dataLines.join('\n')
    eventName = ''
    dataLines = []
    if (signal?.aborted || settled || !Object.hasOwn(HANDLER, name)) return
    const terminal = name === 'done' || name === 'error' || name === 'paused'
    const handler = handlers[HANDLER[name]]
    if (!handler && !terminal) return
    let payload
    try {
      payload = JSON.parse(raw)
      // 兼容后端把已序列化的 String 再次编码成 JSON 字符串。
      if (typeof payload === 'string') payload = JSON.parse(payload)
      if (!payload || typeof payload !== 'object' || Array.isArray(payload)) throw new Error('无效的事件载荷')
    } catch {
      // 进度等非关键帧损坏时继续收流。不能把损坏的结论或终态当成正常结束。
      if (terminal || ['result', 'muted', 'question', 'info'].includes(name)) {
        fail('回复不完整，请稍后重试')
      }
      return
    }
    if (terminal) settled = true
    if (!handler) return
    try {
      handler(payload)
    } catch (e) {
      // 回调自身异常同样不打断流（否则后续事件全部丢失）
      console.error(`[sse] ${name} 事件处理异常`, e)
    }
  }

  function feedLine(line) {
    if (line === '') {
      dispatch()
      return
    }
    if (line.startsWith(':')) return // 注释行（心跳），忽略
    const colon = line.indexOf(':')
    const field = colon === -1 ? line : line.slice(0, colon)
    let value = colon === -1 ? '' : line.slice(colon + 1)
    if (value.startsWith(' ')) value = value.slice(1) // 规范：冒号后仅一个空格不算内容
    if (field === 'event') eventName = value
    else if (field === 'data') dataLines.push(value)
  }

  function feed(text) {
    buffer += text
    let idx
    while ((idx = buffer.indexOf('\n')) !== -1) {
      let line = buffer.slice(0, idx)
      buffer = buffer.slice(idx + 1)
      if (line.endsWith('\r')) line = line.slice(0, -1) // 兼容 CRLF
      feedLine(line)
    }
  }

  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      feed(decoder.decode(value, { stream: true }))
    }
    feed(decoder.decode()) // 冲掉解码器余量
    if (buffer) feedLine(buffer.endsWith('\r') ? buffer.slice(0, -1) : buffer)
    // 末行只有一个换行时 buffer 为空，但已收到 data，仍要分发。
    dispatch()
    // 流结束但没收到任何终态事件（服务端超时/被中断）：必须报错，
    // 否则页面留下一个空白气泡，患者既看不到原因也没有重试入口
    if (!settled) fail('连接已中断，请检查网络后再试')
  } catch (e) {
    if (e?.name === 'AbortError') return
    fail('连接已中断，请检查网络后再试')
  }
}
