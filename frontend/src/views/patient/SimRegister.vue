<template>
  <div class="patient-root p-reg">
    <!-- 顶栏：病历抬头式 + 返回对话出口（未挂号时患者可回进行中的会话继续补充） -->
    <header class="p-topbar">
      <div class="p-reg__headleft">
        <button type="button" class="p-reg__back" @click="backToChat">← 返回对话</button>
        <div class="p-topbar__title">模拟挂号</div>
      </div>
      <div class="p-topbar__sub">就诊科室 · 选定</div>
    </header>

    <main class="p-reg__body">
      <!-- 成功态（register_success；埋点由后端挂号接口补记） -->
      <section v-if="done" class="p-card p-reg__done">
        <div class="p-eyebrow">挂号成功</div>
        <div class="p-card__dept">{{ booked.deptName }}</div>
        <p class="p-card__note">
          已为您登记就诊科室。请携此信息前往门诊导医台取号。
        </p>
        <div class="p-card__foot">
          <span class="p-eyebrow">就诊信息</span>
          <p class="p-cite"><span class="p-cite__no">科室</span>　{{ booked.deptName }}</p>
          <p v-if="booked.location" class="p-cite"><span class="p-cite__no">位置</span>　{{ booked.location }}</p>
          <p class="p-cite"><span class="p-cite__no">状态</span>　已登记就诊</p>
        </div>
        <button class="p-btn p-btn--ghost p-reg__gap" @click="backToChat">
          开始新的咨询
        </button>
      </section>

      <!-- 选科室态 -->
      <template v-else>
        <!-- 缺少导诊记录（直接访问本页）／加载或挂号失败：说清原因与下一步 -->
        <div v-if="!recordId" class="p-error p-reg__tip">
          缺少导诊记录，请先在对话页完成一次分诊再来挂号。
          <button class="p-error__retry" @click="backToChat">返回对话页</button>
        </div>
        <!-- 失败提示必须给出下一步：列表加载失败可重试，提交失败（已挂过号/科室停用/网络）回对话页 -->
        <div v-else-if="error" class="p-error p-reg__tip">
          {{ error.message }}
          <button v-if="error.action === 'reload'" class="p-error__retry" @click="loadDepts">
            重新加载
          </button>
          <button v-else class="p-error__retry" @click="backToChat">返回对话页</button>
        </div>

        <div class="p-eyebrow p-reg__eb">
          {{ orderedDepts.length ? sectionEyebrow : '科室列表 · 全部启用' }}
        </div>

        <p v-if="loading" class="p-empty">正在加载科室…</p>
        <p v-else-if="!depts.length" class="p-empty">暂无可挂号科室，请稍后重试</p>
        <div v-else class="p-deptlist">
          <button
            v-for="d in orderedDepts"
            :key="d.id"
            class="p-dept"
            :class="{ 'p-dept--rec': d.id === recDeptId, 'p-dept--on': d.id === selected?.id }"
            @click="pick(d)"
          >
            <span class="p-dept__c" aria-hidden="true"></span>
            <span class="p-dept__info">
              <span class="p-dept__name">{{ d.name }}</span>
              <span v-if="d.location" class="p-cite p-dept__loc">{{ d.location }}</span>
              <span v-if="d.intro" class="p-dept__intro">{{ d.intro }}</span>
            </span>
            <span v-if="d.id === recDeptId" class="p-dept__hint">推荐</span>
            <span v-else-if="recRank(d.id)" class="p-dept__hint p-dept__hint--alt">备选 {{ recRank(d.id) }}</span>
          </button>
        </div>

        <button
          class="p-btn p-reg__gap"
          :disabled="!selected || submitting || !recordId"
          @click="confirm"
        >
          {{ submitting ? '正在为您登记…' : '确认挂号' }}
        </button>
      </template>
    </main>

    <!-- 步进流程条：未完成时只有第 2 步高亮当前态，成功后三步全部完成 -->
    <nav class="p-steps">
      <span class="p-steps__item p-steps__item--done"><span class="p-steps__no">✓</span>导诊结论</span>
      <span class="p-steps__link" />
      <span
        class="p-steps__item"
        :class="done ? 'p-steps__item--done' : 'p-steps__item--now'"
        :aria-current="!done ? 'step' : undefined"
      >
        <span class="p-steps__no">{{ done ? '✓' : '2' }}</span>模拟挂号
      </span>
      <span class="p-steps__link" />
      <span
        class="p-steps__item"
        :class="{ 'p-steps__item--done': done }"
        :aria-current="done ? 'step' : undefined"
      >
        <span class="p-steps__no">{{ done ? '✓' : '3' }}</span>确认完成
      </span>
    </nav>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { listDepts, confirmRegister, getRegisterStatus } from '../../api/chat'
