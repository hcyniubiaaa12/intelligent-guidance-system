<template>
  <div class="patient-root p-login">
    <div class="p-login__ambient" aria-hidden="true">
      <div class="p-login__grid" />
    </div>

    <canvas ref="canvasRef" class="p-login__canvas" />

    <!-- 3D 空间投影追踪浮标（桌面端显式跟随当前 3D 形态旋转） -->
    <div class="p-login__hud" aria-hidden="true">
      <div
        v-for="(anchor, idx) in activeAnchors"
        :key="`${activeSceneIdx}-${idx}`"
        :ref="(el) => setHudRef(el, idx)"
        class="p-login__hud-node"
        :class="[`is-${anchor.tone}`, `is-${anchor.side}`]"
      >
        <div class="p-login__hud-anchor" />
        <div class="p-login__hud-stem" />
        <div class="p-login__hud-card">
          <span>{{ anchor.text }}</span>
          <span class="p-login__hud-tag">{{ anchor.tag }}</span>
        </div>
      </div>
    </div>

    <div class="p-login__shell">
      <header class="p-login__topbar">
        <div class="p-login__brand">
          <span class="p-login__brand-logo" aria-hidden="true">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
              <path
                d="M10.5 4.75a1.5 1.5 0 0 1 1.5 1.5v3.25h3.25a1.5 1.5 0 0 1 0 3H12v3.25a1.5 1.5 0 0 1-3 0V12.5H5.75a1.5 1.5 0 0 1 0-3H9V6.25a1.5 1.5 0 0 1 1.5-1.5Z"
                stroke="currentColor"
                stroke-width="1.7"
                stroke-linejoin="round"
              />
              <path
                d="M18.2 3.2c.25 1.35.95 2.05 2.3 2.3-1.35.25-2.05.95-2.3 2.3-.25-1.35-.95-2.05-2.3-2.3 1.35-.25 2.05-.95 2.3-2.3Z"
                fill="currentColor"
              />
            </svg>
          </span>
          <div>
            <div class="p-login__brand-name">智能导诊</div>
            <div class="p-login__brand-sub">智能导诊助手</div>
          </div>
        </div>

        <div class="p-login__topbar-ops">
          <div class="p-login__drag-pill">
            <span class="p-login__drag-dot" />
            <span>可拖拽 3D 模型自由旋转</span>
          </div>
          <button type="button" class="p-login__ghost-link" @click="router.push('/')">
            游客模式体验 ↗
          </button>
        </div>
      </header>

      <main class="p-login__stage">
        <!-- 左下方：随 3D 形态联动的编辑式章节控制器 -->
        <section class="p-login__editorial" aria-label="系统核心能力">
          <Transition name="p-ed" mode="out-in">
            <div :key="activeScene.key">
              <div class="p-login__kicker">{{ activeScene.kicker }}</div>
              <h2 class="p-login__hero">
                {{ activeScene.titlePrefix }}<br />
                {{ activeScene.titleLead }}<span>{{ activeScene.titleAccent }}</span>
              </h2>
              <p class="p-login__desc">{{ activeScene.desc }}</p>
            </div>
          </Transition>

          <div
            class="p-login__chapters"
            role="tablist"
            aria-label="切换 3D 场景"
            @mouseenter="sceneCtrl?.setPaused(true)"
            @mouseleave="sceneCtrl?.setPaused(false)"
          >
            <button
              v-for="(scene, idx) in LOGIN_SCENES"
              :key="scene.key"
              type="button"
              role="tab"
              class="p-login__chapter"
              :class="{ 'is-on': activeSceneIdx === idx }"
              :aria-selected="activeSceneIdx === idx ? 'true' : 'false'"
              @click="selectScene(idx)"
            >
              <span class="p-login__chapter-idx">0{{ idx + 1 }}</span>
              <span>{{ scene.label }}</span>
              <span
                v-if="activeSceneIdx === idx"
                :key="barCycleKey"
                class="p-login__chapter-bar"
                :class="{ 'is-static': isReducedMotion }"
                :style="{ animationDuration: `${SWITCH_INTERVAL_MS}ms` }"
              />
            </button>
          </div>
        </section>

        <!-- 右侧：液态瓷白毛玻璃登录/注册卡 -->
        <section class="p-login__card-wrap">
          <div ref="cardRef" class="p-login__card">
            <div class="p-login__card-accent" />

            <div class="p-login__hd">
              <div>
                <h1 class="p-login__title">
                  {{ mode === 'login' ? '欢迎回来' : '创建患者账号' }}
                </h1>
                <p class="p-login__hint">登录后开启您的专属智能导诊</p>
              </div>
            </div>

            <div class="p-login__tabs" role="tablist" aria-label="登录或注册">
              <span
                class="p-login__tab-thumb"
                :class="{ 'is-register': mode === 'register' }"
                aria-hidden="true"
              />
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
              <input
                id="u"
                v-model="form.username"
                class="p-login__input"
                autocomplete="username"
                placeholder="请输入用户名"
              />
            </div>

            <div class="p-login__field">
              <label class="p-eyebrow" for="p">密码</label>
              <div class="p-login__pw">
                <input
                  id="p"
                  v-model="form.password"
                  class="p-login__input p-login__input--pw"
                  :type="showPassword ? 'text' : 'password'"
                  :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
                  placeholder="请输入密码"
                  @focus="sceneCtrl?.setPrivacy(true)"
                  @blur="sceneCtrl?.setPrivacy(false)"
                  @keydown.enter="submit"
                />
                <button
                  type="button"
                  class="p-login__eye"
                  :aria-label="showPassword ? '隐藏密码' : '显示密码'"
                  :title="showPassword ? '隐藏密码' : '显示密码'"
                  @click="showPassword = !showPassword"
                >
                  <svg v-if="showPassword" width="18" height="18" viewBox="0 0 24 24" fill="none">
                    <path
                      d="M3 12s3.5-6 9-6 9 6 9 6-3.5 6-9 6-9-6-9-6Z"
                      stroke="currentColor"
                      stroke-width="1.7"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                    />
                    <circle cx="12" cy="12" r="2.75" stroke="currentColor" stroke-width="1.7" />
                  </svg>
                  <svg v-else width="18" height="18" viewBox="0 0 24 24" fill="none">
                    <path
                      d="M10.58 5.15A9.7 9.7 0 0 1 12 5c5.5 0 9 7 9 7a16.8 16.8 0 0 1-3.17 4.24M6.71 6.72C4.51 8.21 3 12 3 12s3.5 7 9 7a9.4 9.4 0 0 0 4.3-1.02"
                      stroke="currentColor"
                      stroke-width="1.7"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                    />
                    <path
                      d="M9.88 9.88a3 3 0 0 0 4.24 4.24M3 3l18 18"
                      stroke="currentColor"
                      stroke-width="1.7"
                      stroke-linecap="round"
                    />
                  </svg>
                </button>
              </div>
            </div>

            <div v-if="mode === 'register'" class="p-login__extra">
              <div class="p-login__field">
                <label class="p-eyebrow" for="n">昵称（选填）</label>
                <input
                  id="n"
                  v-model="form.nickname"
                  class="p-login__input"
                  placeholder="怎么称呼您"
                  @keydown.enter="submit"
                />
              </div>

              <div class="p-login__field">
                <label id="p-login-l-gender" class="p-eyebrow">性别（选填）</label>
                <PatientSelect
                  id="p-login-gender"
                  label-id="p-login-l-gender"
                  v-model="form.gender"
                  :options="genderOptions"
                  placeholder="选填，可不选"
                />
              </div>

              <div class="p-login__field">
                <div class="p-login__fieldhd">
                  <label id="p-login-l-birth" class="p-eyebrow">出生日期（选填）</label>
                  <span v-if="birthAgeHint" class="p-login__age">{{ birthAgeHint }}</span>
                </div>
                <PatientBirthInput
                  label-id="p-login-l-birth"
                  v-model="form.birthParts"
                />
              </div>
            </div>

            <p v-if="error" class="p-login__err">{{ error }}</p>

            <button class="p-btn p-login__submit" :disabled="loading" @click="submit">
              {{ loading ? '请稍候…' : mode === 'login' ? '立即登录' : '完成注册并开始' }}
            </button>

            <div class="p-login__foot">
              <button type="button" class="p-login__guest" @click="router.push('/')">
                ← 先以游客身份浏览
              </button>
            </div>
          </div>
        </section>
      </main>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { login, register } from '../../api/auth'
