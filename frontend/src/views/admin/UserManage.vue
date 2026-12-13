<template>
  <section class="a-panel">
    <div class="a-table__ops" style="margin-bottom: 12px">
      <el-input
        v-model="userQuery"
        placeholder="搜索用户名 / 昵称"
        clearable
        style="width: 240px"
        @keyup.enter="loadUsers(1)"
        @clear="loadUsers(1)"
      >
        <template #prefix>
          <el-icon><Search /></el-icon>
        </template>
      </el-input>
      <el-button type="primary" size="small" @click="loadUsers(1)">搜索</el-button>
      <el-button size="small" :icon="Refresh" :loading="userLoading" @click="loadUsers()">刷新</el-button>
    </div>

    <div class="a-strip">
      <span class="a-strip__title">判定口径</span>
      <span class="a-strip__desc">{{ ruleHint }}</span>
      <div class="a-strip__ops">
        <button type="button" class="a-btn a-btn--soft a-btn--sm" @click="goSensitiveConfig">
          <el-icon><Setting /></el-icon>
          前往配置
        </button>
      </div>
    </div>

    <el-table :data="users" v-loading="userLoading" empty-text="无匹配账号">
      <el-table-column prop="username" label="用户名" min-width="110" />
      <el-table-column prop="nickname" label="昵称" min-width="90" />
      <el-table-column label="角色" width="80">
        <template #default="{ row }">
          <el-tag :type="row.role === 'admin' ? 'primary' : 'info'" effect="plain" size="small">
            {{ row.role }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 'normal' ? 'success' : 'warning'" size="small">
            {{ row.status === 'normal' ? '正常' : '已封禁' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="`近 ${hitWindow} 分钟触发`" width="160">
        <template #default="{ row }">
          <template v-if="row.hits">
            <el-tag :type="row.hits.bannedHits ? 'danger' : 'info'" effect="plain" size="small">
              禁止 {{ row.hits.bannedHits }}
            </el-tag>
            <el-tag :type="row.hits.watchHits ? 'warning' : 'info'" effect="plain" size="small">
              观察 {{ row.hits.watchHits }}
            </el-tag>
          </template>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="处置" width="150">
        <template #default="{ row }">
          <el-tag v-if="row.muteUntil" type="danger" size="small">
            禁言至 {{ fmtTime(row.muteUntil) }}
          </el-tag>
          <el-tag v-else-if="row.hits && row.hits.warnCount" type="warning" effect="plain" size="small">
            已警告 {{ row.hits.warnCount }} 次
          </el-tag>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="注册时间" width="105">
        <template #default="{ row }">{{ fmtDate(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="200">
        <template #default="{ row }">
          <el-button link size="small" @click="openDetail(row)">明细</el-button>
          <el-button
            v-if="row.muteUntil"
            link
            type="warning"
            size="small"
            @click="unmute(row)"
          >
            解除禁言
          </el-button>
          <el-button
            :type="row.status === 'normal' ? 'danger' : 'primary'"
            link
            size="small"
            @click="toggleBan(row)"
          >
            {{ row.status === 'normal' ? '封禁' : '解封' }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-model:current-page="userPage.current"
      :page-size="userPage.size"
      :page-sizes="PAGE_SIZES"
      :total="userPage.total"
      :layout="PAGE_LAYOUT"
      background
      @current-change="loadUsers"
      @size-change="onUserSize"
    />

    <!-- 违规明细抽屉：窗口内触发了哪些词（各几次）+ 被处置过什么 -->
    <el-drawer v-model="detailVisible" :title="detailTitle" size="640px" destroy-on-close>
      <div v-if="detail" v-loading="detailLoading">
        <div class="a-strip">
          <span class="a-strip__title">近 {{ detail.windowMinutes }} 分钟</span>
          <span class="a-strip__desc">
            禁止词 {{ detail.bannedHits }} 次 · 观察词 {{ detail.watchHits }} 次
            <template v-if="detail.muteUntil"> · 禁言至 {{ fmtDateTime(detail.muteUntil) }}</template>
          </span>
        </div>

        <div class="um-sub">触发的词</div>
        <el-table :data="detail.words" size="small" empty-text="窗口内没有触发记录">
          <el-table-column prop="word" label="词" min-width="140" />
          <el-table-column label="类型" width="90">
            <template #default="{ row }">
              <el-tag :type="row.type === 'banned' ? 'warning' : 'info'" size="small">
                {{ row.type === 'banned' ? '禁止词' : '观察词' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="count" label="词次" width="80" />
          <el-table-column label="最近命中" width="150">
            <template #default="{ row }">{{ fmtDateTime(row.lastAt) }}</template>
          </el-table-column>
        </el-table>

        <div class="um-sub">处置记录</div>
        <el-table :data="detail.records" size="small" empty-text="窗口内没有处置记录">
          <el-table-column label="处置" width="90">
            <template #default="{ row }">
              <el-tag :type="row.level === 'mute' ? 'danger' : 'warning'" size="small">
                {{ row.level === 'mute' ? '禁言' : '警告' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="触发类型" width="90">
            <template #default="{ row }">{{ row.hitType === 'banned' ? '禁止词' : '观察词' }}</template>
          </el-table-column>
          <el-table-column label="命中/阈值" width="110">
            <template #default="{ row }">{{ row.hitCount }} / {{ row.threshold }}</template>
          </el-table-column>
          <el-table-column label="窗口" width="80">
            <template #default="{ row }">{{ row.windowMinutes }} 分钟</template>
          </el-table-column>
          <el-table-column label="时间" min-width="150">
            <template #default="{ row }">{{ fmtDateTime(row.occurredAt) }}</template>
          </el-table-column>
        </el-table>
      </div>
      <div v-else-if="detailLoading" class="a-empty">加载中…</div>
      <div v-else class="a-empty">加载失败</div>
    </el-drawer>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Search, Setting } from '@element-plus/icons-vue'
import { PAGE_LAYOUT, PAGE_SIZES, applySizeChange } from '../../utils/pager'
import {
  pageUsers, banUser, unbanUser, unmuteUser, getUserViolations, getSensitiveRules
} from '../../api/admin'

const router = useRouter()

function goSensitiveConfig() {
  router.push('/admin/config/sensitive')
}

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

function fmtDate(s) {
  return s ? String(s).slice(0, 10) : ''
}

function fmtDateTime(s) {
  return s ? String(s).replace('T', ' ').slice(0, 16) : ''
}

function fmtTime(s) {
  return s ? String(s).replace('T', ' ').slice(11, 16) : ''
}

function errText(e) {
  return e?.message || '操作失败，请稍后重试'
}

// —— 判定口径（只读展示，在系统配置页修改） ——
const rules = ref([])
const hitWindow = ref(60)

function ruleValue(key, fallback) {
  const rule = rules.value.find((r) => r.key === key)
  return rule ? Number(rule.value) : fallback
}

async function loadRules() {
  try {
    rules.value = await getSensitiveRules()
    hitWindow.value = ruleValue('sensitive.window.minutes', 60)
  } catch {
    rules.value = []
  }
}

const ruleHint = computed(() => {
  const w = ruleValue('sensitive.window.minutes', hitWindow.value)
  if (!rules.value.length) {
    return `按近 ${w} 分钟统计`
  }
  return `近 ${w} 分钟：禁止词 ${ruleValue('sensitive.banned.warn.count', 10)} 次警告 / `
    + `${ruleValue('sensitive.banned.mute.count', 30)} 次禁言；观察词 `
    + `${ruleValue('sensitive.watch.warn.count', 25)} 次警告`
})

// —— 账号管理 ——
const users = ref([])
const userPage = reactive({ current: 1, size: 10, total: 0 })
const userQuery = ref('')
const { loading: userLoading, load: loadUsers } = useLatestRequest(
  (current = userPage.current) => pageUsers({ current, size: userPage.size, keyword: userQuery.value || undefined }),
  (data) => {
    users.value = data.records
    userPage.current = data.current
    userPage.total = data.total
  }
)

function onUserSize(size) {
  applySizeChange(userPage, size, () => loadUsers(1))
}

async function toggleBan(u) {
  const banning = u.status === 'normal'
  try {
    if (banning) {
      await ElMessageBox.confirm(`封禁后该账号将无法登录，确认封禁「${u.username}」？`, '封禁账号', {
        confirmButtonText: '封禁',
        cancelButtonText: '取消',
        type: 'warning'
      })
      await banUser(u.id)
      u.status = 'banned'
      ElMessage.success(`已封禁 ${u.username}`)
    } else {
      await unbanUser(u.id)
      u.status = 'normal'
      ElMessage.success(`已解封 ${u.username}`)
    }
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(errText(e))
  }
}

async function unmute(u) {
  try {
    await ElMessageBox.confirm(
      `确认立即解除「${u.username}」的禁言？`,
      '解除禁言',
      { confirmButtonText: '解除', cancelButtonText: '取消', type: 'warning' }
    )
    const muted = await unmuteUser(u.id)
    u.muteUntil = null
    ElMessage.success(muted ? '已解除禁言' : '该用户当前不在禁言中')
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(errText(e))
  }
}

// —— 违规明细 ——
const detailVisible = ref(false)
const detail = ref(null)
const detailUser = ref(null)
const detailTitle = computed(() => (detailUser.value ? `${detailUser.value.username} · 违规明细` : '违规明细'))
const { loading: detailLoading, load: loadDetail } = useLatestRequest(
  getUserViolations,
  (data) => { detail.value = data }
)

function openDetail(u, { preserve = false } = {}) {
  const sameUser = detailUser.value?.id === u.id
  detailUser.value = u
  if (!sameUser || !preserve) detail.value = null
  detailVisible.value = true
  loadDetail(u.id)
}

function refreshActive() {
  loadRules()
  loadUsers()
  if (detailVisible.value && detailUser.value) openDetail(detailUser.value, { preserve: true })
}

onMounted(() => {
  refreshActive()
  window.addEventListener('focus', refreshActive)
})

onBeforeUnmount(() => window.removeEventListener('focus', refreshActive))
</script>

<style scoped>
.um-sub {
  font-size: 12.5px;
  color: var(--ink-2);
  margin: 14px 0 6px;
}
</style>
