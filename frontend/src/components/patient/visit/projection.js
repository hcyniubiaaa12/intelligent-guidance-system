// 模型、标注和静态帧用相同的正交投影。单位与 figure.bin 一致。
import { focusOf } from '../../../utils/visitIndex.js'

export const fullBody = { span: 18.45, y: -0.12, angle: 0.205, pitch: 0 }
export const restingAngle = (back) => (back ? Math.PI : fullBody.angle)

// 用当前网格标定的部位中心。模特的头有侧转，双眼与双脚均分别取点。
// 每个中心为模型局部坐标，半径依次为画面横向、纵向与允许的表面深度。
export const regions = {
  forehead: { centers: [[0.005, 7.945, 1.136]], radius: [0.488, 0.245, 0.55] },
  eye: { centers: [[-0.205, 7.475, 1.159], [0.465, 7.456, 0.997]], radius: [0.211, 0.119, 0.345], left: true },
  nose: { centers: [[0.116, 7.202, 1.382]], radius: [0.218, 0.247, 0.51] },
  ear: { centers: [[-0.748, 7.17, 0.389]], radius: [0.146, 0.257, 0.31], left: true },
  mouth: { centers: [[0.09, 6.777, 1.303]], radius: [0.309, 0.162, 0.36], left: true },
  throat: { centers: [[0.004, 5.987, 0.507]], radius: [0.288, 0.19, 0.39] },
  ankle: { centers: [[-1.4, -7.55, 0.176], [1.211, -7.62, 0.259]], radius: [0.282, 0.219, 0.52], left: true },
  instep: { centers: [[1.392, -8.08, 0.796], [-1.498, -8.055, 0.648]], radius: [0.332, 0.282, 0.77] },
  toes: { centers: [[-1.681, -8.349, 1.526], [1.497, -8.355, 1.614]], radius: [0.417, 0.209, 0.56], left: true },
  knee: { centers: [[0.904, -3.91, 0.626], [-1.396, -3.9, 0.615]], radius: [0.414, 0.484, 0.62] },
  upper: { centers: [[-0.079, 2.586, 1.368]], radius: [0.956, 0.589, 0.89] },
  lower: { centers: [[-0.051, 1.405, 1.229]], radius: [0.954, 0.564, 0.89], left: true },
  hand: { centers: [[3.682, -0.65, 0.51], [-3.818, -0.65, 0.447]], radius: [1.035, 1.306, 0.85] }
}

// 视野高度、垂直中心、包含引线所需的最小宽度、着色区域。
const frames = {
  head: [3.12, 7.08, 3.65, 1],
  neck: [5.1, 5.35, 6.4, 2],
  torso: [8.4, 2.86, 7.6, 9],
  chest: [6.3, 4.12, 6.6, 3],
  belly: [6.15, 2.02, 6.2, 4],
  arm: [9.4, 2.34, 11.85, 5],
  leg: [10.4, -3.9, 6.4, 6],
  foot: [3.35, -7.81, 6.65, 10],
  back: [8.4, 2.53, 7.6, 7],
  all: [fullBody.span, fullBody.y, 13.3, 8]
}
export const maskFor = id => frames[focusOf(id) || 'all'][3]

export function framing(id, ratio, { poster = false, compact = false } = {}) {
  const group = focusOf(id)
  const [height, y, labelWidth] = frames[group || 'all']
  // 手机将部位标签移至模型下方，头脚近景不再为两侧引线留白。
  const width = compact && group === 'foot' ? 5.2 : compact && group === 'head' ? 3.06 : labelWidth
  if (id === 'throat') return { span: Math.max(3.64, width / ratio), y: 6.92, pitch: 0 }
  const closer = group === 'head' && id !== group
  const pitch = group === 'foot' && !poster ? 0.48 : 0
  // 脚部从略高处俯看，保留两脚和脚趾。平面低配图不做透视拉伸。
  const span = Math.max(closer ? 2.91 : height, width / ratio)
  return { span, y: y + (closer ? 0.09 : 0), pitch }
}

