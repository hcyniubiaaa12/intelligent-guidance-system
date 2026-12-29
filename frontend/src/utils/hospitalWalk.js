import { AISLE, BUILDINGS, DOOR_Z, ENTRANCE_Z, GATE, LIFT_Z, ROOM_X, STOREY, WALKWAY } from './hospitalLocation.js'
import { canStand, GATE_Z, nearestBuilding, wayAround } from './campusLayout.js'

const clamp = (n, min, max) => Math.max(min, Math.min(n, max))
const wrap = angle => Math.atan2(Math.sin(angle), Math.cos(angle))
const ease = t => t * t * (3 - 2 * t)
const close = (a, b, epsilon) => Math.abs(a - b) < epsilon

// 与 Three.js、按键及帧率无关。摄像机、路线提示和电梯模型均从这一份状态读取。
export function createJourney(target, origin = null) {
  const destination = BUILDINGS[target.building]
  const door = destination.x + ROOM_X[target.slot]
  const state = {
    x: 0, z: 0, y: 0, floor: 1, yaw: 0, pitch: 0, auto: false, speed: 1, stride: 0,
    lift: 'closed', open: 0, arrival: 0, indicator: 1, entrances: { outpatient: 0, emergency: 0 }
  }
  let timer = 0
  let duration = 0
  let rotateFrom = 0
  let path = []
  let preview = null
  const building = () => nearestBuilding(state.x)
  const center = () => BUILDINGS[building()].x
  const outside = () => state.z > ENTRANCE_Z
  const byLift = () => Math.abs(state.x - center()) < 2.6 && state.z < 2.15
  const insideLift = () => Math.abs(state.x - center()) < 1.16 && state.z < -3.88
  const nextFloor = () => building() === target.building ? target.floor : 1
  const arrived = () => state.floor === target.floor && Math.abs(state.x - door) < 1.35 &&
    state.z < DOOR_Z + .57
  const moving = () => ['closing', 'riding', 'opening'].includes(state.lift)
  const gap = ([x, z]) => Math.hypot(x - state.x, z - state.z)
  const bearing = ([x, z]) => Math.atan2(state.x - x, state.z - z)

  function reset(fromGate = false) {
    const start = !fromGate && origin
    state.floor = start ? start.floor : 1
    state.indicator = state.floor
    state.x = start ? BUILDINGS[start.building].x + ROOM_X[start.slot] : GATE[0]
    state.z = start ? DOOR_Z : GATE[1]
    state.y = (state.floor - 1) * STOREY
    state.yaw = start && !arrived() ? Math.PI : 0
    state.pitch = start ? (arrived() ? .138 : 0) : .226
    state.open = state.stride = state.arrival = timer = 0
    state.lift = 'closed'
    state.entrances.outpatient = state.entrances.emergency = 0
    preview = null
    state.auto = false
    path = []
  }

  // 每次只规划至当前楼层的下一次换乘、进出楼或科室门口。走错楼也可以现场接续。
  function milestones() {
    const { x, z, floor } = state
    const mid = center()
    const goal = destination.x
    const steps = []
    if (outside()) {
      const inGate = Math.abs(x - GATE[0]) < 9.6
      if (inGate && z > WALKWAY + .4) steps.push([GATE[0], WALKWAY])
      else if (z < 30 && Math.abs(x - goal) > 4 && Math.abs(x - mid) < 4) steps.push([mid, WALKWAY])
      if (Math.abs(x - goal) > 3 || z > WALKWAY + .4) steps.push([goal, WALKWAY])
      steps.push([goal, 12.4])
    } else {
      const exit = building() !== target.building && floor === 1
      const lift = nextFloor() !== floor
      if (z < -2.6 && Math.abs(x - mid) < 1.2 && lift) return [[mid, LIFT_Z]]
      if (z < -2.6 || (z < AISLE - .15 && Math.abs(x - mid) > 5 && (lift || exit || Math.abs(x - door) > 1))) {
        steps.push([Math.abs(x - mid) < 2 ? mid : x, AISLE])
      }
      if (lift || exit) {
        if (Math.abs(x - mid) > 1.2) steps.push([mid, AISLE])
        steps.push([mid, lift ? LIFT_Z : 16.7])
      } else {
        if (z > 3.7) steps.push([mid, AISLE])
        if (Math.abs(x - door) > .7 || z > 2.6) steps.push([door, AISLE])
        steps.push([door, DOOR_Z])
      }
    }
    return steps.filter((p, i) => i || gap(p) > .033)
  }
  function plan() {
    const steps = []
    let p = [state.x, state.z]
    for (const next of milestones()) {
      const detour = wayAround(p, next, state.floor, building())
      if (!detour.length) return []
      steps.push(...detour)
      p = next
    }
    return steps
  }
  function replan() {
    path = plan()
    if (!path.length) stop()
  }
  // 手动偏航时，地面箭头和小地图也要避开车道隔离带、座椅和柜台。
  // 拖动视角不会移动位置，沿用上次的可通行路线。
  function trail() {
    if (state.auto && path.length) return path
    if (!preview || preview.floor !== state.floor || gap(preview.start) > .55 ||
      preview.outside !== outside() || preview.points.length && gap(preview.points[0]) < .25) {
      preview = { start: [state.x, state.z], outside: outside(), floor: state.floor, points: plan() }
    }
    return preview.points
  }
  function stop() {
    state.auto = false
    path = []
  }
  function toggleAuto() {
    if (state.auto) return stop()
    if (arrived()) return
    state.auto = true
    replan()
  }

  function callLift() {
    if (!byLift() || state.lift !== 'closed') return
    state.lift = 'opening'
    state.indicator = state.floor
    timer = 0
  }
  function chooseFloor(floor) {
    if (!insideLift() || state.lift !== 'open' || !Number.isInteger(floor) ||
      floor < 1 || floor > BUILDINGS[building()].levels || floor === state.floor) return false
    state.arrival = floor
    state.faceExit = true
    state.lift = 'closing'
    rotateFrom = state.yaw
    timer = 0
    return true
  }
  function operate() {
    if (insideLift()) chooseFloor(nextFloor())
    else callLift()
  }
  function updateLift(dt) {
    timer += dt
    if (state.lift === 'opening') {
      state.open = ease(Math.min(1, timer / .79))
      if (state.open === 1) {
        state.lift = 'open'
        timer = 0
        if (state.auto) replan()
      }
    } else if (state.lift === 'closing') {
      state.open = 1 - ease(Math.min(1, timer / .8))
      if (!state.open) {
        state.lift = 'riding'
        duration = 1.65 + Math.abs(state.arrival - state.floor) * .34
        timer = 0
      }
    } else if (state.lift === 'riding') {
      const t = Math.min(1, timer / duration)
      const level = state.floor + (state.arrival - state.floor) * ease(t)
      state.y = (level - 1) * STOREY
      state.indicator = Math.round(level)
      // 轿厢随楼层移动。只在门完全关闭时更换外部的楼层陈设。
      if (state.auto || state.faceExit) {
        state.yaw = rotateFrom + wrap(Math.PI - rotateFrom) * ease(t)
        state.pitch *= Math.exp(-dt * 3)
      }
      if (t === 1) {
        state.floor = state.arrival
        state.arrival = 0
        state.lift = 'opening'
        timer = 0
      }
    } else if (state.lift === 'open' && !byLift()) {
      state.open = Math.max(0, state.open - dt * 1.3)
      if (!state.open) state.lift = 'closed'
    } else if (state.lift === 'open' && state.open < 1) {
      state.open = Math.min(1, state.open + dt * 1.3)
    }
  }
  function translate(dx, dz) {
    const { x, z, floor } = state
    const free = (a, b) => {
      if (floor === 1 && Math.abs(b - ENTRANCE_Z) < .55 &&
        state.entrances[nearestBuilding(a)] < .91) return false
      return canStand(a, b, floor, building(), state.open >= .99)
    }
    if (free(x + dx, z)) state.x += dx
    if (free(state.x, z + dz)) state.z += dz
    const distance = Math.hypot(state.x - x, state.z - z)
    state.stride += distance
    return distance
  }
  function turn(yaw, pitch, dt) {
    const delta = wrap(yaw - state.yaw)
    state.yaw += clamp(delta, -dt * 2.85, dt * 2.85)
    state.pitch += (pitch - state.pitch) * (1 - Math.exp(-4 * dt))
    return Math.abs(delta)
  }
  function guide(dt) {
    if (moving()) return
    if (arrived() && gap([door, DOOR_Z]) < .065) {
      if (turn(0, .138, dt) < .03 && state.pitch > .101) stop()
      return
    }
    if (insideLift() && nextFloor() !== state.floor && close(state.z, LIFT_Z, .065)) {
      if (timer > .45) chooseFloor(nextFloor())
      return
    }
    if (state.lift === 'closed' && byLift() && nextFloor() !== state.floor) callLift()
    if (!path.length) replan()
    if (!path.length) return stop()
    const point = path[0]
    const distance = gap(point)
    if (distance < .023) {
      path.shift()
      return
    }
    const angle = bearing(point)
    const pitch = outside() ? (state.z > 38 ? .05 : .12) : .015
    const error = turn(angle, pitch, dt)
    if (error > .49) return
    const speed = outside() ? 4.65 : byLift() ? 1.96 : 2.95
    const step = Math.min(distance, speed * dt)
    const moved = translate(-Math.sin(angle) * step, -Math.cos(angle) * step)
    if (moved < .0001 && state.auto && !moving() && Math.abs(state.z - ENTRANCE_Z) > 1) replan()
  }

  function advance(seconds, input = {}) {
    const { forward = 0, side = 0, turn = 0, look = 0, fast = false } = input
    if (forward || side || turn || look) stop()
    if (turn || look) state.faceExit = false
    let dt = Math.min(.3, seconds) * (state.auto ? state.speed : 1)
    // 固定最大步长，即便低帧率下加速步行也不能穿过墙或关着的梯门。
    while (dt > 1e-7) {
      const t = Math.min(dt, 1 / 60)
      dt -= t
      for (const [key, b] of Object.entries(BUILDINGS)) {
        const near = state.floor === 1 && Math.abs(state.x - b.x) < 3.1 && Math.abs(state.z - ENTRANCE_Z) < 3.9
        state.entrances[key] = clamp(state.entrances[key] + (near ? t : -t) * 1.6, 0, 1)
      }
      updateLift(t)
      if (state.auto) guide(t)
      else {
        state.yaw += turn * t * 2.1
        state.pitch = clamp(state.pitch + look * t * 1.35, -1.2, 1.24)
        if (state.lift === 'riding' || state.lift === 'closing') continue
        const pace = t * (fast ? 5.1 : 2.85) / Math.max(1, Math.hypot(forward, side))
        const sin = Math.sin(state.yaw)
        const cos = Math.cos(state.yaw)
        translate((side * cos - forward * sin) * pace, (-forward * cos - side * sin) * pace)
      }
    }
    return state.auto || moving() || state.lift === 'open' && (!byLift() || state.open !== 1) ||
      Object.values(state.entrances).some(v => v > 0 && v < 1)
  }

  function status() {
    const inCabin = insideLift()
    const atGoal = arrived()
    const outsideNow = outside()
    const here = outsideNow ? null : building()
    const next = nextFloor()
    const points = atGoal || moving() ? [] : trail()
    const point = points[0] || [door, DOOR_Z]
    let hint
    if (state.lift === 'riding') hint = '正在前往 ' + state.arrival + 'F'
    else if (state.lift === 'closing') hint = '电梯关门中'
    else if (state.lift === 'opening') hint = '电梯开门中'
    else if (atGoal) hint = '已到达' + target.name
    else if (outsideNow) hint = state.z > GATE_Z ? '从医院大门进入' : '前往' + destination.name + '入口'
    else if (inCabin) hint = next === state.floor ? '走出电梯' : '乘电梯到 ' + next + 'F'
    else if (next !== state.floor && byLift()) hint = state.lift === 'open' ? '走进电梯' : '点击客梯门叫梯'
    else if (next !== state.floor) hint = '前往中央电梯'
    else if (here !== target.building) hint = '从一层大厅出楼'
    else hint = '前往' + target.name
    return {
      building: here, floor: state.floor, indicator: state.indicator, lift: state.lift,
      auto: state.auto, speed: state.speed, arrived: atGoal, hint, next,
      cabin: inCabin, call: byLift() && state.lift === 'closed',
      angle: moving() || inCabin && next !== state.floor ? 0 : Math.round(wrap(state.yaw - bearing(point)) * 180 / Math.PI),
      point, points
    }
  }
  reset()
  return { state, reset, advance, callLift, chooseFloor, operate, toggleAuto, stop, status }
}
