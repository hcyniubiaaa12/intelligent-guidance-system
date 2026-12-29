import { onMounted, onBeforeUnmount } from 'vue'

export const progress = (value) => Math.min(1, Math.max(0, value))

// 只在区块靠近视口时取样。同一帧的滚轮、窗口尺寸和触屏事件只计算一次。
export function useScrollMotion(target, paint) {
  const reduced = matchMedia('(prefers-reduced-motion: reduce)')
  let frame = 0,
    observer,
    size
  function draw() {
    frame = 0
    const el = target.value
    if (el) paint(el, el.getBoundingClientRect(), window.innerHeight, reduced.matches)
  }
  function schedule() {
    if (!frame) frame = requestAnimationFrame(draw)
  }
  function disconnect() {
    window.removeEventListener('scroll', schedule)
    window.removeEventListener('resize', schedule)
    cancelAnimationFrame(frame)
    frame = 0
  }
  onMounted(() => {
    observer = new IntersectionObserver(
      ([entry]) => {
        disconnect()
        if (entry.isIntersecting) {
          window.addEventListener('scroll', schedule, { passive: true })
          window.addEventListener('resize', schedule, { passive: true })
        }
        schedule()
      },
      { rootMargin: '100px 0px' }
    )
    observer.observe(target.value)
    size = new ResizeObserver(schedule)
    size.observe(target.value)
    reduced.addEventListener('change', schedule)
    draw()
  })
  onBeforeUnmount(() => {
    observer?.disconnect()
    size?.disconnect()
    reduced.removeEventListener('change', schedule)
    disconnect()
  })
}
// 仅首次进入视口时逐项入场。默认内容可见，保留键盘直接定位能力。
const entrances = new WeakMap()
export const vReveal = {
  mounted(el) {
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) return
    const observer = new IntersectionObserver(([entry]) => {
      if (!entry.isIntersecting) return
      observer.disconnect()
      entrances.delete(el)
      el.classList.add('visit-reveal')
    })
    entrances.set(el, observer)
    observer.observe(el)
  },
  unmounted(el) {
    entrances.get(el)?.disconnect()
    entrances.delete(el)
  }
}
