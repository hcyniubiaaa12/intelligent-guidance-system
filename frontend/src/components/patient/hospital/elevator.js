import { builder } from './geometry'
import { LIFT_DOOR } from '../../../utils/campusLayout'
import { BUILDINGS } from '../../../utils/hospitalLocation'

const steel = '#a7aeae'
const shadow = '#394145'
const z = LIFT_DOOR

function landing(b, x, floor, levels) {
  const { box, sign } = b
  // 门套之间留出真实门洞，中央客梯的两扇门由轿厢单独控制。
  for (const s of [-1, 1]) {
    box('#decfc3', x + s * 1.93, 1.89, z - .112, .654, 3.78, .37, 'limestone')
    box(shadow, x + s * 1.93, .174, z + .104, .691, .156, .086, 'metal')
    box(steel, x + s * 1.52, 1.36, z, .171, 2.66, .24, 'metal')
    box('#7e8585', x + s * 1.426, 1.36, z - .02, .035, 2.62, .26, 'metal')
    if (x !== 0) box(steel, x + .714 * s, 1.366, z - .061, 1.411, 2.54, .098, 'metal')
  }
  box(steel, x, 2.61, z, 3.208, .157, .255, 'metal')
  box('#f1e5d8', x, 3.224, z - .162, 3.21, 1.132, .451, 'limestone')
  box(shadow, x, 2.873, z + .104, .695, .236, .097, 'metal')
  sign(floor + 'F', x, 2.876, z + .158, .584, .193, '#f3d4a0')
  box('#c2c6c5', x, .119, z + .035, 2.844, .046, .337, 'metal')
  b.spot(x, .121, z + .21, 5.02, 1.29)
  box('#727c83', x + 1.855, 1.386, z + .112, .234, .497, .101, 'metal')
  if (!x) {
    const face = sign('', 1.855, 1.386, z + .172, .27, .54)
    face.name = 'public-lift-call'
    const ctx = face.material.map.image.getContext('2d')
    ctx.fillStyle = '#172333'
    ctx.fillRect(7, 8, 42, 96)
    ctx.lineWidth = 3
    ctx.strokeStyle = '#ffffff'
    const directions = floor === 1 ? [-1] : floor === levels ? [1] : [-1, 1]
    for (const side of directions) {
      const y = directions.length === 1 ? 56 : 56 + side * 21
      ctx.beginPath()
      ctx.arc(28, y, 15, 0, Math.PI * 2)
      ctx.stroke()
      ctx.beginPath()
      ctx.moveTo(20, y - 4 * side)
      ctx.lineTo(28, y + 4 * side)
      ctx.lineTo(36, y - 4 * side)
      ctx.stroke()
    }
    face.material.color.set('#a3ddff')
  } else {
    for (const side of [-1, 1]) {
      b.cylinder('#babfc3', x + 1.855, 1.386 + side * .099, z + .177, .053, .024, 'metal', 0, Math.PI / 2)
      b.cylinder('#65737c', x + 1.855, 1.386 + side * .099, z + .192, .033, .013, 'lamp', 0, Math.PI / 2)
    }
  }
  sign(x ? (x > 0 ? '医护专用' : '专用电梯') : '客 梯   Elevator', x, 3.28, z + .086, 2.29, .383,
    x ? '#465861' : '#ffffff', x ? '' : '#194268')
}

export function liftLobby(b, floor, walk, levels) {
  for (const x of [-4.5, 0, 4.5]) {
    landing(b, x, floor, levels)
    b.box('#8d9596', x, .09, -5.06, 4.41, .083, 3.71, 'metal')
    if (!walk || x) {
      b.box('#dddcd8', x, 1.39, -6.84, 4.46, 2.71, .112, 'metal')
      for (const s of [-1, 1]) b.box(steel, x + s * 2.198, 1.37, -5.04, .109, 2.69, 3.71, 'metal')
      b.box('#636d70', x, 1.05, -6.71, 4.22, .071, .075, 'metal')
      if (!walk) {
        b.sign(x ? '专用' : '客梯', x, .178, -5.12, 3.16, 1.408, '#153869', '', 0, -Math.PI / 2)
        if (!x) for (const side of [-1, 1]) b.box(steel, side * 1.073, 1.3, z, .69, 2.49, .1, 'metal')
      }
    }
  }
  b.box('#c9ced4', 0, .1, -10.37, 12.94, .1, 6.85)
  b.box('#f1efe9', 0, 1.775, -7.11, 13.21, 3.56, .24)
  b.box('#e1dbd3', 0, 1.775, -9.99, 6, 3.56, 5.4, 'render')
}

// 左、右实体面板的格子与 DOM 选层共用楼层数，面板的 UV 也用于点按选层。
function keypad(b, side, levels) {
  const rows = Math.ceil(levels / 3)
  const yaw = -side * Math.PI / 2
  const labels = b.sign('', side * 1.304, .834 + rows * .063, -3.903, .378, rows * .126, '#fff', '', yaw)
  const map = labels.material.map
  const ctx = map.image.getContext('2d')
  map.image.width = 288
  map.image.height = rows * 96
  ctx.font = 'bold 46px Arial, sans-serif'
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  for (let i = 0; i < levels; i++) {
    const y = .897 + Math.floor(i / 3) * .126
    const depth = -3.903 + side * (i % 3 - 1) * .126
    b.cylinder('#bbc0c0', side * 1.334, y, depth, .047, .048, 'metal', Math.PI / 2)
    b.cylinder('#29313a', side * 1.31, y, depth, .042, .008, 'enamel', Math.PI / 2)
  }
  function draw(selected) {
    ctx.clearRect(0, 0, 288, rows * 96)
    for (let i = 0; i < levels; i++) {
      const x = (i % 3 + .5) * 96
      const y = (rows - Math.floor(i / 3) - .5) * 96
      const lit = selected === i + 1
      ctx.fillStyle = lit ? '#ffda87' : '#ffffff'
      ctx.fillText(i + 1, x, y + 2)
      if (lit) {
        ctx.beginPath()
        ctx.arc(x, y, 33, 0, Math.PI * 2)
        ctx.strokeStyle = '#ffd566'
        ctx.lineWidth = 4
        ctx.stroke()
      }
    }
    map.needsUpdate = true
  }
  const display = b.sign('1F', side * 1.35, 1.858, -3.9, .343, .194, '#ffce79', '#121d27', yaw)
  b.sign('客 梯', side * 1.353, 2.079, -3.9, .368, .084, '#dee5ee', '', yaw)
  b.sign('请先下后上', side * 1.352, .718, -3.9, .401, .061, '#e6edea', '', yaw)
  return { labels, draw, display, rows }
}

