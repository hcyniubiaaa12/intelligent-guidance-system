import assert from 'node:assert/strict'
import {
  BUILDINGS, DOOR_Z, GATE, LIFT_Z, ROOM_X, STOREY, hasRoom, mapDepartments,
  matchCandidates, modelRoute, previewDepartments, readLocation
} from '../src/utils/hospitalLocation.js'
import { canStand, GATE_Z, nearestBuilding, wayAround } from '../src/utils/campusLayout.js'
import { createJourney } from '../src/utils/hospitalWalk.js'

assert.deepEqual(readLocation(' 门诊楼 ２ 层 Ａ 区 '), { building: 'outpatient', floor: 2, zone: 'A' })
assert.deepEqual(readLocation('门诊大楼第七楼d区，701室'), { building: 'outpatient', floor: 7, zone: 'D' })
assert.equal(readLocation('门诊楼3F').floor, 3)
assert.deepEqual(readLocation('急重症救治中心 十二 层'), { building: 'emergency', floor: 12, zone: undefined })
assert.deepEqual(readLocation('急诊楼第１５楼Ｂ区'), { building: 'emergency', floor: 15, zone: 'B' })
assert.equal(readLocation('急诊大楼 十层').floor, 10)
assert.equal(readLocation('新院区急重症诊疗中心大楼二层').floor, 2)
assert.equal(readLocation('急重症救治中心大楼12楼').floor, 12)
for (const text of [null, 21, '', '住院楼 2 层 A 区', '2F', '门诊楼1-2层', '门诊楼2层-3层',
  '门诊楼-1层', '门诊楼B1层', '门诊楼第八层', '门诊楼 01 层', '门诊楼 101 室', '门诊楼3层E区', '门诊楼 3层 或 4层',
  '急诊楼 16 层', '急诊楼 -2 层', '急诊楼一至三楼', '急诊楼 1F A区 或 2 楼']) {
  assert.deepEqual(readLocation(text), {})
}

