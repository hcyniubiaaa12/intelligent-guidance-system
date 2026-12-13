<template>
  <section class="a-panel">
    <div class="sw-toolbar">
      <span class="a-panel__hint">共 {{ wordPage.total }} 条敏感词</span>
      <div class="a-table__ops" style="margin-left: auto">
        <el-button type="primary" size="small" @click="openAdd">添加词条</el-button>
        <el-button size="small" @click="openImport">批量导入</el-button>
        <el-button size="small" @click="exportWords">导出备份</el-button>
        <el-button size="small" :icon="Refresh" :loading="wordLoading" @click="loadWords()">刷新</el-button>
      </div>
    </div>

    <!-- 当前风控规则只读摘要 + 跳转到统一配置页 -->
    <div class="a-strip">
      <span class="a-strip__title">处置规则</span>
      <span class="a-strip__desc">
        <template v-if="ruleLoading">加载中…</template>
        <template v-else-if="!rules.length">按默认风控阈值执行</template>
        <template v-else>{{ ruleHint }}</template>
      </span>
      <div class="a-strip__ops">
        <button type="button" class="a-btn a-btn--soft a-btn--sm" @click="goSensitiveConfig">
          <el-icon><Setting /></el-icon>
          前往配置
        </button>
      </div>
    </div>

    <el-table :data="words" v-loading="wordLoading" empty-text="词库为空">
      <el-table-column prop="word" label="词" min-width="140" />
      <el-table-column label="类型" width="90">
        <template #default="{ row }">
          <el-tag :type="row.type === 'banned' ? 'warning' : 'info'" size="small">
            {{ row.type === 'banned' ? '禁止词' : '观察词' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="hitCount" label="全站累计命中" width="126" />
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" effect="plain" size="small">
            {{ row.enabled ? '启用中' : '已停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="180">
        <template #default="{ row }">
          <el-button link size="small" @click="onToggle(row)">
            {{ row.enabled ? '停用' : '启用' }}
          </el-button>
          <el-button v-if="row.type === 'watch'" type="primary" link size="small" @click="onConvert(row)">
            转禁止词
          </el-button>
          <el-button type="danger" link size="small" @click="onDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-model:current-page="wordPage.current"
      :page-size="wordPage.size"
      :page-sizes="PAGE_SIZES"
      :total="wordPage.total"
      :layout="PAGE_LAYOUT"
      background
      @current-change="loadWords"
      @size-change="onWordSize"
    />

    <!-- 添加词条弹窗 -->
    <el-dialog v-model="addVisible" title="添加词条" width="420px">
      <el-form label-width="72px">
        <el-form-item label="敏感词">
          <el-input v-model="wordForm.word" placeholder="输入敏感词" @keyup.enter="submitAdd" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="wordForm.type" style="width: 100%">
            <el-option label="禁止词（命中即拦截）" value="banned" />
            <el-option label="观察词（命中只记录）" value="watch" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="addVisible = false">取消</el-button>
        <el-button type="primary" @click="submitAdd">保存</el-button>
      </template>
    </el-dialog>

    <!-- 批量导入弹窗 -->
    <el-dialog v-model="importVisible" title="批量导入" width="480px">
      <el-input
        v-model="importText"
        type="textarea"
        :rows="7"
        placeholder="每行一个词，自动去重并跳过已有词条"
      />
      <el-form label-width="72px" style="margin-top: 12px">
        <el-form-item label="导入类型">
          <el-select v-model="importType" style="width: 100%">
            <el-option label="禁止词（命中即拦截）" value="banned" />
            <el-option label="观察词（命中只记录）" value="watch" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="importVisible = false">取消</el-button>
        <el-button type="primary" @click="submitImport">导入</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Setting } from '@element-plus/icons-vue'
import { PAGE_LAYOUT, PAGE_SIZES, applySizeChange } from '../../utils/pager'
import {
  pageWords, addWord, importWords, toggleWord, convertWordToBanned, deleteWord, getSensitiveRules
} from '../../api/admin'

const router = useRouter()

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

function goSensitiveConfig() {
  router.push('/admin/config/sensitive')
}

// 聚焦、翻页和手动刷新可能同时发起请求，只接收最后一次响应
function useLatestRequest(request, apply) {
  const loading = ref(false)
  let sequence = 0
  async function load(...args) {
    const seq = ++sequence
    loading.value = true
    try {
      const data = await request(...args)
      if (seq === sequence) apply(data)
    } catch (e) {
      if (seq === sequence) ElMessage.error(errText(e))
    } finally {
      if (seq === sequence) loading.value = false
    }
  }
  return { loading, load }
}

// —— 处置规则（只读展示，配置在系统配置页） ——
const rules = ref([])
const ruleLoading = ref(false)

function ruleValue(key, fallback) {
  const rule = rules.value.find((r) => r.key === key)
  return rule ? Number(rule.value) : fallback
}

const ruleHint = computed(() => {
  const w = ruleValue('sensitive.window.minutes', 60)
  if (!rules.value.length) return `按近 ${w} 分钟统计`
  return `近 ${w} 分钟：禁止词 ${ruleValue('sensitive.banned.warn.count', 10)} 次警告 / `
    + `${ruleValue('sensitive.banned.mute.count', 30)} 次禁言（禁言 ${ruleValue('sensitive.mute.minutes', 60)} 分钟）；`
    + `观察词 ${ruleValue('sensitive.watch.warn.count', 25)} 次警告`
})

async function loadRules() {
  ruleLoading.value = true
  try {
    rules.value = await getSensitiveRules()
  } catch {
    rules.value = []
  } finally {
    ruleLoading.value = false
  }
}

// —— 敏感词库 ——
const words = ref([])
const wordPage = reactive({ current: 1, size: 10, total: 0 })
const { loading: wordLoading, load: loadWords } = useLatestRequest(
  (current = wordPage.current) => pageWords({ current, size: wordPage.size }),
  (data) => {
    words.value = data.records
    wordPage.current = data.current
    wordPage.total = data.total
  }
)

const addVisible = ref(false)
const importVisible = ref(false)
const wordForm = reactive({ word: '', type: 'banned' })
const importText = ref('')
const importType = ref('banned')

function openAdd() {
  wordForm.word = ''
  wordForm.type = 'banned'
  addVisible.value = true
}

function openImport() {
  importText.value = ''
  importType.value = 'banned'
  importVisible.value = true
}

function onWordSize(size) {
  applySizeChange(wordPage, size, () => loadWords(1))
}

async function submitAdd() {
  if (!wordForm.word.trim()) {
    ElMessage.warning('请输入敏感词')
    return
  }
  try {
    await addWord({ word: wordForm.word.trim(), type: wordForm.type })
    ElMessage.success('词条已添加')
    addVisible.value = false
    loadWords(1)
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function submitImport() {
  if (!importText.value.trim()) {
    ElMessage.warning('请粘贴要导入的内容')
    return
  }
  try {
    const r = await importWords({ text: importText.value, type: importType.value })
    ElMessage.success(`导入 ${r.imported} 条，跳过重复 ${r.skipped} 条`)
    importVisible.value = false
    loadWords(1)
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function onToggle(w) {
  try {
    await toggleWord(w.id)
    w.enabled = w.enabled ? 0 : 1
    ElMessage.success(w.enabled ? '已启用' : '已停用')
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function onConvert(w) {
  try {
    await convertWordToBanned(w.id)
    w.type = 'banned'
    ElMessage.success('已转为禁止词')
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function onDelete(w) {
  try {
    await ElMessageBox.confirm(`删除敏感词「${w.word}」？`, '删除词条', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning'
    })
    await deleteWord(w.id)
    ElMessage.success('已删除')
    loadWords(wordPage.current)
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(errText(e))
  }
}

async function exportWords() {
  try {
    const data = await pageWords({ current: 1, size: 9999 })
    const lines = data.records.map((w) => w.word).join('\n')
    const blob = new Blob([lines], { type: 'text/plain;charset=utf-8' })
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = 'sensitive-words-backup.txt'
    a.click()
    URL.revokeObjectURL(a.href)
    ElMessage.success(`已导出 ${data.records.length} 条`)
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

function onFocusRefresh() {
  loadWords()
  loadRules()
}

onMounted(() => {
  loadRules()
  loadWords()
  window.addEventListener('focus', onFocusRefresh)
})

onBeforeUnmount(() => window.removeEventListener('focus', onFocusRefresh))
</script>

<style scoped>
.sw-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}
</style>
