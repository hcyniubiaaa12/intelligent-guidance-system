<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { login, logout } from '../../api/auth'
import { useUserStore } from '../../stores/user'
import { loginDestination, loginRequest } from '../../utils/loginForm'
import '../../styles/admin.css'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const username = ref('')
const password = ref('')
const busy = ref(false)
const error = ref('')
let closed = false
document.title = '管理端登录 · 智能导诊'
onBeforeUnmount(() => { closed = true })

async function submit() {
  if (busy.value) return
  const result = loginRequest({ username: username.value, password: password.value }, false)
  if (result.field) {
    error.value = result.message
    return
  }
  error.value = ''
  busy.value = true
  try {
    const account = await login(result.data, 'admin')
    if (closed) {
      await logout(account.token).catch(() => {})
      return
    }
    user.setLogin(account)
    await router.replace(loginDestination(account.role, route.query.redirect))
  } catch (e) {
    error.value = e.message || '登录失败，请稍后重试。'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <main class="admin-root console-login">
    <div class="sign-in">
      <div class="a-side__brand-left">
        <span class="a-side__mark" aria-hidden="true">+</span>
        <div class="a-side__title">智能导诊<small>CLINICAL CONSOLE</small></div>
      </div>
      <form :aria-busy="busy" @submit.prevent="submit" @input="error = ''">
        <h1>管理端登录</h1>
        <label for="admin-user">管理员账号</label>
        <el-input id="admin-user" v-model="username" autocomplete="username" placeholder="请输入用户名" :disabled="busy" size="large" />
        <label for="admin-password">密码</label>
        <el-input id="admin-password" v-model="password" type="password" autocomplete="current-password"
          placeholder="请输入密码" :disabled="busy" size="large" show-password />
        <p v-if="error" role="alert">{{ error }}</p>
        <el-button type="primary" native-type="submit" :loading="busy" size="large">登录管理端</el-button>
      </form>
    </div>
  </main>
</template>

<style scoped>
.console-login {
  display: grid;
  place-items: center;
  min-height: 100dvh;
  padding: 28px 18px;
  background: linear-gradient(155deg, var(--side) 30%, var(--blue-side));
}
.sign-in {
  width: min(100%, 414px);
  color: var(--card);
}
.a-side__brand-left { margin: 0 0 26px 4px; }
.sign-in form {
  padding: clamp(24px, 6vw, 40px);
  color: var(--ink);
  border-radius: var(--r-lg);
  background: var(--card);
  box-shadow: 0 22px 50px var(--side-active);
}
h1 { font-size: 23px; margin-bottom: 28px; font-weight: 600; }
label { display: block; margin: 18px 0 8px; font-size: 14px; color: var(--ink-2); }
p { margin-top: 14px; font-size: 14px; color: var(--err); }
.el-button { margin-top: 28px; width: 100%; }
</style>
