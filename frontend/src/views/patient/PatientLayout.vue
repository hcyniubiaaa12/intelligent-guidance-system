<script setup>
import { computed, defineAsyncComponent, ref, nextTick, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { useSettingsStore } from '../../stores/settings'
import { loginDestination } from '../../utils/loginForm'
import { provideVisit } from '../../components/patient/visit/portal'
import { Icon } from '../../components/patient/visit/Icon'
import PatientNotice from '../../components/patient/PatientNotice.vue'
import { providePatientNotices } from '../../components/patient/usePatientNotices'
import { vReveal } from '../../components/patient/visit/scrollMotion'
import { pages } from '../../components/patient/visit/content'
import BrandMark from '../common/BrandMark.vue'
import '../../styles/patient.css'
import '../../styles/visit.css'

const HospitalGuide = defineAsyncComponent(() => import('../../components/patient/HospitalGuide.vue'))
const LoginDialog = defineAsyncComponent(() => import('../common/Login.vue'))
const FloatingCompanion = defineAsyncComponent(() => import('../../components/patient/FloatingCompanion.vue'))
const user = useUserStore()
const settings = useSettingsStore()
const route = useRoute()
const router = useRouter()
const { state, openTour, book } = provideVisit(go)
const pageView = ref(null)
const pet = ref(null)
const companionMap = ref(false)
const petPanelHeight = ref(0)
const miniDraft = ref(null)
let focusPet = false
const menu = ref(null)
const loginOpen = computed(() => route.name === 'login' || state.loginOpen)
const page = computed(() => (route.name === 'login' ? 'home' : route.name))
const publicPage = computed(() => !route.meta.workspace)
const patientOwner = computed(() => publicPage.value || user.isGuest || user.isAdmin ? '' : user.username)
const { messages, dismiss, expire } = providePatientNotices(patientOwner, openNotice)

async function openNotice(message) {
  const owner = patientOwner.value
  if (!owner || document.querySelector('dialog[open], .p-overlay, .p-tour')) return
  if (message.kind === 'visit' && (message.target?.deptId || message.target?.recordId)) {
    state.hospital = {
      booked: true,
      recordId: message.target.recordId || '',
      candidates: message.target.deptId ? [{ deptId: message.target.deptId, name: message.target.deptName || '' }] : []
    }
    dismiss(message.id)
    return
  }
  if (route.name !== 'chat') await router.push('/chat')
  await nextTick()
  if (patientOwner.value !== owner || route.name !== 'chat') return
  if (await pageView.value?.openNotice(message)) dismiss(message.id)
}
// 快捷键隐藏后可以继续编辑。离开工作区或切换账号时销毁，不进设置缓存。
watch([() => user.username, () => user.isGuest, publicPage], () => { miniDraft.value = null })
const workspaceStyle = computed(() => {
  if (publicPage.value) return undefined
  return {
    '--patient-ui-size': settings.state.uiFontSize + 'px',
    '--patient-content-size': settings.state.contentFontSize + 'px',
    '--patient-pet-size': settings.state.companionSize + 'px',
    '--patient-pet-panel': petPanelHeight.value + 'px',
    '--patient-font-family': settings.fontStack
  }
})
watch(
  () => [user.username, user.isGuest, user.isAdmin, publicPage.value],
  ([username, isGuest, isAdmin, isPublic]) => {
    settings.syncSession({ username, isGuest, isAdmin, workspace: !isPublic })
  },
  { immediate: true }
)
const header = ref(null),
  main = ref(null)
const homeSections = ['symptoms', 'guide', 'clinic']
const activeNav = ref(page.value)
const reduced = matchMedia('(prefers-reduced-motion:reduce)')
const smooth = () => (reduced.matches ? 'instant' : 'smooth')
const reading = ref(false)
const autoHide = () => !reduced.matches && ['clinic', 'home'].includes(page.value)
let lastY = 0
function revealNearTop(e) {
  if (e.pointerType === 'mouse' && e.clientY < 14) reading.value = false
}
function section() {
  const y = Math.max(0, scrollY)
  if (!autoHide() || y < 100 || y < lastY - 3) reading.value = false
  else if (y > lastY + 3) reading.value = true
  if (Math.abs(y - lastY) > 3 || y === 0) lastY = y
  if (page.value === 'home') {
    activeNav.value = homeSections.reduce((active, id) => {
      const section = document.getElementById('visit-' + id)
      return section && section.getBoundingClientRect().top < innerHeight * 0.47 ? id : active
    }, 'home')
  } else activeNav.value = page.value
}

function href(id) {
  if (id === 'home') return '/'
  // 首页保留旧的 #clinic 院区简介锚点，导航始终打开独立的院区页。
  if (id === 'symptoms' || id === 'guide') return '/#' + id
  if (id === 'spaces' || id === 'faq') return '/clinic#' + id
  return '/' + id
}
function go(name) {
  menu.value?.close()
  if (name === 'chat') {
    // 点击顶部入口时浏览器可能先将隐藏的顶栏滚回视口。
    // 使用患者最后一次明确的选择，避免把滚动位置当作部位声明。
    if (page.value === 'home' && state.selection) {
      const { department, sample } = state.selection
      return book(department, sample)
    }
    return book('', '', page.value === 'home' && state.area !== 'torso' ? state.area : '')
  }
  const path = href(name)
  if (route.fullPath === path) enter(route.hash)
  else router.push(path)
}
async function enter(hash, instant = false) {
  await nextTick()
  if (!main.value || !header.value || hash !== route.hash) return
  const name = hash.slice(1)
  const block =
    homeSections.includes(name) || name === 'spaces' || name === 'faq'
      ? document.getElementById('visit-' + name)
      : null
  if (block || (!instant && !loginOpen.value)) (block || main.value).focus({ preventScroll: true })
  // 直达页面锚点时，先让标题字形和前面的区块完成排版。
  if (block && instant) {
    await document.fonts.ready
    if (!block.isConnected || !header.value || route.hash !== hash) return
  }
  const anchor = block ? scrollY + block.getBoundingClientRect().top : 0
  // 下滑时收起导航。向上返回或关闭动态效果时，为可见顶栏留出高度。
  reading.value = !!block && autoHide() && anchor > scrollY + 3
  const top = Math.max(0, anchor - (reading.value ? 0 : header.value.offsetHeight))
  scrollTo({ top, behavior: instant ? 'instant' : smooth() })
  section()
}
// 从其他工作区打开迷你问诊时，只把草稿交给对话页，沿用同一套首轮校验和 SSE。
async function enterChat(action) {
  const owner = user.username
  if (route.name !== 'chat') await router.push('/chat')
  await nextTick()
  if (!owner || user.username !== owner || user.isGuest || user.isAdmin || !pageView.value?.fromCompanion) {
    return '暂时无法打开对话，请重试'
  }
  return pageView.value.fromCompanion(action)
}
watch(pet, value => {
  if (focusPet && value) value.focus()
  focusPet = false
})
function keydown(e) {
  if (!publicPage.value && !user.isGuest && !user.isAdmin && !e.isComposing && !e.repeat &&
    !document.querySelector('dialog[open], .p-overlay, .p-tour, .rail.is-open')) {
    if ((e.ctrlKey || e.metaKey) && !e.altKey && e.key === ',') {
      e.preventDefault()
      if (route.name !== 'settings') router.push('/settings/appearance')
      return
    }
    if (e.altKey && (e.shiftKey !== e.metaKey) && !e.ctrlKey && e.code === 'KeyP') {
      e.preventDefault()
      focusPet = !settings.state.companionVisible
      settings.toggleCompanion()
      return
    }
  }
  if (
    e.key === 'Escape' &&
    !state.hospital &&
    !loginOpen.value &&
    !document.querySelector('dialog[open]') &&
    page.value === 'home'
  )
    state.area = ''
}
function dismissLogin() {
  state.incoming = null
  state.loginOpen = false
  if (route.name === 'login') router.replace('/')
}
function authenticated(account) {
  const target = loginDestination(account.role, route.name === 'login' ? route.query.redirect : null)
  user.setLogin(account)
  router.replace(target)
}
function menuAction(action) {
  menu.value.close()
  if (action === 'map') return openTour()
  if (action === 'login') return book()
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
    state.loginOpen = false
    if (!route.matched.some((record) => record.name === 'patient')) return
    const label =
      page.value === 'chat'
        ? '导诊对话'
        : page.value === 'settings'
          ? '设置'
          : pages.find((p) => p[0] === page.value)?.[1] || '确认挂号'
    document.title = (route.name === 'login' ? '登录' : label) + ' · 医向导'
    if (isTour(hash) && route.name !== 'login') {
      state.hospital = { demo: user.isGuest || hash === '#hospital-demo' }
      return
    }
    state.hospital = null
    if (previousPath === path && isTour(previousHash)) return
    if (!publicPage.value) {
      if (previousPath !== path) window.scrollTo(0, 0)
      return
    }
    if (!loginOpen.value) state.incoming = null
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
  <div
    class="patient-root patient-visit"
    :class="'page-' + page"
    :data-workspace="!publicPage || undefined"
    :data-theme="!publicPage ? settings.effectiveTheme : undefined"
    :style="workspaceStyle"
  >
    <a v-if="publicPage" class="skip" href="#visit-main" @click.prevent="main.focus()">跳到主要内容</a>
    <header v-if="publicPage" class="mast site-ui" ref="header" :class="{ reading: reading }" @focusin="reading = false">
      <div class="wide mast-inner">
        <a class="identity" href="/" @click.prevent="go('home')" aria-label="医向导首页">
          <span class="identity-mark"><BrandMark /></span>
          <span class="identity-word">
            <b>医<span>向导</span></b
            ><small>CARE GUIDE</small>
          </span>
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
        <a class="book-now" href="/chat" @click.prevent="go('chat')"><span>预约挂号</span></a>
      </div>
    </header>
    <dialog v-if="publicPage" class="site-menu site-ui" ref="menu" aria-label="就诊菜单" @click.self="menu.close()">
      <div class="wide menu-label">
        <a class="identity" href="/" @click.prevent="go('home')" aria-label="返回首页">
          <span class="identity-mark"><BrandMark /></span>
          <span class="identity-word">
            <b>医<span>向导</span></b
            ><small>CARE GUIDE</small>
          </span>
        </a>
        <button class="close-menu" aria-label="关闭菜单" autofocus @click="menu.close()">
          关闭 <Icon name="X" size="20" />
        </button>
      </div>
      <section class="wrap menu-groups">
        <nav aria-label="全部页面" class="menu-pages">
          <a
            v-for="[id, label] in pages"
            :key="id"
            :href="href(id)"
            @click.prevent="go(id)"
            :aria-current="activeNav === id ? 'page' : null"
            >{{ label }}</a
          >
        </nav>
        <nav aria-label="院内导览" class="menu-group">
          <p class="kicker">院内导览</p>
          <button @click="menuAction('map')">3D 医院导览 <Icon name="ArrowUpRight" size="17" /></button>
          <RouterLink to="/departments?building=outpatient" @click="menu.close()">门诊楼科室</RouterLink>
          <RouterLink to="/departments?building=emergency" @click="menu.close()">急诊楼科室</RouterLink>
          <a href="/clinic#spaces" @click.prevent="go('spaces')">院内空间</a>
        </nav>
        <div class="menu-group">
          <p class="kicker">就诊服务</p>
          <a href="/clinic#faq" @click.prevent="go('faq')">常见问题</a>
          <button @click="menuAction('login')">登录 / 注册</button>
        </div>
      </section>
    </dialog>
    <main id="visit-main" tabindex="-1" ref="main" :class="{ 'site-ui': publicPage }" :inert="companionMap">
      <RouterView v-slot="{ Component }">
        <component :is="Component" ref="pageView" />
      </RouterView>
    </main>
    <footer v-if="publicPage" class="foot site-ui">
      <div class="wrap">
        <div v-if="page !== 'home'" class="foot-primary">
          <div>
            <p class="kicker">预约挂号</p>
            <h2>还有疑问？<strong>从对话开始</strong></h2>
          </div>
          <a class="book-now" href="/chat" @click.prevent="go('chat')"><span>预约挂号</span></a>
        </div>
        <nav class="foot-links" aria-label="页尾导航" v-reveal>
          <a href="/#symptoms" @click.prevent="go('symptoms')">症状索引</a>
          <a href="/departments" @click.prevent="go('departments')">科室导航</a>
          <a href="/clinic" @click.prevent="go('clinic')">走进医院</a>
          <button @click="openTour">3D 医院导览</button>
          <a href="/clinic#spaces" @click.prevent="go('spaces')">院内空间</a>
          <a href="/clinic#faq" @click.prevent="go('faq')">常见问题</a>
        </nav>
        <div class="foot-base">
          <a class="identity" href="/" @click.prevent="go('home')" aria-label="返回首页">
            <span class="identity-mark"><BrandMark /></span>
            <span class="identity-word">
              <b>医<span>向导</span></b
              ><small>CARE GUIDE</small>
            </span>
          </a>
          <p class="fine">图片由 AI 生成，院区及路线均为示意。系统仅记录导诊和挂号选择，不分配医院号源。</p>
          <button class="back-top" @click="go(page)">
            <span><Icon name="ArrowUp" size="16" /></span> 回到顶部
          </button>
        </div>
      </div>
    </footer>
    <HospitalGuide
      v-if="state.hospital"
      :key="state.hospital.demo"
      v-bind="state.hospital"
      @preview="openPreview"
      @close="closeHospital"
    />
    <LoginDialog
      v-if="loginOpen"
      :summary="state.incoming?.sample || state.incoming?.specific || state.incoming?.locations.join('、') || state.incoming?.department"
      @close="dismissLogin"
      @authenticated="authenticated"
    />
    <FloatingCompanion v-if="!publicPage && !user.isGuest && !user.isAdmin && settings.state.companionVisible"
      ref="pet" :key="user.username" v-model:draft="miniDraft" :enter-chat="enterChat"
      @map="companionMap = $event" @panel-height="petPanelHeight = $event" />
    <div v-if="messages.length" class="patient-notices">
      <PatientNotice v-for="message in messages" :key="message.id" :kind="message.kind"
        :has-target="Boolean(message.target?.deptId || message.target?.recordId)"
        @dismiss="dismiss(message.id)" @expire="expire(message.id)" @open="openNotice(message)" />
    </div>
  </div>
</template>

<style scoped>
.patient-notices {
  position: fixed;
  z-index: 35;
  top: env(safe-area-inset-top, 0);
  right: 0;
  width: min(380px, 100vw);
  padding: 16px;
  display: grid;
  gap: 10px;
  pointer-events: none;
}
@media (max-height: 440px) {
  .patient-notices {
    max-height: calc(100dvh - env(safe-area-inset-top, 0px));
    overflow-y: auto;
  }
}
</style>