const data = [
  { id: 'a', name: '甲', location: '门诊楼 2 层 A 区' },
  { id: 'b', name: '乙', location: '门诊楼 2 层 A 区' },
  { id: 'c', name: '丙', location: '门诊楼 2 层 A 区' },
  { id: 'd', name: '同名', location: '门诊楼 1 层 D 区' },
  { id: 'e', name: '同名', location: '门诊楼 3 层' },
  { id: 'f', name: '其他', location: '东区 3 号楼' }
]
const rows = mapDepartments(data)
const [a, b, c, d, e, f] = rows
assert.deepEqual(rows.map(r => r.slot), [0, 1, 2, 9, 5, 5])
assert.deepEqual(data.map(r => r.slot), Array(6).fill(undefined))
assert.equal(a.zone, 'A')
assert.equal(e.zone, undefined)
assert.equal(c.floor, 2)
assert.equal(e.floor, 3)
assert.equal(f.simulated, true)
assert.equal(f.location, data[5].location)
assert.deepEqual(mapDepartments([null, {}, { id: 'x', name: '  ' }]), [])
const matches = matchCandidates([
  { deptId: 'b', name: '旧名称' }, { name: '甲' }, { deptId: 'missing', name: '乙' }, { name: '同名' }
], rows)
assert.equal(matches[0], b)
assert.equal(matches[1], a)
for (const m of matches.slice(2)) {
  assert.equal(m.location, '')
  assert.ok(m.simulated && m.unmatched && hasRoom(m))
}
const overflow = mapDepartments(Array.from({ length: 45 }, (_, i) => ({
  id: 'dept' + i, name: '科室' + i, location: '急诊楼 3F C区'
})))
for (const r of overflow) {
  assert.ok(r.shared && hasRoom(r))
  assert.ok(r.slot >= 6 && r.slot < 9)
  assert.equal(r.building, 'emergency')
}
const unknown = mapDepartments([{ id: 'acute', name: '急诊科' }])[0]
assert.ok(unknown.simulated && hasRoom(unknown) && !unknown.location)
assert.equal(unknown.building, 'emergency')
const [legacy, late] = mapDepartments([
  { id: 0, name: '急诊病房', location: '北区扩建院区' },
  { id: 17, name: '卒中诊室' }
])
assert.ok(legacy.simulated && legacy.building === 'emergency' && legacy.floor === 12)
assert.ok(late.simulated && late.building === 'emergency')
assert.deepEqual(matchCandidates([{ deptId: '17' }, { id: 0 }], [legacy, late]), [late, legacy])
for (const bad of [null, { ...a, building: 'unknown' }, { ...a, slot: '0' }, { ...a, slot: -1 },
  { ...a, floor: 3.5 }, { ...a, floor: 8 }, { ...a, slot: ROOM_X.length }]) {
  assert.ok(!hasRoom(bad))
  assert.equal(modelRoute(bad), null)
}
assert.equal(modelRoute(a, null).lines[0].building, null)
assert.equal(modelRoute(b, b), null)
assert.equal(modelRoute(b, a).distance, 7)
assert.equal(modelRoute(b, a).change, false)
const journey = modelRoute(a, d)
assert.deepEqual(journey.lines.map(l => l.floor), [1, 2])
assert.deepEqual(journey.lines[0].points.at(-1), [0, LIFT_Z])
assert.deepEqual(journey.lines[1].points[0], [0, LIFT_Z])
assert.deepEqual(journey.lines[1].points.at(-1), [ROOM_X[a.slot], DOOR_Z])
assert.deepEqual(modelRoute(d).lines[0].points[0], GATE)
assert.equal(modelRoute(d).change, false)
const preview = previewDepartments()
const room = name => preview.find(r => r.name === name)
assert.deepEqual([...new Set(preview.filter(r => r.building === 'outpatient').map(r => r.floor))], [1, 2, 3, 4, 5, 6, 7])
assert.deepEqual([...new Set(preview.filter(r => r.building === 'emergency').map(r => r.floor))], [1, 2, 3, 4, 12])
assert.equal(new Set(preview.map(r => r.id)).size, preview.length)
assert.ok(room('妇科').sample && room('老年医学科').sample)
assert.equal(room('急诊收费处与药房').floor, 1)
assert.ok(room('急诊收费处与药房').aliases.includes('急诊药房'))
assert.equal(room('急门诊输液中心').floor, 2)
const iv = mapDepartments([{ id: 19, name: '输液室' }])[0]
assert.ok(iv.simulated && iv.floor === 2 && iv.building === 'emergency')
assert.equal(new Set(preview.map(r => [r.building, r.floor, r.slot].join('-'))).size, preview.length)
assert.deepEqual(modelRoute(room('急诊病房'), room('消化内科')).lines.map(l => l.floor), [2, 1, 0, 1, 12])
assert.equal(modelRoute(room('急诊病房'), room('消化内科')).cross, true)

function finish(motor) {
  motor.toggleAuto()
  for (let step = 0; step < 600 && motor.state.auto; step++) motor.advance(.2)
  assert.equal(motor.state.auto, false, '带路未能结束')
  assert.equal(motor.status().arrived, true, '带路没有到达目标')
}
let count = 0
for (const to of preview) {
  assert.ok(hasRoom(to))
  for (const from of [null, ...preview]) {
    if (to === from) continue
    const route = modelRoute(to, from)
    if (from) assert.equal(route.distance, modelRoute(from, to).distance)
    assert.equal(route.change, route.cross ? from.floor > 1 || to.floor > 1 : to.floor !== (from?.floor || 1))
    assert.ok(route.distance > 0)
    const motor = createJourney(to, from)
    finish(motor)
    assert.equal(motor.status().building, to.building)
    assert.equal(motor.state.floor, to.floor)
    assert.equal(motor.state.y, (to.floor - 1) * STOREY)
    assert.ok(Math.abs(motor.state.x - BUILDINGS[to.building].x - ROOM_X[to.slot]) < .28)
    assert.ok(Math.abs(motor.state.z - DOOR_Z) < .28)
    assert.ok(Math.abs(motor.state.stride - route.distance) < 1)
    count++
  }
}
console.log('✓ 院区定位、登记与模拟隔离、分区容量和 ' + count + ' 条院门及科室间路线均可达')