import { useChatStore } from '../../stores/chat'
import { track } from '../../utils/track'
import '../../styles/patient.css'

const route = useRoute()
const router = useRouter()
const chat = useChatStore()

// recordId 是挂号与埋点的唯一凭证：由对话页结论卡跳转时带上
const recordId = route.query.recordId || ''
// 推荐科室 id：结论卡带来的 top1 科室，列表内 teal 实心高亮 + 「推荐」标记
const recDeptId = route.query.deptId || ''

const depts = ref([])
const selected = ref(null)
const loading = ref(false)
const submitting = ref(false)
const booked = ref(null)
const done = ref(false)
const error = ref(null) // { message, action: 'reload' | '' }

// Top3 推荐科室的 id（按推荐次序，逗号分隔，对话页结论卡带过来）。
// 只有 top1 的 id 是权威 rec_dept；整串用于**排序**——推荐科室要排在列表最前，
// 其余科室仍按后端给的原序（创建时间序）跟在其后
const recOrder = computed(() => {
  const raw = route.query.rec
  return (typeof raw === 'string' ? raw.split(',') : [])
    .map((s) => s.trim())
    .filter(Boolean)
})

/** 某科室是 Top3 的第几位（0 = 不在 Top3 里，即非推荐科室；1 = top1 走「推荐」不显示数字） */
function recRank(deptId) {
  const i = recOrder.value.indexOf(deptId)
  return i > 0 ? i + 1 : 0
}

/** 推荐科室按推荐次序提到最前，其余保持后端原序 */
const orderedDepts = computed(() => {
  const rank = (d) => {
    const i = recOrder.value.indexOf(d.id)
    return i === -1 ? recOrder.value.length : i
  }
  // 稳定排序：同 rank（都是非推荐科室）保持后端返回的先后
  return depts.value.map((d, i) => ({ d, i })).sort((a, b) => rank(a.d) - rank(b.d) || a.i - b.i).map((x) => x.d)
})

// 列表顶部小标题：有推荐科室时说明「推荐在前、其余在后」，否则沿用原来的「全部启用」
const sectionEyebrow = computed(() =>
  recOrder.value.length ? '系统推荐在前 · 其余科室在下' : '科室列表 · 全部启用'
)

// sim_register 触点：同一次访问里每个科室只上报一次，反复切换不刷量
const trackedDeptIds = new Set()

async function loadDepts() {
  loading.value = true
  error.value = null
  try {
    depts.value = await listDepts()
    // 推荐科室默认选中；科室已停用（不在启用列表）则不预选，由患者自行选择
    selected.value = depts.value.find((d) => d.id === recDeptId) || null
  } catch (e) {
    depts.value = []
    selected.value = null
    error.value = { message: e.message || '科室列表加载失败，请重新加载', action: 'reload' }
  } finally {
    loading.value = false
  }
}

function pick(dept) {
  selected.value = dept
  if (recordId && !trackedDeptIds.has(dept.id)) {
    trackedDeptIds.add(dept.id)
    track('sim_register', { recordId, deptId: dept.id })
  }
}

async function confirm() {
  if (!selected.value || submitting.value || !recordId) return
  submitting.value = true
  error.value = null
  try {
    // 成功 = 写 actual_dept / 命中标记 / 会话置 closed；register_success 埋点由后端补记
    booked.value = await confirmRegister({ recordId, deptId: selected.value.id })
    done.value = true
    closeConversation()
  } catch (e) {
    error.value = { message: e.message || '挂号失败，请稍后重试', action: '' }
  } finally {
    submitting.value = false
  }
}

