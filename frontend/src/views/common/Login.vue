<template>
  <dialog ref="dialog" class="p-login" :class="{ 'is-signup': signup }" aria-labelledby="login-title"
    @cancel.prevent="dismiss" @pointerdown="outside = $event.target === dialog"
    @click.self="outside && dismiss()" @focusin="keepVisible">
    <div class="p-login__panel">
      <button type="button" class="p-login__close" :disabled="loading" aria-label="关闭登录窗口" @click="dismiss">
        <svg width="24" height="24" viewBox="0 0 24 24" stroke="currentColor" fill="none"
          stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><path d="m5 5 14 14M19 5 5 19"/></svg>
      </button>
      <LoginCarousel :editing="editing || loading"/>
      <div ref="sheet" class="p-login__sheet">
        <form class="p-login__card" :aria-busy="loading" novalidate @submit.prevent="submit"
          @focusin="editing = $event.target !== heading" @focusout="editing = false"
          @input="clearError">
          <header class="p-login__head">
            <div class="p-login__brand">
              <GuideMark />
              智能导诊
            </div>
            <h1 id="login-title" ref="heading" tabindex="-1" autofocus>{{ signup ? '注册患者账号' : '账号登录' }}</h1>
            <p v-if="hasDraft">已保留刚才填写的内容，{{ signup ? '注册' : '登录' }}后可以继续。</p>
          </header>

          <div class="p-login__fields">
            <div class="p-login__field">
              <label for="u">用户名</label>
              <div class="p-login__control">
                <input id="u" v-model="form.username" class="p-login__input" name="username" autocomplete="username"
                  autocapitalize="none" :spellcheck="false" enterkeyhint="next" :aria-invalid="invalid === 'u'" :aria-describedby="invalid === 'u' ? 'login-error' : null" required
                  :placeholder="signup ? '3–32 个字符' : '请输入用户名'" :disabled="loading"
                  @keydown.enter="focusPassword"/>
                <svg class="p-login__icon" viewBox="0 0 24 24" aria-hidden="true">
                  <circle cx="12" cy="7" r="4"/><path d="M4 21v-1a7 6 0 0 1 7-6h2a7 6 0 0 1 7 6v1Z"/>
                </svg>
              </div>
              <p v-if="invalid === 'u'" id="login-error" class="p-login__err" role="alert">{{ error }}</p>
            </div>
            <div class="p-login__field">
              <label for="p">密码</label>
              <div class="p-login__control">
                <input id="p" ref="passwordEl" v-model="form.password" class="p-login__input p-login__input--pw" name="password"
                  :type="showPassword ? 'text' : 'password'" :disabled="loading" :aria-invalid="invalid === 'p'" :aria-describedby="invalid === 'p' ? 'login-error' : null" required
                  :autocomplete="signup ? 'new-password' : 'current-password'" enterkeyhint="go"
                  :placeholder="signup ? '6–64 个字符' : '请输入密码'"
                  autocapitalize="none" :spellcheck="false"/>
                <svg class="p-login__icon" viewBox="0 0 24 24" aria-hidden="true">
                  <rect x="4" y="10.5" width="16" height="11" rx="3"/><path d="M7 10V7a5 5 0 1 1 10 0v3m-5 5v2"/>
                </svg>
                <button type="button" class="p-login__eye" :aria-label="showPassword ? '隐藏密码' : '显示密码'"
                  :disabled="loading" :aria-pressed="showPassword" @mousedown.prevent @click="showPassword = !showPassword">
                  <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                    stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <path d="M2 12s4-7 10-7 10 7 10 7-4 7-10 7-10-7-10-7Z"/>
                    <circle cx="12" cy="12" r="3"/>
                    <path v-if="!showPassword" d="m3 3 18 18"/>
                  </svg>
                </button>
              </div>
              <p v-if="invalid === 'p'" id="login-error" class="p-login__err" role="alert">{{ error }}</p>
            </div>
            <button v-if="signup" type="button" class="p-login__optional" aria-controls="login-details"
              :aria-expanded="expanded" :disabled="loading" @click="expanded = !expanded">
              补充个人信息（选填）
              <svg aria-hidden="true" width="18" height="18" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <path d="M3 10h14"/><path v-if="!expanded" d="M10 3v14"/>
              </svg>
            </button>
            <div v-if="signup" id="login-details" class="p-login__extra" :class="{ 'is-expanded': expanded }">
              <div class="p-login__field">
                <label for="n">昵称<span>选填</span></label>
                <input id="n" v-model="form.nickname" class="p-login__input" name="nickname" enterkeyhint="go" autocomplete="nickname"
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
          </div>

          <p v-if="error && !invalid" ref="errorEl" class="p-login__err" role="alert">{{ error }}</p>
          <button type="submit" class="p-btn p-login__submit" :disabled="loading">
            {{ loading ? '请稍候…' : signup ? '注册并登录' : '登录' }}
          </button>
          <div class="p-login__switch">
            <span>{{ signup ? '已有账号？' : '还没有账号？' }}</span>
            <button type="button" :disabled="loading" @click="switchMode">{{ signup ? '返回登录' : '立即注册' }}</button>
          </div>
        </form>
      </div>
    </div>
  </dialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { login, register } from '../../api/auth'
