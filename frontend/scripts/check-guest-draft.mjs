// 验证真实 Pinia 草稿的生命周期，并静态检查首页登录、取消和退出的处理函数。
import { babelParse, parse, walk } from 'vue/compiler-sfc'
import { readFileSync } from 'node:fs'
import { createPinia, setActivePinia } from 'pinia'
import { useChatStore } from '../src/stores/chat.js'

let passed = 0
const failures = []

function eq(actual, expected, what) {
  const a = JSON.stringify(actual)
  const e = JSON.stringify(expected)
  if (a === e) { passed++; return }
  failures.push(`${what}\n      期望 ${e}\n      实际 ${a}`)
}

function ok(cond, what) {
  if (cond) { passed++; return }
  failures.push(what)
}

setActivePinia(createPinia())
const chat = useChatStore()

const SAMPLE = { draft: '左腹部疼，两天了', parts: ['左腹部'], partStage: 'locked' }

/* ---------- ① 取走即清 ---------- */

chat.saveGuestDraft(SAMPLE)
eq(chat.consumeGuestDraft(), SAMPLE, '★ 取回上次存的草稿（文字 / 部位 / 阶段三样都在）')
eq(chat.guestDraft, null, '取走即清：store 里不再留着')
eq(chat.consumeGuestDraft(), null, '再取一次 ⇒ 空（一次性，不是"读"）')

// 游客返回后，自动声明仍需可替换。不能靠解析患者自行编辑过的文字猜测原始选项。
const guided = { ...SAMPLE, sentence: '左腹部疼，持续两三天。', feelings: ['疼'], duration: '持续两三天' }
chat.saveGuestDraft(guided)
guided.feelings.push('胀')
const saved = chat.consumeGuestDraft()
eq(saved.sentence, guided.sentence, '保留可替换的原始声明')
eq(saved.feelings, ['疼'], '选中的感受独立复制')
eq(saved.duration, guided.duration, '恢复持续时长')

/* ---------- ② reset() 不碰草稿 ---------- */

chat.setSession('s1')
chat.pushEntry({ type: 'user', content: '胸口闷' })
chat.saveGuestDraft(SAMPLE)
chat.reset()
// 先确认 reset() 真跑了——否则下一条会在"reset 根本没执行"时也绿，断言就成了摆设
eq(chat.sessionId, '', '前置：reset() 确实清了会话 id')
eq(chat.entries.length, 0, '前置：reset() 确实清了对话条目')
eq(chat.guestDraft, SAMPLE, '★ reset() 之后草稿仍在——开新咨询 / 挂号成功都不该清草稿')

/* ---------- ③ 登出清空（动作 + 接线） ---------- */

chat.saveGuestDraft(SAMPLE)
chat.clearGuestDraft()
eq(chat.guestDraft, null, 'clearGuestDraft() 清空草稿')
eq(chat.consumeGuestDraft(), null, '…清完再取也是空')

// 从语法树读取操作，避免注释、代码换行或嵌套分支影响检查。
const chatVue = readFileSync(new URL('../src/views/patient/Chat.vue', import.meta.url), 'utf8')
const { descriptor } = parse(chatVue, { filename: 'Chat.vue' })
const { body } = babelParse(descriptor.scriptSetup.content, { sourceType: 'module' }).program

function checkAction(name, requiredCall) {
  const action = body.find(node => node.type === 'FunctionDeclaration' && node.id.name === name)
  if (!action) return ok(false, 'Chat.vue 缺少处理函数 ' + name)
  let found = false
  walk(action.body, {
    enter(node) {
      if (node.type === 'CallExpression' && node.callee.object?.name === 'chat' &&
          node.callee.property?.name === requiredCall) found = true
      if (name === 'onLogout') return
      if (node.type === 'Identifier' && ['send', 'runTurn', 'streamChat', 'startNew'].includes(node.name)) {
        failures.push(name + ' 不应自动发送主诉或重置会话，发现 ' + node.name)
      }
      if (node.type === 'AssignmentExpression' && ['draft', 'parts', 'partStage'].includes(node.left.object?.name)) {
        failures.push(name + ' 不应覆盖患者已输入的文字或部位选项')
      }
    }
  })
  ok(found, name + ' 应调用 chat.' + requiredCall + '() 管理临时草稿')
}

checkAction('onLogout', 'clearGuestDraft')
checkAction('goLogin', 'saveGuestDraft')
checkAction('dismissLogin', 'clearGuestDraft')
checkAction('finishLogin', 'clearGuestDraft')

/* ---------- ④ 空草稿不算草稿 ---------- */

chat.saveGuestDraft({ draft: '', parts: [], partStage: 'awaiting' })
eq(chat.guestDraft, null, '无文字、无部位 ⇒ 不存（否则登录回来会用空值覆写输入框）')

chat.saveGuestDraft({ draft: '   ', parts: [], partStage: 'locked' })
eq(chat.guestDraft, null, '只有空白字符同样算空（判空看 trim 后）')

chat.saveGuestDraft({ draft: '', parts: ['左腿'], partStage: 'locked' })
eq(chat.guestDraft, { draft: '', parts: ['左腿'], partStage: 'locked' },
  '有部位没文字 ⇒ 是草稿（选好的部位不能丢）')

chat.saveGuestDraft({ draft: '头疼', parts: [], partStage: 'awaiting' })
eq(chat.guestDraft, { draft: '头疼', parts: [], partStage: 'awaiting' },
  '有文字没部位 ⇒ 是草稿（写下的主诉不能丢）')

chat.saveGuestDraft({ draft: ' 头疼 ', parts: [], partStage: 'awaiting' })
eq(chat.guestDraft.draft, ' 头疼 ', '存的是原文，不替患者 trim（别静默改写他写的字）')

/* ---------- 结果 ---------- */

if (failures.length) {
  console.error(`\n✗ ${failures.length} 条失败（${passed} 条通过）：\n`)
  for (const f of failures) console.error(`  ✗ ${f}\n`)
  process.exit(1)
}
console.log(`\n✓ 游客草稿与登录交互 ${passed} 条断言全部通过`)
