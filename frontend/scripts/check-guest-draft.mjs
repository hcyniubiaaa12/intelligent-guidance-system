// 游客草稿只来自首页主动选择。登录后继续编辑，真正发送前不提交也不持久化。
import assert from 'node:assert/strict'
import { createPinia, setActivePinia } from 'pinia'
import { useChatStore } from '../src/stores/chat.js'
import { visitDraft } from '../src/utils/visitIndex.js'
import { changeChoice, emptyParts, messageWithDuration, quickSymptoms, selectQuick } from '../src/utils/consultDraft.js'

const blank = emptyParts()
assert.deepEqual(visitDraft({ department: '儿科' }), { locations: [], sentence: '', sample: '', department: '儿科' })
assert.equal(visitDraft({ area: 'upper' }).sentence, '上腹不舒服。')
assert.equal(quickSymptoms.length, 8)
for (const name of quickSymptoms) {
  const selected = selectQuick('', blank, '', name)
  assert.equal(selected.text, name)
  assert.deepEqual(selected.parts.locations, visitDraft({ sample: name }).locations)
  const removed = selectQuick(selected.text, selected.parts, selected.sample, name)
  assert.equal(removed.text, '')
  assert.deepEqual(removed.parts, blank)
}
const cough = selectQuick('一直没好', blank, '', '咳嗽')
assert.equal(cough.text, '咳嗽，一直没好')
assert.deepEqual(cough.parts.locations, [], '没有明确部位时不推断胸口或咽喉')
const throat = changeChoice(cough.text, cough.parts, { locations: ['喉'] }, cough.sample)
assert.equal(throat.text, '咳嗽，喉不舒服。一直没好')
assert.equal(changeChoice(throat.text, throat.parts, { locations: ['喉'], feelings: ['疼'] }).text,
  '咳嗽，喉疼。一直没好')
const another = selectQuick(cough.text, cough.parts, cough.sample, '膝盖疼')
assert.equal(another.text, '膝盖疼，一直没好')
assert.deepEqual(another.parts.locations, ['膝'])
const body = changeChoice(another.text, another.parts, { locations: ['左膝'], feelings: ['疼'], duration: '持续两三天' })
assert.equal(body.text, '左膝疼。一直没好')
assert.equal(body.parts.duration, '持续两三天')
assert.equal(changeChoice('左膝疼，晚上更明显', body.parts, { locations: ['左膝'], feelings: ['刺痛'] }).text, '左膝刺痛。晚上更明显')
assert.equal(changeChoice(another.text, another.parts, { locations: ['左膝'] }, another.sample).text, '左膝盖疼。一直没好')
assert.equal(changeChoice(another.text, another.parts, { locations: ['背'] }, another.sample).text, '背不舒服。一直没好')
assert.equal(messageWithDuration(body.text, body.parts.duration), '左膝疼。一直没好，持续两三天。')
assert.equal(messageWithDuration('咳嗽，今天开始。', '今天开始'), '咳嗽，今天开始。')
assert.equal(messageWithDuration('  ', '今天开始'), '')
assert.equal(messageWithDuration('  自填的原文！？  ', ''), '自填的原文！？')
setActivePinia(createPinia())
const chat = useChatStore()
chat.setSession('s1')
chat.pushEntry({ type: 'user', content: '仅本次登录可见' })
chat.reset()
assert.equal(chat.sessionId, '')
assert.equal(chat.entries.length, 0)
assert.equal(chat.activeCheckpoint, null)
console.log('游客选择、首轮编辑、时长合并与会话清理校验通过')