import { ageFromBirthParts, parseBirthParts } from '../../utils/datePicker'
import { LOGIN_SCENES, SWITCH_INTERVAL_MS, mountLoginScene3d } from '../../utils/loginScene3d'
import PatientBirthInput from '../../components/patient/PatientBirthInput.vue'
import PatientSelect from '../../components/patient/PatientSelect.vue'
import '../../styles/patient.css'

const router = useRouter()
const route = useRoute()
const user = useUserStore()

const canvasRef = ref(null)
const cardRef = ref(null)
const hudRefs = ref([])
const sceneCtrl = ref(null)
const activeSceneIdx = ref(0)
const barCycleKey = ref(0)
const isReducedMotion = ref(false)

const activeScene = computed(() => LOGIN_SCENES[activeSceneIdx.value] || LOGIN_SCENES[0])
const activeAnchors = computed(() => activeScene.value.anchors || [])

function setHudRef(el, idx) {
  hudRefs.value[idx] = el || null
}

function selectScene(idx) {
  sceneCtrl.value?.switchScene(idx, true)
}

onMounted(() => {
  sceneCtrl.value = mountLoginScene3d({
    canvas: canvasRef.value,
    getHudNodes: () => hudRefs.value,
    onSceneChange: (idx) => {
      activeSceneIdx.value = idx
      barCycleKey.value += 1
    },
    onCardPointer: (clientX, clientY) => {
      const card = cardRef.value
      if (!card) return
      const rect = card.getBoundingClientRect()
      card.style.setProperty('--mx', `${clientX - rect.left}px`)
      card.style.setProperty('--my', `${clientY - rect.top}px`)
    }
  })
  isReducedMotion.value = Boolean(sceneCtrl.value?.reducedMotion)
})

