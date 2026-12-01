// SSE 解析（零依赖）：支持 CRLF、多行 data、注释/心跳、[DONE]、无收尾空行。
//
// 后端（ChatService.send）把已序列化的 JSON 字符串交给 SseEmitter 的 JSON 转换器，
// 线上字节是 `event: meta\ndata: {"..."}\n\n`；前端 sse.js 还有“载荷被二次编码”的兼容分支，
// 这里用 parsePayload 保持同一口径。
//
// 解析器只做协议层，不认业务事件名；runner 自己按事件名分发。

/** 单个事件的解析器：push(text) 返回本次凑齐的事件；end() 冲掉末尾未闭合事件。 */
export class SseParser {
  constructor() {
    this.buffer = ''
    this.eventName = ''
    this.dataLines = []
    this.lastEventId = null
  }

  /** 喂入一段文本，返回本次能凑齐的完整事件数组。 */
  push(text) {
    this.buffer += text
    const events = []
    let idx
    while ((idx = this.buffer.indexOf('\n')) !== -1) {
      let line = this.buffer.slice(0, idx)
      this.buffer = this.buffer.slice(idx + 1)
      if (line.endsWith('\r')) line = line.slice(0, -1) // CRLF
      this.#feedLine(line, events)
    }
    return events
  }

  /** 流结束：把末尾没有空行收尾的事件也交出来。 */
  end() {
    const events = []
    if (this.buffer) {
      let line = this.buffer
      if (line.endsWith('\r')) line = line.slice(0, -1)
      this.buffer = ''
      this.#feedLine(line, events)
    }
    this.#dispatch(events)
    return events
  }

  #feedLine(line, events) {
    if (line === '') {
      this.#dispatch(events)
      return
    }
    if (line.startsWith(':')) return // 注释行（心跳），忽略
    const colon = line.indexOf(':')
    const field = colon === -1 ? line : line.slice(0, colon)
    let value = colon === -1 ? '' : line.slice(colon + 1)
    if (value.startsWith(' ')) value = value.slice(1) // 规范：冒号后仅一个空格不算内容

    if (field === 'event') this.eventName = value
    else if (field === 'data') this.dataLines.push(value)
    else if (field === 'id') this.lastEventId = value
    // retry 字段与业务无关，忽略
  }

  #dispatch(events) {
    const eventName = this.eventName
    const data = this.dataLines.join('\n')
    const id = this.lastEventId
    this.eventName = ''
    this.dataLines = []
    this.lastEventId = null
    // 一个只有注释/空行的块不产生事件
    if (eventName === '' && data === '') return
    events.push({ event: eventName || 'message', data, id })
  }
}

/** 把 fetch 的 ReadableStream（或 Node 的 body）解析成事件流。 */
export async function* readSse(body) {
  const reader = body.getReader()
  const decoder = new TextDecoder('utf-8')
  const parser = new SseParser()
  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      for (const ev of parser.push(decoder.decode(value, { stream: true }))) yield ev
    }
    for (const ev of parser.push(decoder.decode())) yield ev
    for (const ev of parser.end()) yield ev
  } finally {
    // 调用方中止时释放底层连接；已 done 的流 read 会自然结束
    try {
      reader.releaseLock()
    } catch {
      // ignore
    }
  }
}

/** JSON 载荷解析：与前端一致，兼容“载荷被二次编码成 JSON 字符串”。非法返回 null。 */
export function parsePayload(raw) {
  if (typeof raw !== 'string') return raw
  try {
    const first = JSON.parse(raw)
    if (typeof first === 'string') {
      try {
        return JSON.parse(first)
      } catch {
        return null
      }
    }
    return first
  } catch {
    return null
  }
}
