// Agentic RAG 阶段提示文案的纯规则自检（零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import { DEFAULT_WAIT_TEXT, formatAgentStatus } from '../src/utils/agentStatus.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('analyzing 阶段返回理解描述提示', () => {
  assert.equal(formatAgentStatus({ stage: 'analyzing', tool: null }), '正在理解您的描述…')
})

check('tool 阶段按工具映射患者可读文案，且不泄露原始工具名', () => {
  const rag = formatAgentStatus({ stage: 'tool', tool: 'rag_search' })
  const visits = formatAgentStatus({ stage: 'tool', tool: 'recent_visits' })
  const register = formatAgentStatus({ stage: 'tool', tool: 'register_dept' })
  const unknown = formatAgentStatus({ stage: 'tool', tool: 'future_tool' })

  assert.equal(rag, '正在查阅导诊资料…')
  assert.equal(visits, '正在核对您近期的就诊记录…')
  assert.equal(register, '正在为您办理挂号…')
  assert.equal(unknown, '正在核对相关信息…')

  for (const text of [rag, visits, register, unknown]) {
    assert.equal(text.includes('rag_search'), false)
    assert.equal(text.includes('recent_visits'), false)
    assert.equal(text.includes('register_dept'), false)
    assert.equal(text.includes('future_tool'), false)
  }
})

check('answering 阶段返回整理建议提示', () => {
  assert.equal(formatAgentStatus({ stage: 'answering', tool: null }), '正在为您整理建议…')
})

check('空载荷或未知阶段安全回落默认文案', () => {
  assert.equal(formatAgentStatus(null), DEFAULT_WAIT_TEXT)
  assert.equal(formatAgentStatus(undefined), DEFAULT_WAIT_TEXT)
  assert.equal(formatAgentStatus({}), DEFAULT_WAIT_TEXT)
  assert.equal(formatAgentStatus({ stage: 'unknown' }), DEFAULT_WAIT_TEXT)
})

console.log(`\n✓ Agent 阶段提示纯规则 ${count} 组断言全部通过`)
