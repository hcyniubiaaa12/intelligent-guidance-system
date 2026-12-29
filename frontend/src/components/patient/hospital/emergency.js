import { builder } from './geometry'
import { BUILDINGS, STOREY } from '../../../utils/hospitalLocation'

// 参照急重症救治中心航拍和入口实景重建的体量、窗带、竖向遮阳和雨棚。
// https://www.fjdaily.com/app/content/2026-06/05/content_4158686.html
const white = '#f3f3ee'
const mullion = '#4a555b'
const red = '#b6372a'

function facade(b, level) {
  const { box, random } = b
  const y = level * STOREY
  const podium = level < 4
  const w = podium ? 43.5 : 37.5
  const depth = podium ? 43 : 28
  const front = podium ? 14 : 12.4
  const center = front - depth / 2
  const first = level === 0
  if (!first) box('#283b46', 0, y + 2, center, 2 * w - .56, 4.12, depth - .7)
  else {
    box(white, 0, y + 2, front - depth + 6.5, w * 2, STOREY, 13, 'render')
    for (const s of [-1, 1]) box(white, s * 41.22, 2, center, 4.5, STOREY, depth - .38, 'render')
  }
  // 外挑的白色水平檐带和深色反射玻璃。裙楼窗带间保留橙红色竖向遮阳片。
  if (first) {
    // 首层檐口只围合外墙，避免盖住大厅内的吊顶和指示牌。
    for (const s of [-1, 1]) {
      box(white, s * 25.6, 3.79, front, 36.1, .86, .83, 'render')
      box('#8b999e', s * 25.6, 3.312, front, 36.2, .084, .86, 'metal')
      box(white, s * w, 3.79, center, .82, .86, depth + .83, 'render')
    }
  } else {
    box(white, 0, y + 3.79, center, w * 2 + .8, .86, depth + .87, 'render')
    box('#8b999e', 0, y + 3.312, center, w * 2 + .85, .084, depth + .89, 'metal')
  }
  if (!first) box('#dedfdb', 0, y + .22, center, w * 2 + .16, .48, depth + .24, 'render')
  for (const s of [-1, 1]) {
    const z = center + s * depth / 2
    const count = Math.floor(w * 2 / 1.5)
    for (let i = 0; i < count; i++) {
      const x = -w + .75 + i * 1.5
      if (s === 1 && first && Math.abs(x) < 15.1) continue
      const light = random() < .14
      const c = light ? '#667479' : random() < .6 ? '#314854' : '#3f525d'
      box(c, x, y + 1.84, z, 1.5, 2.97, .09, first && s === 1 ? 'glass' : light ? 'windowPane' : 'facade')
      box(mullion, x + .742, y + 1.85, z + .075 * s, .053, 2.94, .137, 'metal')
      if (i % 4 === 0 && podium && !first) {
        box('#c44e32', x, y + 1.86, z + .11 * s, .137, 2.98, .59, 'render')
        box('#a6422e', x + .24, y + 1.88, z + .11 * s, .108, 2.91, .54)
      } else if (i % 5 === 0 && !first) {
        box(white, x, y + 1.82, z + .115 * s, .176, 2.93, .24)
      }
      if (i % 2 === 0 && !first) box('#737e82', x, y + 1.59, z + .07 * s, .04, 2.3, .1, 'metal')
    }
    for (const high of [1.22, 2.79]) {
      if (first && s === 1) {
        for (const side of [-1, 1]) box(mullion, side * 29.25, y + high, z + .13, 28.4, .052, .077, 'metal')
      } else box(mullion, 0, y + high, z + .09 * s, 2 * w, .057, .11, 'metal')
    }
    const sideX = s * w
    box('#324b58', sideX, y + 1.91, center, .16, 2.99, depth, 'facade')
    for (let i = 0; i < depth; i += 1.41) {
      box(mullion, sideX + s * .12, y + 1.84, front - i, .144, 2.98, .055, 'metal')
    }
    box(mullion, sideX + s * .122, y + 2.69, center, .143, .06, depth, 'metal')
    for (const f of [-1, 1]) {
      box(white, sideX - s * .93, y + 2.09, center + f * (depth / 2 - .42), 2.81, STOREY, 1.91, 'render')
      box('#acb3b5', sideX - s * .98, y + 2.09, center + f * (depth / 2 + .546), .025, STOREY, .026)
    }
    if (!podium) {
      box('#eff0eb', sideX + s * .25, y + 2.09, center - 3.9, .8, STOREY, 3.54, 'render')
      for (const u of [26.8, 30.6, 34.4]) {
        box(white, u * s, y + 1.8, z + .24 * s, .61, 3.1, .48)
      }
    }
  }
}

