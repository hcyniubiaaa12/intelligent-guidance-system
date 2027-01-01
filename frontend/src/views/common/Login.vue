<template>
  <dialog ref="dialog" class="p-login site-ui" aria-labelledby="gate-heading"
    @cancel.prevent="dismiss" @pointerdown="outside = $event.target === dialog"
    @click.self="outside && dismiss()" @focusin="keepVisible">
    <div class="gate-content">
      <div class="gate-photo" aria-hidden="true">
        <div class="identity">
          <span class="identity-mark"><BrandMark /></span>
          <span class="identity-word">
            <b>医<span>向导</span></b
            ><small>CARE GUIDE</small>
          </span>
        </div>
        <div class="gate-caption"><i></i> 从导诊到挂号<br /><b>再到诊室门口</b></div>
      </div>
      <div class="gate-panel" ref="sheet">
        <button type="button" class="cancel-gate" :disabled="loading" aria-label="关闭登录窗口" @click="dismiss">
          <Icon name="X" size="22" />
        </button>
        <form :aria-busy="loading" novalidate @input="clearError" @submit.prevent="submit">
          <h1 id="gate-heading" ref="heading" tabindex="-1" autofocus>{{ signup ? '注册账号' : '登录医向导' }}</h1>
          <p v-if="summary" class="gate-lead">将为您保留所选的「{{ summary }}」</p>
          <div class="p-login__field">
            <label for="u">用户名</label>
            <div class="gate-field">
              <Icon name="UserRound" size="18" />
              <input id="u" v-model="form.username" class="p-login__input" name="username" autocomplete="username"
                autocapitalize="none" :spellcheck="false" enterkeyhint="next" :aria-invalid="invalid === 'u'" :aria-describedby="invalid === 'u' ? 'login-error' : null" required
                :placeholder="signup ? '2–32 个字符' : '请输入用户名'" :disabled="loading"
                @keydown.enter="focusPassword"/>
            </div>
            <p v-if="invalid === 'u'" id="login-error" class="gate-error" role="alert">{{ error }}</p>
          </div>
          <div class="p-login__field">
            <label for="p">密码</label>
            <div class="gate-field">
              <Icon name="LockKeyhole" size="18" />
              <input id="p" ref="passwordEl" v-model="form.password" class="p-login__input p-login__input--pw" name="password"
                :type="showPassword ? 'text' : 'password'" :disabled="loading" :aria-invalid="invalid === 'p'" :aria-describedby="invalid === 'p' ? 'login-error' : null" required
                :autocomplete="signup ? 'new-password' : 'current-password'" enterkeyhint="go"
                :placeholder="signup ? '6–64 个字符' : '请输入密码'"
                autocapitalize="none" :spellcheck="false"/>
              <button type="button" :aria-label="showPassword ? '隐藏密码' : '显示密码'" :disabled="loading"
                :aria-pressed="showPassword" @mousedown.prevent @click="showPassword = !showPassword">
                <Icon :name="showPassword ? 'EyeOff' : 'Eye'" size="18" />
              </button>
            </div>
            <p v-if="invalid === 'p'" id="login-error" class="gate-error" role="alert">{{ error }}</p>
          </div>
          <button v-if="signup" type="button" class="p-login__optional" aria-controls="login-details"
            :aria-expanded="expanded" :disabled="loading" @click="expanded = !expanded">
            补充个人信息（选填）
            <svg aria-hidden="true" width="18" height="18" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <path d="M3 10h14"/><path v-if="!expanded" d="M10 3v14"/>
            </svg>
          </button>
          <div v-if="signup" v-show="expanded" id="login-details" class="p-login__extra">
            <div class="p-login__field">
              <label for="n">昵称<span>选填</span></label>
              <input id="n" v-model="form.nickname" class="extra-input" name="nickname" enterkeyhint="go" autocomplete="nickname"
                :aria-invalid="invalid === 'n'" :aria-describedby="invalid === 'n' ? 'login-error' : null" :disabled="loading" placeholder="怎么称呼您"/>
              <p v-if="invalid === 'n'" id="login-error" class="p-login__err" role="alert">{{ error }}</p>
            </div>
            <div class="p-login__field">
              <label id="p-login-l-gender" for="p-login-gender">性别<span>选填</span></label>
              <PatientSelect id="p-login-gender" label-id="p-login-l-gender" v-model="form.gender"
                :options="genderOptions" :disabled="loading" placeholder="请选择" none-label="不填写"/>
            </div>
            <div class="p-login__field p-login__birth">
              <div id="p-login-l-birth">出生日期<span>选填</span><span v-if="birthAgeHint">{{ birthAgeHint }}</span></div>
              <PatientBirthInput label-id="p-login-l-birth" :submitted="invalid === 'birth'" v-model="form.birthParts" :disabled="loading"/>
            </div>
          </div>
          <p v-if="error && !invalid" ref="errorEl" class="gate-error" role="alert">{{ error }}</p>
          <button type="submit" class="confirm-login p-login__submit" :disabled="loading">
            {{ loading ? '请稍候…' : signup ? '注册并登录' : '登录并继续' }} <Icon name="MoveRight" size="20" />
          </button>
          <p class="gate-switch">
            {{ signup ? '已有账号？' : '第一次使用？' }}
            <button type="button" :disabled="loading" @click="switchMode">{{ signup ? '返回登录' : '注册账号' }}</button>
          </p>
        </form>
        <small class="gate-note"><Icon name="ShieldCheck" size="15" />请在个人设备上使用，完成后退出登录</small>
      </div>
    </div>
  </dialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { login, register, logout } from '../../api/auth'
