<template>
  <ListPanel :loading="userLoading" @refresh="refresh">
    <template #quick-filter>
      <form class="um-search" role="search" @submit.prevent="search">
        <el-input
          id="user-keyword"
          v-model="userQuery"
          placeholder="请输入用户名或昵称"
          aria-label="用户名或昵称"
          clearable
          @input="!$event && state.keyword && search()"
        >
          <template #suffix>
            <button type="submit" class="a-icon-btn" aria-label="搜索" title="搜索">
              <AdminIcon :icon="Search" :size="16" />
            </button>
          </template>
        </el-input>
      </form>
    </template>
    <template #tools>
      <RiskActions :rules="rules" :loading="ruleLoading" />
    </template>
    <el-table :data="users" v-loading="userLoading" row-key="id" :empty-text="userError || '无匹配账号'">
      <el-table-column prop="username" label="用户名" min-width="74" show-overflow-tooltip />
      <el-table-column prop="nickname" label="昵称" min-width="56" show-overflow-tooltip />
      <el-table-column label="角色" min-width="58">
        <template #default="{ row }">{{ roles[row.role] || row.role || '—' }}</template>
      </el-table-column>
      <el-table-column label="状态" min-width="58">
        <template #default="{ row }">
          <span :class="row.status === 'normal' ? 'a-success' : 'a-danger'">{{ row.status === 'normal' ? '正常' : '已封禁' }}</span>
        </template>
      </el-table-column>
      <el-table-column :label="hitWindow ? '近 ' + hitWindow + ' 分钟触发' : '触发次数'" min-width="114">
        <template #default="{ row }">
          <div v-if="row.hits" class="um-hits">
            <span :class="{ 'a-danger': row.hits.bannedHits }">禁止 {{ row.hits.bannedHits ?? '—' }}</span>
            <span :class="{ 'a-warning': row.hits.watchHits }">观察 {{ row.hits.watchHits ?? '—' }}</span>
          </div>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="处置" min-width="100">
        <template #default="{ row }">
          <span v-if="row.muteUntil" class="a-danger" :title="fmtDateTime(row.muteUntil)">禁言至 {{ fmtTime(row.muteUntil) }}</span>
          <span v-else-if="row.hits?.warnCount" class="a-warning">已警告 {{ row.hits.warnCount }} 次</span>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="注册时间" min-width="98">
        <template #default="{ row }">{{ fmtDate(row.createdAt) || '—' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="172" fixed="right">
        <template #default="{ row }">
          <el-button type="primary" link @click="openDetail(row)">明细</el-button>
          <el-button v-if="row.muteUntil" :disabled="busy.has(row.id)" link type="warning" @click="unmute(row)">解除禁言</el-button>
          <el-button :disabled="busy.has(row.id)" :type="row.status === 'normal' ? 'danger' : 'primary'" link @click="toggleBan(row)">
            {{ row.status === 'normal' ? '封禁' : '解封' }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    <Pager :page="state.page" @go="loadUsers" />

    <el-drawer v-model="detailVisible" :title="detailTitle" size="680px" destroy-on-close>
      <div v-if="detail" v-loading="detailLoading">
        <p class="um-hits">
          <strong>近 {{ detail.windowMinutes }} 分钟</strong>
          <span>禁止词 {{ detail.bannedHits }} 次</span>
          <span>观察词 {{ detail.watchHits }} 次</span>
          <span v-if="detail.muteUntil" class="a-danger">禁言至 {{ fmtDateTime(detail.muteUntil) }}</span>
        </p>
        <h3>触发的词</h3>
        <el-table :data="detail.words" empty-text="窗口内没有触发记录">
          <el-table-column prop="word" label="词" min-width="140" />
          <el-table-column label="类型" width="96">
            <template #default="{ row }">{{ row.type === 'banned' ? '禁止词' : '观察词' }}</template>
          </el-table-column>
          <el-table-column prop="count" label="词次" width="80" />
          <el-table-column label="最近命中" width="165">
            <template #default="{ row }">{{ fmtDateTime(row.lastAt) }}</template>
          </el-table-column>
        </el-table>
        <h3>处置记录</h3>
        <el-table :data="detail.records" empty-text="窗口内没有处置记录">
          <el-table-column label="处置" width="85">
            <template #default="{ row }">
              <span :class="row.level === 'mute' ? 'a-danger' : 'a-warning'">{{ row.level === 'mute' ? '禁言' : '警告' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="触发类型" width="100">
            <template #default="{ row }">{{ row.hitType === 'banned' ? '禁止词' : '观察词' }}</template>
          </el-table-column>
          <el-table-column label="命中/阈值" width="120">
            <template #default="{ row }">{{ row.hitCount }} / {{ row.threshold }}</template>
          </el-table-column>
          <el-table-column label="窗口" width="104">
            <template #default="{ row }">{{ row.windowMinutes }} 分钟</template>
          </el-table-column>
          <el-table-column label="时间" min-width="156">
            <template #default="{ row }">{{ fmtDateTime(row.occurredAt) }}</template>
          </el-table-column>
        </el-table>
      </div>
      <div v-else class="a-empty">{{ detailLoading ? '加载中…' : '加载失败' }}</div>
    </el-drawer>
  </ListPanel>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { Search } from 'lucide'
import AdminIcon from './AdminIcon'
import { ElMessage, ElMessageBox } from '../../plugins/adminElements'
import { pageUsers, banUser, unbanUser, unmuteUser, getUserViolations, getSensitiveRules } from '../../api/admin'
import { errText, useLatestRequest, useListState } from './adminView'
import ListPanel from './ListPanel.vue'
import RiskActions from './RiskActions.vue'
import Pager from './Pager.vue'

const roles = { admin: '管理员', patient: '患者' }
function fmtDate(s) {
  return s ? String(s).slice(0, 10) : ''
}

function fmtDateTime(s) {
  return s ? String(s).replace('T', ' ').slice(0, 16) : ''
}

function fmtTime(s) {
  return s ? String(s).replace('T', ' ').slice(11, 16) : ''
}

const rules = ref([])
const { load: loadRules, loading: ruleLoading } = useLatestRequest(getSensitiveRules, data => { rules.value = data })
const hitWindow = computed(() => users.value.find(u => u.hits)?.hits.windowMinutes
  ?? rules.value.find(r => r.key === 'sensitive.window.minutes')?.value)

const state = useListState({ page: { current: 1, size: 10, total: 0 }, keyword: '' })
const userQuery = ref(state.keyword)
const users = ref([])
const { loading: userLoading, error: userError, load: loadUsers } = useLatestRequest(
  (current = state.page.current) => pageUsers({ current, size: state.page.size, keyword: state.keyword || undefined }),
  data => {
    users.value = data.records
    state.page.current = data.current
    state.page.total = data.total
  }
)
function search() {
  users.value = []
  state.page.current = 1
  state.keyword = userQuery.value.trim()
  loadUsers(1)
}

const busy = reactive(new Set())
async function toggleBan(u) {
  if (busy.has(u.id)) return
  busy.add(u.id)
  const banning = u.status === 'normal'
  try {
    if (banning) {
      await ElMessageBox.confirm(`封禁后「${u.username}」将无法登录，可在用户管理中解封。确认封禁？`, '封禁账号', {
        confirmButtonText: '封禁',
        cancelButtonText: '取消',
        type: 'warning'
      })
      await banUser(u.id)
      ElMessage.success(`已封禁 ${u.username}`)
    } else {
      await unbanUser(u.id)
      ElMessage.success(`已解封 ${u.username}`)
    }
    await loadUsers()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(errText(e))
  } finally {
    busy.delete(u.id)
  }
}

async function unmute(u) {
  if (busy.has(u.id)) return
  busy.add(u.id)
  try {
    await ElMessageBox.confirm(
      `确认立即解除「${u.username}」的禁言？`,
      '解除禁言',
      { confirmButtonText: '解除', cancelButtonText: '取消', type: 'warning' }
    )
    const muted = await unmuteUser(u.id)
    ElMessage.success(muted ? '已解除禁言' : '该用户当前不在禁言中')
    await loadUsers()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(errText(e))
  } finally {
    busy.delete(u.id)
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
  return loadDetail(u.id)
}

function refresh() {
  const tasks = [loadRules(), loadUsers()]
  if (detailVisible.value && detailUser.value) tasks.push(openDetail(detailUser.value, { preserve: true }))
  return Promise.all(tasks)
}

onMounted(() => {
  refresh()
  window.addEventListener('focus', refresh)
})
onBeforeUnmount(() => window.removeEventListener('focus', refresh))
defineExpose({ refresh })
</script>

<style scoped>
.um-search { width: 300px; }
.um-search .a-icon-btn { width: 28px; height: 28px; margin-right: -7px; color: var(--ink-2); }
.um-hits { display: flex; align-items: center; gap: 4px 12px; flex-wrap: wrap; }
h3 { margin: 20px 0 10px; font-size: var(--a-text-size); color: var(--ink); }
</style>