export function emergencyTower(entranceFrame) {
  const b = builder()
  const { box, sign, cylinder } = b
  const height = STOREY * BUILDINGS.emergency.levels
  for (let i = 0; i < BUILDINGS.emergency.levels; i++) facade(b, i)
  // 退台设备层、通风井和顶部金属包边。
  box('#b0b6b7', 0, height, -1.6, 75, .33, 28, 'render')
  for (const side of [-1, 1]) {
    box(white, 0, height + 1.58, -1.6 + side * 13.94, 76, 3.31, .82, 'render')
    box(white, side * 37.54, height + 1.58, -1.6, .78, 3.31, 28, 'render')
    for (let i = -18; i <= 18; i++) box('#c0c6c8', i * 2, height + 1.58, -1.6 + side * 14.37, .032, 3.28, .015)
    for (let i = 0; i < 5; i++) {
      const x = side * (7.6 + i * 5.05)
      box('#c5cacb', x, height + 1.49, -4.55, 4, 2.73, 7.25, 'metal')
      for (const z of [-6.3, -2.8]) {
        cylinder(mullion, x, height + 2.88, z, 1.48, .16, 'metal')
        for (let j = 0; j < 7; j++) box('#919ba3', x, height + 2.99, z, 2.95, .095, .075, 'metal', j * .448)
      }
      for (let j = 0; j < 8; j++) box('#626f74', x, height + .37 + j * .3, -.87, 3.82, .145, .12)
    }
    box('#f1f0ec', side * 24, 17.74, -23.2, 12.7, 2.13, 8.19)
  }
  box('#dedfdd', 0, height + 2.06, -1.6, 9.35, 4.12, 15.78)
  sign('省 级 区 域 医 疗 中 心', 0, height + 1.61, 12.81, 41, 3.25, '#a31a1b')
  sign('急重症救治中心', 38.02, height + 1.61, -1.6, 23.08, 3, '#a31a1b', '', Math.PI / 2)
  box(white, 0, 17.11, 14.48, 87.56, 1.23, .58, 'render')
  box(white, 0, 17.82, 14.43, 34.55, 2.76, .74, 'render')
  sign('急 重 症 救 治 中 心', 0, 17.76, 14.835, 28, 2.48, '#a61f1e')
  // 白色雨棚带红色压边，落客区下方为连续人行净空。
  box('#f6f6f0', 0, 4.62, 17.37, 34, .73, 7.71, 'render')
  box(red, 0, 4.34, 17.38, 34.06, .15, 7.8)
  box('#7b8588', 0, 4.22, 17.38, 33.95, .12, 7.69, 'metal')
  for (let i = -16; i < 17; i++) {
    box('#ced0cb', i, 4.13, 17.41, .973, .12, 7.64, 'metal')
    if (i % 2 === 0) box('#fff6df', i, 4.04, 18, .22, .07, 4.5, 'lamp')
  }
  for (const x of [-10, -5, 5, 10]) {
    cylinder('#c7cdd0', x, 2.07, 19.15, .36, 4.14, 'metal')
    cylinder('#828a8c', x, .32, 19.15, .42, .64, 'metal')
  }
  entranceFrame(b, true)
  return b.finish()
}
