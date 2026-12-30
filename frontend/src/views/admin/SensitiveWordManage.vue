<template>
  <ListPanel :loading="wordLoading" @refresh="refresh">
    <template #quick-filter>
      <el-select
        id="word-type"
        v-model="type"
        class="word-type"
        aria-label="词条类型"
        :empty-values="[null, undefined]"
        @change="search"
      >
        <el-option label="全部类型" value="" />
        <el-option label="禁止词" value="banned" />
        <el-option label="观察词" value="watch" />
      </el-select>
    </template>
    <template #actions>
      <Button type="button" class="a-btn" @click="openEditor(false)"><AdminIcon :icon="Plus" />添加词条</Button>
    </template>
    <template #tools>
      <RiskActions :rules="rules" :loading="ruleLoading" :items="moreItems" @select="onMoreAction" />
    </template>

    <el-table :data="words" v-loading="wordLoading" :empty-text="wordError || '暂无词条'" row-key="id">
      <el-table-column prop="word" label="敏感词" min-width="170" />
      <el-table-column label="类型" min-width="100">
        <template #default="{ row }">{{ row.type === 'banned' ? '禁止词' : '观察词' }}</template>
      </el-table-column>
      <el-table-column label="全站累计命中" min-width="140">
        <template #default="{ row }">{{ row.hitCount ?? '—' }}</template>
      </el-table-column>
      <el-table-column label="状态" min-width="90">
        <template #default="{ row }">
          <span :class="row.enabled ? 'a-success' : 'a-muted'">{{ row.enabled ? '启用中' : '已停用' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="232" fixed="right">
        <template #default="{ row }">
          <el-button link :type="row.enabled ? 'warning' : 'success'" :disabled="busy.has(row.id)" @click="change(row, 'toggle')">
            <AdminIcon :icon="row.enabled ? CirclePause : CirclePlay" :size="16" />{{ row.enabled ? '停用' : '启用' }}
          </el-button>
          <el-button v-if="row.type === 'watch'" type="primary" link :disabled="busy.has(row.id)" @click="change(row, 'convert')">
            转禁止词
          </el-button>
          <el-button type="danger" link :disabled="busy.has(row.id)" @click="change(row, 'remove')">
            <AdminIcon :icon="Trash2" :size="16" />删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    <Pager :page="state.page" @go="loadWords" />

    <el-dialog
      v-model="editVisible"
      :title="batch ? '批量导入' : '添加词条'"
      width="480px"
      :close-on-click-modal="false"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      @open-auto-focus="focusEditor"
    >
      <el-form label-width="78px" :disabled="saving" @submit.prevent="submit">
        <el-form-item label="敏感词" required>
          <el-input
            ref="editor"
            v-model="form.text"
            :type="batch ? 'textarea' : 'text'"
            :rows="7"
            :placeholder="batch ? '每行一个词，自动跳过重复词条' : '输入敏感词'"
          />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.type">
            <el-option label="禁止词（命中即拦截）" value="banned" />
            <el-option label="观察词（达到阈值时警告）" value="watch" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="editVisible = false">取消</el-button>
        <el-button type="primary" :disabled="!form.text.trim()" :loading="saving" @click="submit">
          {{ batch ? '导入' : '保存' }}
        </el-button>
      </template>
    </el-dialog>
  </ListPanel>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from '../../plugins/adminElements'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { CirclePause, CirclePlay, Download, Plus, Trash2, Upload } from 'lucide'
import {
  pageWords, addWord, importWords, toggleWord, convertWordToBanned, deleteWord, getSensitiveRules
} from '../../api/admin'
import AdminIcon from './AdminIcon'
import ListPanel from './ListPanel.vue'
import Pager from './Pager.vue'
import RiskActions from './RiskActions.vue'
import { errText, useLatestRequest, useListState } from './adminView'

const rules = ref([])
const { load: loadRules, loading: ruleLoading } = useLatestRequest(getSensitiveRules, data => { rules.value = data })
const state = useListState({ page: { current: 1, size: 10, total: 0 }, type: '' })
const type = ref(state.type)
const words = ref([])
const { loading: wordLoading, error: wordError, load: loadWords } = useLatestRequest(
  (current = state.page.current) => pageWords({ current, size: state.page.size, type: state.type || undefined }),
  data => {
    words.value = data.records
    state.page.current = data.current
    state.page.total = data.total
  }
)
function search() {
  words.value = []
  state.page.current = 1
  state.type = type.value || ''
  loadWords(1)
}
function reset() {
  type.value = ''
  search()
}
function refresh() {
  return Promise.all([loadWords(), loadRules()])
}

const editVisible = ref(false)
const editor = ref(null)
const saving = ref(false)
const batch = ref(false)
const form = reactive({ text: '', type: 'banned' })
function focusEditor() {
  requestAnimationFrame(() => editor.value?.focus())
}
function openEditor(multiple) {
  batch.value = multiple
  form.text = ''
  form.type = state.type || 'banned'
  editVisible.value = true
}

async function submit() {
  if (saving.value || !form.text.trim()) return
  saving.value = true
  try {
    if (batch.value) {
      const result = await importWords({ text: form.text, type: form.type })
      ElMessage.success(`导入 ${result.imported} 条，跳过重复 ${result.skipped} 条`)
    } else {
      await addWord({ word: form.text.trim(), type: form.type })
      ElMessage.success('词条已添加')
    }
    editVisible.value = false
    if (state.type && state.type !== form.type) reset()
    else loadWords(1)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    saving.value = false
  }
}

const busy = reactive(new Set())
async function change(row, action) {
  if (busy.has(row.id)) return
  const targets = {
    toggle: {
      title: row.enabled ? '停用' : '启用', request: toggleWord,
      message: row.enabled ? `停用「${row.word}」后将不再检查该词，可随时重新启用。` : ''
    },
    convert: {
      title: '转为禁止词', request: convertWordToBanned,
      message: `「${row.word}」转为禁止词后，启用时将拦截命中的发言。此处不能直接转回观察词。`
    },
    remove: {
      title: '删除', request: deleteWord,
      message: `删除「${row.word}」后将停止检查该词，重新添加可恢复词条并保留原命中计数。`
    }
  }
  const { title, request, message } = targets[action]
  busy.add(row.id)
  try {
    if (message) {
      await ElMessageBox.confirm(message, action === 'convert' ? title : title + '词条', {
        confirmButtonText: title, cancelButtonText: '取消', type: 'warning'
      })
    }
    await request(row.id)
    ElMessage.success('已' + title)
    const leavesList = action === 'remove' || (action === 'convert' && state.type === 'watch')
    const previous = leavesList && words.value.length === 1 && state.page.current > 1
    await loadWords(previous ? state.page.current - 1 : state.page.current)
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(errText(e))
  } finally {
    busy.delete(row.id)
  }
}

const exporting = ref(false)
const moreItems = computed(() => [
  { key: 'import', label: '批量导入', icon: Upload },
  { key: 'export', label: exporting.value ? '导出中…' : '导出备份', icon: Download, disabled: exporting.value }
])
function onMoreAction(key) {
  if (key === 'import') openEditor(true)
  if (key === 'export') exportWords()
}
async function exportWords() {
  if (exporting.value) return
  exporting.value = true
  try {
    // 备份覆盖整个词库，不因当前列表筛选或单页条数而截断。
    const lines = []
    let current = 1
    let pages
    do {
      const data = await pageWords({ current, size: 500 })
      lines.push(...data.records.map(w => w.word))
      pages = data.pages ?? Math.ceil(data.total / 500)
      current++
    } while (current <= pages)
    const blob = new Blob([lines.join('\n')], { type: 'text/plain;charset=utf-8' })
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = 'sensitive-words-backup.txt'
    a.click()
    URL.revokeObjectURL(a.href)
    ElMessage.success(`已导出 ${lines.length} 条`)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    exporting.value = false
  }
}

onMounted(() => {
  refresh()
  window.addEventListener('focus', refresh)
})
onBeforeUnmount(() => window.removeEventListener('focus', refresh))
defineExpose({ refresh })
</script>

<style scoped>
.word-type { width: 144px; }
</style>
