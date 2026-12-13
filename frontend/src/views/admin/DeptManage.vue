<template>
  <section class="a-panel">
    <div class="dm-toolbar">
      <span class="a-panel__hint">共 {{ depts.length }} 个科室</span>
      <button class="a-btn a-btn--ghost" style="margin-left: auto" @click="loadDepts">刷新</button>
      <button class="a-btn" @click="openDeptCreate">新增科室</button>
    </div>

    <el-table v-loading="deptLoading" :data="deptRows" empty-text="暂无科室">
      <el-table-column prop="name" label="科室" min-width="140" />
      <el-table-column prop="location" label="位置" min-width="150">
        <template #default="{ row }">{{ row.location || '—' }}</template>
      </el-table-column>
      <el-table-column label="切片数" width="90">
        <template #default="{ row }">
          <span :title="`${row.docCount} 份文档`">{{ row.chunkCount }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" effect="plain" size="small">
            {{ row.enabled ? '启用中' : '已停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="170">
        <template #default="{ row }">
          <el-button link size="small" @click="openDeptEdit(row)">编辑</el-button>
          <el-button link size="small" @click="toggleDept(row)">
            {{ row.enabled ? '停用' : '启用' }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 科室是全量拉取（列表体量很小），此处只做前端分页 -->
    <el-pagination
      v-model:current-page="deptPage.current"
      :page-size="deptPage.size"
      :page-sizes="PAGE_SIZES"
      :total="depts.length"
      :layout="PAGE_LAYOUT"
      background
      @size-change="onDeptSize"
    />

    <!-- 科室编辑/新增弹窗 -->
    <el-dialog v-model="deptEditVisible" :title="deptForm.id ? '编辑科室' : '新增科室'" width="460px">
      <el-form label-width="80px">
        <el-form-item label="科室名">
          <!-- 下拉给常见科室，但允许手输（allow-create）：硬编码列表是快捷方式不是白名单 -->
          <el-select
            v-model="deptForm.name"
            filterable
            allow-create
            default-first-option
            placeholder="选择常见科室，或直接输入"
            style="width: 100%"
          >
            <el-option v-for="n in COMMON_DEPTS" :key="n" :label="n" :value="n" />
          </el-select>
        </el-form-item>
        <el-form-item label="位置">
          <el-select
            v-model="deptForm.location"
            filterable
            allow-create
            default-first-option
            clearable
            placeholder="选择常见位置，或直接输入（选填）"
            style="width: 100%"
          >
            <el-option v-for="n in COMMON_LOCATIONS" :key="n" :label="n" :value="n" />
          </el-select>
        </el-form-item>
        <el-form-item label="简介">
          <el-input v-model="deptForm.intro" type="textarea" :rows="3" placeholder="选填" />
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="deptForm.enabled" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <div class="a-field__hint">科室名不可重复；停用后不再向患者推荐。</div>
      <template #footer>
        <el-button @click="deptEditVisible = false">取消</el-button>
        <el-button type="primary" :loading="deptSaving" @click="submitDept">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { PAGE_LAYOUT, PAGE_SIZES } from '../../utils/pager'
import { listKbDepts, updateKbDept, createKbDept } from '../../api/admin'

const depts = ref([])
const deptLoading = ref(false)
const deptPage = reactive({ current: 1, size: 10 })
const deptRows = computed(() =>
  depts.value.slice((deptPage.current - 1) * deptPage.size, deptPage.current * deptPage.size)
)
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

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

function onDeptSize(size) {
  deptPage.size = size
  deptPage.current = 1
}

async function loadDepts() {
  deptLoading.value = true
  try {
    depts.value = await listKbDepts()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    deptLoading.value = false
  }
}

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

async function submitDept() {
  deptSaving.value = true
  try {
    const payload = {
      name: deptForm.name,
      location: deptForm.location,
      intro: deptForm.intro,
      enabled: deptForm.enabled
    }
    if (deptForm.id) {
      await updateKbDept(deptForm.id, payload)
      deptEditVisible.value = false
      ElMessage.success('科室已保存')
    } else {
      await createKbDept(payload)
      deptEditVisible.value = false
      ElMessage.success(`已新增科室「${deptForm.name}」`)
      await loadDepts()
      // listAll 按 created_at 升序，新科室排在最后一页：翻过去让它露脸
      deptPage.current = Math.max(1, Math.ceil(depts.value.length / deptPage.size))
      return
    }
    await loadDepts()
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    deptSaving.value = false
  }
}

async function toggleDept(row) {
  const off = row.enabled === 1
  if (off) {
    try {
      await ElMessageBox.confirm(
        `停用「${row.name}」后将不再向患者推荐，已有文档和历史记录不受影响，可随时恢复。`,
        '停用科室',
        { confirmButtonText: '停用', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
  }
  try {
    await updateKbDept(row.id, {
      name: row.name,
      location: row.location,
      intro: row.intro,
      enabled: !off
    })
    ElMessage.success(off ? `已停用 ${row.name}` : `已启用 ${row.name}`)
    await loadDepts()
  } catch (e) {
    ElMessage.error(errText(e))
  }
}

onMounted(loadDepts)
</script>

<style scoped>
.dm-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}
</style>
