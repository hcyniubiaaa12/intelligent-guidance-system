import { builder } from './geometry'
import { desk, furnishRoom, plant, seat } from './furnishings'
import { liftLobby } from './elevator'
import { BUILDINGS, ROOM_X } from '../../../utils/hospitalLocation'
import { pillars, waitingSeat } from '../../../utils/campusLayout'

const wall = '#faf8f4'
const trim = '#a5abae'
const navy = '#17395e'

function room(b, x, row, active, color, floor, walk) {
  const { box, sign } = b
  const z = -3.14
  const accent = active ? '#124f86' : row ? color : '#647677'
  const u = Math.sign(x)
  const zone = row?.zone || 'ABCD'[Math.floor(ROOM_X.indexOf(x) / 3)]
  const title = row?.name || '接待室'
  // 门洞中心和行走碰撞边界、终点使用同一坐标。
  for (const s of [-1, 1]) {
    const dx = x + s * 1.769
    box(wall, dx, 1.9, z, 1.47, 3.79, .21, 'limestone')
    b.spot(dx, .113, z + .12, 3.15, .97)
    box('#93775f', x + s * 1.042, 1.267, z, .129, 2.48, .29, 'timber')
    box('#899698', dx, .192, z + .124, 1.44, .176, .08, 'metal')
    box('#899698', dx, .936, z + .166, 1.39, .11, .099, 'metal')
    box('#e8e5df', dx, .98, z + .195, 1.42, .075, .107)
    box('#7a644d', x + s * 1.149, 1.26, z - .545, .095, 2.37, 1.092, 'timber')
    box('#989796', x + s * 1.081, 1.912, z - .622, .065, .535, .26, 'metal')
    box('#bdd8dc', x + s * 1.039, 1.91, z - .622, .022, .49, .197, 'glass')
    b.rod('#c3c4bf', [x + s * 1.055, 1.069, z - .963], [x + s * .976, 1.069, z - .666], .022)
  }
  box(wall, x, 3.139, z, 2.099, 1.393, .2)
  box('#a6896b', x, 2.457, z, 2.18, .125, .28, 'timber')
  box(accent, x, 2.876, z + .16, 3.67, .663, .104)
  box('#f3f3ec', x, 3.232, z + .19, 3.7, .037, .23, 'metal')
  box(active ? '#f7cc76' : '#a5bdc1', x, 2.526, z + .184, 3.67, .034, .096, 'lamp')
  sign(title, x, 2.876, z + .221, 3.49, .488, '#ffffff')
  box('#e8e7e0', x, .102, -8.6, 4.83, .044, 10.36, 'limestone')
  furnishRoom(b, x, row)
  const panelX = x - u * 1.76
  box('#253743', panelX, 1.765, -2.946, .965, .616, .127, 'enamel')
  sign(floor + 'F   ' + zone + '区', panelX, 1.865, -2.874, .875, .209, '#f2f7ff', navy)
  sign(title, panelX, 1.63, -2.873, .841, .151, '#bdf3e4')
  box('#f4f1ef', x + u * 1.738, 1.79, -2.977, .782, .937, .088, 'metal')
  b.instance('sign', '#ffffff', x + u * 1.738, 1.79, -2.923, .736, .914, 1, 'poster')
  if (walk && row) {
    const blade = x - u * 2.316
    box(accent, blade, 2.728, -2.399, .105, .4, 1.278)
    for (const s of [-1, 1]) sign(title, blade + s * .057, 2.73, -2.399, 1.245, .279, '#ffffff', '', s * Math.PI / 2)
  }
  b.spot(x, .119, 5, 5.21, 1.51)
  box(trim, x, .335, 5, 3.54, .064, .2, 'metal')
  for (const dx of [-1.273, 1.273]) {
    box(trim, x + dx, .224, 5, .12, .29, .12, 'metal')
    box(trim, x + dx, .13, 5, .12, .077, .706, 'metal')
  }
  for (let i = 0; i < 5; i++) seat(b, x - 1.386 + .693 * i, 5, i < 4 ? '#527e91' : '#bf9554')
  b.spot(x, .139, -7, 4.81, 9, true)
  if (active && !walk) {
    box('#107cea', x, .185, z + .722, 3.69, .05, 1.217, 'tint')
    for (const s of [-1, 1]) box('#23bdff', x + s * 1.064, 1.3, z + .204, .084, 2.52, .095, 'lamp')
  }
}

