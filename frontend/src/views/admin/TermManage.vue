<template>
  <section class="a-panel">
    <div class="tm-toolbar">
      <el-input
        v-model="termQuery.keyword"
        placeholder="请输入术语"
        clearable
        style="width: 180px"
        @keyup.enter="searchTerms"
        @clear="searchTerms"
      />
      <el-select
        v-model="termQuery.source"
        clearable
        placeholder="全部来源"
        style="width: 140px"
        @change="searchTerms"
      >
        <el-option label="模型抽取" value="llm_extract" />
        <el-option label="人工维护" value="manual" />
      </el-select>
      <el-select
        v-model="termQuery.enabled"
        clearable
        placeholder="全部状态"
        style="width: 130px"
        @change="searchTerms"
      >
        <el-option label="已生效" :value="true" />
        <el-option label="未生效" :value="false" />
      </el-select>
      <button class="a-btn" @click="searchTerms">查询</button>
      <div class="tm-toolbar__right">
        <span class="a-panel__hint">共 {{ termPage.total }} 条</span>
        <button type="button" class="a-btn a-btn--ghost tm-settings-btn" @click="goTermConfig">
          <el-icon><Setting /></el-icon>
          术语设置
        </button>
        <button type="button" class="a-btn" @click="openTermCreate">新增术语</button>
      </div>
    </div>

    <!-- 有待确认术语时展示快捷处理条 -->
    <div v-if="termPendingCount > 0" class="tm-pending">
      <span class="a-panel__hint">
        有 <b>{{ termPendingCount }}</b> 条新抽取术语待确认
      </span>
      <div class="tm-pending__actions">
        <button class="a-btn a-btn--soft a-btn--sm" @click="filterPendingTerms">
          只看待确认
        </button>
        <button
          class="a-btn a-btn--sm"
          :disabled="termBatchEnabling"
          @click="onBatchEnable"
        >
          {{ termBatchEnabling ? '启用中…' : '全部启用' }}
        </button>
      </div>
    </div>

    <el-table v-loading="termLoading" :data="terms" empty-text="暂无术语">
      <el-table-column prop="term" label="术语" min-width="160" />
      <el-table-column label="类型" width="100">
        <template #default="{ row }">
          <el-tag effect="plain" size="small">{{ termTypeLabel(row.type) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="来源" width="120">
        <template #default="{ row }">
          {{ row.source === 'llm_extract' ? '模型抽取' : '人工维护' }}
        </template>
      </el-table-column>
      <!-- 来源追溯：只记首次抽到该词的文档；文档删除后术语不跟着消失，显示「文档已删除」 -->
      <el-table-column label="来源文档" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <template v-if="row.source === 'llm_extract'">
            {{ row.docTitle || (row.docId ? '文档已删除' : '—') }}
          </template>
          <template v-else>—</template>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <!-- 两种"未生效"必须分开：区分模型待确认与人工停用 -->
          <el-tag v-if="row.enabled" type="success" effect="plain" size="small">已生效</el-tag>
          <el-tag v-else-if="row.source === 'llm_extract'" type="warning" effect="plain" size="small">
            待确认
          </el-tag>
          <el-tag v-else effect="plain" size="small">已停用</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="200">
        <template #default="{ row }">
          <el-button link size="small" @click="openTermEdit(row)">编辑</el-button>
          <el-button link size="small" @click="onToggleTerm(row)">
            {{ row.enabled ? '停用' : '确认启用' }}
          </el-button>
          <el-button type="danger" link size="small" @click="onDeleteTerm(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-model:current-page="termPage.current"
      :page-size="termPage.size"
      :page-sizes="PAGE_SIZES"
      :total="termPage.total"
      :layout="PAGE_LAYOUT"
      background
      @current-change="loadTerms"
      @size-change="onTermSize"
    />

    <!-- 术语弹窗（新增与编辑共用一份表单状态：标题按是否带 id 切换） -->
    <el-dialog v-model="termEditVisible" :title="termForm.id ? '编辑术语' : '新增术语'" width="420px">
      <el-form label-width="80px">
        <el-form-item label="术语">
          <el-input v-model="termForm.term" placeholder="2–20 个字，不含空格或换行" @keyup.enter="submitTerm" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="termForm.type" style="width: 100%">
            <el-option label="部位" value="part" />
            <el-option label="症状" value="symptom" />
          </el-select>
        </el-form-item>
      </el-form>
      <div v-if="!termForm.id" class="a-field__hint">
        新增后自动启用，同词可分属「部位」与「症状」。
      </div>
      <template #footer>
        <el-button @click="termEditVisible = false">取消</el-button>
        <el-button type="primary" :loading="termSaving" @click="submitTerm">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Setting } from '@element-plus/icons-vue'
import { PAGE_LAYOUT, PAGE_SIZES, applySizeChange } from '../../utils/pager'
import {
  pageKbTerms, toggleKbTerm, createKbTerm, updateKbTerm, deleteKbTerm, batchEnableKbTerms
} from '../../api/admin'

const router = useRouter()

const terms = ref([])
const termLoading = ref(false)
const termQuery = reactive({ keyword: '', enabled: '', source: '' })
const termPage = reactive({ current: 1, size: 10, total: 0 })
/** 「待确认」条数：模型抽取且未生效，与筛选无关 */
const termPendingCount = ref(0)
const termBatchEnabling = ref(false)

const termEditVisible = ref(false)
const termSaving = ref(false)
const termForm = reactive({ id: '', term: '', type: 'symptom' })

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

function termTypeLabel(type) {
  return type === 'part' ? '部位' : '症状'
}

function goTermConfig() {
  router.push({ path: '/admin/config/kb', hash: '#kb-term' })
}

async function loadTerms() {
  termLoading.value = true
  try {
    const data = await pageKbTerms({
      page: termPage.current,
      size: termPage.size,
      keyword: termQuery.keyword || undefined,
      enabled: termQuery.enabled === '' ? undefined : termQuery.enabled,
      source: termQuery.source || undefined
    })
    terms.value = data.records || []
    termPage.total = data.total || 0
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    termLoading.value = false
  }
  try {
    const pending = await pageKbTerms({
      page: 1, size: 1, source: 'llm_extract', enabled: false
    })
    termPendingCount.value = pending.total || 0
  } catch {
    // 计数失败不影响列表本身，保持上一次的值
  }
}

function searchTerms() {
  termPage.current = 1
  loadTerms()
}

function onTermSize(size) {
  applySizeChange(termPage, size, loadTerms)
}

function filterPendingTerms() {
  Object.assign(termQuery, { keyword: '', source: 'llm_extract', enabled: false })
  termPage.current = 1
  loadTerms()
}

async function onToggleTerm(row) {
  try {
    const updated = await toggleKbTerm(row.id)
    row.enabled = updated.enabled
    ElMessage.success(updated.enabled ? `已启用「${row.term}」` : `已停用「${row.term}」`)
    await loadTerms()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function onDeleteTerm(row) {
  try {
    await ElMessageBox.confirm(
      `确认删除术语「${row.term}」？历史记录不受影响，后续可重新添加。`,
      '删除术语',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await deleteKbTerm(row.id)
    if (terms.value.length === 1 && termPage.current > 1) {
      termPage.current -= 1
    }
    await loadTerms()
    ElMessage.success(`已删除「${row.term}」`)
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

async function onBatchEnable() {
  const ids = []
  for (let page = 1; ; page++) {
    const data = await pageKbTerms({
      page, size: 100, source: 'llm_extract', enabled: false
    })
    ids.push(...(data.records || []).map((t) => t.id))
    if (ids.length >= (data.total || 0) || !(data.records || []).length) break
  }
  if (!ids.length) {
    ElMessage.warning('没有待确认的术语')
    await loadTerms()
    return
  }
  try {
    await ElMessageBox.confirm(
      `确认启用全部 ${ids.length} 条待确认术语？启用后立即生效。`,
      '全部启用',
      { confirmButtonText: '全部启用', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  termBatchEnabling.value = true
  try {
    const count = await batchEnableKbTerms(ids)
    Object.assign(termQuery, { keyword: '', enabled: '', source: '' })
    termPage.current = 1
    await loadTerms()
    ElMessage.success(`已启用 ${count} 条术语`)
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    termBatchEnabling.value = false
  }
}

function openTermCreate() {
  Object.assign(termForm, { id: '', term: '', type: 'symptom' })
  termEditVisible.value = true
}

function openTermEdit(row) {
  Object.assign(termForm, { id: row.id, term: row.term, type: row.type })
  termEditVisible.value = true
}

async function submitTerm() {
  termSaving.value = true
  try {
    if (termForm.id) {
      const updated = await updateKbTerm(termForm.id, { term: termForm.term, type: termForm.type })
      termEditVisible.value = false
      await loadTerms()
      ElMessage.success(`已保存「${updated.term}」`)
    } else {
      const created = await createKbTerm({ term: termForm.term, type: termForm.type })
      termEditVisible.value = false
      Object.assign(termQuery, { keyword: '', enabled: '', source: '' })
      termPage.current = 1
      await loadTerms()
      ElMessage.success(`已新增「${created.term}」`)
    }
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    termSaving.value = false
  }
}

onMounted(loadTerms)
</script>

<style scoped>
.tm-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.tm-toolbar__right {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
}
.tm-settings-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.tm-pending {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  padding: 9px 14px;
  background: var(--wash);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
}
.tm-pending .a-panel__hint b {
  color: var(--warn);
}
.tm-pending__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
  flex-shrink: 0;
}
</style>