// 在屏幕上的放大倍数和偏移之间平滑插值。缩放时锚点沿直线移向目的位置，
// 中途改选时从当前帧继续。静态帧和三维渲染使用同一个时钟。
export function createZoom(state) {
  let from, to, started, duration
  let focus = 1, longMove = false
  return {
    get focus() { return focus },
    move(next, instant = false) {
      from = { ...state }
      to = next
      started = performance.now()
      const travel = Math.max(Math.abs(from.span - to.span), Math.abs(from.y - to.y))
      longMove = travel > 3
      duration = instant ? 0 : longMove ? 850 : 480
      if (!duration) Object.assign(state, to)
    },
    // 页面切换到近景时，移动端的容器也会跟着改变尺寸。
    // 在动画途中只更新目的构图，保留已经走过的进度。
    resize(next) {
      if (to) to = next
      else Object.assign(state, next)
    },
    tick(now, instant) {
      if (!to) return false
      const t = instant || !duration ? 1 : Math.min(1, Math.max(0, (now - started) / duration))
      const k = t < 0.5 ? 4 * t ** 3 : 1 - 4 * (1 - t) ** 3
      state.span = 1 / ((1 - k) / from.span + k / to.span)
      state.y = ((1 - k) * from.y / from.span + k * to.y / to.span) * state.span
      // 头脚之间直接切换时先拉远、再推进，避免近距离快速扫过整个人体。
      const distance = Math.abs(to.y - from.y)
      const pullback = Math.max(0, distance - (from.span + to.span) / 2)
      state.span += 4 * k * (1 - k) * pullback
      state.pitch = from.pitch + (to.pitch - from.pitch) * k
      // 目标进入画面后再让周围淡出，静态帧也遵循相同的时序。
      focus = longMove ? Math.max(0, Math.min(1, (k - 0.25) / 0.7)) : 1
      if (t === 1) {
        Object.assign(state, to)
        to = null
      }
      return t < 1
    }
  }
}

const joints = {
  head: [0.67, 7.64, 0.82],
  neck: [0.52, 5.77, 0.53],
  torso: [1.16, 3.21, 0.57],
  leg: [1.24, -3.51, 0.19],
  back: [0.79, 3.21, -0.74],
  chest: [1.14, 4.22, 0.91],
  belly: [0.85, 1.86, 0.92],
  nape: [0.43, 5.86, 0.62],
  shoulder: [1.52, 5.36, 0.24],
  foot: [1.25, -8.12, 0.52],
  waist: [1, 1.82, -0.77],
  dorsal: [1.18, 4, -0.64]
}

// 与模型的 Three.js XYZ 旋转一致。点选、引线和静态图都使用同一投影。
function projectCenter([x, y, z], { angle, pitch }) {
  const c = Math.cos(angle), s = Math.sin(angle)
  return [x * c + z * s, y * Math.cos(pitch) - (z * c - x * s) * Math.sin(pitch)]
}

export function projectedRegions(id, pose = fullBody) {
  const region = regions[id]
  if (!region) return []
  return region.centers.map(center => {
    const [x, y] = projectCenter(center, pose)
    const [rx, ry] = region.radius
    // 正视静态图没有俯角，脚趾在这个角度下只露出前缘。
    if (id === 'toes' && !pose.pitch) return { x, y: -8.47, rx, ry: 0.147 }
    return { x, y, rx, ry }
  })
}

export function posterRegions(id) {
  if (id === 'hand') return []
  return projectedRegions(id).map(({ x, y, rx, ry }) => ({
    cx: 266 + 40 * x, cy: 369 - 40 * (y - fullBody.y), rx: 40 * rx, ry: 40 * ry
  }))
}

export function hitRegion(group, x, y, pose = fullBody) {
  if (!group) return
  for (const key of Object.keys(regions)) {
    if (focusOf(key) !== group) continue
    for (const circle of projectedRegions(key, pose)) {
      const dx = (x - circle.x) / circle.rx
      const dy = (y - circle.y) / circle.ry
      if (dx * dx + dy * dy <= 1) return key
    }
  }
}