function people(b, building, floor) {
  const [x, z] = waitingSeat(building, floor)
  b.spot(x, .117, z - .13, 1.05, 1.31)
  b.instance('sphere', '#ffffff', x, .102, z, 1, 1.038, 1, 'visitor', Math.PI)
  const side = building === 'emergency' ? 1 : -1
  b.spot(4.1 * side, .115, 4.71, 1.4, 1.09)
  b.instance('sphere', '#fafafa', 4.1 * side, .1, 4.82, 1, 1, 1, 'nurse', -.19 * side)
  if (floor === 1) {
    b.spot(-4.53 * side, .116, 4.79, 1.25, 1.15)
    b.instance('sphere', '#fafafa', -4.53 * side, .1, 4.77, 1, 1, 1, 'physician', .49 * side)
  }
}

function lobby(b, building, floor, walk) {
  const { box, sign } = b
  const emergency = building === 'emergency'
  const first = floor === 1
  const color = emergency ? '#8c4141' : '#28577f'
  box('#acb9c4', 0, -.41, 0, 78.29, .84, 28.12)
  box('#f0f0eb', 0, .038, 0, 77.99, .123, 28, 'limestone')
  for (let i = -38.4; i <= 38.4; i += 1.2) box('#b6b8b5', i, .1, 0, .008, .001, 28)
  for (let j = -13.2; j < 14; j += 1.2) box('#b6b8b5', 0, .1, j, 78, .001, .008)
  for (const s of [-1, 1]) {
    box('#808e91', 0, .101, .6 + 2.217 * s, 77.78, .002, .113)
    box('#b9b8ae', 0, .101, .6 + 2.34 * s, 77.78, .002, .059)
    box('#878f8b', s * 2.042, .103, 8.459, .141, .003, 11.13)
    box(wall, s * 38.91, 1.937, 0, .257, 3.838, 28, 'render')
    box(wall, s * 37.617, 1.87, -3.16, 2.26, 3.77, .24)
    box(wall, s * 22.9, .498, 13.781, 31.94, .828, .214, 'render')
    for (let i = 0; i < 7; i++) box(wall, s * (6.5 + i * 5), 1.89, -8.586, .155, 3.79, 10.661)
    for (const x of pillars) {
      b.cylinder('#f1eeea', s * x, 1.935, 8.4, .391, 3.77)
      b.cylinder('#a9b0ae', s * x, .282, 8.4, .407, .369, 'metal')
      b.spot(s * x, .111, 8.4, 2.31, 2.31)
    }
    plant(b, s * 6.6, 3.92)
    for (let i = 0; i < 5; i++) {
      const x = s * (11.3 + i * 1.409)
      box('#dadede', x, 1.076, 11.35, 1.058, 1.986, .72, 'enamel')
      box('#15446a', x, .65, 10.963, 1, 1.083, .089)
      box('#284558', x, 1.499, 10.938, .916, .738, .11)
      box('#b5d4df', x, 1.502, 10.876, .815, .624, .033, 'lamp')
      b.instance('sign', '#ffffff', x, 1.501, 10.851, .79, .596, 1, 'kiosk', Math.PI)
      box('#242e35', x, .635, 10.746, .49, .049, .034)
      box('#182a36', x + .296, .865, 10.809, .201, .138, .055, 'enamel')
      box('#66d4a7', x + .296, .873, 10.774, .152, .024, .014, 'lamp')
      box('#233746', x, .156, 11.351, 1.093, .129, .839, 'metal')
      box('#23637d', x, .562, 10.846, .706, .103, .175, 'metal')
      box('#e4e5de', x, 1.01, 10.79, 1.064, .103, .441, 'metal')
      box('#63859e', x, .643, 11.718, 1.021, .974, .035)
    }
    box(navy, s * 14.115, 2.58, 11.13, 5.73, .451, .138)
    sign('自助服务     Self service', s * 14.115, 2.579, 11.058, 5.63, .374, '#ffffff', '', Math.PI)
    for (const dx of [-2.52, 2.52]) b.cylinder(trim, s * 14.115 + dx, 3.31, 11.13, .018, 1, 'metal')
    desk(b, s, emergency, first)
  }
  if (!first || !walk) {
    for (let x = -38; x <= 38; x += 2) {
      if (first && Math.abs(x) < 3) continue
      box('#83a9b9', x, 1.901, 13.819, 1.98, 3.54, .084, 'glass')
      box('#455b67', x - .981, 1.956, 13.798, .076, 3.769, .154, 'metal')
    }
  }
  if (!walk) {
    if (first) {
      box(color, 0, 3.18, 13.788, 10.917, .591, .24)
      sign(emergency ? '急 诊 入 口' : '门 诊 入 口', 0, 3.18, 13.92, 5.1, .58, '#ffffff')
    } else sign(floor + 'F', 0, .127, 10.43, 4, 3, color, '', 0, -Math.PI / 2)
  }
  box(wall, 0, 1.935, -13.991, 78, 3.84, .268)
  for (let i = -37; i < 38; i += 2) box('#8eb0bc', i, 2.19, -13.829, 1.85, 1.78, .078, 'facade')
  liftLobby(b, floor, walk, BUILDINGS[building].levels)
  return color
}

