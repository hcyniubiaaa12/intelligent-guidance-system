// 参考莆田学院附属医院新院区 2015-01-10 的门诊楼索引。
// https://www.wzxcom.com/html/jyznlyfb20150110663200025.shtml.html
// 只摘取部分科室和当年的楼层。诊室排列、尺寸、连线均为模型约定，不是实测坐标。
const previewFloors = [
  ['骨科', '泌尿外科', '神经外科', '门诊药房', '医学影像科', '门诊服务中心'],
  ['消化内科', '神经内科', '心血管内科', '呼吸内科', '内分泌科', '皮肤科', '风湿免疫科', '检验科'],
  ['耳鼻咽喉科', '眼科', '口腔科', '内镜室', '功能检查科'],
  ['康复医学科', '超声科'],
  ['健康体检科', '特需门诊', '血液净化室'],
  ['医院办公室', '人事科', '药剂科'],
  ['科教科', '工会', '职工活动中心']
]

// 急重症救治中心地上 15 层。只列公开报道提及的功能，其余楼层可参观，不推断临床用途。
// https://www.fjdaily.com/app/content/2026-06/05/content_4158686.html
// https://pt.fjsen.com/xw/2026-04/29/content_32177421.htm
const emergencyFloors = {
  1: ['急诊内科', '急诊外科', '胸痛诊室', '卒中诊室', '创伤骨科诊室', '急诊儿科',
    '急诊眼科', '急诊口腔科', '急诊耳鼻咽喉科', '动物致伤门诊', '急诊隔离诊室', '急诊收费处与药房'],
  2: ['急诊手术室', '介入导管室', '急门诊输液中心'],
  3: ['急诊重症医学科'],
  4: ['心血管介入导管室', '冠心病监护病房'],
  12: ['急诊病房']
}

// 模拟院区将同处急诊大厅右侧的缴费和取药窗口作为一个目的地。
const previewAliases = {
  '耳鼻咽喉科': ['耳鼻喉科'],
  '门诊药房': ['门诊取药'],
  '急诊收费处与药房': ['急诊药房', '急诊取药', '急诊缴费'],
  '急门诊输液中心': ['急诊输液', '输液室']
}

// 平面单位为米，+Z 指向院门。楼层图用楼内局部坐标，院区漫游用世界坐标。
export const BUILDINGS = {
  outpatient: { name: '门诊楼', x: 0, levels: 7 },
  emergency: { name: '急诊楼', x: 94, levels: 15 }
}
export const STOREY = 4.2
export const ROOM_X = [-34, -29, -24, -19, -14, -9, 9, 14, 19, 24, 29, 34]
export const DOOR_Z = -.13
export const ENTRANCE_Z = 14
export const LIFT_Z = -5.15
export const GATE = [47, 56.5]
export const WALKWAY = 33
export const AISLE = 1

export function previewDepartments() {
  function preview(building, floor, names) {
    // 同层少量科室分布在梯厅两边，拥挤时依次向走廊两端延伸。
    return names.map((name, i) => ({
      id: 'preview-' + building + '-' + floor + '-' + i, name, building, floor, preview: true,
      location: BUILDINGS[building].name + ' ' + floor + ' 层', aliases: previewAliases[name],
      slot: i % 2 ? 6 + (i - 1) / 2 : 5 - i / 2
    }))
  }
  return [
    ...previewFloors.flatMap((names, i) => preview('outpatient', i + 1, names)),
    // 系统内置目录中另有这两个科室。保留来源，避免将其误标成医院公开资料。
    { id: 'sample-geriatrics', name: '老年医学科', building: 'outpatient', floor: 1, slot: 2,
      location: '门诊楼 1 层 A 区', preview: true, sample: true },
    { id: 'sample-gynecology', name: '妇科', building: 'outpatient', floor: 3, slot: 9,
      location: '门诊楼 3 层 D 区', preview: true, sample: true },
    ...Object.entries(emergencyFloors).flatMap(([floor, names]) => preview('emergency', Number(floor), names))
  ].sort((a, b) => BUILDINGS[a.building].x - BUILDINGS[b.building].x || a.floor - b.floor)
}

const previewByName = new Map(previewDepartments().map(row => [row.name, row]))
for (const [name, aliases] of Object.entries(previewAliases)) {
  for (const alias of aliases) previewByName.set(alias, previewByName.get(name))
}

// 不从房间号、负层、范围或无法识别的地址中猜测楼层。
export function readLocation(value) {
  const text = typeof value === 'string' ? value.normalize('NFKC').replace(/\s/g, '') : ''
  const match = text.match(/^(?:新院区)?(门诊(?:大)?楼|急诊(?:大)?楼|急重症(?:救治|诊疗)中心(?:大楼)?)第?([1-9]|1[0-5]|[一二三四五六七八九]|十[一二三四五]?)(?:层|楼|F)(?:([A-D])区)?(?:[，,·-]?\d{3,4}(?:诊室|室))?$/i)
  if (!match) return {}
  const building = match[1].startsWith('急') ? 'emergency' : 'outpatient'
  const floor = Number(match[2]) || ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十',
    '十一', '十二', '十三', '十四', '十五'].indexOf(match[2]) + 1
  if (!floor || floor > BUILDINGS[building].levels) return {}
  return { building, floor, zone: match[3]?.toUpperCase() }
}

