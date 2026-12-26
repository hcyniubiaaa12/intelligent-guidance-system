<template>
  <div class="patient-root p-login">
    <header class="p-login__topbar">
      <div class="p-login__brand">
        <img :src="guideAvatar" alt="" width="36" height="36"/>
        智能导诊
      </div>
      <button type="button" class="p-login__guest" :disabled="loading" @click="router.push('/')">
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="m10 6-6 6 6 6M4 12h16"/>
        </svg>
        {{ hasDraft ? '返回导诊' : '游客浏览' }}
      </button>
    </header>
    <main class="p-login__stage">
      <section v-if="desktop" class="p-login__intro" aria-label="导诊功能">
        <div class="p-login__visual" aria-hidden="true">
          <canvas v-if="motion" ref="canvasRef" class="p-login__canvas" />
          <div v-if="sceneReady" class="p-login__hud">
            <div v-for="(anchor, idx) in activeScene.anchors" :key="activeScene.key + idx"
              :ref="el => { hudNodes[idx] = el }" class="p-login__anchor" :class="'is-' + anchor.side">
              <span>{{ anchor.text }}</span>
            </div>
          </div>
          <img v-else class="p-login__still" :src="guideAvatar" alt="" width="150" height="150"/>
        </div>
        <div :key="activeScene.key" class="p-login__caption">
          <h2>{{ activeScene.title }}</h2>
          <p>{{ activeScene.desc }}</p>
        </div>
        <div class="p-login__chapters" role="group" aria-label="切换导诊介绍">
          <button v-for="(scene, idx) in LOGIN_SCENES" :key="scene.key" type="button"
            class="p-login__chapter" :aria-pressed="activeSceneIdx === idx" @click="selectScene(idx)">
            {{ scene.label }}
          </button>
          <button v-if="sceneReady" type="button" class="p-login__pause"
            :aria-label="paused ? '自动播放介绍' : '暂停播放介绍'" @click="togglePaused">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
              <path v-if="paused" d="M4 2 14 8 4 14Z" />
              <path v-else d="M4 2h3v12H4Zm5 0h3v12H9Z" />
            </svg>
          </button>
        </div>
      </section>

      <form class="p-login__card" @submit.prevent="submit" :aria-busy="loading">
        <header class="p-login__head">
          <h1>{{ mode === 'register' ? '创建患者账号' : hasDraft ? '继续这次咨询' : '欢迎回来' }}</h1>
          <p v-if="hasDraft">已保留刚才填写的内容，{{ mode === 'login' ? '登录' : '注册' }}后可以继续。</p>
          <p v-else>{{ mode === 'login' ? '登录后可以发送症状描述，查看就诊记录。' : '注册成功后会自动登录。' }}</p>
        </header>
        <div class="p-switch" :class="{ 'is-second': mode === 'register' }" role="group" aria-label="登录或注册">
          <button type="button" :aria-pressed="mode === 'login'" :disabled="loading" @click="setMode('login')">账号登录</button>
          <button type="button" :aria-pressed="mode === 'register'" :disabled="loading" @click="setMode('register')">注册患者账号</button>
        </div>
        <div class="p-login__field">
          <label for="u">用户名</label>
          <input id="u" v-model="form.username" class="p-login__input" autocomplete="username"
            :placeholder="mode === 'login' ? '请输入用户名' : '3–32 个字符'" :disabled="loading" />
        </div>
        <div class="p-login__field">
          <label for="p">密码</label>
          <div class="p-login__pw">
            <input id="p" v-model="form.password" class="p-login__input p-login__input--pw"
              :type="showPassword ? 'text' : 'password'" :disabled="loading"
              :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
              :placeholder="mode === 'login' ? '请输入密码' : '6–64 个字符'"
              @focus="sceneCtrl?.setPrivacy(true)" @blur="sceneCtrl?.setPrivacy(false)" />
            <button type="button" class="p-login__eye" :aria-label="showPassword ? '隐藏密码' : '显示密码'"
              :aria-pressed="showPassword" @click="showPassword = !showPassword">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M2 12s4-7 10-7 10 7 10 7-4 7-10 7-10-7-10-7Z"/>
                <circle cx="12" cy="12" r="3"/>
                <path v-if="!showPassword" d="m3 3 18 18"/>
              </svg>
            </button>
          </div>
        </div>
        <div v-if="mode === 'register'" class="p-login__extra">
          <div class="p-login__field">
            <label for="n">昵称<span>选填</span></label>
            <input id="n" v-model="form.nickname" class="p-login__input" autocomplete="nickname"
              :disabled="loading" placeholder="怎么称呼您" />
          </div>
          <div class="p-login__field">
            <label id="p-login-l-gender" for="p-login-gender">性别<span>选填</span></label>
            <PatientSelect id="p-login-gender" label-id="p-login-l-gender" v-model="form.gender"
              :options="genderOptions" :disabled="loading" placeholder="请选择" />
          </div>
          <div class="p-login__field p-login__birth">
            <div id="p-login-l-birth">出生日期<span>选填</span><span v-if="birthAgeHint">{{ birthAgeHint }}</span></div>
            <PatientBirthInput label-id="p-login-l-birth" v-model="form.birthParts" :disabled="loading" />
          </div>
        </div>
        <p v-if="error" class="p-login__err" role="alert">{{ error }}</p>
        <button type="submit" class="p-btn p-login__submit" :disabled="loading">
          {{ loading ? '请稍候…' : mode === 'login' ? '登录' : '注册并登录' }}
          <svg v-if="!loading" width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M4 12h16m-6-6 6 6-6 6"/>
          </svg>
        </button>
      </form>
    </main>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import guideAvatar from '../../assets/patient/guide-avatar.png'
