import { h } from 'vue'

// lucide 的图标数据按页具名导入，避免整套图标进入入口包。
export default function AdminIcon({ icon, size = 18 }) {
  const [tag, attrs, children] = icon
  return h(tag, {
    ...attrs, width: size, height: size, 'stroke-width': 1.8,
    'aria-hidden': true, focusable: false, class: 'a-icon'
  }, children.map(([name, props]) => h(name, props)))
}
AdminIcon.props = ['icon', 'size']