/**
 * 挂号成功 = 这次就诊收尾（2026-10-14 工单 04 定案）。
 *
 * 成对做两件事，然后跳回对话页：
 *   ① `chat.reset()` —— 这条会话不再是"当前会话"（sessionId 清空、消息流清空）；
 *   ② `chat.requestReplay(sessionId)` —— 把**刚结束的这条会话**按只读回放打开。
 *
 * 为什么必须在成功**这一刻**做，而不是"回到对话页时再判"：
 *   - 这是唯一的确定信号：后端就在这一刻把会话置 closed（挂号是会话唯一的结束信号）；
 *   - 只有一个落点：chat store 跨路由持久，页面级状态随 Chat.vue 重新挂载天然归零，
 *     不需要跨组件传标记、不需要路由参数；
 *   - 不依赖"下一句输入"：患者挂号后不返回也成立，下次进来就是新咨询。
 *
 * 为什么走 store 内存态而不走 URL query：只读态是一次性提示，刷新页面回到普通空状态
 * 才是对的（那确实是新的一次就诊）；走 query 会让刷新也恢复只读态，与规则 3 冲突。
 * 注意 `chat.reset()` 会清掉 sessionId，所以**必须先取走**再 reset。
 */
function closeConversation() {
  const endedSessionId = booked.value.sessionId // 挂号页刷新后，以确认接口返回的会话为准
  chat.reset()
  chat.requestReplay(endedSessionId)
  router.push('/')
}

function backToChat() {
  router.push('/')
}

/**
 * 加载：先按 recordId 查一次挂号状态——**已挂过号就直接渲染成功态**（工单 04 规则 6）。
 *
 * 这条路径专治"挂号成功后后退 / 刷新挂号页"：患者看到的是成功态（科室名 + 位置 +
 * register_success），**没有可点的「确认挂号」**。点了也会被后端拒（已挂过号），
 * 那是"报了错再说"，不如一开始就不给这个入口。
 *
 * 查询失败（网络等）不拦路：照常走选科室流程，真去点确认时由后端拒——失败提示一样说得出原因。
 */
async function loadStatus() {
  if (!recordId) return
  try {
    const status = await getRegisterStatus(recordId)
    if (status?.booked) {
      booked.value = { deptName: status.actualDept, location: status.actualDeptLocation }
      done.value = true
      return true
    }
  } catch (e) {
    console.warn('[register] 挂号状态查询失败，按未挂号走选科室流程', e)
  }
  return false
}

onMounted(async () => {
  if (await loadStatus()) return
  loadDepts()
})
</script>

<style scoped>
/* 挂号页 —— 方向 04「导诊伙伴」
   除了「这一页怎么摆」，一律吃共享件 patient.css：科室列表 `.p-dept*`、卡片 `.p-card*`、
   按钮 `.p-btn*`、步进条 `.p-steps*`、提示 `.p-error*` 都在那里——本页不再各写一份
   （两份定义里页面那份会静默覆盖全局，改一处漏一处）。 */

.p-reg {
  display: flex;
  flex-direction: column;
  height: 100vh;
  height: 100dvh; /* 与对话页一样，底部流程条避让动态地址栏 */
  background: var(--bg);
}
.p-reg__body {
  flex: 1;
  overflow-y: auto;
  /* 桌面端由 patient.css §5 收成 1000px 居中并把左右内边距放宽到 32px */
  padding: 20px 16px;
}
.p-reg__headleft {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.p-reg__back {
  flex: none;
  display: inline-flex;
  align-items: center;
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-xs);
  background: none;
  font-family: var(--sans);
  font-size: 12px;
  letter-spacing: .06em;
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .18s ease, color .18s ease;
}
.p-reg__back:hover {
  border-color: var(--leaf);
  color: var(--leaf-deep);
}
/* 成功态：卡里科室名紧跟 eyebrow，别留一道缝 */
.p-reg__done .p-card__dept { margin-top: 4px; }
/* 页面内提示：与科室列表保持间距，不挤在一起 */
.p-reg__tip { margin-bottom: 12px; }
/* 区块小标题（原来写在行内，魔法数字收进类） */
.p-reg__eb { margin-bottom: 12px; }
/* 卡与主按钮之间的间距（同理，原来写在行内） */
.p-reg__gap { margin-top: 16px; }

/* 桌面端：收成一列居中的「导诊卡」，两侧细线守住纸边。
   **页面布局写在本页**（共享件不带页面布局，见设计文档 §5）。
   为什么不是 720px：720 在 1440／1920 屏上两侧各空 360／600px，像张纸条贴在墙中央；
   1000px 保住阅读行宽（正文 32px 内边距收着），又不至于让屏幕空掉一半。 */
@media (min-width: 768px) {
  .p-reg > .p-topbar,
  .p-reg__body,
  .p-reg > .p-steps {
    width: 100%;
    max-width: 1000px;
    margin-left: auto;
    margin-right: auto;
    border-left: 1px solid var(--line);
    border-right: 1px solid var(--line);
    padding-left: 32px;
    padding-right: 32px;
  }
}
</style>
