import { builder } from './geometry'
import { buildGrounds } from './grounds'
import { emergencyTower } from './emergency'
import { desk } from './furnishings'
import { BUILDINGS, STOREY } from '../../../utils/hospitalLocation'

const concrete = '#edece7'
const mullion = '#415461'
const brick = '#95402d'
const trim = '#f9fcfc'

// 参照莆田学院附属医院新区门诊入口照片中的红褐色竖墙、白柱、通高玻璃和弧形雨棚。
// https://img.uborn.net/city/2023/10-12/13d1cc6f2d1da42aa75e.jpg
function entrance(b) {
  const { box, cylinder, rod, sign } = b
  const h = 6 * STOREY
  for (const side of [-1, 1]) {
    const x = side * 19.25
    box(brick, x, h / 2 + .7, 14.43, 4.8, h + 1.4, 1, 'render')
    box('#c56949', x, h / 2, 14.94, 3.7, h - 2, .14)
    box('#953d2c', x, h / 2 + .8, 15.05, 3.62, h - 4, .09)
    box(trim, x, h + 1.5, 12.65, 5.8, .48, 5.2)
    for (let i = 0; i < 13; i++) {
      box('#823926', x, 1.3 + i * 1.97, 15.101, 3.65, .034, .03)
    }
    box('#c56747', x + side * 1.86, h / 2, 15.13, .23, h + 1, .23)
    for (let i = 0; i < 6; i++) box('#7f3927', x + side * (1.25 - i * .5), h / 2, 15.099, .022, h - 4, .025)
    for (let n = 0; n < 3; n++) {
      cylinder(trim, side * (2.5 + n * 5), h / 2, 15.65, .395, h)
    }
  }
  box(trim, 0, h + .18, 14.2, 34, .62, 7.4)
  box('#d2d9d8', 0, h - .19, 14.4, 33, .12, 6.6)
  for (let i = -8; i <= 8; i++) box(mullion, i * 2, h / 2 + STOREY / 2, 14.12, .108, h - STOREY, .23, 'metal')
  for (let i = 2; i < 12; i++) box(mullion, 0, i * STOREY / 2, 14.14, 33, .11, .19, 'metal')
  // 网格钢梁沿入口外伸，边缘随弧线收拢。
  const arc = x => 20.8 - 5.3 * (x / 17) ** 2
  for (let i = -17; i < 17; i++) {
    const z = arc(i + .5)
    box('#93d3e5', i + .5, 8.28, (z + 14) / 2, 1, .1, z - 14, 'glass')
    box(trim, i, 8.18, (z + 14) / 2, .13, .23, z - 14, 'metal')
    rod(trim, [i, 8.2, arc(i)], [i + 1, 8.2, arc(i + 1)], .21)
    for (const dz of [1.5, 3, 4.5, 6]) {
      if (14 + dz < z) box(trim, i + .5, 8.15, 14 + dz, 1.02, .14, .12, 'metal')
    }
  }
  for (const x of [-10, -5, 5, 10]) {
    const z = 19.15
    cylinder(trim, x, 4.1, z, .32, 8.2)
    cylinder('#99a7ab', x, .38, z, .43, .77, 'metal')
    cylinder('#fff8d1', x, 7.91, z, .54, .1, 'lamp')
  }
  entranceFrame(b, false)
  box('#ecf0ef', 0, h + 1.29, 16.55, 18.2, 3.2, .42)
  box('#b72c2d', -6.84, h + 1.38, 16.89, 2.25, .81, .34)
  box('#b72c2d', -6.84, h + 1.38, 16.89, .81, 2.25, .34)
  sign('门 诊 大 楼', 1.5, h + 1.37, 16.84, 14.5, 3.24, '#c1302c')
  for (let x = -8; x <= 8; x += 2) box('#718088', x, h + .93, 16.32, .08, 1.6, .08, 'metal')
}

export function entranceFrame(b, emergency) {
  const { box, sign } = b
  for (const side of [-1, 1]) {
    for (let j = 0; j < 7; j++) {
      const u = (3.18 + j * 2.08) * side
      box('#bed7dc', u, 1.76, 14.02, 2.04, 3.42, .076, 'glass')
      box(mullion, u - side * 1.023, 1.75, 14.12, .108, 3.58, .23, 'metal')
      box('#d0dde3', u, 1.12, 14.109, 2.06, .079, .032)
      box('#dbe0df', u, .19, 14.14, 2.09, .32, .22, 'metal')
    }
    b.spot(side * 6, .082, 18.6, 12, 8, true)
    box('#344459', side * 2.13, 1.86, 14.22, .18, 3.72, .38, 'metal')
    box('#f2ede1', side * 8.5, 3.79, 14.09, 13.04, .72, .28, 'render')
    box('#909797', side * 8.5, 3.42, 14.2, 13.1, .077, .15, 'metal')
  }
  box('#242e34', 0, 3.19, 14.17, 8.2, .29, .36, 'metal')
  const signZ = emergency ? 14.76 : 16.22
  box(emergency ? '#a12d2f' : '#1d3e63', 0, 3.73, signZ, 8.42, .856, .23)
  for (const dx of [-3.6, 3.6]) box('#536064', dx, 3.95, (14 + signZ) / 2, .083, .136, signZ - 14, 'metal')
  sign(emergency ? '急 诊 入 口    EMERGENCY' : '门 诊 入 口    OUTPATIENT', 0, 3.732, signZ + .124, 8.02, .613, '#ffffff')
  box('#414842', 0, 3.16, 14.39, .32, .19, .22, 'metal')
  box('#fff5d8', 0, 3.3, 14.43, 7.3, .04, .06, 'lamp')
  box('#d1d5d2', 0, .039, 16.5, 27, .052, 5.1, 'paving')
  box('#303a3f', 0, .082, 14.96, 4.37, .036, 1.61)
  for (let i = -7; i <= 7; i++) box('#677378', 0, .108, 14.92 + i * .101, 4.29, .012, .022, 'metal')
}