// 楼内和室外均使用路线计算中的折点，院区视角下加宽路带，便于小屏识别。
export function drawLine(b, line, first, scale = 1) {
  const { box, cylinder } = b
  const blue = '#0061ff'
  line.points.forEach(([x, z], i) => {
    const [a, c] = line.points[i - 1] || [x, z]
    const distance = Math.abs(a - x) + Math.abs(c - z)
    if (distance > 0) {
      const w = .52 * scale
      if (scale > 1) box('#eefcff', (a + x) / 2, .158, (z + c) / 2, Math.abs(a - x) || w + .47, .055, Math.abs(c - z) || w + .47, 'lamp')
      box(blue, (a + x) / 2, .21, (z + c) / 2, Math.abs(a - x) || w, .08, Math.abs(c - z) || w, 'lamp')
      for (let n = 1.2 * scale; n < distance - .42; n += 2.4 * scale) {
        const dx = (x - a) / distance
        const dz = (z - c) / distance
        for (const s of [-1, 1]) {
          box('#e8fcff', a + dx * n + dz * s * .09 * scale, .26, c + dz * n - dx * s * .09 * scale, .24 * scale, .02, .08 * scale,
            'lamp', Math.atan2(-dz, dx) - s * .74)
        }
      }
    }
    const end = !i || i === line.points.length - 1
    const origin = !i && first
    cylinder(origin ? '#008977' : blue, x, .215, z, (end ? .63 : .26) * scale, .09, 'lamp')
    if (end) cylinder('#ffffff', x, .27, z, .33 * scale, .03, 'lamp')
  })
}

export function buildInterior(building, floor, rows, selected, route, walk = false) {
  const b = builder()
  const color = lobby(b, building, floor, walk)
  const directory = rows.filter(row => row.building === building && row.floor === floor)
  if (walk && directory.length) people(b, building, floor)
  ROOM_X.forEach((x, slot) => {
    const active = selected.building === building && selected.floor === floor && selected.slot === slot
    const row = active ? selected : directory.find(d => d.slot === slot)
    room(b, x, row, active, color, floor, walk)
  })
  if (!walk) {
    const line = route?.lines.find(l => l.floor === floor && l.building === building)
    if (line) drawLine(b, line, line === route.lines[0] || route.lines[0].building === null)
    b.sign(BUILDINGS[building].name + '   ' + floor + 'F', -30, .129, 10.68, 11, 2.22, color, '', 0, -Math.PI / 2)
  }
  return b.finish()
}