onBeforeUnmount(() => {
  sceneCtrl.value?.destroy()
  sceneCtrl.value = null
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
  mode.value = next
  showPassword.value = false
  error.value = ''
  sceneCtrl.value?.triggerPulse()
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
/* 登录 / 注册页 —— 清瓷脉境 3D（方向 04「导诊伙伴」延伸）
   清瓷光学底 + 全屏原生 WebGL 3D 粒子雕塑 + 空间投影浮标 + 右侧毛玻璃登录卡。 */

.p-login {
  position: relative;
  isolation: isolate;
  height: 100vh;
  height: 100dvh;
  overflow-x: hidden;
  overflow-y: auto;
  background: var(--bg);
}

/* 底层光学氛围 + 渐隐点阵 */
.p-login__ambient {
  position: fixed;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  overflow: hidden;
  background:
    radial-gradient(circle at 28% 36%, rgba(182, 211, 223, .36) 0%, transparent 48%),
    radial-gradient(circle at 76% 78%, rgba(184, 115, 36, .06) 0%, transparent 44%),
    radial-gradient(circle at 60% 12%, rgba(31, 110, 140, .09) 0%, transparent 40%),
    var(--bg);
}
.p-login__grid {
  position: absolute;
  inset: 0;
  background-image: radial-gradient(rgba(91, 116, 130, .14) 1px, transparent 1px);
  background-size: 28px 28px;
  -webkit-mask-image: radial-gradient(ellipse 80% 76% at 44% 50%, #000 18%, transparent 86%);
  mask-image: radial-gradient(ellipse 80% 76% at 44% 50%, #000 18%, transparent 86%);
  opacity: .65;
}

/* 全屏 WebGL 3D 画布 */
.p-login__canvas {
  position: fixed;
  inset: 0;
  z-index: 1;
  width: 100%;
  height: 100%;
  display: block;
  cursor: grab;
  touch-action: none;
}
.p-login__canvas.is-dragging {
  cursor: grabbing;
}

/* 3D 空间投影追踪浮标 */
.p-login__hud {
  position: fixed;
  inset: 0;
  z-index: 2;
  pointer-events: none;
  overflow: hidden;
}
.p-login__hud-node {
  position: absolute;
  left: 0;
  top: 0;
  transform: translate3d(-9999px, -9999px, 0);
  will-change: transform, opacity;
  opacity: 0;
  transition: opacity .35s cubic-bezier(.22, 1, .36, 1);
}
.p-login__hud-node.is-visible {
  opacity: 1;
}
.p-login__hud-anchor {
  position: relative;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: var(--leaf);
  border: 2px solid var(--surface);
  box-shadow: 0 0 0 4px rgba(31, 110, 140, .18), 0 4px 12px rgba(31, 110, 140, .24);
}
.p-login__hud-node.is-apricot .p-login__hud-anchor {
  background: var(--apricot);
  box-shadow: 0 0 0 4px rgba(184, 115, 36, .20), 0 4px 12px rgba(184, 115, 36, .26);
}
.p-login__hud-node.is-alert .p-login__hud-anchor {
  background: var(--alert);
  box-shadow: 0 0 0 4px rgba(158, 59, 59, .20), 0 4px 12px rgba(158, 59, 59, .26);
}
.p-login__hud-anchor::after {
  content: '';
  position: absolute;
  inset: -6px;
  border-radius: 50%;
  border: 1px solid var(--leaf);
  opacity: .45;
  animation: loginHudPulse 2.4s ease-out infinite;
}
.p-login__hud-node.is-apricot .p-login__hud-anchor::after { border-color: var(--apricot); }
.p-login__hud-node.is-alert .p-login__hud-anchor::after { border-color: var(--alert); }
@keyframes loginHudPulse {
  0% { transform: scale(.7); opacity: .7; }
  100% { transform: scale(2.1); opacity: 0; }
}
.p-login__hud-stem {
  position: absolute;
  left: 10px;
  top: 4px;
  width: 24px;
  height: 1px;
  background: linear-gradient(90deg, rgba(31, 110, 140, .48), rgba(31, 110, 140, .14));
}
.p-login__hud-node.is-left .p-login__hud-stem {
  left: auto;
  right: 10px;
  background: linear-gradient(270deg, rgba(31, 110, 140, .48), rgba(31, 110, 140, .14));
}
.p-login__hud-card {
  position: absolute;
  left: 34px;
  top: -15px;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
  padding: 6px 12px;
  border-radius: var(--r-full);
  border: 1px solid rgba(255, 255, 255, .88);
  background: rgba(252, 254, 255, .82);
  backdrop-filter: blur(12px);
  box-shadow: 0 8px 24px rgba(24, 32, 38, .08), inset 0 1px 0 rgba(255, 255, 255, .9);
  font-size: 11.5px;
  font-weight: 500;
  color: var(--ink);
}
.p-login__hud-node.is-left .p-login__hud-card {
  left: auto;
  right: 34px;
}
.p-login__hud-tag {
  padding: 1px 7px;
  border-radius: var(--r-full);
  font-size: 10px;
  font-weight: 600;
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}
.p-login__hud-node.is-apricot .p-login__hud-tag {
  background: var(--apricot-soft);
  color: var(--apricot-deep);
}
.p-login__hud-node.is-alert .p-login__hud-tag {
  background: var(--alert-soft);
  color: var(--alert);
}

/* 前景交互外壳 */
.p-login__shell {
  position: relative;
  z-index: 3;
  min-height: 100dvh;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: 24px 36px 28px;
  pointer-events: none;
}
.p-login__topbar,
.p-login__chapters,
.p-login__card {
  pointer-events: auto;
}

.p-login__topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}
.p-login__brand {
  display: flex;
  align-items: center;
  gap: 12px;
}
.p-login__brand-logo {
  flex: none;
  width: 40px;
  height: 40px;
  border-radius: var(--r-sm);
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--leaf-grad);
  color: var(--on-accent);
  box-shadow: var(--sh-primary);
}
.p-login__brand-name {
  font-size: 16px;
  font-weight: 600;
  letter-spacing: .02em;
  color: var(--ink);
  line-height: 1.3;
}
.p-login__brand-sub {
  margin-top: 1px;
  font-size: 11.5px;
  color: var(--leaf-deep);
  opacity: .85;
}
.p-login__topbar-ops {
  display: flex;
  align-items: center;
  gap: 12px;
}
.p-login__drag-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 7px 13px;
  border-radius: var(--r-full);
  border: 1px solid var(--line);
  background: rgba(255, 255, 255, .68);
  backdrop-filter: blur(10px);
  font-size: 11.5px;
  color: var(--ink-2);
  pointer-events: none;
}
.p-login__drag-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #4BA3C3;
  box-shadow: 0 0 8px #4BA3C3;
}
.p-login__ghost-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 16px;
  border-radius: var(--r-full);
  border: 1px solid var(--line-2);
  background: rgba(255, 255, 255, .82);
  backdrop-filter: blur(10px);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ink);
  cursor: pointer;
  transition: transform .18s ease, border-color .18s ease, color .18s ease, box-shadow .18s ease;
}
.p-login__ghost-link:hover {
  transform: translateY(-1px);
  border-color: var(--leaf);
  color: var(--leaf-deep);
  box-shadow: var(--sh-rest);
}

