import { counters } from '../../../utils/campusLayout'

export function seat(b, x, z, color, single = false) {
  const { box } = b
  if (single) {
    for (const dx of [-.23, .23]) {
      for (const dz of [-.191, .19]) b.cylinder('#85919a', x + dx, .307, z + dz, .024, .376, 'metal')
    }
  }
  box('#86939d', x, .49, z, .61, .06, .53, 'metal')
  box(color, x, .55, z - .013, .584, .097, .51, 'enamel', 0, .065)
  box('#9ca7ac', x, .794, z + .269, .608, .55, .072, 'metal', 0, .16)
  box(color, x, .808, z + .225, .579, .51, .073, 'enamel', 0, .16)
  for (const side of [-1, 1]) {
    box('#a5a8a8', x + side * .305, .633, z - .063, .043, .217, .06, 'metal')
    box('#748891', x + side * .305, .744, z + .04, .045, .046, .335, 'metal')
  }
}

export function plant(b, x, z) {
  b.spot(x, .114, z, 1.68, 1.46)
  b.cylinder('#e2e3df', x, .411, z, .295, .63, 'enamel')
  b.cylinder('#aaa9a4', x, .716, z, .308, .059, 'metal')
  b.cylinder('#594b3e', x, .755, z, .278, .026)
  b.instance('sphere', '#c9e2cb', x, .75, z, 1.62, 1.68, 1.62, 'plant', b.random() * Math.PI * 2)
}

export function desk(b, side, emergency, lobby) {
  const [mid, z, width, depth] = counters
  const { box, sign } = b
  const x = side * mid
  const title = emergency ? (lobby && side === -1 ? '预检分诊台' : '急诊护士站') : (side === -1 ? '导诊服务台' : '综合服务台')
  const subtitle = emergency ? (lobby && side === -1 ? 'Triage' : 'ED Nurse Station') : 'Information'
  b.spot(x, .114, z, 7.5, 3.4)
  box('#686864', x, .24, z, width - .12, .3, depth - .08, 'metal')
  box('#e2bd88', x, .587, z, width, .71, depth, 'enamel')
  for (let i = -3; i <= 3; i++) {
    for (const s of [-1, 1]) box('#af936e', x + i * .622, .589, z + s * .677, .009, .683, .006)
  }
  box('#f8f8f4', x - side * .55, .953, z - .11, 2.63, .097, .77, 'limestone')
  box('#f6f4f1', x, .974, z, width + .09, .092, depth + .06, 'limestone')
  box('#fff6db', x, .895, z + .69, width - .06, .024, .015, 'lamp')
  box('#faf9f6', x + side * .96, .845, z + .48, 1.94, .585, .52)
  box('#e4e0d7', x, 3.231, z, width + .2, 1.15, depth + .13, 'render')
  box('#a5a097', x, 2.64, z, width + .21, .039, depth + .15, 'metal')
  box('#fff5de', x, 2.601, z, width - .23, .037, .37, 'lamp')
  sign(title, x, 3.36, z + .754, width - .57, .595, '#112e63')
  sign(subtitle, x, 2.93, z + .755, 3.74, .237, '#1d3557')
  sign(title, x, 3.21, z - .755, width - .84, .66, '#153869', '', Math.PI)
  for (const dx of [-1.4, .62]) {
    const u = x + dx * side
    box('#2b353b', u, 1.38, z, .568, .335, .073)
    box('#77a5ab', u, 1.38, z - .041, .522, .278, .015, 'lamp')
    box('#545e64', u, 1.14, z, .068, .26, .066, 'metal')
    box('#343c40', u, 1.04, z, .29, .031, .179)
    box('#1f272f', u, 1.066, z - .31, .413, .055, .166)
  }
  box('#0b263f', x - side * .54, 1.244, z + .494, .647, .394, .047, 'enamel', 0, -.16)
  sign('咨询服务', x - side * .54, 1.221, z + .551, .556, .151, '#ffffff', '#184469')
  for (let j = 0; j < 3; j++) box('#fcffff', x + .116, 1.049 + j * .047, z + .38, .31, .038, .23, 'paint', .22 * j)
}

function cabinets(b, x, z) {
  const { box } = b
  box('#f5f2eb', x, 1.22, z, 2.96, 2.24, .72)
  for (const side of [-1, 1]) {
    box('#acbbbf', x + side * .76, 1.62, z + .37, 1.42, 1.33, .07)
    for (let shelf = 0; shelf < 3; shelf++) {
      const y = 1.03 + shelf * .44
      box('#f7f9f9', x + side * .76, y, z + .44, 1.44, .05, .16)
      for (let i = 0; i < 4; i++) {
        box(['#e1eefc', '#3f99ad', '#f1d6b5', '#efece7'][i], x + side * (.21 + i * .32), y + .19,
          z + .43, .23, .31, .12)
      }
    }
    box('#a1b2bd', x + side * .24, .62, z + .39, .25, .04, .07, 'metal')
  }
}

