<template>
  <ListPanel toolbar-class="dm-toolbar" :loading="deptLoading" @search="search" @reset="reset" @refresh="loadDepts">
    <template #filters>
      <div class="a-query__field">
        <label for="dept-name">科室名称</label>
        <el-input id="dept-name" v-model="filters.name" placeholder="请输入科室名称" clearable @clear="search" />
      </div>
      <div class="a-query__field">
        <label for="dept-status">状态</label>
        <el-select id="dept-status" v-model="filters.status" placeholder="全部状态" clearable @change="search">
          <el-option label="启用中" value="1" />
          <el-option label="已停用" value="0" />
        </el-select>
      </div>
    </template>
    <template #actions>
      <Button class="a-btn a-btn--soft" type="button" @click="openDeptCreate">
        <AdminIcon :icon="Plus" />新增科室
      </Button>
    </template>

    <el-table v-loading="deptLoading" :data="deptRows" row-key="id" :empty-text="emptyText">
      <el-table-column prop="name" label="科室名称" min-width="168" />
      <el-table-column label="位置" min-width="175">
        <template #default="{ row }">{{ row.location || '—' }}</template>
      </el-table-column>
      <el-table-column label="文档数" min-width="95">
        <template #default="{ row }">{{ row.docCount ?? '—' }}</template>
      </el-table-column>
      <el-table-column label="切片数" min-width="95">
        <template #default="{ row }">{{ row.chunkCount ?? '—' }}</template>
      </el-table-column>
      <el-table-column label="状态" min-width="94">
        <template #default="{ row }">
          <span :class="row.enabled ? 'a-success' : 'a-muted'">{{ row.enabled ? '启用中' : '已停用' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="226">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDeptEdit(row)"><AdminIcon :icon="SquarePen" :size="16" />编辑</el-button>
          <el-button link type="primary" @click="router.push({ path: '/admin/kb', query: { deptId: row.id } })">
            <AdminIcon :icon="FileText" :size="16" />文档
          </el-button>
          <el-button link :type="row.enabled ? 'warning' : 'success'" :disabled="busy.has(row.id)" @click="toggleDept(row)">
            <AdminIcon :icon="row.enabled ? CirclePause : CirclePlay" :size="16" />{{ row.enabled ? '停用' : '启用' }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    <Pager :page="deptPage" :total="filtered.length" @go="deptPage.current = $event" />

    <el-dialog v-model="deptEditVisible" :title="deptForm.id ? '编辑科室' : '新增科室'" width="480px" :close-on-click-modal="false">
      <el-form label-width="76px" :disabled="deptSaving" @submit.prevent="submitDept">
        <el-form-item label="科室名" required>
          <el-select
            v-model="deptForm.name"
            filterable
            allow-create
            default-first-option
            placeholder="选择常见科室，或直接输入"
          >
            <el-option v-for="n in COMMON_DEPTS" :key="n" :label="n" :value="n" />
          </el-select>
        </el-form-item>
        <el-form-item label="位置">
          <el-select v-model="deptForm.location" filterable allow-create default-first-option clearable placeholder="选择或输入位置">
            <el-option v-for="n in COMMON_LOCATIONS" :key="n" :label="n" :value="n" />
          </el-select>
        </el-form-item>
        <el-form-item label="简介">
          <el-input v-model="deptForm.intro" type="textarea" :rows="3" placeholder="请输入科室简介" />
        </el-form-item>
        <el-form-item label="状态">
          <AdminSwitch v-model="deptForm.enabled" label="启用科室" :disabled="deptSaving" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="deptSaving" @click="deptEditVisible = false">取消</el-button>
        <el-button type="primary" :loading="deptSaving" :disabled="!deptForm.name.trim()" @click="submitDept">保存</el-button>
      </template>
    </el-dialog>
  </ListPanel>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from '../../plugins/adminElements'
import { Button } from '@animate-ui/vue/primitives/buttons/button'
import { CirclePause, CirclePlay, FileText, Plus, SquarePen } from 'lucide'
import { listKbDepts, updateKbDept, createKbDept } from '../../api/admin'
import { errText, useLatestRequest, useListState } from './adminView'
import AdminIcon from './AdminIcon'
import AdminSwitch from './AdminSwitch.vue'
import ListPanel from './ListPanel.vue'
import Pager from './Pager.vue'

const router = useRouter()
const depts = ref([])
const { deptPage, applied } = useListState({
  deptPage: { current: 1, size: 10 },
  applied: { name: '', status: '' }
})
const filters = reactive({ ...applied })
const filtered = computed(() => depts.value.filter(d =>
  (!applied.name || d.name.toLowerCase().includes(applied.name.toLowerCase())) &&
  (!applied.status || String(d.enabled) === applied.status)
))
const deptRows = computed(() =>
  filtered.value.slice((deptPage.current - 1) * deptPage.size, deptPage.current * deptPage.size)
)
const { loading: deptLoading, error, load: loadDepts } = useLatestRequest(listKbDepts, data => {
  depts.value = data
  clampPage()
})
const emptyText = computed(() => error.value || (depts.value.length ? '未找到匹配的科室' : '暂无科室'))
function clampPage() {
  deptPage.current = Math.min(deptPage.current, Math.max(1, Math.ceil(filtered.value.length / deptPage.size)))
}
function search() {
  applied.name = filters.name.trim()
  applied.status = filters.status || ''
  deptPage.current = 1
}
function reset() {
  filters.name = ''
  filters.status = ''
  search()
}

const busy = reactive(new Set())
const deptEditVisible = ref(false)
const deptSaving = ref(false)
const deptForm = reactive({ id: '', name: '', location: '', intro: '', enabled: true })

// 新增/编辑科室的快捷选项：常见值配合 allow-create 仍可手输名单外的科室
const COMMON_DEPTS = [
  '心血管内科', '呼吸内科', '消化内科', '神经内科', '内分泌科', '肾内科',
  '普外科', '骨科', '泌尿外科', '皮肤科', '眼科', '耳鼻喉科',
  '口腔科', '妇科', '产科', '儿科', '急诊科', '肿瘤科',
  '感染科', '精神心理科', '康复医学科', '中医科'
]
const COMMON_LOCATIONS = [
  '门诊楼 1F 东区', '门诊楼 1F 西区', '门诊楼 2F 东区', '门诊楼 2F 西区',
  '门诊楼 3F 东区', '门诊楼 3F 西区', '门诊楼 4F 东区', '门诊楼 4F 西区',
  '急诊楼 1F', '医技楼 1F'
]

function openDeptEdit(row) {
  Object.assign(deptForm, {
    id: row.id,
    name: row.name,
    location: row.location || '',
    intro: row.intro || '',
    enabled: row.enabled === 1
  })
  deptEditVisible.value = true
}

function openDeptCreate() {
  Object.assign(deptForm, { id: '', name: '', location: '', intro: '', enabled: true })
  deptEditVisible.value = true
}

async function confirmDisable(name) {
  try {
    await ElMessageBox.confirm(
      `停用「${name}」后将不再向患者推荐，已有文档和历史记录不受影响，可随时恢复。`,
      '停用科室', { confirmButtonText: '停用', cancelButtonText: '取消', type: 'warning' }
    )
    return true
  } catch {
    return false
  }
}

async function submitDept() {
  if (deptSaving.value || !deptForm.name.trim()) return
  const { id, name, location, intro, enabled } = deptForm
  const previous = depts.value.find(d => d.id === id)
  if (previous?.enabled && !enabled && !(await confirmDisable(previous.name))) return
  deptSaving.value = true
  try {
    const payload = { name: name.trim(), location: location || '', intro, enabled }
    if (id) await updateKbDept(id, payload)
    else await createKbDept(payload)
    deptEditVisible.value = false
    ElMessage.success(id ? '科室已保存' : `已新增科室「${payload.name}」`)
    if (!id) reset()
    await loadDepts()
    if (!id) deptPage.current = Math.max(1, Math.ceil(depts.value.length / deptPage.size))
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    deptSaving.value = false
  }
}

async function toggleDept(row) {
  if (busy.has(row.id) || (row.enabled && !(await confirmDisable(row.name)))) return
  busy.add(row.id)
  try {
    await updateKbDept(row.id, {
      name: row.name, location: row.location, intro: row.intro, enabled: !row.enabled
    })
    ElMessage.success(row.enabled ? `已停用 ${row.name}` : `已启用 ${row.name}`)
    await loadDepts()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    busy.delete(row.id)
  }
}

onMounted(loadDepts)
defineExpose({ refresh: loadDepts })
</script>
