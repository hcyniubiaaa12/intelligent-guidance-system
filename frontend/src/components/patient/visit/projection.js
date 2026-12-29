// 正反面静态图和 WebGL 人体图使用同一组相机参数和标注，避免加载或降级时错位。
export const fullBody = { span: 18.45, y: -0.12, angle: 0 }
const joints = {
  head: [0.58, 7.41, 0.62],
  neck: [0.8, 5.64, 0.48],
  chest: [1.02, 4.03, 0.74],
  belly: [0.52, 1.96, 1.0],
  arm: [3.14, 0.33, 0.19],
  leg: [1.18, -3.57, 0.16],
  back: [0.85, 2.07, -0.8]
}

const compactJoints = {
  ...joints,
  arm: [2.49, 2.65, 0.17],
  belly: [0.52, 1.58, 1.0],
  back: [0.8, 1.63, -0.7],
  chest: [1, 4.23, 0.78]
}

export function createProjection(root) {
  const anchors = Array.from(root.querySelectorAll('[data-joint]')).map((el) => ({
    el,
    key: el.dataset.joint
  }))

  return (width, height, state = fullBody, view = '') => {
    const ratio = width / height
    const span = Math.max(state.span, (view ? 8.6 : 13.3) / ratio)
    const compact = width < 490 || height < 512
    const mid = view || compact ? 0.5 : 0.432
    root.parentElement.style.setProperty('--mid', mid * 100 + '%')
    root.style.setProperty('--footprint', Math.max(0, height * (0.5 - 9.225 / span)) + 'px')

    const c = Math.cos(state.angle),
      sn = Math.sin(state.angle)
    if (!view)
      for (const { el, key } of anchors) {
        const [x, y, z] = (compact ? compactJoints : joints)[key]
        const x0 = ((x * Math.abs(c) + z * sn) * height) / span + mid * width
        const y0 = height * (0.5 - (y - state.y) / span)
        const left = compact && ['neck', 'arm'].includes(key)
        // Labels stay in the viewport as the 3D body turns. Narrow screens alternate sides.
        const delta = left ? (-(x * Math.abs(c)) * 2 * height) / span : 0
        const bodyX = x0 + delta
        const margin = width < 490 ? 64 : 96
        const end = compact
          ? left
            ? Math.max(margin, bodyX - 54)
            : Math.min(width - margin, Math.max(width * 0.73, bodyX + 40))
          : Math.min(
              width - 97,
              mid * width + ((key === 'arm' ? 5.95 : key === 'leg' ? 4.43 : 4.1) * height) / span
            )
        el.style.setProperty('--pin', Math.round(bodyX) + 'px')
        el.style.setProperty('--row', Math.round(y0) + 'px')
        el.style.setProperty('--reach', Math.max(5, Math.abs(end - bodyX)) + 'px')
        el.classList.toggle('pin-left', left)
      }

    return { mid, span }
  }
}
