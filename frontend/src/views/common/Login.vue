<template>
  <div class="patient-root p-login">
    <div class="p-login__box">
      <div class="p-login__hd">
        <span class="p-login__mark" aria-hidden="true">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none">
            <rect x="2.6" y="2.6" width="18.8" height="18.8" stroke="currentColor" stroke-width="1.7" />
            <path d="M6.9 8h10.2" stroke="currentColor" stroke-width="2.3" />
            <path d="M6.9 12h6.8" stroke="currentColor" stroke-width="2" opacity=".52" />
            <path d="M6.9 16h3.6" stroke="currentColor" stroke-width="1.7" opacity=".3" />
          </svg>
        </span>
        <div>
          <h1 class="p-login__title">智能导诊</h1>
          <p class="p-login__hint">登录后就能开始导诊 · 管理员进控制台</p>
        </div>
      </div>

      <div class="p-login__tabs" role="tablist" aria-label="登录或注册">
        <button
          type="button"
          role="tab"
          class="p-login__tab"
          :class="{ 'is-on': mode === 'login' }"
          :aria-selected="mode === 'login' ? 'true' : 'false'"
          @click="setMode('login')"
        >
          账号登录
        </button>
        <button
          type="button"
          role="tab"
          class="p-login__tab"
          :class="{ 'is-on': mode === 'register' }"
          :aria-selected="mode === 'register' ? 'true' : 'false'"
          @click="setMode('register')"
        >
          注册患者账号
        </button>
      </div>

      <div class="p-login__field">
        <label class="p-eyebrow" for="u">用户名</label>
        <input id="u" v-model="form.username" class="p-login__input" placeholder="请输入用户名" />
      </div>
      <div class="p-login__field">
        <label class="p-eyebrow" for="p">密码</label>
        <input
          id="p"
          v-model="form.password"
          class="p-login__input"
          type="password"
          placeholder="请输入密码"
          @keydown.enter="submit"
        />
      </div>

      <div v-if="mode === 'register'" class="p-login__field">
        <label class="p-eyebrow" for="n">昵称（选填）</label>
        <input
          id="n"
          v-model="form.nickname"
          class="p-login__input"
          placeholder="怎么称呼您"
          @keydown.enter="submit"
        />
      </div>

      <div v-if="mode === 'register'" class="p-login__field">
        <label id="p-login-l-gender" class="p-eyebrow">性别（选填）</label>
        <PatientSelect
          id="p-login-gender"
          label-id="p-login-l-gender"
          v-model="form.gender"
          :options="genderOptions"
          placeholder="选填，可不选"
        />
      </div>

      <div v-if="mode === 'register'" class="p-login__field">
        <div class="p-login__fieldhd">
          <label id="p-login-l-birth" class="p-eyebrow">出生日期（选填）</label>
          <span v-if="birthAgeHint" class="p-login__age">{{ birthAgeHint }}</span>
        </div>
        <PatientBirthInput
          label-id="p-login-l-birth"
          v-model="form.birthParts"
        />
      </div>

      <p v-if="error" class="p-login__err">{{ error }}</p>

      <button class="p-btn p-login__submit" :disabled="loading" @click="submit">
        {{ loading ? '请稍候…' : mode === 'login' ? '登录' : '完成注册并开始' }}
      </button>

      <div class="p-login__foot">
        <button type="button" class="p-login__guest" @click="router.push('/')">
          ← 先以游客身份浏览
        </button>
      </div>

      <p class="p-login__tip">演示：admin / 123456 进管理端，患者账号可注册后登录</p>
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { login, register } from '../../api/auth'
import { ageFromBirthParts, parseBirthParts } from '../../utils/datePicker'
import PatientBirthInput from '../../components/patient/PatientBirthInput.vue'
import PatientSelect from '../../components/patient/PatientSelect.vue'
import '../../styles/patient.css'

const router = useRouter()
const route = useRoute()
const user = useUserStore()

const mode = ref('login') // login / register（注册默认患者角色，链路 D）
const loading = ref(false)
const form = ref({
  username: '',
  password: '',
  nickname: '',
  gender: '',
  birthParts: { year: '', month: '', day: '' }
})

const birthAgeHint = computed(() => {
  const age = ageFromBirthParts(form.value.birthParts)
  if (age == null) return ''
  const hasFullDate = Boolean(form.value.birthParts.month && form.value.birthParts.day)
  return hasFullDate ? `${age} 岁` : `约 ${age} 岁`
})

// 注册页未登录，取不到 `/api/profile` 的 options；性别只有两个固定值，就地列出。
// 档案浮层（已登录）仍从后端读回体拿，不在前端重复定义。
const genderOptions = [
  { value: 'male', label: '男' },
  { value: 'female', label: '女' }
]

/**
 * 登录后的落点：**由角色决定，redirect 只在它指向该角色有意义的页面时才算数**。
 *
 * 为什么不能让 redirect 无条件优先：访客打开站点根路径 `/` 时，路由守卫会把他送到
 * `/login?redirect=/`（`/` 是**患者首页**）。如果 redirect 压过角色，管理员从根路径进来
 * 登录就会被送进患者端——"第一次登录管理员账号却跳到用户端"就是这么来的，
 * 而之后浏览器已有登录态、直接进 `/admin/**` 不再经过登录页，所以只有第一次会碰到。
 *
 * 反方向同理：患者带着 `redirect=/admin/...` 来时不该先跳过去再被守卫弹回来。
 */