import { ageFromBirthParts } from '../../utils/datePicker'
import { loginRequest } from '../../utils/loginForm'
import GuideMark from '../../components/patient/GuideMark.vue'
import LoginCarousel from '../../components/patient/LoginCarousel.vue'
import PatientBirthInput from '../../components/patient/PatientBirthInput.vue'
import PatientSelect from '../../components/patient/PatientSelect.vue'

defineProps({ hasDraft: Boolean })
const emit = defineEmits(['close', 'authenticated'])
const dialog = ref(null)
const sheet = ref(null)
const heading = ref(null)
const passwordEl = ref(null)
const errorEl = ref(null)
const editing = ref(false)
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
  showPassword.value = false
  clearError()
  await nextTick()
  heading.value?.focus({ preventScroll: true })
  if (sheet.value) sheet.value.scrollTop = 0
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
    const height = sheet.value.clientHeight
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
  --login-height: 100dvh;
  --login-offset: 0px;
  --edge: clamp(18px, 4vh, 44px);
  --field-gap: clamp(16px, 2.3vh, 24px);
  --input-size: clamp(50px, 6vh, 62px);
  --input-radius: 15px;
  --label-size: clamp(16px, 1.12vw, 18px);
  --label-gap: 8px;
  --brand-size: clamp(24px, 2.15vw, 32px);
  --brand-gap: clamp(20px, 3.5vh, 34px);
  --title-size: clamp(30px, 2.7vw, 40px);
  --head-gap: clamp(23px, 3vh, 34px);
  --action-gap: clamp(26px, 4vh, 42px);
  --switch-gap: clamp(14px, 2.6vh, 28px);
  position: fixed;
  inset: var(--login-offset) 0 auto;
  margin: 0;
  border: 0;
  padding: max(var(--edge), env(safe-area-inset-top)) max(var(--edge), env(safe-area-inset-right))
    max(var(--edge), env(safe-area-inset-bottom)) max(var(--edge), env(safe-area-inset-left));
  width: 100%;
  height: 100vh;
  height: var(--login-height);
  max-width: none;
  max-height: none;
  overflow: hidden;
  overscroll-behavior: contain;
  color: var(--ink);
  background: transparent;
}
.p-login[open] { display: grid; place-items: center; grid-template: minmax(0, 1fr) / minmax(0, 1fr); }
.p-login::backdrop {
  background: var(--login-mask);
  -webkit-backdrop-filter: blur(5px);
  backdrop-filter: blur(5px);
}
.p-login__panel {
  position: relative;
  width: min(100%, clamp(940px, 72.4vw, 1150px));
  height: min(100%, clamp(634px, 47vw, 744px));
  display: grid;
  grid-template: minmax(0, 1fr) / minmax(0, 56fr) minmax(0, 44fr);
  background: var(--surface);
  padding: 11px;
  border-radius: 40px;
  box-shadow: var(--login-shadow);
}
@media (prefers-reduced-motion: no-preference) {
  .p-login__panel { animation: login-in .32s var(--ease-out); }
  .p-login::backdrop { animation: login-fade .24s ease-out; }
}
@keyframes login-in {
  from { opacity: 0; transform: translateY(10px) scale(.982); }
  to { opacity: 1; transform: none; }
}
@keyframes login-fade { from { opacity: 0; } }
.p-login__close, .p-login__eye, .p-login__switch button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  background: transparent;
  cursor: pointer;
  color: var(--ink-3);
  min-height: 44px;
  transition: background-color .2s, color .2s;
}
.p-login__close {
  position: absolute;
  top: 15px;
  right: 17px;
  z-index: 2;
  width: 44px;
  border-radius: 50%;
}
.p-login__close:hover { background: var(--surface-soft); color: var(--ink); }
.p-login__sheet {
  display: flex;
  min-width: 0;
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
  scroll-padding-block: 18px;
  padding: 44px clamp(28px, 3.5vw, 58px) 32px;
}
.p-login__card {
  min-width: 0;
  width: 100%;
  margin: auto;
}
.p-login__head { text-align: center; margin-bottom: var(--head-gap); }
.p-login__brand {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: .42em;
  line-height: 1.3;
  font-size: var(--brand-size);
  font-weight: 520;
  letter-spacing: .095em;
  margin-bottom: var(--brand-gap);
}
.p-login__brand svg { width: 1.82em; height: 1.82em; }
.p-login__head h1 { width: fit-content; margin-inline: auto; font-size: var(--title-size); font-weight: 420; line-height: 1.4; letter-spacing: .12em; }
.p-login .p-login__head h1:focus { outline: none; }
.p-login__head p { font-size: 14px; color: var(--ink-2); margin-top: 6px; line-height: 1.5; }
.p-login__fields, .p-login__extra, .p-login__field {
  min-width: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
}
.p-login__fields { gap: var(--field-gap); }
.p-login__field { gap: var(--label-gap); }
.p-login__field > label, .p-login__birth > div:first-child {
  font-size: var(--label-size);
  font-weight: 600;
  line-height: 1.55;
}
.p-login__field > label span, .p-login__birth span {
  margin-left: 7px;
  color: var(--ink-3);
  font-size: 13px;
  font-weight: 400;
}
.p-login__control { position: relative; min-width: 0; }
.p-login__input {
  width: 100%;
  min-width: 0;
  height: var(--input-size);
  padding: 0 14px;
  border: 1px solid var(--control-line);
  border-radius: var(--input-radius);
  color: var(--ink);
  background: var(--surface);
  font-size: 16px;
  transition: border-color .2s, box-shadow .2s, background-color .2s;
}
.p-login__control .p-login__input { padding-left: 51px; }
.p-login__input::placeholder { color: var(--ink-3); opacity: 1; }
.p-login__input:hover { border-color: var(--leaf-line); }
.p-login .p-login__input:focus {
  border-color: var(--leaf);
  background: var(--surface);
  box-shadow: 0 0 0 4px var(--leaf-glow);
  outline: none;
}
.p-login__icon, .p-login__eye {
  position: absolute;
  inset-block: 0;
  margin: auto 0;
  color: var(--ink-3);
}
.p-login__icon {
  left: 16px;
  width: 22px;
  height: 22px;
  pointer-events: none;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.7;
  stroke-linecap: round;
  stroke-linejoin: round;
  transition: color .18s;
}
.p-login .p-login__input[aria-invalid="true"] { border-color: var(--alert); }
.p-login__input:focus + .p-login__icon, .p-login__eye:hover { color: var(--leaf); }
.p-login__input--pw { padding-right: 54px; }
.p-login__input--pw::-ms-reveal { display: none; }
.p-login__eye { right: 4px; width: 46px; height: 44px; border-radius: var(--r-sm); }
.p-login__extra {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  align-items: start;
  gap: var(--field-gap) clamp(12px, 1.5vw, 20px);
  animation: p-arrive .26s var(--ease-out);
}
.p-login__birth { grid-column: 1 / -1; }
.p-login__optional { display: none; }
.p-login__extra :deep(.p-sel__btn), .p-login__extra :deep(.p-birth__in) {
  height: var(--input-size);
  border-radius: var(--input-radius);
  font-size: 16px;
}
.p-login__extra :deep(.p-sel__btn:not(.is-open)), .p-login__extra :deep(.p-birth__in:not(:focus):not([aria-invalid="true"])) {
  border-color: var(--control-line);
}
.p-login__extra :deep(.p-birth__cell) { flex: 1 1 0; }
.p-login__extra :deep(.p-birth__cell:first-child) { flex-grow: 1.4; }
.p-login__extra :deep(.p-birth__in) { min-width: 0; width: 100%; padding-inline: 3px; }
.p-login__extra :deep(.p-birth__unit), .p-login__extra :deep(.p-birth__err) { font-size: 14px; }
.p-login__err { color: var(--alert); line-height: 1.5; font-size: 14px; overflow-wrap: anywhere; }
.p-login__card > .p-login__err { margin-top: 10px; }
.p-login__submit {
  position: relative;
  overflow: hidden;
  margin-top: var(--action-gap);
  min-height: calc(var(--input-size) + 4px);
  border-radius: var(--r-full);
  letter-spacing: .1em;
  font-weight: 520;
  font-size: clamp(18px, 1.38vw, 22px);
}
.p-login__submit:not(:disabled):not(:hover) { background: var(--login-button); }
@media (hover: hover) and (prefers-reduced-motion: no-preference) {
  .p-login__submit::before {
    position: absolute;
    content: '';
    inset: 0;
    background: var(--login-highlight);
    transform: translateX(-100%);
  }
  .p-login__submit:hover::before { transform: translateX(100%); transition: transform .72s ease; }
}
.p-login__switch {
  margin-top: var(--switch-gap);
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 3px;
  color: var(--ink-2);
  font-size: clamp(15px, 1.16vw, 18px);
}
.p-login__switch button { font-size: inherit; font-weight: 600; color: var(--leaf); }
.p-login__switch button:hover { color: var(--leaf-deep); text-decoration: underline; text-underline-offset: 4px; }
.p-login button:disabled { cursor: wait; }
.p-login.is-signup {
  --input-size: clamp(44px, 5.4vh, 50px);
  --field-gap: clamp(12px, 1.65vh, 17px);
  --label-size: 15px;
  --label-gap: 6px;
  --brand-size: 21px;
  --brand-gap: 10px;
  --title-size: 29px;
  --head-gap: 16px;
  --action-gap: 20px;
  --switch-gap: 6px;
  --input-radius: 12px;
}
.is-signup .p-login__sheet { padding-block: 22px 12px; }
@media (max-width: 959px) {
  .p-login__panel { grid-template-columns: minmax(0, 1fr) minmax(340px, 48%); height: min(100%, 570px); }
  .p-login, .p-login.is-signup { --brand-gap: 8px; --head-gap: 16px; --input-size: 46px; --field-gap: 12px; --action-gap: 20px; }
  .is-signup .p-login__brand { display: none; }
  .p-login__sheet { padding-inline: clamp(19px, 3.3vw, 32px); }
  .p-login__close { right: 9px; top: 9px; }
}


