// 患者端问答暂停与继续纯规则工具（无框架依赖，供 Chat.vue 与前端自检脚本共用）。

const RESUME_PHRASES = new Set([
  '继续',
  '继续吧',
  '继续说',
  '继续讲',
  '继续回答',
  '继续回复',
  '继续生成',
  '继续查',
  '接着',
  '接着说',
  '接着讲',
  '接着查',
  '接着来',
  '接着回答',
  'continue'
])

/**
 * 判断输入文本是否为纯继续指令（匹配时可从暂停位置接着回答，不当作新症状拦截）。
 */
export function isResumeText(text) {
  if (typeof text !== 'string') return false
  const normalized = text
    .trim()
    .replace(/[\s\p{P}~～]+$/u, '')
    .toLowerCase()
  return RESUME_PHRASES.has(normalized)
}

/**
 * 归一化后端 SSE paused 事件或会话详情返回的暂停状态；无有效主键则返回 null。
 */
export function normalizeCheckpoint(raw) {
  if (!raw || raw.checkpointId == null) return null
  const checkpointId = String(raw.checkpointId).trim()
  if (!checkpointId) return null
  return {
    checkpointId,
    stage: raw.stage || 'before_llm',
    partialReply: typeof raw.partialReply === 'string' ? raw.partialReply : ''
  }
}

/**
 * 尚未输出正文就暂停时的温和提示文案。
 */
export function pausedPlaceholderText(stage) {
  if (stage === 'tool_running') {
    return '已暂停，刚才查到的资料已为您保留，您可以点击继续回答或直接补充情况。'
  }
  return '已暂停回答，您可以点击继续回答，或直接在下方补充新的情况。'
}

/**
 * 患者在暂停态补充新情况时，将此前已经输出的前半段文字收尾落入历史记录展示。
 */
export function finalizePausedText(partialReply) {
  if (typeof partialReply !== 'string' || !partialReply.trim()) return ''
  if (partialReply.trimEnd().endsWith('（已暂停）')) return partialReply
  return `${partialReply}\n（已暂停）`
}

/**
 * 仅在非主动暂停且非暂停事件收尾时，才把流异常视作意外断连错误提示。
 */
export function shouldShowDisconnectError({ turnErrored, turnPaused, userInitiatedPause }) {
  return Boolean(turnErrored && !turnPaused && !userInitiatedPause)
}

/**
 * 将暂停态同步到消息条目数组（返回新数组，不修改入参），便于复用暂停气泡或补齐恢复展示。
 */
export function applyPausedBubble(entries, rawCheckpoint) {
  const list = Array.isArray(entries) ? [...entries] : []
  const cp = normalizeCheckpoint(rawCheckpoint)
  if (!cp) return list

  const idx = list.findIndex((e) => e?.type === 'ai' && e.checkpointId === cp.checkpointId)
  if (idx >= 0) {
    const prev = list[idx]
    list[idx] = {
      ...prev,
      paused: true,
      stage: cp.stage,
      content: cp.partialReply || prev.content || ''
    }
    return list
  }

  list.push({
    id: `paused-${cp.checkpointId}`,
    type: 'ai',
    content: cp.partialReply,
    paused: true,
    checkpointId: cp.checkpointId,
    stage: cp.stage
  })
  return list
}
