import assert from 'node:assert/strict'
import {
  createZoom, framing, refineRegion, hitRegion, projectedRegions, posterRegions, viewAngle, fullBody
} from '../src/components/patient/visit/projection.js'
import { stateFromLocations, replaceDeclaredSentence } from '../src/utils/bodyMap.js'
import { previewDepartments, mapDepartments, matchCandidates } from '../src/utils/hospitalLocation.js'
import {
  parts,
  detailParts,
  detailOf,
  focusOf,
  selectSymptom,
  selectDepartment,
  symptomsForDepartment,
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

// 同一组模型坐标在横屏、竖屏及 WebGL 降级时应落到同一细分部位。
for (const ratio of [0.52, 0.93, 1.42]) {
  const pose = framing('', ratio)
  const head = framing('head', ratio)
  const foot = framing('foot', ratio)
  assert.ok(pose.span > head.span && pose.span > foot.span)
  assert.equal(framing('', ratio, { picker: true }).span, Math.max(18.45, 13.3 / ratio), '对话选区须贴合原双面轮廓')
  assert.equal(framing('foot', ratio, { poster: true }).pitch, 0)
  assert.ok(foot.pitch > 0)
  const zoom = createZoom(pose)
  zoom.move(head)
  zoom.tick(performance.now(), true)
  assert.deepEqual(pose, head)
  zoom.move(foot)
  const start = performance.now()
  assert.ok(zoom.tick(start + 425))
  assert.ok(pose.span > Math.max(head.span, foot.span), '头脚切换中途应拉远')
  assert.ok(pose.y < head.y && pose.y > foot.y)
  zoom.resize(framing('foot', 1.42))
  assert.ok(zoom.tick(start + 460), '切换布局不应提前结束动画')
  assert.equal(zoom.tick(start + 910), false)
  assert.deepEqual(pose, framing('foot', 1.42))
}
assert.equal(refineRegion('head', 0.34, 7.48, 1), 'eye')
assert.equal(refineRegion('head', -0.87, 7.17, 0.14), 'ear')
assert.equal(refineRegion('head', 0, 7.47, -0.65), '', '后脑不能误选眼部')
for (const { id } of detailOf('head')) {
  assert.equal(projectedRegions(id, { ...fullBody, angle: Math.PI }).length, 0, id + ' 不应透到后脑')
}
for (const angle of [-Math.PI / 2, Math.PI / 2]) {
  assert.equal(projectedRegions('ear', { ...fullBody, angle }).length, 1, '侧面只显示朝向视线的耳部')
}
assert.equal(refineRegion('foot', 1.38, -7.75, 0), 'ankle')
assert.equal(refineRegion('foot', -1.56, -8.09, 0.77), 'instep')
assert.equal(refineRegion('foot', 1.64, -8.46, 1.35), 'toes')

// 取景会在点选前后改变。两侧的高亮中心都必须仍能点回同一选区。
for (const { id, parent } of detailParts) {
  for (const compact of [false, true]) {
    for (const key of [parent, id]) {
      const pose = { ...framing(key, compact ? 0.72 : 1.24, { compact }), angle: viewAngle(key, false, compact) }
      const marks = projectedRegions(id, pose)
      assert.ok(marks.length, id)
      for (const { x, y } of marks) assert.equal(hitRegion(parent, x, y, pose), id)
    }
  }
  const pose = { ...fullBody, angle: parent === 'back' ? Math.PI : fullBody.angle }
  for (const { cx, cy } of posterRegions(id)) {
    assert.equal(hitRegion(parent, (cx - 266) / 40, (369 - cy) / 40 + pose.y, pose), id)
  }
}

// 独立取自 figure.bin 正面渲染帧的像素基准。头略向右侧转，眼睛不能以人体原点镜像。
const faceCenter = [
  ['eye', 0, 417, 249], ['eye', 1, 552, 253], ['nose', 0, 495, 308],
  ['mouth', 0, 486, 400], ['ear', 0, 268, 315], ['forehead', 0, 461, 147]
]
for (const [key, index, cx, cy] of faceCenter) {
  const x = (cx - 409.44) * 2.91 / 630
  const y = 7.17 + (315 - cy) * 2.91 / 630
  const center = projectedRegions(key)[index]
  assert.ok(Math.hypot(center.x - x, center.y - y) * 630 / 2.91 < 2, key + ' 高亮应紧贴部位中心')
  assert.equal(hitRegion('head', x, y), key)
}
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
  assert.equal(symptom.department, '', '点击症状不能默认关注首个科室')
  assert.equal(visitDraft(symptom).department, '')
  for (const place of item.places || []) {
    assert.deepEqual(stateFromLocations(place.words).picked, place.words)
  }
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
    assert.equal(visitDraft(pair).department, department)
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
assert.deepEqual(symptomsForDepartment('耳鼻咽喉科'), symptomsForDepartment('耳鼻喉科'))
assert.deepEqual(symptomsForDepartment('未配置科室'), [])
const change = { locations: ['左膝'], feelings: ['上下楼疼'], duration: '今天开始', sentence: '左膝不舒服。' }
const sentence = visitSentence('膝盖疼', change)
assert.equal(sentence, '左膝盖疼，上下楼疼，今天开始。')
assert.equal(visitSentence('饭后胃胀', { locations: ['左胃'] }), '饭后胃胀（左侧）。')
assert.equal(visitSentence('饭后胃胀', { locations: ['两侧胃'] }), '饭后胃胀（两侧）。')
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