@media (min-width: 960px) and (max-width: 1380px) {
  .p-login.is-signup {
    --input-size: 46px;
    --field-gap: 13px;
    --label-gap: 5px;
    --head-gap: 14px;
  }
}
/* 窄屏将轮播置顶，背景四周仍留白。矮屏优先保证表单可以滚到末尾。 */
@media (max-width: 959px) and (orientation: portrait),
       (max-width: 790px) and (min-height: 561px), (max-width: 559px) {
  .p-login {
    --edge: clamp(10px, 3.4vw, 18px);
    --photo: clamp(130px, 24.5svh, 247px);
    --brand-size: 21px;
    --brand-gap: 12px;
    --title-size: 27px;
    --input-size: 48px;
    --input-radius: 12px;
    --label-size: 15px;
    --label-gap: 6px;
    --field-gap: 15px;
    --head-gap: 17px;
    --action-gap: 24px;
    --switch-gap: 8px;
  }
  .p-login__panel {
    width: min(100%, clamp(440px, 65vw, 512px));
    height: auto;
    max-height: 100%;
    padding: 7px;
    grid-template: var(--photo) minmax(0, 1fr) / minmax(0, 1fr);
    border-radius: 25px;
  }
  .p-login__close {
    top: 10px;
    right: 10px;
    color: var(--ink);
    background: var(--surface-glass-strong);
    box-shadow: var(--sh-rest);
  }
  .p-login__close svg { width: 20px; height: 20px; }
  .p-login__sheet { padding: 19px clamp(15px, 4.65vw, 24px) 8px; }
  .p-login__submit { border-radius: var(--r-full); font-size: 18px; }
  .p-login__switch { font-size: 15px; }
  .p-login.is-signup .p-login__brand { display: flex; }
  .p-login.is-signup {
    --photo: clamp(142px, 100svh - 585px, 20svh);
    --input-size: 44px;
    --brand-size: 17px;
    --brand-gap: 6px;
    --title-size: 23px;
    --label-gap: 4px;
    --label-size: 14px;
    --field-gap: 10px;
    --head-gap: 12px;
    --action-gap: 16px;
    --switch-gap: 3px;
  }
  .is-signup .p-login__sheet { padding-block: 12px 0; }
  .p-login__extra { gap: var(--field-gap) 10px; }
  .p-login__extra .p-login__input { padding-inline: 9px; }
  .p-login__field > label span, .p-login__birth span { margin-left: 4px; font-size: 12px; }
  .p-login__head p { font-size: 13px; }
}
@media (max-width: 790px) and (min-height: 561px) and (max-height: 720px),
       (max-width: 559px) and (max-height: 720px) {
  .p-login, .p-login.is-signup {
    --photo: clamp(108px, 100svh - 422px, 24svh);
    --input-size: 44px;
    --field-gap: 10px;
    --brand-size: 17px;
    --brand-gap: 4px;
    --title-size: 23px;
    --head-gap: 11px;
    --action-gap: 15px;
    --switch-gap: 3px;
    --label-gap: 4px;
  }
  .p-login.is-signup { --photo: clamp(122px, 100svh - 507px, 21svh); }
  .p-login__panel { max-width: max(330px, 70svh); }
  .p-login .p-login__sheet { padding-block: 11px 0; padding-inline: 13px; }
  .p-login.is-signup .p-login__brand { display: none; }
}
@media (max-height: 700px) and (min-width: 791px), (max-height: 560px) and (min-width: 560px) {
  .p-login, .p-login.is-signup {
    --edge: 12px;
    --brand-size: 20px;
    --brand-gap: 10px;
    --title-size: 26px;
    --input-size: 44px;
    --label-size: 14px;
    --label-gap: 4px;
    --head-gap: 14px;
    --field-gap: 12px;
    --action-gap: 18px;
    --switch-gap: 6px;
  }
  .p-login__panel { padding: 8px; border-radius: 30px; }
  .p-login .p-login__sheet { padding-block: 16px 8px; }
  .p-login__close { top: 8px; right: 8px; }
}
@media (min-width: 560px) and (max-height: 560px) {
  .p-login, .p-login.is-signup {
    --edge: 8px;
    --title-size: 21px;
    --label-gap: 2px;
    --field-gap: 8px;
    --action-gap: 12px;
    --head-gap: 9px;
    --switch-gap: 1px;
  }
  .p-login__panel {
    width: min(100%, 840px);
    grid-template-columns: minmax(0, 1fr) minmax(307px, 53%);
    border-radius: 26px;
    padding: 6px;
  }
  .p-login .p-login__sheet { padding: 8px 44px 0 clamp(14px, 3.5vw, 36px); }
  .p-login__close { top: 1px; right: 4px; }
  .p-login__close svg { width: 20px; }
  .p-login__brand { display: none; }
  .p-login__extra { column-gap: 10px; }
  .p-login__extra .p-login__input { padding-inline: 8px; }
  .p-login__head p { font-size: 13px; }
  .p-login__switch { font-size: 14px; }
  .p-login__submit { font-size: 17px; min-height: 44px; }
}
/* 矮屏先展示必填项。字段不卸载，展开输入后切换方向也不会丢值。 */
@media (max-height: 610px), (max-width: 790px) and (max-height: 720px) {
  .p-login__optional {
    display: flex;
    align-items: center;
    justify-content: space-between;
    min-height: 44px;
    color: var(--leaf-deep);
    border: 0;
    background: transparent;
    font-size: 14px;
    font-weight: 500;
    cursor: pointer;
  }
  .p-login__extra:not(.is-expanded) { display: none; }
  .p-login.is-signup { --action-gap: 10px; }
  .p-login.is-signup .p-login__panel { --photo: clamp(134px, 100svh - 432px, 24svh); }
}
@media (max-height: 375px) and (min-width: 560px), (max-height: 520px) and (max-width: 559px) {
  /* 小横屏将切换入口和标题放在同一行，保留完整的注册按钮。 */
  .p-login .p-login__card { position: relative; }
  .p-login .p-login__brand { display: none; }
  .p-login .p-login__head { text-align: left; }
  .p-login .p-login__head h1 { margin-inline: 0; }
  .p-login__switch {
    position: absolute;
    top: -8px;
    right: 0;
  }
  .p-login__switch span { display: none; }
  .p-login__switch button { font-size: 14px; }
  .p-login .p-login__head p { margin: 1px 0; font-size: 12px; }
  .p-login .p-login__sheet { padding-block: 7px; }
  .p-login .p-login__submit { margin-top: 5px; }
  .p-login.is-signup { --field-gap: 5px; --head-gap: 6px; }
  .p-login.is-signup .p-login__optional { min-height: 40px; }
}
/* 键盘出现时收起轮播，标题与关闭按钮固定在表单滚动区域外。 */
.p-login.has-keyboard .p-login__panel {
  grid-template: minmax(0, 1fr) / minmax(0, 1fr);
  width: min(100%, 480px);
  max-height: 100%;
  height: auto;
  padding: 46px 6px 6px;
  border-radius: 24px;
}
.p-login.has-keyboard .p-tour, .p-login.has-keyboard .p-login__brand { display: none; }
.p-login.has-keyboard .p-login__close { top: 1px; right: 4px; box-shadow: none; }
.p-login.has-keyboard .p-login__card { position: static; }
.p-login.has-keyboard .p-login__sheet { padding: 6px 16px 0; scroll-padding-block: 7px; }
.p-login.has-keyboard .p-login__head { margin: 0; }
.p-login.has-keyboard .p-login__head h1 {
  position: absolute;
  inset: 0 46px auto;
  font-size: 21px;
  line-height: 46px;
}
.p-login.has-keyboard .p-login__head p { margin: 0 0 10px; }
@media (max-height: 375px) and (min-width: 560px), (max-height: 520px) and (max-width: 559px) {
  .p-login.has-keyboard .p-login__head h1 { left: 22px; }
  .p-login.has-keyboard .p-login__switch { right: 54px; top: 0; }
}
</style>
