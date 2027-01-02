// 限制在可见视口内，包括软键盘弹出和网页缩放后的偏移。
const PAD = 10
const GAP = 8
const clamp = (value, low, high) => Math.max(low, Math.min(value, high))

export function companionLayout(viewport, size, position, page, mode) {
  const { left: x, top: y, width, height } = viewport
  const maxX = x + width - size - PAD
  const maxY = y + height - size - PAD
  const chat = !position && page === 'chat'
  const settings = !position && page === 'settings'
  const landscape = chat && width >= 500 && width <= 800 && height <= 500 && mode !== 'closed'
  const tablet = chat && width > 800 && width <= 1080
  let panelWidth = Math.min(mode === 'menu' ? 176 : 312, width - 2 * PAD)
  // 横屏顶栏同时给左右两侧的导航按钮留出位置。
  if (landscape) panelWidth = Math.min(panelWidth, width - 136 - size - GAP)

  let left = maxX - 10
  let top = maxY - 10
  if (position) {
    left = clamp(position.left, x + PAD, maxX)
    top = clamp(position.top, y + PAD, maxY)
  } else if (chat && width <= 800) {
    top = y + PAD
    left = x + (width - size - (landscape ? panelWidth + GAP : 0)) / 2
  } else if (tablet || (settings && width <= 820)) {
    top = y + PAD
    left = maxX - 2
  } else if (settings && width < 1280) {
    left = x + (264 - size) / 2
  } else if (width <= 800) {
    top = clamp(y + 66, y + PAD, maxY)
  }
  const spaceAbove = top - y - PAD
  const spaceBelow = y + height - PAD - top - size
  const below = spaceBelow > spaceAbove
  const onLeft = left + size / 2 < x + width / 2
  const start = chat && width <= 800 ? left + (size - panelWidth) / 2 : onLeft ? left : left + size - panelWidth
  let panelLeft = clamp(start, x + PAD, x + width - PAD - panelWidth) - left
  let panelHeight = Math.max(0, Math.max(spaceAbove, spaceBelow) - GAP)
  let panelTop = below ? size + GAP : null
  const fitsSide = (onLeft ? x + width - left - size : left - x) >= panelWidth + GAP + PAD
  const beside = landscape || tablet || (panelHeight < 170 && fitsSide)
  if (beside) {
    panelLeft = onLeft ? size + GAP : -panelWidth - GAP
    panelHeight = height - 2 * PAD
    panelTop = y + PAD - top
  }
  if (chat && mode === 'home' && width <= 1080) {
    // 收到回复时避免占满消息区，多张卡片仍可在面板内滚动。
    panelHeight = Math.min(panelHeight, Math.floor(height * (beside ? .4 : .26)))
  }
  return { left, top, panelLeft, panelTop, panelWidth, panelHeight, beside }
}
