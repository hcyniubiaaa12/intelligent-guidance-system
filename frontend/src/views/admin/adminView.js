import { inject, onBeforeUnmount, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from '../../plugins/adminElements'

export const ADMIN_VIEWS = Symbol('adminViews')

// 仅在当前管理布局中保留页码、筛选项。切换页签时仍重新取数，不保留记录、快照和轮询。
export function useListState(initial) {
  const views = inject(ADMIN_VIEWS)
  const path = useRoute().path
  if (!views.has(path)) views.set(path, reactive(initial))
  return views.get(path)
}

export function errText(error) {
  return error?.message || '操作失败，请稍后重试'
}

// 页面已切换、快速筛选或重复刷新时，旧响应不能覆盖新列表或在别的页签弹错。
export function useLatestRequest(request, apply) {
  const loading = ref(false)
  const error = ref('')
  let sequence = 0
  let disposed = false
  onBeforeUnmount(() => {
    disposed = true
    sequence++
  })
  async function load(...args) {
    if (disposed) return
    const seq = ++sequence
    loading.value = true
    error.value = ''
    try {
      const data = await request(...args)
      if (seq !== sequence) return
      apply(data)
      return data
    } catch (e) {
      if (seq !== sequence) return
      error.value = errText(e)
      ElMessage.error(error.value)
    } finally {
      if (seq === sequence) loading.value = false
    }
  }
  return { loading, error, load }
}