function landingPath(role) {
  const redirect = route.query.redirect
  const target = typeof redirect === 'string' && redirect ? redirect : ''
  if (role === 'admin') {
    return target.startsWith('/admin') ? target : '/admin/dashboard'
  }
  return target && !target.startsWith('/admin') ? target : '/'
}
const error = ref('')

function setMode(next) {
  mode.value = next
  error.value = ''
}

async function submit() {
  if (!form.value.username || !form.value.password) {
    error.value = '请填写用户名与密码'
    return
  }
  if (mode.value === 'register' && form.value.username.length < 3) {
    error.value = '用户名长度需在 3-32 位之间'
    return
  }
  if (mode.value === 'register' && form.value.password.length < 6) {
    error.value = '密码长度需在 6-64 位之间'
    return
  }
  // 与健康档案同一套三格手填校验（年必填、月日可空）；服务端落 birth_year / birth_month / birth_day
  let birth = { year: null, month: null, day: null }
  if (mode.value === 'register') {
    const parsed = parseBirthParts(form.value.birthParts)
    if (!parsed.ok) {
      error.value = parsed.error || '请填写有效的出生日期'
      return
    }
    birth = parsed
  }
  loading.value = true
  error.value = ''
  try {
    // 登录/注册均返回 LoginVO；注册成功即登录（后端直接签发 token）
    const vo = mode.value === 'login'
      ? await login({ username: form.value.username, password: form.value.password })
      : await register({
          username: form.value.username,
          password: form.value.password,
          nickname: form.value.nickname || undefined,
          // 选填：填了就随注册在同一事务里写进健康档案
          gender: form.value.gender || undefined,
          birthYear: birth.year ?? undefined,
          birthMonth: birth.month ?? undefined,
          birthDay: birth.day ?? undefined
        })
    user.setLogin(vo)
    router.push(landingPath(vo.role))
  } catch (e) {
    // 后端校验 message（用户名已存在 / 封禁 / 密码错误等）直接展示
    error.value = e.message || '登录失败，请稍后重试'
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
/* 登录 / 注册页 —— 方向 04「导诊伙伴」
   暖沙底上一列居中的「导诊卡」，无侧栏、无顶栏。表单控件用共享令牌自绘，
   主按钮直接用共享件 `.p-btn`——本页不重复定义它。 */

.p-login {
  display: flex;
  flex-direction: column;
  height: 100vh;
  height: 100dvh; /* 避免手机地址栏变化时把表单底部挡住，且由患者端容器接管滑动显隐滚动条 */
  overflow-y: auto;
  padding: 20px;
  background: var(--stage-aura), var(--bg);
}
.p-login__box {
  width: 100%;
  max-width: 412px;
  margin: auto;
  padding: 28px 22px 22px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-top: 3px solid var(--leaf);
  border-radius: var(--r-lg);
  box-shadow: var(--sh-rest);
}
.p-login__tabs {
  display: flex;
  gap: 4px;
  margin-top: 20px;
  padding: 4px;
  border-radius: var(--r-full);
  background: var(--rail-pill);
}
.p-login__tab {
  flex: 1;
  min-height: 36px;
  border: 0;
  border-radius: var(--r-full);
  background: none;
  font-family: var(--sans);
  font-size: 12.5px;
  color: var(--ink-2);
  cursor: pointer;
  transition: background .18s ease, color .18s ease, box-shadow .18s ease;
}
.p-login__tab:hover { color: var(--leaf-deep); }
.p-login__tab.is-on {
  background: var(--surface);
  color: var(--leaf-deep);
  font-weight: 600;
  box-shadow: var(--sh-raised);
}
@media (hover: none) {
  .p-login__tab { min-height: 44px; }
}
.p-login__hd { display: flex; align-items: center; gap: 12px; }
.p-login__mark {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: var(--r-xs);
  background: var(--leaf);
  color: var(--on-accent);
}
.p-login__title {
  font-size: 26px; /* 巨型：一屏最大的那句话 */
  font-weight: 600;
  letter-spacing: .02em;
  line-height: 1.3;
}
.p-login__hint {
  margin-top: 4px;
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--ink-2);
}
.p-login__field { margin-top: 16px; }
.p-login__field label { display: block; margin-bottom: 8px; }
.p-login__fieldhd {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}
.p-login__fieldhd label { margin-bottom: 0; }
.p-login__age {
  font-size: 12px;
  color: var(--leaf-deep);
}
.p-login__input {
  width: 100%;
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--surface);
  font-family: var(--sans);
  font-size: 13.5px;
  color: var(--ink);
  transition: border-color .18s ease, box-shadow .18s ease;
}
.p-login__input::placeholder { color: var(--ink-3); }
.p-login__input:focus,
.p-login__input:focus-visible {
  outline: none;
  border-color: var(--leaf);
  box-shadow: 0 0 0 3px var(--leaf-glow);
}
/* 错误态就地说明，不弹窗 */
.p-login__err {
  margin-top: 12px;
  padding: 12px 16px;
  border-left: 3px solid var(--alert);
  border-radius: var(--r-sm);
  background: var(--alert-soft);
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--alert);
}
.p-login__submit { margin-top: 20px; }
.p-login__foot {
  margin-top: 12px;
  text-align: center;
}
.p-login__guest {
  min-height: 44px;
  padding: 0 12px;
  border: 0;
  background: none;
  font-family: var(--sans);
  font-size: 12.5px;
  color: var(--ink-2);
  cursor: pointer;
  transition: color .18s ease;
}
.p-login__guest:hover { color: var(--leaf-deep); }
.p-login__tip {
  margin-top: 8px;
  text-align: center;
  text-wrap: balance;
  font-size: 12px;
  color: var(--ink-3);
}
</style>
