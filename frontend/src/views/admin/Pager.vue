<template>
  <el-pagination
    :layout="PAGE_LAYOUT"
    :current-page="page.current"
    :page-size="page.size"
    :page-sizes="PAGE_SIZES"
    :pager-count="5"
    :total="total ?? page.total"
    background
    @current-change="$emit('go', $event)"
    @size-change="changeSize"
  />
</template>

<script setup>
import { PAGE_LAYOUT, PAGE_SIZES, applySizeChange } from '../../utils/pager'

const props = defineProps({
  page: { type: Object, required: true },
  total: { type: Number, default: undefined }
})
const emit = defineEmits(['go'])

// 先回到首页再加载，避免组件自动修正页码时发起第二次请求。
function changeSize(size) {
  applySizeChange(props.page, size, () => emit('go', 1))
}
</script>
