import { builder } from './geometry'
import { vehicle } from './vehicles'
import { BUILDINGS, GATE } from '../../../utils/hospitalLocation'
import { GATE_Z, islands, posts, vehicles } from '../../../utils/campusLayout'

function tree(b, x, z, h, distant = false) {
  const { random, rod, instance } = b
  const tone = ['#dfead4', '#e9f9dc', '#d1dfb7', '#cbe3b7', '#e5fcde', '#daf1aa']
  if (distant) {
    const a = random() * Math.PI
    for (let i = 0; i < 3; i++) {
      instance('sprig', tone[i], x, h * .48, z, h * 1.05, h, 1, 'tree', a + i * Math.PI / 3)
    }
    return
  }
  const trunk = '#bcbbb0'
  const fork = [x, h * .38, z]
  rod(trunk, [x, 0, z], fork, h * .024, 'bark')
  for (let i = 0; i < 3; i++) {
    const a = i * 2.094
    rod('#948368', [x + .82 * Math.cos(a), .19, z + .82 * Math.sin(a)], [x, 1.8, z], .037)
  }
  b.spot(x, .285, z, 3.6, 2.4)
  const tint = Math.floor(random() * 4)
  for (let i = 0; i < 11; i++) {
    const angle = 2.4 * i + random() * .34
    const reach = (.09 + .15 * random()) * h
    const u = x + Math.cos(angle) * reach
    const v = z + Math.sin(angle) * reach
    const y = h * (.6 + .29 * random())
    const mid = [x * .42 + u * .58, y * .75, z * .42 + v * .58]
    rod(trunk, fork, mid, h * .012, 'bark')
    for (let j = 0; j < 11; j++) {
      const radius = (.275 + random() * .197) * h
      const tip = [u + (random() - .5) * h * .22, y + (random() - .45) * h * .23, v + (random() - .5) * h * .27]
      if (j < 3) rod(trunk, mid, tip, h * .0045, 'bark')
      const color = tone[(tint + Math.floor(random() * 3)) % tone.length]
      instance('sprig', color, ...tip, radius, radius * .99, 1, 'branch', random() * Math.PI * 2, (random() - .5) * 1.88, (random() - .5) * 2.44)
    }
  }
}

function garden(b, x, z, w, d) {
  const { box, random, cylinder } = b
  box('#e4e4df', x, .132, z, w, .28, d, 'stone')
  box('#ebeddb', x, .214, z, w - .33, .13, d - .33, 'grass')
  for (let i = 0; i < w - 3; i += 7.2) {
    tree(b, x - w / 2 + i + 2.3, z, 5.8 + random() * 3.9)
  }
  for (let i = 0; i < w * 6; i++) {
    const dx = (random() - .5) * (w - .83)
    const side = i % 2 ? 1 : -1
    const height = .68 + random() * .64
    b.instance('sprig', i % 3 ? '#f3f9b4' : '#cad799', x + dx, .52, z + (d * .5 - .52) * side,
      1.76, height * 1.49, 1, 'branch', random() * 3.1, random() * .58, random() - .5)
  }
  const pole = x + w / 2 - .68
  cylinder('#414d56', pole, 2.55, z, .074, 5.1, 'metal')
  cylinder('#323d45', pole, .55, z, .123, 1.1, 'metal')
  const side = z > 30 ? -1 : 1
  box('#3b4955', pole, 5.14, z + side * .65, .33, .096, 1.77, 'metal')
  box('#fff4da', pole, 5.08, z + side * 1, .26, .03, .96, 'lamp')
  b.spot(pole, .08, z + side * 3.4, 8, 9, true)
}