export function liftCabin(building) {
  const b = builder()
  const { box, sign } = b
  const depth = -5.068
  const levels = BUILDINGS[building].levels
  const panels = []
  box('#eeebe5', 0, .11, depth, 3.13, .061, 3.464, 'limestone')
  box('#575b5c', 0, 2.763, depth, 3.19, .169, 3.622, 'metal')
  box('#fff9ee', 0, 2.652, depth, 2.69, .057, 2.105, 'lamp')
  box('#878f91', 0, 1.367, -6.764, 3.106, 2.621, .1, 'metal')
  for (let i = -1; i <= 1; i++) box('#c2bfbb', i, 1.386, -6.68, .979, 2.34, .063, 'brushed')
  for (const s of [-1, 1]) {
    box('#696c69', s * 1.57, 1.39, depth, .16, 2.71, 3.42, 'metal')
    for (let j = 0; j < 4; j++) box(steel, s * 1.471, 1.407, -3.796 - j * .823, .072, 2.466, .81, 'brushed')
    box(shadow, s * 1.39, 1.46, -3.9, .061, 1.61, .481, 'metal')
    panels.push(keypad(b, s, levels))
    b.rod('#b7bfc0', [s * 1.266, .94, -4.32], [s * 1.266, .94, -6.48], .044)
    for (const v of [-4.36, -6.46]) b.rod(steel, [s * 1.28, .94, v], [s * 1.422, .94, v], .038)
    box('#fff6e9', s * 1.419, 1.385, -6.57, .043, 2.51, .08, 'lamp')
    box(steel, s * 1.458, 1.422, -3.373, .071, 2.75, .13, 'metal')
  }
  b.rod(steel, [-1.177, .94, -6.469], [1.177, .94, -6.469], .047)
  box('#20282d', 0, 1.841, -6.602, .942, .495, .081, 'paint')
  for (const y of [1.592, 2.091]) box(steel, 0, y, -6.605, .951, .019, .089, 'metal')
  for (const side of [-1, 1]) {
    box(steel, 1.28 * side, 2.61, depth, .035, .028, 3.21, 'metal')
    for (let j = 0; j < 9; j++) box('#1c2830', 1.423 * side, 2.655, depth + (j - 4) * .218, .136, .028, .044)
    b.rod('#758185', [.935 * side, .94, -6.47], [.935 * side, .94, -6.65], .026)
  }
  const display = sign('1F', 0, 1.843, -6.546, .76, .394, '#f0d1a1')
  sign(BUILDINGS[building].name + '   ·   客梯', 0, 1.43, -6.618, 1.59, .223, '#2c3d45')
  const cabin = b.finish()
  const doors = [-1, 1].map(side => {
    const door = builder()
    door.box('#b6b8b7', 0, 1.378, z - .066, 1.416, 2.51, .128, 'brushed')
    door.box('#454d4f', -side * .713, 1.375, z - .065, .018, 2.534, .15, 'metal')
    door.box('#848f8f', side * .691, 1.375, z - .066, .028, 2.522, .143, 'metal')
    door.box('#c5c8c4', 0, 1.12, z - .132, 1.395, .063, .016, 'metal')
    door.sign(side > 0 ? '请勿倚靠梯门' : '注意开关门', 0, 1.34, z - .136, .562, .064, '#323c46', '', Math.PI)
    door.box('#919792', 0, .197, z - .065, 1.41, .143, .14, 'metal')
    const panel = door.finish()
    cabin.add(panel)
    return panel
  })
  const faces = panels.map(p => p.labels)
  const indicators = [display, ...panels.map(p => p.display)]
  function floorAt(ray) {
    const hit = ray.intersectObjects(faces, false)[0]
    if (!hit) return null
    const n = Math.floor(hit.uv.y * panels[0].rows) * 3 + Math.floor(hit.uv.x * 3) + 1
    return n <= levels ? n : null
  }
  let lastLevel, lastTarget
  function sync(open, level, next = 0) {
    doors.forEach((p, i) => { p.position.x = (i ? 1 : -1) * (.714 + open * 1.416) })
    if (lastTarget !== next) {
      for (const panel of panels) panel.draw(next)
      lastTarget = next
    }
    if (lastLevel === level) return
    lastLevel = level
    for (const indicator of indicators) {
      const map = indicator.material.map
      const ctx = map.image.getContext('2d')
      ctx.clearRect(0, 0, map.image.width, map.image.height)
      ctx.fillText(level + 'F', map.image.width / 2, 57, map.image.width * .95)
      map.needsUpdate = true
    }
  }
  sync(0, 1)
  // 小屏上也允许直接点公共客梯的厅门，左右专用梯始终不可操作。
  function hitsDoor(ray) {
    return ray.intersectObjects(doors, true).length > 0
  }
  return { cabin, sync, floorAt, hitsDoor }
}