// 自动门与建筑分开，开合位置由同一运动状态控制。
export function glassDoors() {
  return [-1, 1].map(side => {
    const b = builder()
    b.box('#9dbdc7', 0, 1.56, 0, 2, 2.99, .058, 'glass')
    for (const dx of [-.997, .997]) b.box('#405462', dx, 1.58, 0, .066, 3.04, .102, 'metal')
    for (const y of [.145, 2.99]) b.box('#526570', 0, y, 0, 2.03, .15, .12, 'metal')
    b.box('#bcdbd9', 0, 1.04, 0, 1.95, .118, .092)
    b.sign('自动门    请慢行', 0, 1.46, .066, 1.23, .23, '#ffffff', '#27495f')
    const panel = b.finish()
    panel.position.set(side * 1.018, 0, 14.2)
    return panel
  })
}

function roof(b, h) {
  const { box, cylinder } = b
  for (const side of [-1, 1]) {
    box(concrete, 0, h + .42, side * 13.95, 78, .88, .21)
    box(concrete, side * 38.9, h + .42, 0, .24, .88, 27.9)
    // 屋面护栏与立柱。
    for (let i = -38; i <= 38; i += 2) box(mullion, i, h + 1.29, side * 13.77, .065, 1.05, .065, 'metal')
    for (const y of [.94, 1.35, 1.79]) box(mullion, 0, h + y, side * 13.77, 76.3, .068, .068, 'metal')
    // 退台顶层和设备机组。
    box(concrete, side * 19, h + STOREY / 2, -3, 36, STOREY, 13)
    box('#5687a1', side * 19, h + 2.2, 3.55, 34, 2.24, .15, 'metal')
    for (let i = 2; i <= 36; i += 2) box(trim, side * i, h + 2.2, 3.71, .17, 2.4, .23)
    box(trim, side * 19, h + STOREY, -3, 36.7, .3, 13.7)
    for (let j = 0; j < 12; j++) box('#7497a6', side * (2.5 + j * 3), h + 2, -9.55, 2.66, 2.37, .2, 'metal')
    for (let j = 0; j < 4; j++) box('#7497a6', side * 37.08, h + 2, -7.66 + j * 3, .2, 2.37, 2.66, 'metal')
    for (const x of [24, 29, 34]) {
      box('#c2ccd1', side * x, h + .95, 7, 4, 1.9, 3, 'metal')
      for (let j = 0; j < 6; j++) box('#485966', side * x, h + .27 + j * .27, 8.52, 3.6, .15, .05)
      cylinder('#566774', side * x, h + 1.95, 7, 1.12, .13)
      cylinder('#8f9eab', side * x, h + 2.05, 7, .29, .16)
      for (let m = 0; m < 7; m++) box('#718392', side * x, h + 2.03, 7, 2.15, .029, .09, 'metal', Math.PI * m / 7)
    }
    box('#e5e1db', side * 30, h + STOREY + .86, -5, 7, 1.8, 6)
    for (let x = 6; x <= 24; x += 3) box('#456480', side * x, h + STOREY + .5, -3, 2.9, .15, 4, 'metal', 0, -.21)
  }
}