import { useChatStore } from '../../stores/chat'
import { useUserStore } from '../../stores/user'
import { login, register } from '../../api/auth'
import { ageFromBirthParts, parseBirthParts } from '../../utils/datePicker'
import { LOGIN_SCENES, mountLoginScene3d } from '../../utils/loginScene3d'
import PatientBirthInput from '../../components/patient/PatientBirthInput.vue'
import PatientSelect from '../../components/patient/PatientSelect.vue'
import '../../styles/patient.css'

const router = useRouter()
const route = useRoute()
const user = useUserStore()

const chat = useChatStore()
const hasDraft = computed(() => Boolean(chat.guestDraft))
const desktopQuery = window.matchMedia('(min-width: 1025px) and (min-height: 601px)')
const motionQuery = window.matchMedia('(prefers-reduced-motion: no-preference)')
const desktop = ref(desktopQuery.matches)
const motion = ref(motionQuery.matches)
const canvasRef = ref(null)
const hudNodes = []
const sceneCtrl = shallowRef(null)
const activeSceneIdx = ref(0)
const activeScene = computed(() => LOGIN_SCENES[activeSceneIdx.value])
const paused = ref(false)
const sceneReady = computed(() => Boolean(sceneCtrl.value?.ready))

function selectScene(idx) {
  if (sceneReady.value) sceneCtrl.value.switchScene(idx)
  activeSceneIdx.value = idx
}

function togglePaused() {
  paused.value = !paused.value
  sceneCtrl.value?.setPaused(paused.value)
}

function matchLayout() {
  desktop.value = desktopQuery.matches
  motion.value = motionQuery.matches
}

// 画布只存在于允许动效的大屏。切换设备方向或系统动态偏好时释放对应资源。
watch(canvasRef, (canvas, _, onCleanup) => {
  if (!canvas) return
  const controller = mountLoginScene3d({
    canvas,
    getHudNodes: () => hudNodes,
    onSceneChange: idx => { activeSceneIdx.value = idx }
  })
  sceneCtrl.value = controller
  controller.setPaused(paused.value)
  if (activeSceneIdx.value) controller.switchScene(activeSceneIdx.value, false)
  onCleanup(() => {
    controller.destroy()
    sceneCtrl.value = null
    hudNodes.length = 0
  })
}, { flush: 'post' })

onMounted(() => {
  desktopQuery.addEventListener('change', matchLayout)
  motionQuery.addEventListener('change', matchLayout)
})
onBeforeUnmount(() => {
  desktopQuery.removeEventListener('change', matchLayout)
  motionQuery.removeEventListener('change', matchLayout)
})

const mode = ref('login') // login / register（注册默认患者角色，链路 D）
const loading = ref(false)
const showPassword = ref(false)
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
  if (next === mode.value || loading.value) return
  mode.value = next
  showPassword.value = false
  error.value = ''
  sceneCtrl.value?.triggerPulse()
}

