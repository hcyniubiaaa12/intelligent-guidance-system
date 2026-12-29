<script setup>
import { computed, defineAsyncComponent, ref, nextTick, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { loginDestination } from '../../utils/loginForm'
import { provideVisit } from '../../components/patient/visit/portal'
import { Icon } from '../../components/patient/visit/Icon'
import { pages } from '../../components/patient/visit/content'
import '../../styles/patient.css'
import '../../styles/visit.css'

const HospitalGuide = defineAsyncComponent(() => import('../../components/patient/HospitalGuide.vue'))
const LoginDialog = defineAsyncComponent(() => import('../common/Login.vue'))
const HealthProfileOverlay = defineAsyncComponent(
  () => import('../../components/patient/HealthProfileOverlay.vue')
)
const user = useUserStore()
const route = useRoute()
const router = useRouter()
const { state, load, openTour, book, signOut } = provideVisit(go)
const menu = ref(null)
const content = ref(null)
const loginOpen = ref(false)
const profileOpen = ref(false)
const page = computed(() => (route.name === 'login' ? 'chat' : route.name))
const publicPage = computed(() => ['home', 'clinic', 'departments'].includes(page.value))
const header = ref(null),
  main = ref(null)
const homeSections = ['symptoms', 'guide']
const activeNav = ref(page.value)
const reduced = matchMedia('(prefers-reduced-motion:reduce)')
const smooth = () => (reduced.matches ? 'instant' : 'smooth')
const reading = ref(false)
const desktop = matchMedia('(min-width:821px)')
let lastY = 0
function revealNearTop(e) {
  if (e.pointerType === 'mouse' && e.clientY < 14) reading.value = false
}
function section() {
  const y = Math.max(0, scrollY)
  if (!desktop.matches || y < 100 || y < lastY - 3) reading.value = false
  else if (y > lastY + 3 && ['clinic', 'home'].includes(page.value)) reading.value = true
  lastY = y
  if (page.value === 'home') {
    activeNav.value = homeSections.reduce((active, id) => {
      const section = document.getElementById('visit-' + id)
      return section && section.getBoundingClientRect().top < innerHeight * 0.47 ? id : active
    }, 'home')
  } else activeNav.value = page.value
}

function href(id) {
  if (id === 'home') return '/'
  if (homeSections.includes(id)) return '/#' + id
  if (id === 'spaces') return '/clinic#spaces'
  return '/' + id
}
function go(name) {
  menu.value?.close()
  if (name === 'chat') {
    if (content.value?.activateBooking) return content.value.activateBooking()
    if (activeNav.value === 'symptoms' && state.selection) {
      return book(state.selection.department, state.selection.sample)
    }
    return book('', '', activeNav.value === 'home' ? state.area : '')
  }
  const path = href(name)
  if (route.fullPath === path) enter(route.hash)
  else router.push(path)
}
async function enter(hash, instant = false) {
  await nextTick()
  if (!main.value || hash !== route.hash) return
  const name = hash.slice(1)
  const block =
    homeSections.includes(name) || name === 'spaces' ? document.getElementById('visit-' + name) : null
  reading.value = !!block && desktop.matches
  if (block || (!instant && !loginOpen.value)) (block || main.value).focus({ preventScroll: true })
  // 直达页面锚点时，先让标题字形和前面的区块完成排版。
  if (block && instant) {
    await document.fonts.ready
    if (!block.isConnected || route.hash !== hash) return
  }
  const top = block
    ? Math.max(
        0,
        scrollY + block.getBoundingClientRect().top - (desktop.matches ? 0 : header.value.offsetHeight)
      )
    : 0
  scrollTo({ top, behavior: instant ? 'instant' : smooth() })
  section()
}
function keydown(e) {
  if (
    e.key === 'Escape' &&
    !state.hospital &&
    !profileOpen.value &&
    !loginOpen.value &&
    !document.querySelector('dialog[open]') &&
    page.value === 'home'
  )
    state.area = ''
}
function authenticated(account) {
  user.setLogin(account)
  loginOpen.value = false
  if (user.isAdmin) router.replace(loginDestination(account.role))
  else load()
}
function menuAction(action) {
  menu.value.close()
  if (action === 'map') return openTour()
  if (action === 'login') loginOpen.value = true
  if (action === 'profile') profileOpen.value = true
  if (action === 'logout') return signOut()
}
// 公共全景链接只记录打开状态。患者的候选科室不写进地址和浏览历史。
const isTour = (hash) => hash === '#hospital' || hash === '#hospital-demo'
function openPreview() {
  router.replace({
    path: route.path,
    query: route.query,
    hash: '#hospital-demo',
    state: { fromVisit: !!history.state?.fromVisit }
  })
}
function closeHospital() {
  state.hospital = null
  if (!isTour(route.hash)) return
  if (history.state?.fromVisit) router.back()
  else router.replace({ path: route.path, query: route.query })
}
watch(
  () => [route.path, route.hash],
  ([path, hash], old) => {
    const [previousPath, previousHash] = old || []
    if (path === previousPath && hash === previousHash) return
    menu.value?.close()
    profileOpen.value = loginOpen.value = false
    if (!route.matched.some((record) => record.name === 'patient')) return
    const label = pages.find((p) => p[0] === page.value)?.[1] || '确认挂号'
    document.title = (route.name === 'login' ? '登录' : label) + ' · 智能导诊'
    if (isTour(hash) && route.name !== 'login') {
      state.hospital = { demo: user.isGuest || hash === '#hospital-demo' }
      return
    }
    state.hospital = null
    if (previousPath === path && isTour(previousHash)) return
    activeNav.value = page.value
    enter(hash, previousPath !== path)
  },
  { flush: 'post', immediate: true }
)
let lastHistoryMode
onMounted(() => {
  lastHistoryMode = history.scrollRestoration
  history.scrollRestoration = 'manual'
  window.addEventListener('pointermove', revealNearTop, { passive: true })
  window.addEventListener('scroll', section, { passive: true })
  window.addEventListener('keydown', keydown)
})
onBeforeUnmount(() => {
  history.scrollRestoration = lastHistoryMode
  window.removeEventListener('pointermove', revealNearTop)
  window.removeEventListener('scroll', section)
  window.removeEventListener('keydown', keydown)
})
</script>
<template>
  <div class="patient-root patient-visit" :class="'page-' + page">
    <a class="skip" href="#visit-main" @click.prevent="main.focus()">跳到主要内容</a>
    <header class="mast site-ui" ref="header" :class="{ reading: reading }" @focusin="reading = false">
      <div class="wide mast-inner">
        <a class="identity" href="/" @click.prevent="go('home')" aria-label="智能导诊首页">
          <b>智能<span>导诊</span></b
          ><small>CARE GUIDE</small>
        </a>
        <nav aria-label="主导航">
          <a
            v-for="[id, label] in pages.slice(0, -1)"
            :key="id"
            :href="href(id)"
            :aria-current="activeNav === id ? 'page' : null"
            @click.prevent="go(id)"
            >{{ label }}</a
          >
        </nav>
        <button class="show-menu" aria-label="打开菜单" aria-haspopup="dialog" @click="menu.showModal()">
          <i aria-hidden="true"></i><span>菜单</span>
        </button>
        <a
          class="book-now"
          href="/chat"
          @click.prevent="go('chat')"
          :aria-current="page === 'chat' ? 'page' : null"
          ><span>{{ page === 'sim-register' ? '返回对话' : '预约挂号' }}</span></a
        >
      </div>
    </header>
    <dialog class="site-menu site-ui" ref="menu" aria-label="就诊菜单" @click.self="menu.close()">
      <section>
        <div class="menu-label">
          <span class="kicker">就诊服务</span
          ><button class="round" aria-label="关闭菜单" autofocus @click="menu.close()">
            <Icon name="X" size="25" />
          </button>
        </div>
        <nav aria-label="全部页面">
          <a
            v-for="[id, label, en] in pages"
            :key="id"
            :href="href(id)"
            @click.prevent="go(id)"
            :aria-current="activeNav === id ? 'page' : null"
          >
            {{ label }}<small>{{ en }}</small
            ><Icon name="ArrowUpRight" />
          </a>
        </nav>
        <div class="visit-actions">
          <button class="line-link" @click="menuAction('map')">3D 医院导览 <Icon name="ArrowRight" /></button>
          <template v-if="page !== 'chat'">
            <button v-if="user.isGuest" class="line-link" @click="menuAction('login')">登录 / 注册</button>
            <template v-else>
              <button class="line-link" @click="menuAction('profile')">健康档案</button>
              <button class="line-link" @click="menuAction('logout')">退出登录</button>
            </template>
          </template>
        </div>
      </section>
    </dialog>
    <main id="visit-main" tabindex="-1" ref="main" :class="{ 'site-ui': publicPage }">
      <!-- 登录路由单独挂载对话。游客跳转登录时仍保留患者端内存中的草稿。 -->
      <RouterView v-slot="{ Component }">
        <component :is="Component" :key="route.name === 'login'" ref="content" />
      </RouterView>
    </main>
    <footer v-if="publicPage" class="foot site-ui">
      <div class="wrap">
        <div class="foot-primary">
          <div>
            <p class="kicker">预约挂号</p>
            <h2>还有疑问？<strong>从对话开始</strong></h2>
          </div>
          <a class="book-now" href="/chat" @click.prevent="go('chat')"><span>预约挂号</span></a>
        </div>
        <div class="foot-links">
          <a href="/#symptoms" @click.prevent="go('symptoms')">症状索引</a>
          <a href="/departments" @click.prevent="go('departments')">科室导航</a>
          <a href="/clinic" @click.prevent="go('clinic')">走进医院</a>
          <button @click="openTour">3D 医院导览</button>
          <a href="/records" @click.prevent="go('records')">就诊记录</a>
          <button class="back-top" @click="go(page)">回到顶部 <Icon name="ArrowUp" size="16" /></button>
        </div>
        <p class="fine">图片由 AI 生成，院区及路线均为示意。系统仅记录导诊和挂号选择，不分配医院号源。</p>
      </div>
    </footer>
    <HospitalGuide
      v-if="state.hospital"
      :key="state.hospital.demo"
      v-bind="state.hospital"
      @preview="openPreview"
      @close="closeHospital"
    />
    <LoginDialog v-if="loginOpen" @close="loginOpen = false" @authenticated="authenticated" />
    <HealthProfileOverlay v-if="profileOpen" :open="profileOpen" @update:open="profileOpen = false" />
  </div>
</template>
<style scoped>
.visit-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 24px;
}
.visit-actions .line-link {
  font-size: 14px;
  letter-spacing: 0.04em;
}
</style>