// 近景直接点击模型时细化选择。按同一套局部坐标解析三维拾取和静态图命中。
export function refineRegion(group, x, y, z) {
  if (group === 'head') {
    if (y < 6.22) return 'throat'
    if (y > 7.74) return 'forehead'
    if (Math.abs(x) > 0.74 && z < 0.75) return 'ear'
    if (y > 7.31) return 'eye'
    if (y > 6.92) return 'nose'
    return 'mouth'
  }
  if (group === 'foot') {
    if (y > -7.91) return 'ankle'
    return z > 1.15 || y < -8.41 ? 'toes' : 'instep'
  }
  if (group === 'leg' && y < -7.35) return 'foot'
  if (group === 'leg' && Math.abs(y + 3.92) < 0.87) return 'knee'
  if (group === 'neck') return Math.abs(x) > 0.89 ? 'shoulder' : 'nape'
  if (group === 'belly') return y > 1.98 ? 'upper' : 'lower'
  if (group === 'back') return y > 2.53 ? 'dorsal' : 'waist'
  if (group === 'arm' && y < 0.33) return 'hand'
  return group
}

export function createProjection(root, picker = false) {
  const anchors = Array.from(root.querySelectorAll('[data-joint]'), el => ({ el, key: el.dataset.joint }))
  return (width, height, state = fullBody, view = '') => {
    const mid = picker || width < 540 ? 0.5 : 0.46
    const { span, angle, pitch } = state
    const scale = height / span
    const c = Math.cos(angle), sn = Math.sin(angle)
    const tilt = Math.sin(pitch), up = Math.cos(pitch)
    const center = state.y * up
    root.style.setProperty('--mid', mid * 100 + '%')
    if (!picker) {
      const columns = [[], []]
      for (const { el, key } of anchors) {
        if (el.style.display === 'none') continue
        let left, sx, sy
        if (regions[key]) {
          const { x, y, rx } = projectedRegions(key, state)[0]
          left = !!regions[key].left
          // 方点落在远离五官的轮廓边缘，避免遮住瞳孔和鼻尖。
          const edge = key === 'hand' ? 0.28 : rx
          sx = (x + (left ? -edge : edge)) * scale + mid * width
          sy = height / 2 - (y - center) * scale
        } else {
          if (!joints[key]) continue
          const [x, y, z] = joints[key]
          left = x < 0
          sx = (x * Math.abs(c) + z * sn) * scale + mid * width
          sy = height / 2 - ((y - state.y) * up - (z * c - x * sn) * tilt) * scale
        }
        columns[+left].push({ el, sx, sy, left })
      }
      for (const column of columns) {
        column.sort((a, b) => a.sy - b.sy)
        let prev = -22
        column.forEach(({ el, sx, sy, left }, index) => {
          // 同一侧标签留出点击间距，只有引线的竖段随排版调整。
          const inset = width < 540 ? 73 : 87
          const pin = Math.round(Math.max(left ? inset : 5, Math.min(width - (left ? 5 : inset), sx)))
          const edge = height - 21 - (column.length - index - 1) * 42
          const row = Math.round(Math.min(edge, Math.max(prev + 42, 21, sy)))
          const margin = view === 'head' ? 1.04 : view === 'foot' ? 2.17 : 0
          const clearance = scale * margin - Math.abs(pin - mid * width) + 10
          const reach = Math.max(7, Math.min(Math.max(clearance, 34), (left ? pin : width - pin) - inset + 6))
          prev = row
          el.classList.toggle('pin-left', left)
          el.style.setProperty('--lift', Math.round(row - sy) + 'px')
          el.style.setProperty('--pin', pin + 'px')
          el.style.setProperty('--row', row + 'px')
          el.style.setProperty('--reach', reach + 'px')
        })
      }
    }
    return { mid, span, center, scale }
  }
}
