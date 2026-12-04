/**
 * Agentic RAG 阶段提示（SSE `status` 事件）→ 面向患者的暖心进度文案（纯函数、零依赖）。
 *
 * 后端 `SseEvents.STATUS` 只下发阶段枚举（analyzing / tool / answering）与可选工具名，
 * 前端将其翻译为「导诊伙伴」风格的第一人称进度提示，绝不暴露思维链、原始工具名或内部参数。
 */
export const DEFAULT_WAIT_TEXT = '正在整理…'

/**
 * 把 SSE `status` 事件载荷转成患者可读的阶段文案。
 *
 * @param {{stage?: string, tool?: string|null}|null|undefined} payload
 * @returns {string}
 */
export function formatAgentStatus(payload) {
  const stage = typeof payload?.stage === 'string' ? payload.stage.trim() : ''
  const tool = typeof payload?.tool === 'string' ? payload.tool.trim() : ''
  if (stage === 'analyzing') return '正在理解您的描述…'
  if (stage === 'tool') {
    if (tool === 'rag_search') return '正在查阅导诊资料…'
    if (tool === 'recent_visits') return '正在核对您近期的就诊记录…'
    if (tool === 'register_dept') return '正在为您办理挂号…'
    return '正在核对相关信息…'
  }
  if (stage === 'answering') return '正在为您整理建议…'
  return DEFAULT_WAIT_TEXT
}
