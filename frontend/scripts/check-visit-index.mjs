import assert from 'node:assert/strict'
import { stateFromLocations, replaceDeclaredSentence } from '../src/utils/bodyMap.js'
import { previewDepartments, mapDepartments, matchCandidates } from '../src/utils/hospitalLocation.js'
import {
  parts,
  detailParts,
  detailOf,
  focusOf,
  selectSymptom,
  selectDepartment,
  indexLinks,
  symptoms,
  indexDepts,
  visitDraft,
  visitSentence,
  bodyName,
  directoryRows,
  addressOf,
  findDepartment,
  searchLocations,
  guideFor
} from '../src/utils/visitIndex.js'

const guest = directoryRows(null)
const names = new Set(indexDepts)
assert.equal(guest.length, previewDepartments().length)
assert.equal(new Set(guest.map((row) => row.id)).size, guest.length)
assert.deepEqual(visitDraft(), { locations: [], sentence: '', sample: '', department: '' })
assert.equal(visitDraft({ department: '骨科' }).sentence, '')
assert.deepEqual(visitDraft({ sample: '咳嗽', area: 'head' }).locations, [])
assert.deepEqual(visitDraft({ sample: 'constructor' }), visitDraft())
assert.deepEqual(visitDraft({ area: 'torso' }), visitDraft())
assert.deepEqual(
  detailOf('torso').map((p) => p.id),
  ['chest', 'belly', 'back']
)
for (const part of detailParts) {
  assert.equal(focusOf(part.id), part.parent)
  assert.ok(detailOf(part.id).includes(part))
}
for (const { id, name, words } of [...parts, ...detailParts]) {
  const draft = visitDraft({ area: id })
  assert.equal(bodyName(id), name)
  assert.deepEqual(draft.locations, words)
  assert.deepEqual(stateFromLocations(draft.locations).picked, words)
  assert.ok(draft.sentence.endsWith('。'))
  assert.equal(draft.department, '')
}
for (const [sample, item] of Object.entries(symptoms)) {
  const symptom = selectSymptom(sample)
  assert.deepEqual(
    indexLinks(symptom),
    item.names.map((name) => [sample, name])
  )
  const draft = visitDraft({ sample, department: item.names[0] })
  assert.equal(draft.sentence, sample)
  assert.deepEqual(stateFromLocations(draft.locations).picked, item.words)
  for (const department of item.names) {
    const pair = selectDepartment(department, symptom)
    assert.equal(pair.sample, sample)
    assert.deepEqual(indexLinks(pair), [[sample, department]])
    assert.ok(names.has(department))
    const row = findDepartment(guest, department)
    assert.ok(row?.preview, department)
    assert.match(addressOf(row), /^示意 · /)
    const guide = guideFor(
      row,
      item.names.map((name) => findDepartment(guest, name))
    )
    assert.equal(guide.demo, true)
    assert.equal(guide.directory, undefined)
    assert.equal(matchCandidates(guide.candidates, guest)[guide.initial].id, row.id)
  }
}
for (const name of names) {
  const reverse = selectDepartment(name)
  assert.equal(reverse.sample, '')
  assert.equal(visitDraft(reverse).sentence, '')
  assert.deepEqual(
    indexLinks(reverse),
    Object.entries(symptoms)
      .filter(([, item]) => item.names.includes(name))
      .map(([s]) => [s, name])
  )
}
assert.deepEqual(indexLinks(null), [])
assert.equal(selectSymptom('constructor'), null)
assert.equal(selectDepartment('其他'), null)
assert.equal(selectDepartment('风湿免疫科', selectSymptom('咳嗽')).sample, '')
const change = { locations: ['左膝'], feelings: ['上下楼疼'], duration: '今天开始', sentence: '左膝不舒服。' }
const sentence = visitSentence('膝盖疼', change)
assert.equal(sentence, '左膝盖疼，上下楼疼，今天开始。')
assert.equal(visitSentence('头痛', change), change.sentence)
assert.equal(visitSentence('咳嗽', { locations: ['喉'], sentence: '喉不舒服。' }), '咳嗽，喉不舒服。')
assert.equal(
  replaceDeclaredSentence('膝盖疼\n另外还有点酸。', '膝盖疼', sentence),
  sentence + '\n另外还有点酸。'
)
assert.equal(replaceDeclaredSentence('我已自己说明情况', '膝盖疼', sentence), '我已自己说明情况')

const live = [
  { id: 10, name: '消化内科', location: '门诊大楼 第三层 A 区' },
  { id: 11, name: '耳鼻喉科', location: '门诊楼 ４ 楼' },
  { id: 12, name: '急诊病房', location: '急重症救治中心大楼 12 楼' },
  { id: 13, name: '外院服务点', location: '旧院区北门' },
  { id: 14, name: '内科门诊', location: '门诊楼 1 层' },
  { id: 15, name: '内科门诊', location: '门诊楼 2 层' },
  { id: 16, name: '未登记地址', location: null },
  { id: null, name: '缺失 ID' }
]
const rows = directoryRows(live)
assert.equal(findDepartment(rows, '内科门诊'), null)
assert.equal(findDepartment(rows, '缺失 ID'), null)
assert.equal(findDepartment(rows, '耳鼻咽喉科').id, 11)
assert.equal(searchLocations(rows, '耳鼻咽喉科', 'outpatient').length, 1)
assert.equal(searchLocations(rows, '消化内科').length, 1)
assert.equal(addressOf(findDepartment(rows, '消化内科')), live[0].location)
assert.match(addressOf(findDepartment(rows, '外院服务点')), /旧院区北门.*示意/)
assert.match(addressOf(findDepartment(rows, '未登记地址')), /暂未登记位置/)
for (const wing of ['emergency', 'outpatient']) assert.equal(searchLocations(rows, '外院', wing).length, 0)
for (const q of ['１２Ｆ', '12楼', '急诊12层', '急诊楼 12 层', '急重症救治中心大楼12楼', '12']) {
  assert.deepEqual(
    searchLocations(rows, q, 'emergency').map((d) => d.id),
    [12]
  )
}
assert.ok(searchLocations(rows, '门诊3层A区').some((d) => d.id === 10))
assert.ok(!searchLocations(rows, '2F').some((d) => d.id === 12))
assert.ok(!searchLocations(rows, '1楼').some((d) => d.simulated))
assert.ok(searchLocations(rows, '急诊药房').some((d) => d.name === '急诊收费处与药房'))
for (const row of rows) {
  const guide = guideFor(row, [rows[2], row, ...rows, null], live)
  const directory = guide.demo ? guest : mapDepartments(live)
  const matched = matchCandidates(guide.candidates, directory)
  assert.ok(matched.every((d) => !d.unmatched))
  assert.equal(matched[guide.initial].id, row.id)
  assert.equal(new Set(guide.candidates.map((d) => d.id)).size, guide.candidates.length)
}
console.log('✓ 首页部位和症状、编辑草稿、楼栋搜索、别名、重名及 3D 登记与示意目录隔离')
