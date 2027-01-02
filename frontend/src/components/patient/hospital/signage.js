import { CanvasTexture, SRGBColorSpace } from 'three'

// 场景内的固定印刷品与屏幕。一种版面只生成一次，同楼层所有诊室共享。
const cachedSignage = new Map()
export function signage(type) {
  if (cachedSignage.has(type)) return cachedSignage.get(type)
  const canvas = document.createElement('canvas')
  const screen = type === 'kiosk'
  const w = canvas.width = 512
  const h = canvas.height = screen ? 386 : 636
  const ctx = canvas.getContext('2d')
  const navy = '#143566'
  const blue = '#1963ae'
  function rect(color, x, y, width, height) {
    ctx.fillStyle = color
    ctx.fillRect(x, y, width, height)
  }
  function print(value, x, y, size, color, bold = false) {
    ctx.font = (bold ? 'bold ' : '') + size + 'px "Microsoft YaHei", sans-serif'
    ctx.fillStyle = color
    ctx.fillText(value, x, y)
  }
  rect('#f7f9f9', 0, 0, w, h)
  rect(navy, 0, 0, w, 106)
  rect('#35aba7', 0, 105, w, 7)
  if (screen) {
    print('门诊自助服务', 27, 61, 36, '#ffffff', true)
    print('SELF SERVICE', 278, 61, 19, '#acddfd')
    const names = ['预约取号', '门诊缴费', '报告查询', '就诊记录']
    names.forEach((label, i) => {
      const x = 22 + i % 2 * 240
      const y = 135 + Math.floor(i / 2) * 98
      rect([blue, '#268a89', '#437fab', '#456489'][i], x, y, 226, 84)
      print(label, x + 31, y + 53, 30, '#ffffff', true)
      print('›', x + 192, y + 51, 30, '#ffffff')
    })
    print('请注意保护个人信息', 27, 364, 19, navy)
  } else {
    print('候诊提示', 36, 68, 44, '#ffffff', true)
    print('WAITING AREA', 292, 66, 21, '#c2dff1')
    const items = [
      ['核对信息', '请核对科室和就诊记录'],
      ['留意叫号', '留意现场屏幕及广播提示'],
      ['保持安静', '请将手机调至静音模式'],
      ['保护隐私', '进入诊室前请先敲门']
    ]
    items.forEach(([title, body], i) => {
      const y = 166 + i * 104
      rect('#e3eef7', 34, y - 28, 54, 54)
      print('0' + (i + 1), 43, y + 8, 28, blue, true)
      print(title, 112, y, 30, navy, true)
      print(body, 112, y + 38, 24, '#385b77')
      rect('#d3e1e9', 111, y + 63, 362, 2)
    })
    rect('#e4edf3', 0, 565, w, 71)
    print('如需协助，请咨询服务台', 35, 609, 24, navy)
  }
  const map = new CanvasTexture(canvas)
  map.colorSpace = SRGBColorSpace
  map.anisotropy = 4
  map.userData.shared = true
  cachedSignage.set(type, map)
  return map
}