function workstation(b, x, z) {
  const { box, cylinder } = b
  b.spot(x, .135, z, 4.62, 2.43)
  box('#fff9eb', x, .87, z, 2.49, .14, 1.05)
  for (const dx of [-1.05, 1.05]) box('#94a9b9', x + dx, .46, z, .1, .76, .84, 'metal')
  box('#29343e', x + .49, 1.32, z, .627, .387, .058, 'enamel')
  box('#424b52', x + .49, 1.316, z + .047, .362, .231, .045)
  for (let i = 0; i < 11; i++) box('#151d24', x + .354 + i * .027, 1.394, z + .073, .012, .044, .015)
  box('#53595c', x + .49, 1.116, z + .102, .081, .351, .071, 'metal')
  box('#545f64', x + .49, .965, z + .028, .271, .038, .263, 'metal')
  box('#f5f3ed', x, .681, z + .431, 2.312, .369, .084, 'limestone')
  box('#c1c7c6', x - .887, .533, z - .124, .448, .716, .675, 'metal')
  cylinder('#cad5d6', x - .79, 1.06, z + .34, .067, .225, 'metal')
  for (let i = 0; i < 5; i++) cylinder(i % 2 ? '#174c82' : '#34383a', x - .827 + .017 * i, 1.19, z + .339, .007, .171, 'paint', .24 - i * .138)
  box('#9fbbc2', x + .49, 1.32, z - .033, .591, .345, .012)
  box('#445867', x + .49, .95, z - .35, .475, .032, .173)
  box('#d8e7ee', x - .55, .954, z, .43, .048, .64, 'paint', -.24)
}

function examBed(b, x, inpatient) {
  const { box, cylinder, rod } = b
  b.spot(x, .144, -9.2, 2.31, 3.74)
  box('#93a8af', x, .459, -9.2, .961, .151, 2.15, 'metal')
  box('#eef3f2', x, .638, -9.2, .946, .223, 2.1)
  box('#9abcc3', x, .765, -8.921, .961, .059, 1.446)
  b.ball('#ebf0eb', x, .779, -9.89, .73, .177, .448)
  for (const side of [-1, 1]) {
    const z = -9.2 + side * .916
    box('#f2f0e9', x, .738, z + side * .181, 1.04, .464, .079, 'enamel')
    box('#8eacba', x, .792, z + side * .224, .841, .162, .021)
    for (const dx of [-.387, .387]) {
      cylinder('#8b9eaa', x + dx, .314, z, .03, .27, 'metal')
      cylinder('#333d44', x + dx, .214, z, .084, .061, 'paint', Math.PI / 2)
    }
    for (let i = 0; i < 6; i++) cylinder('#7d918f', x + side * .486, .787, -9.831 + i * .242, .015, .416, 'metal')
    rod('#e0d4b4', [x + side * .486, .99, -9.89], [x + side * .486, .99, -8.531], .032)
  }
  cylinder('#8e9a9e', x + .64, 1.061, -10.07, .019, 1.91, 'metal')
  box('#94a3a9', x + .64, .188, -10.07, .239, .085, .311, 'metal')
  box('#c5d8d7', x + .64, 1.74, -10.07, .131, .22, .064, 'glass')
  if (inpatient) {
    box('#e8e0d9', x, 1.36, -10.6, 1.46, 2.6, .116)
    box('#b5cdd0', x, 1.27, -10.532, 1.31, .243, .058)
    for (const dx of [-.469, -.273, .297]) cylinder('#576877', x + dx, 1.273, -10.496, .039, .02, 'metal', 0, Math.PI / 2)
  }
}

function scanner(b, x) {
  for (let i = 0; i < 24; i++) {
    const angle = i * Math.PI / 12
    b.box('#e9eff2', x + 1.05 * Math.cos(angle), 1.42 + 1.05 * Math.sin(angle), -10,
      .68, .45, 1.29, 'paint', 0, 0, angle)
    b.box('#89c7d3', x + .78 * Math.cos(angle), 1.42 + .78 * Math.sin(angle), -9.31,
      .14, .24, .13, 'paint', 0, 0, angle)
  }
  b.box('#f8f7f4', x, .52, -8.76, .67, .84, 1.36)
  b.box('#8cbccc', x, 1, -8.72, .94, .19, 2.88)
}

