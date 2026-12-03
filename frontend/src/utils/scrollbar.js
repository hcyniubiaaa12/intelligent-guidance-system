/**
 * 患者端滚动条滑动显隐控制：
 * 不滑动时滚动条完全隐身，仅在滚动期间为当前滚动容器挂上 `.is-scrolling`
 * 展示与「清瓷暖玉」配色一致的圆角细滑块，停滚 900ms 后自动隐去。
 *
 * 使用单个文档级捕获监听 + WeakMap 计时器，零内存泄漏、零布局抖动，
 * 自动覆盖会话历史、挂号页、对话流、健康档案、人体图、下拉与日期面板等全部患者端滚动区。
 */

const IDLE_HIDE_MS = 900
const SCROLLING_CLASS = 'is-scrolling'

let installed = false

export function installPatientScrollbar() {
  if (installed || typeof document === 'undefined') return
  installed = true

  const timers = new WeakMap()

  document.addEventListener(
    'scroll',
    (event) => {
      const target = event.target
      if (!(target instanceof Element)) return
      if (!target.closest('.patient-root')) return

      if (!target.classList.contains(SCROLLING_CLASS)) {
        target.classList.add(SCROLLING_CLASS)
      }
      const prev = timers.get(target)
      if (prev) clearTimeout(prev)
      timers.set(
        target,
        setTimeout(() => {
          target.classList.remove(SCROLLING_CLASS)
          timers.delete(target)
        }, IDLE_HIDE_MS)
      )
    },
    { capture: true, passive: true }
  )
}
