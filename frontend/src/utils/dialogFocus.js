// 弹窗与移动抽屉共用，保留组合框、日期选择器等子控件自己的按键处理。
export function trapDialogTab(event) {
  if (event.key !== 'Tab' || event.defaultPrevented) return
  const targets = [...event.currentTarget.querySelectorAll('button, a[href], input, textarea, select, [tabindex]')]
    .filter(el => el.tabIndex >= 0 && !el.matches(':disabled') && !el.closest('[inert]') &&
      el.getClientRects().length && getComputedStyle(el).visibility !== 'hidden')
  if (!targets.length) return
  const first = targets[0]
  const last = targets.at(-1)
  if (!targets.includes(document.activeElement) || document.activeElement === (event.shiftKey ? first : last)) {
    event.preventDefault()
    const target = event.shiftKey ? last : first
    target.focus()
  }
}