function outpatient() {
  const b = builder()
  const { box, random } = b
  const h = 6 * STOREY
  box('#e8e0d6', 0, h / 2 + STOREY / 2, 0, 76.9, h - STOREY, 21.6)
  for (let i = 0; i < 6; i++) {
    const y = i * STOREY
    const lobby = i === 0
    box(concrete, 0, y + (lobby ? -.2 : .08), 0, 78.45, .46, 28.32, 'render')
    for (const side of [-1, 1]) {
      const z = 13.94 * side
      // 透明玻璃后布置独立的窗洞、帘、工作台和灯带，旋转时保留视差。
      for (let j = -19; j < 20; j++) {
        const x = j * 2
        const center = Math.abs(x) < 16 && side === 1
        if (lobby && center) continue
        const bright = (Math.abs(Math.floor((j + 19) / 2) * 47 + i * 79 + side * 3) % 13) < (lobby ? 11 : 6)
        const wall = random() < .14 ? '#c6cdc5' : random() < .5 ? '#3c566a' : '#617584'
        if (!lobby) box(wall, x, y + 2, 11 * side, 2, 3.98, .19, bright ? 'window' : 'paint')
        if (bright) box('#e5d4be', x, y + 3.92, side * 12.38, 1.99, .11, 2.6, 'window')
        const pane = center ? (random() < .37 ? '#284254' : '#345568') : random() < .54 ? '#506778' : '#415e72'
        box(pane, x, y + 2.16, z, 1.96, 3.91, .08, lobby ? 'glass' : bright && random() < .42 ? 'windowPane' : 'facade')
        box(mullion, x, y + 2.99, z + .082 * side, 2, .044, .094, 'metal')
        box(mullion, x, y + 2.16, z + .081 * side, .043, 3.81, .089, 'metal')
        box(mullion, x - .97, y + 2, z + .055 * side, .1, 4, .17, 'metal')
        if (random() < .62) box('#fff0ce', x, y + 3.57, side * 12.82, 1.59, .095, .29, 'lamp')
        if (!lobby && random() < .52) box('#d5d3c8', x, y + .98, side * 12.67, 1.75, 1.1, .81)
        if (!lobby && random() < .24) box('#c4dbdc', x, y + 3.21, side * 13.6, 1.9, 1.5, .07)
      }
      for (const wing of [-1, 1]) {
        box(concrete, wing * 28, y + .45, z + .16 * side, 22.1, lobby ? .6 : 1.16, .42)
        box(mullion, wing * 28, y + 3.21, z + .1 * side, 22.1, .105, .16, 'metal')
        for (let j = 0; j <= 4; j++) {
          const x = wing * (22 + j * 4)
          box(trim, x, y + 2.1, side * 14.47, .44, STOREY, .92)
          box(trim, x + wing * .5, y + 2.1, side * 14.28, .11, STOREY, .55)
        }
        box(trim, wing * 30.3, y + .06, side * 14.6, 17.5, .23, 1.09)
      }
      if (side === -1) box(concrete, 0, y + .62, -14.1, 35, 1.39, .44)
      const x = side * 38.85
      box(concrete, x, y + 2, 0, .5, STOREY, 28)
      for (let j = 0; j < 10; j++) {
        box('#4c708d', x + side * .32, y + 2.28, -11.25 + 2.5 * j, .19, 2.25, 2.33, 'metal')
      }
      box(trim, x, y + .91, 0, 1.24, .27, 26)
      for (let j = 0; j < 10; j++) {
        box(mullion, x + side * .45, y + 2.28, -11.25 + 2.5 * j, .07, 2.32, .09)
      }
      box(brick, x + .37 * side, y + 2.1, -6, .7, STOREY, 4.6)
    }

  }
  box(concrete, 0, h, 0, 79, .7, 29)
  roof(b, h)
  entrance(b)
  return b.finish()
}

function skyBridge() {
  const b = builder()
  for (const z of [-3, 2]) {
    b.box('#486575', 47, 9.11, z, 16.8, 7.78, .25, 'facade')
    for (let i = 0; i < 15; i++) b.box('#d4d8d8', 39.2 + i * 1.1, 8.87, z, .067, 7.42, .38, 'metal')
  }
  for (const y of [4.73, 8.72, 12.97]) b.box('#e0e3df', 47, y, -.5, 16.8, 1.01, 5.78, 'render')
  for (const x of [40.7, 53.3]) b.box('#ced1c9', x, 2.2, -.5, .77, 4.4, 4.94, 'render')
  return b.finish()
}

function distantLobby(emergency) {
  const b = builder()
  b.box('#e7ded3', 0, 1.91, -3.27, 78, 3.83, .24, 'limestone')
  for (const x of [-4.5, 0, 4.5]) b.box('#9d9f9d', x, 1.362, -2.9, 2.93, 2.69, .29, 'metal')
  for (const side of [-1, 1]) {
    desk(b, side, emergency, true)
    for (let x = 7; x <= 37; x += 7.5) {
      b.cylinder('#e2e3de', x * side, 1.92, 8.4, .41, 3.84)
      b.box('#194458', x * side, .59, 4.97, 4.63, .78, .6)
    }
  }
  for (let i = -35; i <= 35; i += 5) {
    for (const z of [2, 9, 12]) b.box('#ffedd4', i, 3.678, z, 2.31, .17, .439, 'lamp')
  }
  return b.finish()
}

export function buildExterior() {
  const campus = buildGrounds()
  const shells = { outpatient: outpatient(), emergency: emergencyTower(entranceFrame) }
  const doors = {}
  const lobbies = {}
  for (const [name, shell] of Object.entries(shells)) {
    shell.position.x = BUILDINGS[name].x
    doors[name] = glassDoors()
    lobbies[name] = distantLobby(name === 'emergency')
    shell.add(...doors[name], lobbies[name])
    campus.add(shell)
  }
  campus.add(skyBridge())
  return { campus, shells, doors, lobbies }
}