// 两扇服务窗共用一个排队入口，柜台后放置药架和电脑。
function pharmacy(b, x, cashier) {
  const z = -4.92
  b.box('#ddd4c3', x, .52, z, 4.87, .84, .47, 'timber')
  b.box('#f5f3ec', x, .98, z + .07, 4.89, .115, .83, 'limestone')
  b.box('#39726c', x, .861, z + .24, 4.83, .074, .029)
  b.box('#d2e3e8', x, 1.871, z, 4.87, 1.35, .047, 'glass')
  for (const i of [-2, -1, 0, 1, 2]) b.box('#707d86', x + i * 1.2, 1.86, z, .041, 1.64, .093, 'metal')
  for (const side of [-1, 1]) {
    const u = x + side * .65
    const label = side === 1 ? '02  取药' : cashier ? '01  收费' : '01  取药'
    b.sign(label, u, 2.137, z + .069, 1.045, .281, '#ffffff', '#1b5b67')
    b.box('#394a51', u - .24, 1.19, z + .206, .224, .292, .082, 'enamel', 0, -.21)
    b.box('#9ddbee', u - .24, 1.204, z + .253, .176, .193, .013, 'lamp', 0, -.21)
    b.box('#dbe4e9', u + .178, 1.078, z + .16, .339, .065, .322)
    workstation(b, x + side * 1.183, -7.3)
    for (let j = 0; j < 5; j++) {
      const y = .557 + j * .391
      b.box('#d4dad9', x + side * 1.203, y, -9.5, 2.215, .049, .696, 'metal')
      for (let i = 0; i < 9; i++) {
        const base = x + side * (.25 + i * .23)
        b.box('#f6f6f2', base, y + .151, -9.327, .211, .251, .314)
        b.box(['#378696', '#c26551', '#546588'][(i + j) % 3], base, y + .114, -9.163, .203, .05, .019)
      }
    }
  }
}

function infusion(b, x) {
  for (const side of [-1, 1]) {
    for (const z of [-6.4, -8.87, -11.34]) {
      const u = x + side * .918
      const pole = u + side * .568
      b.spot(u, .135, z, 1.99, 2.29)
      b.box('#74868e', u, .342, z, .767, .418, .777, 'metal')
      b.box('#69989e', u, .576, z, .798, .194, .818)
      b.box('#527d85', u, 1.041, z - .493, .802, 1.031, .172, 'paint', 0, -.305)
      b.box('#ebf1ee', u, 1.378, z - .498, .55, .282, .106, 'paint', 0, -.305)
      b.box('#6a9298', u, .412, z + .52, .775, .433, .102, 'paint', 0, -.79)
      for (const dir of [-1, 1]) {
        b.box('#aebbbb', u + dir * .414, .598, z, .082, .41, .677, 'metal')
        b.box('#e6e0d2', u + dir * .414, .84, z, .151, .104, .847)
      }
      b.cylinder('#929da3', pole, 1.15, z, .018, 2.05, 'metal')
      b.cylinder('#839094', pole, .173, z, .207, .071, 'metal')
      b.box('#818d95', pole, 2.153, z, .429, .024, .026, 'metal')
      b.box('#d6edec', pole - side * .131, 1.993, z, .147, .287, .069, 'glass')
      b.box('#f3f5f2', pole - side * .131, 2.018, z + .039, .113, .108, .011)
    }
  }
}

export function furnishRoom(b, x, row) {
  const name = row?.name || ''
  cabinets(b, x + .7, -13.15)
  if (/药房|取药|收费处/.test(name)) return pharmacy(b, x, name.includes('收费'))
  if (/输液/.test(name)) return infusion(b, x)
  const ward = /病房|重症|手术|导管|隔离/.test(name)
  if (/影像|检查|超声/.test(name)) scanner(b, x - .49)
  else if (/办公室|科教|人事|工会|活动中心|服务中心|药剂|检验/.test(name)) {
    workstation(b, x - .42, -10.3)
  } else if (row) examBed(b, x - 1.273, ward)
  workstation(b, x + .92, -7.23)
  seat(b, x + .89, -6.21, '#70868e', true)
  if (ward) {
    // 以病区入口为终点，不穿过受限区域的内门。
    for (const side of [-1, 1]) {
      const u = x + side * 1.196
      b.box('#adc9cc', u, 1.499, -5.384, 2.379, 2.833, .174, 'enamel')
      b.box('#546970', u, 1.091, -5.253, 2.379, .072, .091, 'metal')
      b.box('#d4e2e4', x + side * .462, 1.85, -5.26, .41, .721, .08, 'facade')
    }
    b.sign('病区入口   请先联系工作人员', x, 2.53, -5.286, 2.45, .307, '#ffffff', '#254f66')
  }
}
