import { BUILDINGS, ENTRANCE_Z, GATE, ROOM_X } from './hospitalLocation.js'

// 净空和实体统一使用米。渲染层直接复用座椅、种植池、车辆等占地，避免行人穿模。
export const islands = [
  [-27, 18.7, 20, 3], [27, 18.7, 20, 3], [67, 18.7, 20, 3], [121, 18.7, 20, 3],
  [-24, 39, 28, 5], [22, 39, 29, 5], [72, 39, 29, 5], [118, 39, 28, 5]
]
export const vehicles = [
  [-29, 23, 'sedan'], [19, 23, 'suv'], [37, 27, 'sedan'],
  [75, 23, 'ambulance'], [83, 23, 'ambulance'], [122, 27, 'suv']
]
export const posts = [3.5, 5.1, 6.7, 8.3, 9.9, 11.5]
export const pillars = [7, 21.5, 36.5]
export const counters = [4.45, 5.95, 4.62, 1.35]
export function waitingSeat(building, floor) {
  const places = building === 'emergency' ? [-9, 14, -14, 9] : [9, -9, 14, -14]
  return [places[(floor - 1) % places.length] + .693, 4.807]
}
export const LIFT_DOOR = -3.25
export const GATE_Z = 46
export const RADIUS = .3

function rect(x, z, width, depth) {
  return [x - width / 2 - RADIUS, z - depth / 2 - RADIUS, x + width / 2 + RADIUS, z + depth / 2 + RADIUS]
}

const outdoors = [
  ...islands.map(bounds => rect(...bounds)),
  ...vehicles.map(([x, z, kind]) => rect(x, z, kind === 'ambulance' ? 6.5 : 5, 2.3))
]
for (const side of [-1, 1]) {
  outdoors.push(rect(GATE[0] + side * 47, GATE_Z, 82, 1.7))
  outdoors.push(rect(GATE[0] + side * 6.7, GATE_Z, 1.7, 4))
  for (const { x } of Object.values(BUILDINGS)) {
    for (const offset of posts) outdoors.push(rect(x + side * offset, 20.85, .25, .25))
    for (const offset of [5, 10]) outdoors.push(rect(x + side * offset, 19.15, .95, 1.55))
    for (const offset of [2.5, 7.5, 12.5]) outdoors.push(rect(x + side * offset, 15.65, .83, .83))
  }
}

// 诊室只开放至接待区。中间是公共电梯，左右为专用梯。
const indoor = []
for (const side of [-1, 1]) {
  const [x, z, width, depth] = counters
  indoor.push(rect(side * x, z, width, depth))
  indoor.push(rect(side * 4.35, 4.93, 1.03, 1.1))
  indoor.push(rect(side * 14.1, 11.35, 7.45, 1.05))
  for (const x of pillars) indoor.push(rect(side * x, 8.4, .85, .85))
  indoor.push(rect(side * 6.6, 3.92, .78, .78))
}
for (const x of ROOM_X) indoor.push(rect(x, 4.95, 3.7, 1.23))
const collides = (shapes, x, z) => shapes.some(([l, t, r, b]) => x > l && z > t && x < r && z < b)
export const nearestBuilding = x => x < GATE[0] ? 'outpatient' : 'emergency'

export function canStand(x, z, floor, building, liftOpen = false) {
  const nearest = nearestBuilding(x)
  if (floor > 1 && building !== nearest) return false
  const local = x - BUILDINGS[nearest].x
  const dx = Math.abs(local)
  if (z >= ENTRANCE_Z && floor === 1) {
    if (x < -40 || x > 134 || z > 57 || z > GATE_Z && Math.abs(x - GATE[0]) > 5.4) return false
    if (z < 15.57 && dx > 1.82) return false
    return !collides(outdoors, x, z)
  }
  if (dx > 38.25 || (z > 13.25 && (floor > 1 || dx > 1.82))) return false
  if (z < -2.72) {
    if (dx < 1.01 && z > -5.58) return liftOpen
    return z > -4.97 && ROOM_X.some(center => Math.abs(local - center) < .69)
  }
  return !collides(indoor, local, z)
}

// 离开推荐路径后按半米网格寻找最近的可通行路径，最后按直线视距合并转角。
// 优先尝试直线及一次转弯，避免沿着走廊直行时反复搜索。
function clear(a, b, free) {
  const steps = Math.ceil(Math.hypot(b[0] - a[0], b[1] - a[1]) / .15)
  for (let i = 1; i <= steps; i++) {
    if (!free(a[0] + (b[0] - a[0]) * i / steps, a[1] + (b[1] - a[1]) * i / steps)) return false
  }
  return true
}

export function wayAround(start, end, floor, building) {
  const free = (x, z) => canStand(x, z, floor, building, true)
  if (clear(start, end, free)) return [end]
  for (const corner of [[start[0], end[1]], [end[0], start[1]]]) {
    if (clear(start, corner, free) && clear(corner, end, free)) return [corner, end]
  }
  const queue = [{ p: start, prev: null }]
  const visited = new Set()
  for (let i = 0; i < queue.length; i++) {
    const node = queue[i]
    const [x, z] = node.p
    if (Math.hypot(end[0] - x, end[1] - z) < .8 && clear(node.p, end, free)) {
      const path = [end]
      let cur = node
      while (cur.prev) {
        if (!clear(cur.prev.p, path[0], free)) path.unshift(cur.p)
        cur = cur.prev
      }
      return path
    }
    for (const [nx, nz] of [[x, z - .5], [x + .5, z], [x, z + .5], [x - .5, z]]) {
      const key = Math.round(nx * 2) * 256 + Math.round(nz * 2)
      if (visited.has(key)) continue
      visited.add(key)
      if (free(nx, nz)) queue.push({ p: [nx, nz], prev: node })
    }
  }
  return []
}