function campusGate(b) {
  const { box, sign } = b
  const [x] = GATE
  const z = GATE_Z
  const steel = '#475358'
  // 院门的横向金属百叶、岗亭和双面标识。
  for (const s of [-1, 1]) {
    const u = x + s * 6.72
    box('#eeeae2', u, 2.86, z, 1.69, 5.72, 3.84, 'render')
    box('#ffffff', u, .4, z, 1.77, .8, 3.93, 'stone')
    for (let i = 0; i < 8; i++) box(steel, u - s * .88, 2.8, z - 1.46 + .42 * i, .08, 3.71, .045, 'metal')
    for (const dz of [-1.94, 1.94]) {
      box('#2e414b', u, 2.9, z + dz, .98, 3.43, .046, 'metal')
      for (let i = 0; i < 3; i++) box('#ffffff', u, 1.3 + i * 1.54, z + dz * 1.012, .86, .045, .046, 'lamp')
    }
    box('#d7d7ce', x + s * 47, .39, z, 78, .78, .56, 'render')
    for (let i = 0; i < 264; i++) {
      const px = x + s * (7.69 + i * .3)
      box(steel, px, 1.55, z, .06, 1.74, .09, 'metal')
      if (i % 16 === 0) box('#cbccc7', px, 1.3, z, .44, 2.6, .64, 'render')
    }
    for (const y of [.94, 2.2]) box(steel, x + s * 47, y, z, 78, .083, .14, 'metal')
    const wall = x + 11 * s
    box('#f8f7f5', wall, 1.49, z, 5.4, 3.04, 3.38, 'render')
    box('#3c5157', wall, 1.94, z, 5.45, 1.49, 3.42, 'facade')
    for (let i = -2; i <= 2; i++) box(steel, wall + i * 1.23, 1.94, z, .084, 1.64, 3.51, 'metal')
    box('#e1e2e0', wall, 3.15, z, 6.16, .34, 4.25)
    box(steel, wall, 3.02, z, 6.21, .06, 4.31, 'metal')
    b.spot(u, .07, z, 5.4, 7)
  }
  box('#eae8df', x, 5.87, z, 17.69, 1.64, 4.68, 'render')
  box('#777e82', x, 6.76, z, 18.15, .19, 5.1, 'metal')
  for (let i = 0; i < 11; i++) box('#a69e90', x, 5.02, z - 2.01 + i * .4, 17.62, .05, .071, 'metal')
  for (let i = -5; i <= 5; i++) b.cylinder('#fff9ed', x + i, 4.98, z, .091, .03, 'lamp')
  sign('门 诊   ·   急 诊', x, 5.91, z + 2.352, 6.4, 1.28, '#9d2926')
  sign('出 口    EXIT', x, 5.91, z - 2.352, 8.5, 1.32, '#24505c', '', Math.PI)
  box('#15375d', x, 4.17, z + 1.46, 7.32, .91, .18)
  for (const dx of [-3.36, 3.36]) b.cylinder(steel, x + dx, 4.81, z + 1.46, .022, .47)
  sign('←  门诊楼      急诊楼  →', x, 4.17, z + 1.56, 6.24, .64, '#ffffff')
}

// 院门以外的沿街绿地、辅路和低层临街建筑，竖屏俯视时仍能看到完整街区。
function streets(b) {
  const { box, random } = b
  for (const s of [-1, 1]) {
    const z = s > 0 ? 73 : -53
    const verge = z + s * 14
    box('#b9ca93', 47, -.082, z + s * 46, 530, .132, 104, 'grass')
    box('#e2e1dc', 47, -.016, z, 472, .048, 9.9, 'paving')
    box('#d6d7d7', 47, -.003, verge, 458, .046, 12.15, 'asphalt')
    for (const side of [-1, 1]) {
      box('#ede3b6', 47, .032, verge + side * .14, 458, .02, .105)
      for (let i = -30; i < 30; i++) box('#e8e6dd', 47 + i * 7, .034, verge + 3.19 * side, 3.49, .016, .136)
    }
    for (let i = -6; i <= 6; i++) {
      const x = 47 + i * 41.4
      const h = 5.8 + Math.floor(random() * 4) * 3
      const w = 26 + random() * 9
      const depth = 17 + random() * 12
      const a = z + s * 41
      const stone = ['#b7ac9c', '#968a7c', '#dfd6ca', '#d6c5b5'][Math.abs(i) % 4]
      box(stone, x, h / 2, a, w, h, depth)
      box('#cecac1', x, h + .23, a, w + .89, .52, depth + .88)
      box('#989891', x, h + .54, a, w - 1.1, .16, depth - 1.1)
      for (const side of [-1, 1]) {
        box('#d0d0c4', x + side * w * .29, h + 1.24, a, 6.12, 1.68, 4.28)
        for (let y = 1.94; y < h; y += 3.02) {
          const front = a + depth / 2 * side
          box('#425975', x, y, front, w - 1.58, 1.94, .34)
          for (let j = -5; j <= 5; j++) box(stone, x + j * w / 11.8, y, front, .47, 1.99, .58)
        }
      }
      for (let k = -2; k <= 2; k++) {
        tree(b, x + k * 8, z + s * 23, 8 + random() * 6, true)
        tree(b, x + k * 8, z + s * 63, 6 + random() * 8, true)
      }
    }
  }
  for (let i = 0; i < 6; i++) {
    const x = 47 + i * .88 - 2.2
    box('#f0efdf', x, .047, 63, .436, .025, 9.8)
    box('#f0efdf', x, .047, 87, .436, .025, 11.7)
  }
  for (const s of [-1, 1]) {
    for (let i = 0; i < 20; i++) {
      tree(b, 47 + s * 94, -46 + i * 5.63, 5.1 + random() * 6.4, true)
      tree(b, -40 + i * 9.4, -22 - random() * 5, 6.2 + random() * 8.2, true)
    }
    box('#d4d4d1', 47 + s * 105, -.045, 5, 14.5, .095, 106, 'asphalt')
    for (const dx of [86, 93]) box('#becda3', 47 + s * dx, .021, -9, 5.36, .071, 80, 'grass')
  }
}

