import { h } from 'vue'
import {
  ArrowLeft,
  RotateCcw,
  MoveRight,
  ArrowRight,
  ArrowUp,
  ArrowUpRight,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  MapPin,
  MoveHorizontal,
  Rotate3d,
  Search,
  X
} from 'lucide'

const icons = {
  ArrowLeft,
  RotateCcw,
  MoveRight,
  ArrowRight,
  ArrowUp,
  ArrowUpRight,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  MapPin,
  MoveHorizontal,
  Rotate3d,
  Search,
  X
}
export const Icon = {
  props: { name: String, size: { type: [Number, String], default: 19 } },
  setup: (props) => () => {
    const [tag, attrs, paths] = icons[props.name]
    return h(
      tag,
      { ...attrs, width: props.size, height: props.size, 'stroke-width': 1.65, 'aria-hidden': 'true' },
      paths.map(([kind, params]) => h(kind, params))
    )
  }
}