import { ageFromBirthParts } from '../../utils/datePicker'
import { loginRequest } from '../../utils/loginForm'
import { Icon } from '../../components/patient/visit/Icon'
import PatientBirthInput from '../../components/patient/PatientBirthInput.vue'
import PatientSelect from '../../components/patient/PatientSelect.vue'
import BrandMark from './BrandMark.vue'

defineProps({ summary: String })
const emit = defineEmits(['close', 'authenticated'])
const dialog = ref(null)
const sheet = ref(null)
const heading = ref(null)
const passwordEl = ref(null)
const errorEl = ref(null)
const outside = ref(false)
const signup = ref(false)
const expanded = ref(false)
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

const error = ref('')
const invalid = ref('')

function clearError() {
  error.value = ''
  invalid.value = ''
}

function dismiss() {
  if (!loading.value) emit('close')
}

async function switchMode() {
  signup.value = !signup.value
  form.value.password = ''
  showPassword.value = false
  clearError()
  await nextTick()
  heading.value?.focus({ preventScroll: true })
  if (dialog.value) dialog.value.scrollTop = 0
}

function focusPassword(event) {
  if (event.isComposing) return
  event.preventDefault()
  passwordEl.value?.focus()
}

// 只在面板内滚动，避免键盘弹出或校验失败时带动背后的导诊页面。
let frame
function keepVisible() {
  cancelAnimationFrame(frame)
  frame = requestAnimationFrame(() => {
    const target = document.activeElement
    if (!sheet.value?.contains(target)) return
    const field = target.closest('.p-login__field')
    if (!field) return
    // 横屏软键盘可能只留下一行空间，先保证正在输入的控件完整可见。
    const height = dialog.value.clientHeight
    const item = field.offsetHeight > height ? target : field
    item.scrollIntoView({ block: field.offsetHeight + 16 > height ? 'center' : 'nearest' })
  })
}

function syncViewport() {
  const vv = window.visualViewport
  const el = dialog.value
  if (!el) return
  if (!vv || vv.scale > 1.01) {
    el.style.removeProperty('--login-height')
    el.style.removeProperty('--login-offset')
    el.classList.remove('has-keyboard')
    return
  }
  el.style.setProperty('--login-height', Math.round(vv.height) + 'px')
  el.style.setProperty('--login-offset', Math.round(vv.offsetTop) + 'px')
  el.classList.toggle('has-keyboard', window.innerHeight - vv.height > 110)
  keepVisible()
}

onMounted(() => {
  syncViewport()
  dialog.value.showModal()
  window.visualViewport?.addEventListener('resize', syncViewport)
  window.visualViewport?.addEventListener('scroll', syncViewport)
})
onBeforeUnmount(() => {
  cancelAnimationFrame(frame)
  window.visualViewport?.removeEventListener('resize', syncViewport)
  window.visualViewport?.removeEventListener('scroll', syncViewport)
  dialog.value?.close()
})