/* 中央舞台 */
.p-login__stage {
  flex: 1;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 424px;
  align-items: end;
  gap: 40px;
  max-width: 1320px;
  width: 100%;
  margin: 0 auto;
  padding: 20px 0 6px;
}
.p-login__editorial {
  padding-bottom: 12px;
  max-width: 520px;
}
.p-ed-enter-active,
.p-ed-leave-active {
  transition: opacity .24s ease, transform .24s cubic-bezier(.22, 1, .36, 1);
}
.p-ed-enter-from { opacity: 0; transform: translateY(6px); }
.p-ed-leave-to { opacity: 0; transform: translateY(-6px); }

.p-login__kicker {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: .08em;
  color: var(--leaf-deep);
}
.p-login__kicker::before {
  content: '';
  width: 24px;
  height: 1.5px;
  background: var(--leaf);
}
.p-login__hero {
  margin-top: 14px;
  font-size: clamp(30px, 3.5vw, 42px);
  font-weight: 600;
  line-height: 1.24;
  letter-spacing: -.015em;
  color: var(--ink);
}
.p-login__hero span {
  color: var(--leaf);
}
.p-login__desc {
  margin-top: 12px;
  font-size: 14px;
  line-height: 1.75;
  color: var(--ink-2);
}

/* 3 章节交互胶囊条 */
.p-login__chapters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 24px;
}
.p-login__chapter {
  position: relative;
  overflow: hidden;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 9px 14px 11px;
  border-radius: var(--r-sm);
  border: 1px solid var(--line);
  background: rgba(255, 255, 255, .74);
  backdrop-filter: blur(10px);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ink-2);
  cursor: pointer;
  transition: border-color .2s, color .2s, background .2s, transform .2s cubic-bezier(.22, 1, .36, 1), box-shadow .2s;
}
.p-login__chapter:hover {
  transform: translateY(-1px);
  border-color: var(--line-2);
  color: var(--ink);
}
.p-login__chapter.is-on {
  border-color: rgba(31, 110, 140, .34);
  background: rgba(252, 254, 255, .94);
  color: var(--leaf-deep);
  font-weight: 600;
  box-shadow: var(--sh-rest);
}
.p-login__chapter-idx {
  font-size: 10.5px;
  opacity: .65;
  font-variant-numeric: tabular-nums;
}
.p-login__chapter-bar {
  position: absolute;
  left: 0;
  bottom: 0;
  width: 100%;
  height: 2.5px;
  background: linear-gradient(90deg, var(--leaf), #4BA3C3);
  transform-origin: left center;
  animation: loginChapterBar linear forwards;
}
.p-login__chapter-bar.is-static {
  animation: none;
  transform: scaleX(1);
}
@keyframes loginChapterBar {
  from { transform: scaleX(0); }
  to { transform: scaleX(1); }
}

/* 右侧瓷白毛玻璃登录卡（不设 overflow: hidden 以免裁掉下拉框） */
.p-login__card-wrap {
  align-self: center;
  width: 100%;
}
.p-login__card {
  position: relative;
  width: 100%;
  padding: 30px 28px 22px;
  background: rgba(252, 254, 255, .88);
  backdrop-filter: blur(22px) saturate(140%);
  border: 1px solid rgba(255, 255, 255, .9);
  border-radius: var(--r-lg);
  box-shadow:
    0 24px 60px rgba(24, 32, 38, .09),
    0 4px 14px rgba(24, 32, 38, .04),
    inset 0 1px 0 rgba(255, 255, 255, .95);
}
.p-login__card::before {
  content: '';
  position: absolute;
  inset: -1px;
  border-radius: var(--r-lg);
  padding: 1.5px;
  background: radial-gradient(
    340px circle at var(--mx, 50%) var(--my, 15%),
    rgba(31, 110, 140, .38),
    rgba(184, 115, 36, .14) 35%,
    transparent 70%
  );
  -webkit-mask: linear-gradient(#fff 0 0) content-box, linear-gradient(#fff 0 0);
  -webkit-mask-composite: xor;
  mask-composite: exclude;
  pointer-events: none;
}
.p-login__card-accent {
  position: absolute;
  top: 0;
  left: 28px;
  right: 28px;
  height: 3px;
  border-radius: 0 0 4px 4px;
  background: linear-gradient(90deg, var(--leaf), #4BA3C3 70%, var(--apricot));
}
.p-login__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.p-login__title {
  font-size: 22px;
  font-weight: 600;
  letter-spacing: -.01em;
  line-height: 1.3;
  color: var(--ink);
}
.p-login__hint {
  margin-top: 4px;
  font-size: 12.5px;
  line-height: 1.65;
  color: var(--ink-2);
}

/* 滑动药丸 Tab */
.p-login__tabs {
  position: relative;
  display: flex;
  gap: 4px;
  margin-top: 20px;
  padding: 4px;
  border-radius: var(--r-full);
  background: var(--rail-pill);
}
.p-login__tab-thumb {
  position: absolute;
  top: 4px;
  left: 4px;
  width: calc(50% - 4px);
  height: calc(100% - 8px);
  border-radius: var(--r-full);
  background: var(--surface);
  box-shadow: var(--sh-raised);
  transition: transform .24s cubic-bezier(.22, 1, .36, 1);
  pointer-events: none;
}
.p-login__tab-thumb.is-register {
  transform: translateX(100%);
}
.p-login__tab {
  position: relative;
  z-index: 1;
  flex: 1;
  min-height: 36px;
  border: 0;
  border-radius: var(--r-full);
  background: transparent;
  font-family: var(--sans);
  font-size: 12.5px;
  color: var(--ink-2);
  cursor: pointer;
  transition: color .18s ease;
}
.p-login__tab:hover { color: var(--leaf-deep); }
.p-login__tab.is-on {
  color: var(--leaf-deep);
  font-weight: 600;
}
@media (hover: none) {
  .p-login__tab { min-height: 44px; }
}

/* 表单字段 */
.p-login__field { margin-top: 15px; }
.p-login__field label { display: block; margin-bottom: 6px; }
.p-login__fieldhd {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
}
.p-login__fieldhd label { margin-bottom: 0; }
.p-login__age {
  font-size: 12px;
  font-weight: 600;
  color: var(--leaf-deep);
}
.p-login__pw { position: relative; }
.p-login__input {
  width: 100%;
  min-height: 44px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: rgba(255, 255, 255, .92);
  font-family: var(--sans);
  font-size: 13.5px;
  color: var(--ink);
  transition: border-color .18s ease, box-shadow .18s ease, background .18s ease;
}
.p-login__input--pw { padding-right: 44px; }
.p-login__input::placeholder { color: var(--ink-3); }
.p-login__input:focus,
.p-login__input:focus-visible {
  outline: none;
  background: var(--surface);
  border-color: var(--leaf);
  box-shadow: 0 0 0 3px var(--leaf-glow);
}
.p-login__eye {
  position: absolute;
  top: 50%;
  right: 4px;
  transform: translateY(-50%);
  display: flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border: 0;
  border-radius: var(--r-xs);
  background: transparent;
  color: var(--ink-3);
  cursor: pointer;
  transition: color .18s ease, background .18s ease;
}
.p-login__eye:hover {
  color: var(--leaf-deep);
  background: var(--hover-soft);
}

.p-login__extra {
  animation: loginExtraIn .24s ease both;
}
@keyframes loginExtraIn {
  from { opacity: 0; transform: translateY(-4px); }
  to { opacity: 1; transform: translateY(0); }
}

.p-login__err {
  margin-top: 12px;
  padding: 12px 16px;
  border-left: 3px solid var(--alert);
  border-radius: var(--r-sm);
  background: var(--alert-soft);
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--alert);
}

/* 流光主按钮 */
.p-login__submit {
  position: relative;
  overflow: hidden;
  margin-top: 20px;
}
.p-login__submit::after {
  content: '';
  position: absolute;
  top: 0;
  left: -120%;
  width: 70%;
  height: 100%;
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, .28), transparent);
  transform: skewX(-20deg);
  transition: left .55s ease;
}
.p-login__submit:hover:not(:disabled)::after {
  left: 140%;
}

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