async function submit() {
  if (loading.value) return
  if (!form.value.username.trim() || !form.value.password.trim()) {
    error.value = '请填写用户名与密码'
    return
  }
  if (mode.value === 'register' && (form.value.username.length < 3 || form.value.username.length > 32)) {
    error.value = '用户名长度需在 3-32 位之间'
    return
  }
  if (mode.value === 'register' && (form.value.password.length < 6 || form.value.password.length > 64)) {
    error.value = '密码长度需在 6-64 位之间'
    return
  }
  // 与健康档案同一套三格手填校验（年必填、月日可空）；服务端落 birth_year / birth_month / birth_day
  let birth = { year: null, month: null, day: null }
  if (mode.value === 'register') {
    if (form.value.nickname.length > 64) {
      error.value = '昵称不能超过 64 个字符'
      return
    }
    const parsed = parseBirthParts(form.value.birthParts)
    if (!parsed.ok) {
      error.value = parsed.error || '请填写有效的出生日期'
      return
    }
    birth = parsed
  }
  sceneCtrl.value?.triggerPulse()
  loading.value = true
  error.value = ''
  try {
    // 登录/注册均返回 LoginVO；注册成功即登录（后端直接签发 token）
    const vo = mode.value === 'login'
      ? await login({ username: form.value.username, password: form.value.password })
      : await register({
          username: form.value.username,
          password: form.value.password,
          nickname: form.value.nickname.trim() || undefined,
          // 选填：填了就随注册在同一事务里写进健康档案
          gender: form.value.gender || undefined,
          birthYear: birth.year ?? undefined,
          birthMonth: birth.month ?? undefined,
          birthDay: birth.day ?? undefined
        })
    user.setLogin(vo)
    if (vo.role === 'admin') chat.clearGuestDraft()
    await router.replace(landingPath(vo.role))
  } catch (e) {
    // 后端校验 message（用户名已存在 / 封禁 / 密码错误等）直接展示
    error.value = /network error|timeout|failed to fetch/i.test(e.message)
      ? '暂时无法连接，请检查网络后重试。'
      : e.message || '暂时无法提交，请稍后重试。'
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.p-login {
  display: flex;
  flex-direction: column;
  height: 100vh;
  height: 100dvh;
  overflow-y: auto;
  background: var(--stage-aura), linear-gradient(130deg, var(--bg), var(--stage) 66%);
}
.p-login__topbar {
  width: min(100%, 1400px);
  margin: 0 auto;
  padding: max(20px, env(safe-area-inset-top)) 4% 0;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.p-login__brand, .p-login__guest, .p-login__chapter, .p-login__pause, .p-login__eye {
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
.p-login__brand { gap: 10px; font-size: 19px; font-weight: 700; }
.p-login__guest, .p-login__chapter, .p-login__pause, .p-login__eye {
  border: 0;
  background: transparent;
  min-height: 44px;
  color: var(--ink-2);
  font-size: 14px;
  cursor: pointer;
  transition: color .18s, background-color .18s;
}
.p-login__guest { gap: 6px; color: var(--leaf-deep); font-weight: 550; }
.p-login__guest:hover, .p-login__chapter:hover, .p-login__pause:hover, .p-login__eye:hover { color: var(--leaf); }
.p-login__stage {
  width: min(100%, 1160px);
  flex: 1 0 auto;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(400px, 430px);
  align-items: center;
  column-gap: clamp(36px, 6vw, 84px);
  margin: auto;
  padding: 32px 40px max(7dvh, 40px);
}
.p-login__intro { text-align: center; min-width: 0; }
.p-login__visual {
  height: clamp(305px, 47dvh, 480px);
  position: relative;
  isolation: isolate;
  display: grid;
  place-items: center;
}
.p-login__visual::before {
  content: '';
  position: absolute;
  z-index: -1;
  height: 100%;
  max-width: 100%;
  aspect-ratio: 1;
  border-radius: 50%;
  background: var(--diagram-rings), var(--diagram-halo);
}
.p-login__canvas, .p-login__hud { position: absolute; inset: 0; width: 100%; height: 100%; }
.p-login__canvas { cursor: grab; touch-action: pan-y; }
.p-login__canvas.is-dragging { cursor: grabbing; }
.p-login__hud { pointer-events: none; }
.p-login__still { filter: drop-shadow(var(--sh-body-drop)); }
.p-login__anchor {
  position: absolute;
  top: 0;
  left: 0;
  width: 10px;
  height: 10px;
  background: var(--pin-dot);
  border: 2px solid var(--surface);
  border-radius: 50%;
  box-shadow: var(--pin-dot-ring-on);
  opacity: 0;
  transition: opacity .24s;
}
.p-login__anchor.is-visible { opacity: 1; }
.p-login__anchor span {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  background: var(--surface-glass-strong);
  padding: 6px 12px;
  border-radius: var(--r-full);
  box-shadow: var(--sh-control);
  font-size: 13px;
  font-weight: 550;
  white-space: nowrap;
}
.p-login__anchor::after {
  content: '';
  position: absolute;
  top: 50%;
  width: 25px;
  height: 1px;
  background: var(--pin-line);
}
.p-login__anchor.is-right::after { left: 8px; }
.p-login__anchor.is-left::after { right: 8px; }
.is-right span { left: 33px; }
.is-left span { right: 33px; }
.p-login__caption { animation: p-arrive .34s var(--ease-out); }
.p-login__caption h2 { font-size: clamp(24px, 2.35vw, 32px); line-height: 1.5; }
.p-login__caption p, .p-login__head p { color: var(--ink-2); margin-top: 8px; line-height: 1.7; font-size: 15px; }
.p-login__chapters { display: flex; justify-content: center; align-items: center; gap: 8px; margin-top: 18px; }
.p-login__chapter, .p-login__pause { position: relative; padding-inline: 12px; font-weight: 550; }
.p-login__chapter[aria-pressed="true"] { color: var(--leaf-deep); }
.p-login__chapter::after {
  content: '';
  position: absolute;
  inset: auto 12px 4px;
  height: 2px;
  background: var(--leaf);
  transform: scaleX(0);
  transition: transform .25s var(--ease-out);
}
.p-login__chapter[aria-pressed="true"]::after { transform: scaleX(1); }
.p-login__card {
  display: flex;
  flex-direction: column;
  gap: 20px;
  position: relative;
  min-width: 0;
  background: var(--surface-glass-strong);
  padding: 36px;
  border: 1px solid var(--line);
  border-radius: var(--r-xl);
  box-shadow: var(--sh-omnibox);
  animation: p-arrive .32s var(--ease-out);
}
.p-login__head h1 { font-size: 28px; line-height: 1.4; font-weight: 700; }
.p-login__head p { font-size: 14px; margin-top: 5px; }
.p-login__field { display: grid; gap: 8px; min-width: 0; }
.p-login__field > label, .p-login__birth > div:first-child { font-size: 14px; font-weight: 550; }
.p-login__field > label span, .p-login__birth > div:first-child span {
  margin-left: 6px;
  color: var(--ink-3);
  font-size: 12px;
  font-weight: 400;
}
.p-login__input {
  width: 100%;
  min-width: 0;
  height: 46px;
  border: 1px solid var(--control-line);
  border-radius: var(--r-sm);
  padding-inline: 14px;
  color: var(--ink);
  background: var(--surface);
  font-size: 16px;
  transition: border-color .2s, box-shadow .2s;
}
.p-login__input::placeholder { color: var(--ink-3); }
.p-login .p-login__input:focus { outline: none; border-color: var(--leaf); box-shadow: 0 0 0 3px var(--leaf-glow); }
.p-login__input--pw { padding-right: 48px; }
.p-login__pw { position: relative; min-width: 0; }
.p-login__eye { position: absolute; top: 1px; right: 2px; width: 44px; border-radius: var(--r-sm); }
.p-login__extra {
  display: grid;
  grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr);
  align-items: end;
  gap: 18px 14px;
  animation: p-arrive .25s var(--ease-out);
}
.p-login__birth { grid-column: 1 / -1; }
.p-login__err { color: var(--alert); line-height: 1.6; font-size: 14px; }
.p-login__submit { margin-top: 4px; min-height: 48px; font-size: 16px; }
.p-login__submit svg { transition: transform .22s var(--ease-out); }
.p-login__submit:hover svg { transform: var(--hover-nudge); }
@media (max-width: 1024px), (max-height: 600px) {
  .p-login__stage {
    max-width: 470px;
    grid-template-columns: minmax(0, 1fr);
    padding: 32px 16px max(10dvh, 24px);
  }
}
@media (max-width: 540px) {
  .p-login { background: var(--stage-aura), var(--stage); }
  .p-login__topbar {
    padding: max(14px, env(safe-area-inset-top)) max(20px, env(safe-area-inset-right)) 0 max(20px, env(safe-area-inset-left));
  }
  .p-login__stage {
    align-items: start;
    padding: clamp(26px, 8dvh, 76px) max(22px, env(safe-area-inset-right)) max(28px, env(safe-area-inset-bottom)) max(22px, env(safe-area-inset-left));
  }
  .p-login__card { background: none; border: 0; box-shadow: none; padding: 0; }
  .p-login__head h1 { font-size: 26px; }
}
@media (max-height: 740px) {
  .p-login__stage { padding-block: 20px max(20px, env(safe-area-inset-bottom)); }
  .p-login__card { gap: 14px; }
}
@media (max-width: 350px) {
  .p-login__stage { padding-inline: 14px; }
  .p-login__extra { gap: 14px 9px; }
}
</style>
