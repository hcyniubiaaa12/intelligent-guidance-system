<template>
  <el-dialog
    v-model="visible"
    title="上传文档"
    width="536px"
    :close-on-click-modal="false"
    :close-on-press-escape="!uploading"
    :show-close="!uploading"
  >
    <el-form label-width="84px" :disabled="uploading">
      <el-form-item label="所属科室" required>
        <el-select v-model="uploadForm.deptId" placeholder="选择科室" filterable>
          <el-option
            v-for="d in enabledDepts"
            :key="d.id"
            :label="d.name"
            :value="d.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="文档标题">
        <el-input v-model="uploadForm.title" placeholder="留空则用文件名" />
      </el-form-item>
      <el-form-item label="文件" required>
        <el-upload
          ref="uploadRef"
          class="kb-upload"
          drag
          :auto-upload="false"
          :limit="1"
          :show-file-list="false"
          :accept="ACCEPT"
          :on-change="onFileChange"
          :on-exceed="onFileExceed"
        >
          <div v-if="uploadFile" class="kb-file">
            <AdminIcon :icon="FileText" :size="22" />
            <span :title="uploadFile.name">{{ uploadFile.name }}</span>
            {{ uploadFileSize }}
            <button type="button" class="a-icon-btn" aria-label="移除文件" :disabled="uploading" @click.stop="removeUploadFile">
              <AdminIcon :icon="X" />
            </button>
          </div>
          <template v-else>
            <AdminIcon :icon="CloudUpload" :size="38" />
            <p>拖入文件或点击选择</p>
          </template>
        </el-upload>
        <p v-if="fileError" class="a-form-error" role="alert">{{ fileError }}</p>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="uploading" @click="visible = false">取消</el-button>
      <el-button
        type="primary"
        :loading="uploading"
        :disabled="!uploadFile || !uploadForm.deptId || !!fileError"
        @click="submitUpload"
      >开始入库</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from '../../plugins/adminElements'
import { ElUpload } from 'element-plus/es/components/upload/index'
import 'element-plus/es/components/upload/style/css'
import { CloudUpload, FileText, X } from 'lucide'
import { uploadKbDoc } from '../../api/admin'
import { errText } from './adminView'
import AdminIcon from './AdminIcon'

const props = defineProps({ depts: Array, deptId: String })
const emit = defineEmits(['uploaded'])
const enabledDepts = computed(() => (props.depts || []).filter(d => d.enabled))
const visible = ref(false)
const uploading = ref(false)
const uploadRef = ref(null)
const uploadFile = ref(null)
const uploadForm = reactive({ deptId: '', title: '' })
const ACCEPT = '.pdf,.docx,.png,.txt,.md,.html'
const MAX_BYTES = 50 * 1024 * 1024

function open() {
  const matched = enabledDepts.value.find(d => d.id === props.deptId)
  uploadForm.deptId = (matched || enabledDepts.value[0])?.id || ''
  uploadForm.title = ''
  removeUploadFile()
  visible.value = true
}

function onFileChange(file) {
  uploadFile.value = file.raw || null
}
const fileError = computed(() => {
  const file = uploadFile.value
  if (!file) return ''
  if (file.size > MAX_BYTES) return '文件超过 50 MB，请选择较小的文件'
  if (!ACCEPT.split(',').some(ext => file.name.toLowerCase().endsWith(ext))) {
    return '请选择 PDF、DOCX、PNG、TXT、MD 或 HTML 文件'
  }
  return ''
})
const uploadFileSize = computed(() => {
  const file = uploadFile.value
  if (!file) return ''
  const mb = file.size / 1024 / 1024
  return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.max(1, Math.round(file.size / 1024))} KB`
})

function removeUploadFile() {
  uploadFile.value = null
  uploadRef.value?.clearFiles()
}

function onFileExceed(files) {
  uploadRef.value.clearFiles()
  uploadRef.value.handleStart(files[0])
}

async function submitUpload() {
  if (uploading.value || fileError.value || !uploadFile.value || !uploadForm.deptId) return
  uploading.value = true
  try {
    const res = await uploadKbDoc(uploadFile.value, uploadForm.deptId, uploadForm.title)
    visible.value = false
    emit('uploaded', { deptId: uploadForm.deptId, docId: res?.docId })
    ElMessage.success('已提交入库')
  } catch (e) {
    ElMessage.error(errText(e))
  } finally {
    uploading.value = false
  }
}

defineExpose({ open })
</script>

<style scoped>
.kb-upload, .kb-upload :deep(.el-upload) { width: 100%; }
.kb-upload :deep(.el-upload-dragger) {
  padding: 28px 18px;
  background: var(--wash-accent);
  border-color: #91bdf7;
  color: var(--blue);
  font-size: var(--a-text-size);
}
.kb-upload :deep(.el-upload-dragger:hover), .kb-upload :deep(.is-dragover) { border-color: var(--blue); }
.kb-file { display: flex; width: 100%; gap: 10px; align-items: center; }
.kb-file span { flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; text-align: left; }
</style>