function modelAddress(name, location) {
  const address = readLocation(location)
  if (address.floor) return address
  // 行政登记地址始终原样展示、复制。只在模型里安排演示位置。
  const ref = previewByName.get(name)
  const building = /^(?:新院区)?门诊/.test(location) ? 'outpatient'
    : /^(?:新院区)?(?:急诊|急重症)/.test(location) || /急诊|急救/.test(name) ? 'emergency'
      : ref?.building || 'outpatient'
  return { building, floor: ref?.building === building ? ref.floor : 1, simulated: true }
}

export function mapDepartments(directory) {
  const rows = directory.filter(d => d?.id != null && d.id !== '' && typeof d.name === 'string' && d.name.trim()).map(d => {
    const location = typeof d.location === 'string' ? d.location.trim() : ''
    const name = d.name.trim()
    return { id: d.id, name, location, ...modelAddress(name, location) }
  })
  const occupancy = new Map()
  // 优先分配登记区位。超过诊室数量时在该区共用接待点，切换目的地时更新门牌。
  const priority = d => d.zone ? 0 : d.simulated ? 2 : 1
  for (const row of [...rows].sort((a, b) => priority(a) - priority(b))) {
    const key = row.building + row.floor
    if (!occupancy.has(key)) occupancy.set(key, ROOM_X.map(() => []))
    const rooms = occupancy.get(key)
    const indices = row.zone ? [0, 1, 2].map(i => 'ABCD'.indexOf(row.zone) * 3 + i)
      : [5, 6, 4, 7, 3, 8, 2, 9, 1, 10, 0, 11]
    row.slot = indices.reduce((a, b) => rooms[a].length <= rooms[b].length ? a : b)
    const occupants = rooms[row.slot]
    occupants.push(row)
    if (occupants.length > 1) {
      row.shared = true
      occupants[0].shared = true
    }
  }
  return rows
}

// 有 ID 时只按 ID 关联，没有 ID 的历史卡片才允许按唯一名称关联。
// 无匹配项不借用其他记录的位置，仍可前往明确标注的演示接待点。
export function matchCandidates(candidates, directory) {
  return candidates.map((candidate, index) => {
    const id = candidate.deptId ?? candidate.id
    const hits = directory.filter(d => id != null && id !== '' ? String(d.id) === String(id) : d.name === candidate.name)
    if (hits.length === 1) return hits[0]
    const name = candidate.name || '未登记科室'
    return { id: 'unavailable-' + index, name, location: '', ...modelAddress(name, ''), slot: 5, unmatched: true }
  })
}

export function hasRoom(row) {
  return Number.isInteger(row?.floor) && row.floor >= 1 && row.floor <= BUILDINGS[row.building]?.levels &&
    Number.isInteger(row.slot) && row.slot >= 0 && row.slot < ROOM_X.length
}

export function pathLength(points) {
  let distance = 0
  for (let i = 1; i < points.length; i++) {
    distance += Math.hypot(points[i][0] - points[i - 1][0], points[i][1] - points[i - 1][1])
  }
  return distance
}

// 跨楼从首层出入，走两处人行横道。只合计步行距离，不计算电梯垂直行程。
export function modelRoute(to, from = null) {
  if (!hasRoom(to) || (from && !hasRoom(from)) || from?.id === to.id) return null
  const lines = []
  const start = from && [[ROOM_X[from.slot], DOOR_Z], [ROOM_X[from.slot], AISLE]]
  const end = [[ROOM_X[to.slot], AISLE], [ROOM_X[to.slot], DOOR_Z]]
  const lobby = [[0, ENTRANCE_Z], [0, AISLE]]
  const lift = [[0, AISLE], [0, LIFT_Z]]
  const cross = !!from && from.building !== to.building
  const add = (building, floor, points) => lines.push({ building, floor, points })
  if (!from || cross) {
    const x = BUILDINGS[to.building].x
    let outside = [GATE, [GATE[0], WALKWAY]]
    if (from) {
      const a = BUILDINGS[from.building].x
      outside = [[a, ENTRANCE_Z], [a, WALKWAY]]
      if (from.floor !== 1) {
        add(from.building, from.floor, [...start, ...lift])
        add(from.building, 1, [[0, LIFT_Z], ...[...lobby].reverse()])
      } else add(from.building, 1, [...start, ...[...lobby].reverse()])
    }
    add(null, 0, [...outside, [x, WALKWAY], [x, ENTRANCE_Z]])
    if (to.floor > 1) {
      add(to.building, 1, [lobby[0], ...lift])
      add(to.building, to.floor, [...[...lift].reverse(), ...end])
    } else add(to.building, 1, [...lobby, ...end])
  } else if (from.floor !== to.floor) {
    add(from.building, from.floor, [...start, ...lift])
    add(to.building, to.floor, [...[...lift].reverse(), ...end])
  } else {
    add(to.building, to.floor, from.slot === to.slot ? [end[1]] : [...start, ...end])
  }
  const change = lines.some((line, i) => line.floor && lines[i - 1]?.building === line.building)
  return { lines, cross, change, distance: Math.round(lines.reduce((sum, l) => sum + pathLength(l.points), 0)) }
}