/* 窄屏自适应：退回居中单卡并允许自然滚动 */
@media (max-width: 1024px) {
  .p-login__shell {
    padding: 18px 20px 24px;
  }
  .p-login__canvas {
    touch-action: pan-y;
    pointer-events: none;
  }
  .p-login__hud,
  .p-login__drag-pill {
    display: none;
  }
  .p-login__stage {
    grid-template-columns: 1fr;
    align-items: center;
    justify-items: center;
    gap: 24px;
  }
  .p-login__editorial {
    max-width: 424px;
    text-align: center;
    padding-bottom: 0;
  }
  .p-login__kicker::before {
    display: none;
  }
  .p-login__chapters {
    justify-content: center;
  }
  .p-login__card-wrap {
    max-width: 424px;
  }
}

@media (max-width: 767px) {
  .p-login {
    overscroll-behavior-y: contain;
  }
  .p-login__shell {
    padding: max(14px, env(safe-area-inset-top)) max(16px, env(safe-area-inset-right)) max(24px, env(safe-area-inset-bottom)) max(16px, env(safe-area-inset-left));
  }
  .p-login__topbar {
    gap: 10px;
  }
  .p-login__brand {
    min-width: 0;
    gap: 10px;
  }
  .p-login__brand-logo {
    width: 36px;
    height: 36px;
  }
  .p-login__brand-name {
    font-size: 15px;
  }
  .p-login__ghost-link {
    min-height: 40px;
    padding: 0 13px;
    white-space: nowrap;
    flex-shrink: 0;
  }
  .p-login__stage {
    gap: 18px;
    padding: 14px 0 4px;
    align-content: start;
  }
  .p-login__editorial {
    max-width: 100%;
  }
  .p-login__hero {
    margin-top: 10px;
    font-size: 26px;
    line-height: 1.28;
  }
  .p-login__desc {
    margin-top: 8px;
    font-size: 13px;
    line-height: 1.65;
  }
  .p-login__chapters {
    gap: 8px;
    margin-top: 14px;
  }
  .p-login__chapter {
    min-height: 40px;
    padding: 8px 11px 10px;
    gap: 6px;
    font-size: 12px;
  }
  .p-login__card-wrap {
    max-width: 100%;
  }
  .p-login__card {
    padding: 24px 20px 18px;
  }
  .p-login__card-accent {
    left: 20px;
    right: 20px;
  }
  .p-login__title {
    font-size: 20px;
  }
  .p-login__input {
    font-size: 16px;
  }
  .p-login__input--pw {
    padding-right: 48px;
  }
  .p-login__eye {
    right: 0;
    width: 44px;
    height: 44px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .p-login__hud-anchor::after,
  .p-login__chapter-bar,
  .p-login__extra {
    animation: none !important;
  }
  .p-login__tab-thumb,
  .p-ed-enter-active,
  .p-ed-leave-active,
  .p-login__submit::after {
    transition: none !important;
  }
}
</style>
