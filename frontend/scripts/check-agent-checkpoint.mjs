// 患者端暂停与继续纯规则自检（零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import {
  isResumeText,
  normalizeCheckpoint,
  pausedPlaceholderText,
  finalizePausedText,
  shouldShowDisconnectError,
  applyPausedBubble
} from '../src/utils/agentCheckpoint.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('isResumeText：精准识别纯继续短指令，拒绝新症状或空文本', () => {
  for (const ok of ['继续', '  继续吧！ ', '继续说。', '继续回答~', '继续生成', '接着说…', '接着查', 'Continue']) {
    assert.equal(isResumeText(ok), true, `应识别为继续指令：${ok}`)
  }
  for (const no of ['', '   ', null, undefined, '继续发烧怎么办', '对了，我昨晚开始发烧38.5度', '胸闷两天']) {
    assert.equal(isResumeText(no), false, `不应误判为继续指令：${String(no)}`)
  }
})

check('normalizeCheckpoint：有效数据保留主键与阶段，缺主键或空值返回 null', () => {
  assert.equal(normalizeCheckpoint(null), null)
  assert.equal(normalizeCheckpoint({}), null)
  assert.equal(normalizeCheckpoint({ checkpointId: '   ', stage: 'before_llm' }), null)
  assert.deepEqual(
    normalizeCheckpoint({ checkpointId: 'cp-1', stage: 'streaming_output', partialReply: '建议先做心电图' }),
    { checkpointId: 'cp-1', stage: 'streaming_output', partialReply: '建议先做心电图' }
  )
  assert.deepEqual(
    normalizeCheckpoint({ checkpointId: 42 }),
    { checkpointId: '42', stage: 'before_llm', partialReply: '' }
  )
})

check('pausedPlaceholderText：无正文暂停时给出温和提示且不含技术术语', () => {
  const toolTip = pausedPlaceholderText('tool_running')
  const defaultTip = pausedPlaceholderText('before_llm')
  assert.equal(toolTip.includes('保留'), true)
  assert.equal(defaultTip.includes('继续回答'), true)
  for (const txt of [toolTip, defaultTip]) {
    assert.equal(/checkpoint|断点|工具轨迹|SSE|agent/i.test(txt), false)
  }
})

check('finalizePausedText：仅对非空前半段补「（已暂停）」且不重复追加', () => {
  assert.equal(finalizePausedText(''), '')
  assert.equal(finalizePausedText('   '), '')
  assert.equal(finalizePausedText(null), '')
  assert.equal(finalizePausedText('建议先测量血压'), '建议先测量血压\n（已暂停）')
  assert.equal(finalizePausedText('建议先测量血压\n（已暂停）'), '建议先测量血压\n（已暂停）')
})

check('shouldShowDisconnectError：仅非主动暂停且非暂停事件收尾时显示错误态', () => {
  assert.equal(shouldShowDisconnectError({ turnErrored: true, turnPaused: false, userInitiatedPause: false }), true)
  assert.equal(shouldShowDisconnectError({ turnErrored: true, turnPaused: true, userInitiatedPause: false }), false)
  assert.equal(shouldShowDisconnectError({ turnErrored: true, turnPaused: false, userInitiatedPause: true }), false)
  assert.equal(shouldShowDisconnectError({ turnErrored: false, turnPaused: false, userInitiatedPause: false }), false)
})

check('applyPausedBubble：同 checkpointId 原地更新暂停态，新 checkpoint 追加气泡', () => {
  const base = [{ id: 1, type: 'user', content: '胸闷' }]
  const added = applyPausedBubble(base, { checkpointId: 'cp-1', stage: 'tool_running', partialReply: '' })
  assert.equal(base.length, 1)
  assert.equal(added.length, 2)
  assert.deepEqual(added[1], {
    id: 'paused-cp-1',
    type: 'ai',
    content: '',
    paused: true,
    checkpointId: 'cp-1',
    stage: 'tool_running'
  })

  const updated = applyPausedBubble(added, {
    checkpointId: 'cp-1',
    stage: 'streaming_output',
    partialReply: '先排查心肺原因'
  })
  assert.equal(updated.length, 2)
  assert.equal(updated[1].paused, true)
  assert.equal(updated[1].stage, 'streaming_output')
  assert.equal(updated[1].content, '先排查心肺原因')
})

console.log(`\n✓ 患者端暂停与继续纯规则 ${count} 组自检全部通过`)