async function submit() {
  if (loading.value) return
  const result = loginRequest(form.value, signup.value)
  if (result.field) {
    if (result.field === 'n' || result.field === 'birth') expanded.value = true
    invalid.value = result.field
    error.value = result.message
    await nextTick()
    const selector = result.field === 'birth' ? '.p-birth__in' : '#' + result.field
    sheet.value?.querySelector(selector)?.focus({ preventScroll: true })
    keepVisible()
    return
  }
  loading.value = true
  clearError()
  try {
    const account = await (signup.value ? register : login)(result.data)
    if (dialog.value?.open) emit('authenticated', account)
    else await logout(account.token).catch(() => {})
  } catch (e) {
    error.value = /network error|timeout|failed to fetch/i.test(e.message)
      ? '暂时无法连接，请检查网络后重试。'
      : e.message || '暂时无法提交，请稍后重试。'
    await nextTick()
    errorEl.value?.scrollIntoView({ block: 'nearest' })
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.p-login {
  width: min(842px, calc(100% - 44px));
  max-width: none;
  --login-height: 100dvh;
  --login-offset: 0px;
  top: var(--login-offset);
  max-height: calc(var(--login-height) - 36px);
  min-width: 0;
  padding: 0;
  overflow-y: auto;
  border: 0;
  margin: auto;
  border-radius: 26px;
  color: var(--navy);
  background: var(--ivory);
  box-shadow: var(--login-shadow);
  overscroll-behavior: contain;
}
.p-login::backdrop {
  background: var(--login-mask);
  backdrop-filter: blur(7px);
}
.p-login[open] {
  animation: gate-in 0.4s var(--ease);
}
@keyframes gate-in {
  from {
    opacity: 0;
    transform: translateY(14px) scale(0.98);
  }
}
.gate-content {
  display: grid;
  grid-template-columns: minmax(0, 41fr) minmax(0, 59fr);
  min-height: min(550px, 85dvh);
}
.gate-photo {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: space-between;
  padding: 36px 32px 42px;
  background:
    linear-gradient(180deg, var(--login-mask), transparent 39%, transparent 47%, color-mix(in srgb, var(--night) 80%, transparent)),
    url('../../assets/patient/visit/cardsCare.webp') center center/auto 100%;
  color: var(--ivory);
}
.gate-photo .identity b {
  font-size: 23px;
}
.gate-photo .identity small {
  font-size: 10px;
}
.gate-caption {
  line-height: 1.52;
  letter-spacing: 0.07em;
  font-size: 27px;
  font-weight: 290;
}
.gate-caption b {
  font-weight: 530;
}
.gate-caption i {
  display: block;
  width: 42px;
  height: 2px;
  background: var(--gold);
  margin-bottom: 19px;
}
.gate-panel {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 60px clamp(30px, 5vw, 68px) 72px;
  background: var(--surface);
}
.cancel-gate {
  position: absolute;
  right: 18px;
  top: 18px;
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  border-radius: 50%;
}
.cancel-gate:hover {
  background: var(--paper);
}
.p-login h1:focus { outline: none; }
h1 {
  font-weight: 540;
  letter-spacing: 0.04em;
  font-size: clamp(24px, 3.35vw, 32px);
  line-height: 1.35;
}
h1 + .p-login__field {
  margin-top: 26px;
}
.gate-lead {
  font-size: 15px;
  color: var(--ink-3);
  margin: 10px 0 27px;
  line-height: 1.6;
}
label {
  font-weight: 490;
  display: inline-block;
  font-size: 14px;
  margin-bottom: 8px;
}
.gate-field {
  height: 51px;
  background: white;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 15px;
  color: var(--muted);
  border: 1px solid var(--border-arch);
  border-radius: 12px;
  transition: border-color .18s, box-shadow .18s;
}
.gate-field:has(input:focus),
.p-login .extra-input:focus,
.p-login__extra :deep(.p-birth__in:focus) {
  outline: none;
  border-color: var(--ink);
  box-shadow: 0 0 0 3px var(--leaf-wash);
}
.gate-field input:focus { outline: none; }
.gate-field input {
  flex: 1;
  min-width: 0;
  height: 100%;
  background: none;
  border: none;
  color: var(--navy);
  font-size: 16px;
}
.gate-field input::-ms-reveal,
.gate-field input::-ms-clear {
  display: none;
  width: 0;
  height: 0;
}
.gate-field button {
  display: grid;
  place-items: center;
  height: 42px;
  width: 36px;
  border-radius: 8px;
  margin-right: -8px;
}
.gate-field button:focus-visible { outline-offset: -2px; }
.p-login__field + .p-login__field {
  margin-top: 19px;
}
.gate-error {
  font-size: 13px;
  color: var(--alert);
  margin-top: 10px;
}
.gate-error button {
  text-decoration: underline;
}
.gate-panel .confirm-login {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 14px;
  font-weight: 490;
  background: var(--navy);
  color: white;
  letter-spacing: 0.08em;
  width: 100%;
  min-height: 50px;
  border-radius: 32px;
  margin-top: 26px;
  transition: background 0.2s;
}
.gate-panel .confirm-login:hover {
  background: var(--leaf-grad-hover);
}
.gate-panel .confirm-login svg {
  transition: transform 0.3s;
}
.confirm-login:hover svg {
  transform: translateX(5px);
}
.gate-switch {
  margin-top: 19px;
  text-align: center;
  font-size: 14px;
  color: var(--ink-3);
}
.gate-switch button {
  margin-left: 5px;
  color: var(--ink);
  border-bottom: 1px solid var(--bronze);
  font-weight: 490;
  padding-bottom: 3px;
}
.gate-note {
  font-size: 12.5px;
  color: var(--muted);
  display: flex;
  gap: 6px;
  align-items: center;
  justify-content: center;
}
.gate-note {
  position: absolute;
  inset: auto 14px 23px;
  text-align: center;
}
.gate-lead, .gate-field { overflow-wrap: anywhere; }
.gate-panel { min-width: 0; }
.p-login__optional {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding-block: 16px 4px;
  color: var(--ink-2);
  font-size: 14px;
}
.p-login__extra {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-top: 16px;
  font-size: 14px;
}
.p-login__extra .p-login__field { min-width: 0; margin: 0; }
.p-login__extra span { margin-left: 6px; color: var(--ink-3); font-size: 12px; }
.p-login__birth { grid-column: 1 / -1; }
.p-login__birth > div:first-child { margin-bottom: 8px; }
.extra-input, .p-login__extra :deep(.p-sel__btn), .p-login__extra :deep(.p-birth__in) {
  border: 1px solid var(--border-arch);
  border-radius: 10px;
  font-size: 15px;
  width: 100%;
  padding: 0 9px;
  min-height: 42px;
  background: var(--white);
}
.p-login__extra :deep(.p-birth__cell) { flex: 1 1 0; }
.p-login__extra :deep(.p-birth__cell:first-child) { flex-grow: 1.4; }
.p-login__extra :deep(.p-birth__in) { padding-inline: 3px; min-width: 0; }
.p-login__err { color: var(--alert); margin-top: 8px; font-size: 13px; }
.gate-field:has(input[aria-invalid="true"]),
.p-login .extra-input[aria-invalid="true"],
.p-login__extra :deep(.p-birth__in[aria-invalid="true"]) { border-color: var(--alert); }
.gate-panel button:disabled { opacity: .65; }
@media (max-width: 380px) {
  .p-login__extra { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 735px) {
  .p-login {
    width: min(425px, calc(100% - 32px));
    border-radius: 22px;
  }
  .gate-content {
    display: block;
    min-height: 0;
  }
  .gate-panel {
    padding: 32px clamp(21px, 7.8vw, 43px) 60px;
  }
  h1 + .p-login__field {
    margin-top: 20px;
  }
  .gate-lead {
    margin: 8px 0 20px;
  }
  .gate-photo {
    height: clamp(84px, 16dvh, 143px);
    background:
      linear-gradient(90deg, color-mix(in srgb, var(--night) 78%, transparent), transparent),
      url('../../assets/patient/visit/waterCare.webp') center 60% / cover;
    justify-content: center;
    padding: 0 24px;
  }
  .gate-caption {
    display: none;
  }
  .gate-panel .cancel-gate {
    top: -1px;
    transform: translateY(calc(-100% - 16px));
    color: white;
    background: var(--navy);
  }
  .gate-field {
    height: 48px;
  }
  .gate-note {
    font-size: 11.5px;
    bottom: 20px;
  }
  .gate-panel .confirm-login {
    margin-top: 21px;
  }
}
@media (max-height: 580px) {
  .gate-photo {
    display: none;
  }
  .gate-content {
    display: block;
  }
  .p-login {
    max-width: 500px;
  }
  .gate-panel {
    padding-top: 32px;
  }
  .gate-panel .cancel-gate {
    top: 15px;
    transform: none;
    color: var(--navy);
    background: transparent;
  }
}
.p-login.has-keyboard .gate-photo { display: none; }
.p-login.has-keyboard .gate-content { display: block; min-height: 0; }
.p-login.has-keyboard .cancel-gate { top: 12px; transform: none; color: var(--navy); background: none; }
</style>
