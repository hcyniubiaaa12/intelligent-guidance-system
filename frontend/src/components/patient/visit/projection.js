// 与 figure.bin 相同的模型坐标。静态帧和 WebGL 共用投影，避免初始化时标注跳位。
export const fullBody = { span: 18.45, y: -0.12, angle: 0.205 }
export const restingAngle = (back) => (back ? Math.PI : fullBody.angle)
const joints = {
  head: [0.67, 7.64, 0.82],
  neck: [0.52, 5.77, 0.53],
  torso: [1.16, 3.21, 0.57],
  arm: [3.2, 1.49, 0.03],
  leg: [1.24, -3.51, 0.19],
  back: [0.79, 3.21, -0.74],
  chest: [1.14, 4.22, 0.91],
  belly: [0.85, 1.86, 0.92],
  eye: [0.46, 7.49, 1.09],
  ear: [-0.8, 7.2, 0.11],
  nose: [0.16, 7.17, 1.38],
  throat: [-0.35, 5.97, 0.72],
  nape: [0.43, 5.86, 0.62],
  shoulder: [1.52, 5.36, 0.24],
  hand: [3.84, -0.52, 0.29],
  knee: [1.18, -3.92, 0.47],
  foot: [1.25, -8.12, 0.52],
  upper: [0.64, 2.64, 0.84],
  lower: [-0.69, 1.42, 0.87],
  waist: [1, 1.82, -0.77],
  dorsal: [1.18, 4, -0.64]
}
export function createProjection(root, picker = false) {
  const anchors = Array.from(root.querySelectorAll('[data-joint]'), (el) => ({ el, key: el.dataset.joint }))
  return (width, height, state = fullBody, view = '') => {
    const ratio = width / height
    const compact = width < 540
    const mid = picker || compact ? 0.5 : 0.437
    // 手部靠近外缘。竖屏平板放大后仍须给引线和标签预留横向空间。
    const minWidth = view === 'arm' ? 11.85 : view ? 9.8 : 13.3
    const span = Math.max(state.span, minWidth / ratio)
    root.style.setProperty('--mid', mid * 100 + '%')
    if (picker) return { span, mid }
    const c = Math.cos(state.angle),
      sn = Math.sin(state.angle)
    const scale = height / span
    for (const { el, key } of anchors) {
      const [x, y, z] = joints[key]
      const sx = (x * Math.abs(c) + z * sn) * scale + mid * width
      const sy = height * (0.5 - (y - state.y) / span)
      const left = x < 0
      const reach = Math.max(6, Math.min(view ? 48 : 34, (left ? sx : width - sx) - (compact ? 69 : 86)))
      const offset = key === 'eye' ? -18 : key === 'nose' ? 18 : 0
      el.classList.toggle('pin-left', left)
      el.style.setProperty('--lift', offset + 'px')
      el.style.setProperty('--pin', Math.round(sx) + 'px')
      el.style.setProperty('--row', Math.round(sy + offset) + 'px')
      el.style.setProperty('--reach', Math.round(reach) + 'px')
    }
    return { mid, span }
  }
}