// 手动靠近电梯。关门时无法穿过，进轿厢后才可选层，乘梯中禁止位移。
const motor = createJourney(room('急诊病房'))
const { state } = motor
assert.deepEqual([state.x, state.z], GATE)
assert.deepEqual(motor.status().points.slice(0, 2), modelRoute(room('急诊病房')).lines[0].points.slice(1, 3))
state.z = 40
assert.equal(motor.status().point[0], GATE[0], '离开门岗后仍须直行越过绿化带')
motor.reset(true)
motor.toggleAuto()
motor.advance(.1)
motor.advance(.18, { side: 1 })
assert.equal(state.auto, false)
assert.ok(state.x > GATE[0])
motor.reset(true)
const x = BUILDINGS.emergency.x
state.x = x
state.z = 19
for (let i = 0; i < 30; i++) motor.advance(.2, { forward: 1, fast: true })
assert.equal(motor.status().call, true)
assert.equal(motor.chooseFloor(12), false)
assert.ok(state.z > -3)
motor.operate()
assert.equal(state.lift, 'opening')
for (let i = 0; i < 10; i++) motor.advance(.2, { forward: 1 })
assert.ok(motor.status().cabin)
for (const invalid of [0, -1, 16, 2.5, 1]) assert.equal(motor.chooseFloor(invalid), false)
assert.ok(motor.chooseFloor(15))
assert.equal(motor.chooseFloor(3), false)
const startZ = state.z
const indicator = new Set()
for (let i = 0; i < 100 && state.lift !== 'open'; i++) {
  if (state.lift === 'riding') {
    assert.equal(state.open, 0)
    indicator.add(state.indicator)
    motor.advance(.12, { forward: 1 })
    assert.equal(state.z, startZ)
  } else motor.advance(.12)
}
assert.equal(state.floor, 15)
assert.ok(indicator.has(1) && indicator.has(12))
assert.equal(state.open, 1)
assert.equal(state.indicator, 15)
motor.advance(.2, { forward: 1 })
assert.ok(state.z > startZ)
finish(motor)
assert.equal(state.floor, 12)
motor.reset(true)
assert.deepEqual([state.x, state.z], GATE)
assert.equal(state.floor, 1)
assert.equal(state.open, 0)

// 斜向走动及偏航后绕开门岗、座椅、绿化、柱子和车辆。
for (const [x, z] of [[32, GATE_Z], [19, 23], [22, 39], [9, 5], [7, 8.4], [4.45, 5.95], [8, 14]]) {
  assert.equal(canStand(x, z, 1, nearestBuilding(x)), false)
}
assert.equal(canStand(0, 16, 2, 'outpatient'), false)
assert.equal(canStand(0, LIFT_Z, 2, 'outpatient'), false)
assert.equal(canStand(0, LIFT_Z, 2, 'outpatient', true), true)
assert.ok(wayAround([9, 9], [9, 1], 1, 'outpatient').length > 1)
for (const [x, z] of [[-15, 42], [50, 50], [115, 11], [-29, -4], [76, 16.15], [130, 26], [9, 9]]) {
  const reroute = createJourney(room('急诊病房'))
  Object.assign(reroute.state, { x, z })
  assert.ok(canStand(x, z, 1, nearestBuilding(x)))
  assert.ok(reroute.status().points.length > 0)
  finish(reroute)
}
console.log('✓ 键盘接管、手动叫梯、15 层途中门锁和楼层指示、偏航与换乘恢复')