function district() {
  const b = builder()
  const { random, box } = b
  box('#919d90', 47, -.28, 0, 1300, .32, 1300)
  // 远景为院区周边街巷及住宅群。空气透视随距离增加。
  const neighborhoods = Array.from({ length: 12 }, () => builder())
  for (let i = 0; i < 66; i++) {
    const angle = i * 2.4
    const { box } = neighborhoods[Math.round(angle / Math.PI * 6) % neighborhoods.length]
    const r = 141 + random() * 163
    const x = 47 + Math.cos(angle) * (r + 39)
    const z = Math.sin(angle) * r
    const floors = 5 + Math.floor(random() * 21)
    const w = 19 + random() * 18
    const height = floors * 3.2
    const paint = ['#cabbaa', '#b9bec1', '#afa99c', '#ddd6c8', '#bea897'][i % 5]
    box(paint, x, height / 2, z, w, height, 18)
    box(paint, x, height + 1.3, z, w * .31, 2.61, 12)
    const s = z > 0 ? -1 : 1
    const u = x > 47 ? -1 : 1
    for (let level = 0; level < floors; level++) {
      const y = level * 3.2 + 1.57
      const c = level % 3 === 1 ? '#566374' : '#647484'
      box(c, x, y, z + 9.11 * s, w - 1.3, 1.77, .19)
      box(c, x + (w * .5 + .12) * u, y, z, .18, 1.77, 13)
      if (level % 3 === 0) box(paint, x, y - 1.29, z + 9.27 * s, w, .49, .73)
    }
    for (let j = 0; j < 8; j++) box(paint, x + (j - 3.5) * w / 8, height * .5, z + 9.26 * s, .7, height, .62)
    for (const k of [-3.6, 0, 3.6]) box(paint, x + (w * .5 + .19) * u, height * .5, z + k, .47, height, 1.06)
  }
  for (const s of [-1, 1]) {
    for (let i = 0; i < 24; i++) {
      const h = 8 + random() * 9
      tree(b, 47 + s * 113, -68 + i * 7.8, h, true)
      tree(b, -59 + i * 9.3, s > 0 ? 73 : -42, h, true)
    }
  }
  streets(b)
  neighborhoods.forEach((section, i) => {
    const block = section.finish()
    block.userData.direction = i * Math.PI / 6
    b.group.add(block)
  })
  const group = b.finish()
  group.traverse(o => { o.castShadow = o.receiveShadow = false })
  return group
}

export function buildGrounds() {
  const b = builder()
  const { box, cylinder } = b
  box('#f2f5f6', 47, -.117, 7, 220, .26, 115, 'paving')
  box('#ced1d4', 47, .021, 25.26, 220, .028, 8.24, 'asphalt')
  box('#d4d9df', 47, -.041, 63, 470, .136, 10, 'asphalt')
  for (const z of [21.2, 29.24]) box('#efc764', 47, .04, z, 218.8, .008, .089)
  for (const z of [21.02, 29.5]) box('#b7b8b3', 47, .025, z, 219, .077, .25, 'render')
  for (let x = -61; x <= 154; x += 5) {
    if (Math.abs(x) > 4 && Math.abs(x - 94) > 4) box('#e5e3d9', x, .043, 25.21, 2.43, .014, .12)
    box('#ededdf', x, .041, 63, 2.5, .01, .14)
  }
  for (const { x } of Object.values(BUILDINGS)) {
    for (let z = 21.52; z < 29.05; z += .84) box('#edeee7', x, .047, z, 4.68, .012, .41)
    for (const s of [-1, 1]) {
      for (const dx of posts) {
        const u = x + dx * s
        cylinder('#a8b0b0', u, .41, 20.85, .097, .79, 'metal')
        cylinder('#383837', u, .67, 20.85, .099, .14)
        cylinder('#ded08b', u, .67, 20.85, .101, .065)
        b.spot(u, .075, 20.85, .53, .83)
      }
      for (const offset of [10, 25, 41]) {
        const px = x + s * offset
        const pz = 25.15 + s * 1.95
        box('#e9e9db', px, .043, pz, 3.15, .013, .19)
        for (const n of [-1, 1]) box('#e9e9db', px + s * 1.28, .044, pz + n * .25, 1.11, .015, .22, 'paint', -n * s * .56)
      }
    }
  }
  for (const island of islands) garden(b, ...island)
  const markings = builder()
  for (const v of vehicles) vehicle(b, markings, ...v)
  const decals = markings.finish()
  decals.name = 'ambulance-markings'
  decals.visible = false
  b.group.add(decals)
  campusGate(b)
  const skyline = district()
  skyline.name = 'district'
  b.group.add(skyline)
  return b.finish()
}
