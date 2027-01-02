<template>
  <dialog ref="dialog" class="p-hospital" :class="{ 'is-expanded': expanded || walking, 'is-walking': walking }" aria-labelledby="hospital-title"
    @cancel.prevent="cancel" @click.self="close">
    <div class="p-hospital__panel">
      <header v-show="!walking">
        <svg width="27" height="27" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2 21 7v10l-9 5-9-5V7zM3 7l9 5 9-5M12 12v10"/></svg>
        <h2 id="hospital-title">3D 医院导览</h2>
        <span v-if="demo">参考莆田学院附属医院新院区 · 模拟场景</span>
        <span v-else>门诊楼与急诊楼 · 模拟场景</span>
        <button type="button" class="p-hospital__close" aria-label="关闭医院导览" autofocus @click="close">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 5l14 14M5 19 19 5"/></svg>
        </button>
      </header>
      <div v-if="loading" class="p-hospital__empty" role="status">正在读取科室位置…</div>
      <div v-else-if="error || !rows.length" class="p-hospital__empty" role="alert">
        <p>{{ error || '暂时没有可查看的科室。' }}</p>
        <div>
          <button type="button" class="p-btn-outline" @click="load">重新加载</button>
          <button v-if="!demo && !booked && !candidates.length && !directory" type="button"
            class="p-btn-outline" @click="emit('preview')">查看演示院区</button>
        </div>
      </div>
      <div v-else class="p-hospital__content">
        <aside v-show="!expanded && !walking">
          <div v-if="candidates.length" class="p-switch" :class="{ 'is-second': all }" role="group" aria-label="科室范围">
            <button type="button" :aria-pressed="!all" @click="switchList(false)">{{ booked ? '已挂科室' : '候选科室' }}</button>
            <button type="button" :aria-pressed="all" @click="switchList(true)">全部科室</button>
          </div>
          <h3 v-else>科室位置</h3>
          <label v-if="all" class="p-hospital__search">
            <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/></svg>
            <input v-model="keyword" type="search" placeholder="搜索科室或位置" aria-label="搜索科室或位置" />
          </label>
          <div ref="list" class="p-hospital__list" role="group" aria-label="选择科室">
            <button v-for="row in filtered" :key="row.id" type="button" :aria-pressed="selected?.id === row.id"
              @click="select(row)">
              <span class="p-hospital__number">{{ row.floor }}F</span>
              <span><strong>{{ row.name }}</strong><small>{{ description(row) }}</small></span>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m9 6 6 6-6 6"/></svg>
            </button>
            <p v-if="!filtered.length" role="status">没有匹配的科室</p>
          </div>
          <button type="button" class="p-btn-outline p-hospital__copy" :disabled="!selected?.location" aria-live="polite" @click="copy">
            <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="8" y="8" width="13" height="13" rx="2"/><path d="M15 4V3H3v12h1"/></svg>
            {{ copyLabel }}
          </button>
        </aside>
        <section class="p-hospital__display">
          <div v-show="!walking" class="p-hospital__destination" aria-live="polite">
            <div class="p-hospital__title">
              <h3>{{ selected.name }}</h3>
              <p>{{ description(selected) }}<span v-if="selected.shared"> · 共用接待点</span></p>
            </div>
            <button v-if="selected.floor && !noModel" type="button" class="p-hospital__locate" @click="locate">
              {{ locateLabel }}
            </button>
            <button v-if="!noModel" type="button" class="p-hospital__expand" @click="toggleExpand"
              :title="expanded ? '显示科室列表' : '展开模型'" :aria-label="expanded ? '显示科室列表' : '展开模型'">
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path v-if="expanded" d="M9 4v5H4m16 0h-5V4M4 15h5v5m6 0v-5h5"/>
                <path v-else d="M9 4H4v5m11-5h5v5M4 15v5h5m11-5v5h-5"/>
              </svg>
            </button>
          </div>
          <HospitalScene ref="scene" :floor="floor" :building="building" :rows="modelRows" :selected="selected" :origin="origin" :route="route"
            @select="selectOnMap" @floor="showFloor" @building="chooseBuilding" @walking="walking = $event" @next-stop="nextStop"
            @unavailable="noModel = true; expanded = false; walking = false" />
          <div v-show="!walking" class="p-hospital__trip">
            <div v-if="hasRoom(selected)" class="p-hospital__route" :class="{ 'is-cross': route?.cross }">
              <div aria-live="polite">
                <template v-if="route">
                  <span><b>{{ origin?.name || '医院大门' }}</b> → {{ selected.name }}</span>
                  <strong>模型步行约 {{ route.distance }} 米</strong>
                  <span v-if="route.cross || route.change" class="p-hospital__transfer">
                    {{ route.cross ? '跨楼' : '乘电梯' }}
                    <template v-for="(part, index) in legs" :key="part.building + part.floor">
                      <span v-if="index">→</span>
                      <button v-if="!noModel" type="button" :aria-pressed="floor === part.floor && building === part.building"
                        :aria-label="legLabel(index)" @click="showFloor(part.floor, part.building)">
                        {{ route.cross ? BUILDINGS[part.building].name : '' }}{{ part.floor }}F
                      </button>
                      <span v-else>{{ route.cross ? BUILDINGS[part.building].name : '' }}{{ part.floor }}F</span>
                    </template>
                  </span>
                </template>
                <span v-else>已设起点，请再选一个目的科室</span>
              </div>
              <button v-if="origin" type="button" @click="origin = null">从院门出发</button>
              <button v-else type="button" @click="setOrigin">设为起点</button>
            </div>
            <p v-if="selected.simulated" class="p-hospital__unmapped">无法核实该科室位置，仅展示模拟接待点。{{ selected.location ? '登记位置为「' + selected.location + '」。' : '' }}</p>
            <p class="p-hospital__notice">
              <template v-if="selected.sample">系统示例位置，仅供演示。</template>
              <template v-else-if="selected.preview">
                <a v-if="selected.building === 'outpatient'" href="https://www.wzxcom.com/html/jyznlyfb20150110663200025.shtml.html" target="_blank" rel="noopener noreferrer">2015 年门诊索引</a>
                <a v-else :href="selected.floor === 12 ? 'https://pt.fjsen.com/xw/2026-04/29/content_32177421.htm' : 'https://www.fjdaily.com/app/content/2026-06/05/content_4158686.html'" target="_blank" rel="noopener noreferrer">2026 年急诊资料</a>
                仅供演示。
              </template>
              楼内布局、路线和距离均为模拟，请以院内标识为准。
            </p>
          </div>
        </section>
      </div>
    </div>
  </dialog>
</template>

<script setup>
import { ref, computed, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { listDepts, getRegisterStatus } from '../../api/chat'
import { copyToClipboard } from '../../utils/clipboard'
import { BUILDINGS, previewDepartments, mapDepartments, matchCandidates, modelRoute, hasRoom } from '../../utils/hospitalLocation'
import HospitalScene from './hospital/HospitalScene.vue'

const props = defineProps({
  demo: Boolean,
  booked: Boolean,
  recordId: String,
  candidates: { type: Array, default: () => [] },
  initial: { type: Number, default: 0 },
  directory: { type: Array, default: null }
})
const emit = defineEmits(['close', 'preview'])
const dialog = ref(null)
const scene = ref(null)
const noModel = ref(false)
const expanded = ref(false)
const list = ref(null)
const loading = ref(true)
const error = ref('')
const rows = ref([])
const selected = ref(null)
const origin = ref(null)
const floor = ref(0)
const building = ref('outpatient')
const walking = ref(false)
const preview = previewDepartments()
// 演示科室不参与候选匹配和挂号，也不覆盖登录用户的登记信息。
const modelRows = computed(() => {
  if (props.demo) return rows.value
  const wings = new Set(rows.value.map(row => row.building))
  return [...rows.value, ...preview.filter(row => !wings.has(row.building))]
})
function description(row) {
  if (row.simulated) return '仅模拟 · ' + BUILDINGS[row.building].name + ' ' + row.floor + ' 层'
  if (row.sample) return '示例 · ' + row.location
  return row.preview && !props.demo ? '演示 · ' + row.location : row.location
}
const locateLabel = computed(() => {
  if (building.value !== selected.value.building || floor.value !== selected.value.floor) return '查看 ' + selected.value.floor + 'F'
  return hasRoom(selected.value) ? '近看科室' : '返回全楼'
})
const all = ref(!props.candidates.length)
const keyword = ref('')
const copyLabel = ref('复制位置')
let timer
const confirmed = ref(null)
const matched = computed(() => matchCandidates(confirmed.value || props.candidates, rows.value))
function searchTerm(value) {
  return value.normalize('NFKC').replace(/\s/g, '').replace('耳鼻咽喉', '耳鼻喉').toUpperCase()
}
const filtered = computed(() => {
  if (!all.value) return matched.value
  const query = searchTerm(keyword.value)
  return modelRows.value.filter(d => [d.name, d.location, BUILDINGS[d.building].name, d.floor + 'F', ...(d.aliases || [])].some(
    val => val && searchTerm(val).includes(query)
  ))
})
const route = computed(() => modelRoute(selected.value, origin.value))

const legs = computed(() => route.value?.lines.filter(l => l.building) || [])
function legLabel(index) {
  if (index === 0) return '查看出发楼层路线'
  if (index === legs.value.length - 1) return '查看到达楼层路线'
  return '查看' + BUILDINGS[legs.value[index].building].name + '一层路线'
}
function cancel() {
  if (walking.value) scene.value?.cancelWalk()
  else if (expanded.value) toggleExpand()
  else close()
}
async function load() {
  loading.value = true
  error.value = ''
  try {
    if (props.demo) rows.value = preview
    else {
      // 回放卡片上的 deptId 是推荐科室。缺少实际挂号 ID 时，通过该记录的只读状态核实。
      const verify = props.booked && props.recordId && !props.candidates[0]?.deptId
      const [directory, status] = await Promise.all([
        props.directory ?? listDepts(),
        verify ? getRegisterStatus(props.recordId) : null
      ])
      if (verify) {
        if (!status?.booked || !status.actualDeptId) {
          error.value = '暂时无法核实已挂科室，请以挂号记录为准。'
          return
        }
        confirmed.value = [{ deptId: status.actualDeptId, name: status.actualDept }]
      }
      if (!Array.isArray(directory)) throw new Error()
      rows.value = mapDepartments(directory)
    }
    // 从科室入口打开时直达相应楼层，独立导览仍从全院视角开始。
    const destination = matched.value[props.initial] || matched.value[0]
    selected.value = destination || rows.value[0]
    showFloor(destination?.floor ?? 0, selected.value?.building ?? 'outpatient')
  } catch {
    error.value = '暂时无法读取科室位置，请稍后重试。'
  } finally {
    loading.value = false
    revealSelection()
  }
}
function switchList(showAll, align = 'nearest') {
  keyword.value = ''
  all.value = showAll
  revealSelection(align)
}
async function revealSelection(align = 'nearest') {
  await nextTick()
  list.value?.querySelector('[aria-pressed="true"]')?.scrollIntoView({ block: align, inline: align })
}
function toggleExpand() {
  expanded.value = !expanded.value
  if (!expanded.value) revealSelection()
}
function showFloor(target, wing = building.value) {
  building.value = wing
  floor.value = target
}
async function chooseBuilding(key) {
  const first = modelRows.value.find(row => row.building === key)
  if (!first) return
  if (selected.value.building !== key) {
    selected.value = first
    copyLabel.value = '复制位置'
    switchList(true, 'start')
  }
  showFloor(0, key)
  await nextTick()
  scene.value?.focusBuilding()
}
function locate() {
  if (building.value !== selected.value.building || floor.value !== selected.value.floor) showFloor(selected.value.floor, selected.value.building)
  else if (hasRoom(selected.value)) scene.value?.focusRoom()
  else floor.value = 0
}
function select(row) {
  selected.value = row
  showFloor(row.floor, row.building)
  copyLabel.value = '复制位置'
}
function selectOnMap(row) {
  select(row)
  if (!filtered.value.includes(row)) switchList(true)
  else revealSelection()
}
function setOrigin() {
  origin.value = selected.value
  showFloor(selected.value.floor, selected.value.building)
  keyword.value = ''
  if (matched.value.length === 1) switchList(true)
}
async function nextStop() {
  expanded.value = false
  setOrigin()
  await revealSelection()
  const current = list.value?.querySelector('[aria-pressed="true"]') || list.value?.querySelector('button')
  current?.focus({ preventScroll: true })
}
async function copy() {
  const current = selected.value
  if (!current?.location) return
  const source = current.preview ? '演示位置，请以院内标识为准' : '系统登记位置，请以院内标识为准'
  const ok = await copyToClipboard([current.name, current.location, source].join(' · '))
  if (current !== selected.value || !dialog.value) return
  copyLabel.value = ok ? '已复制位置' : '请手动复制位置'
  clearTimeout(timer)
  timer = setTimeout(() => { copyLabel.value = '复制位置' }, 1800)
}
function close() {
  dialog.value.close()
  emit('close')
}
onMounted(() => {
  dialog.value.showModal()
  // 与科室目录请求并行预加载 3D 查看器模块，减少弹层打开后的串行等待。
  void import('./hospital/viewer')
  load()
})
onBeforeUnmount(() => {
  clearTimeout(timer)
  dialog.value?.close()
})
</script>

<style scoped>
.p-hospital {
  margin: auto;
  width: min(96vw, 1540px);
  height: min(94dvh, 1020px);
  max-width: none;
  max-height: none;
  background: var(--building-sky);
  color: var(--ink);
  border-radius: var(--r-xl);
  border: 1px solid var(--surface);
  box-shadow: var(--login-shadow);
  overflow: hidden;
  container-type: size;
}
.p-hospital.is-expanded { width: 100vw; height: 100dvh; border-radius: 0; border: 0; }
.p-hospital.is-expanded .p-hospital__content { grid-template-columns: minmax(0, 1fr); }
.p-hospital[open] { animation: p-arrive .34s var(--ease-out); }
.p-hospital::backdrop { background: var(--login-mask); backdrop-filter: blur(8px); }
.p-hospital__panel { height: 100%; display: flex; flex-direction: column; }
.p-hospital header { flex: none; display: flex; align-items: center; gap: 10px; padding: 9px 22px; background: var(--surface-glass); }
.p-hospital header span { margin-left: 6px; font-size: 13px; color: var(--ink-2); line-height: 1.4; }
.p-hospital h2 { font-size: 21px; line-height: 1.3; white-space: nowrap; }
.p-hospital svg { fill: none; stroke: currentColor; stroke-width: 1.9; stroke-linecap: round; stroke-linejoin: round; flex: none; }
.p-hospital header > svg { color: var(--leaf); }
.p-hospital button { cursor: pointer; }
.p-hospital button:disabled { opacity: .6; cursor: default; }
.p-hospital__close { flex: none; border: 0; background: none; color: var(--ink-2); margin-left: auto; display: grid; place-items: center; width: 44px; height: 44px; border-radius: var(--r-full); }
.p-hospital__close:hover { background: var(--leaf-soft); }
.p-hospital .p-switch::before { background: var(--building-active); }
.p-hospital .p-switch > button[aria-pressed="true"] { color: var(--on-leaf); }
.p-hospital__close svg { width: 24px; }
.p-hospital__empty { margin: auto; text-align: center; }
.p-hospital__empty > div { margin: 14px 8px; display: flex; flex-wrap: wrap; justify-content: center; gap: 8px; }
.p-hospital__content { flex: 1; min-height: 0; display: grid; grid-template-columns: clamp(250px, 22vw, 338px) minmax(0, 1fr); }
.p-hospital aside {
  position: relative; z-index: 2; margin: 12px; margin-right: 0; border: 1px solid var(--border-glass);
  padding: clamp(12px, 1.15vw, 20px); display: flex; flex-direction: column; gap: 16px; overflow: hidden;
  background: var(--surface-glass-strong); border-radius: var(--r-lg); box-shadow: var(--sh-card);
}
.p-hospital aside h3 { font-size: 21px; }
.p-hospital__search { position: relative; }
.p-hospital__search svg { position: absolute; top: 13px; left: 12px; width: 18px; color: var(--ink-3); }
.p-hospital__search input::placeholder { color: var(--ink-3); opacity: 1; }
.p-hospital__search input {
  width: 100%; border: 1px solid var(--control-line); background: var(--surface-soft);
  height: 44px; padding: 0 10px 0 38px; border-radius: var(--r-sm); font-size: 15px; color: var(--ink);
}
.p-hospital__list { flex: 1; min-height: 0; overflow-y: auto; margin: -6px; padding: 6px; overscroll-behavior: contain; }
.p-hospital__list button {
  width: 100%; display: flex; align-items: center; text-align: left; gap: 12px; min-height: 78px;
  padding: 12px; border-radius: var(--r-md); border: 1px solid var(--line);
  background: var(--surface); color: var(--ink); line-height: 1.5; margin-bottom: 10px;
  box-shadow: var(--sh-rest); transition: transform .25s var(--ease-out), border-color .2s;
}
.p-hospital__list button:hover { border-color: var(--leaf-line); transform: var(--hover-lift); }
.p-hospital__list button[aria-pressed="true"] { background: var(--building-selected); border-color: var(--leaf-line); }
.p-hospital__number { flex: none; color: var(--leaf); font-size: 19px; font-weight: 720; font-variant-numeric: tabular-nums; }
.p-hospital__list strong, .p-hospital__list small { display: block; font-size: 16px; overflow-wrap: anywhere; }
.p-hospital__list small { color: var(--ink-2); font-size: 13px; margin-top: 3px; }
.p-hospital__list svg { width: 16px; margin-left: auto; color: var(--ink-3); }
.p-hospital__copy { gap: 7px; }
.p-hospital__copy svg { width: 18px; }
.p-hospital__display { min-height: 0; min-width: 0; display: flex; flex-direction: column; position: relative; }
.p-hospital__destination { display: flex; align-items: center; gap: 12px; padding: 14px 22px; }
.p-hospital__title { min-width: 0; border-left: 5px solid var(--border-ready); padding-left: 15px; overflow-wrap: anywhere; line-height: 1.4; max-height: 15dvh; overflow: auto; }
.p-hospital__title h3 { font-size: clamp(22px, 2vw, 33px); }
.p-hospital__title p { font-size: clamp(15px, 1.25vw, 20px); color: var(--leaf-deep); font-weight: 600; }
.p-hospital__expand {
  flex: none; margin-left: auto; display: grid; place-items: center; width: 40px; height: 40px;
  color: var(--leaf-deep); background: var(--surface-glass-strong); border: 1px solid var(--leaf-line);
  border-radius: var(--r-full);
}
.p-hospital__expand svg { width: 20px; height: 20px; }
.p-hospital__expand:hover { background: var(--leaf-soft); border-color: var(--leaf); }
.p-hospital__locate, .p-hospital__route button {
  flex: none; background: var(--surface-glass-strong); border: 1px solid var(--leaf-line); color: var(--leaf-deep);
  font-weight: 600; padding: 0 15px; min-height: 40px; border-radius: var(--r-full); font-size: 14px;
}
.p-hospital__locate:hover, .p-hospital__route button:hover { background: var(--leaf-soft); border-color: var(--leaf); }
.p-hospital__trip { padding: 10px 22px 14px; text-align: center; color: var(--ink-2); overflow-wrap: anywhere; }
.p-hospital__route, .p-hospital__route div { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 4px 14px; }
.p-hospital__route div { min-width: 0; }
.p-hospital__route b { color: var(--route-start); }
.p-hospital__route strong { color: var(--leaf-deep); }
.p-hospital__transfer { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 4px; }
.p-hospital__transfer button { color: var(--leaf-deep); background: none; border: 0; padding: 0 4px; min-width: 30px; min-height: 32px; font-size: inherit; text-decoration: underline; text-underline-offset: 3px; }
.p-hospital__transfer button[aria-pressed="true"] { color: var(--ink); text-decoration: none; }
.p-hospital__notice { font-size: 13px; margin-top: 6px; }
.p-hospital__notice a { color: var(--leaf-deep); margin-right: 4px; }
@media (max-width: 559px), (max-width: 835px) and (min-height: 511px) {
  .p-hospital { width: 100vw; height: 100dvh; border-radius: 0; border: 0; }
  .p-hospital__panel { padding: env(safe-area-inset-top) 0 env(safe-area-inset-bottom); overflow: auto; overscroll-behavior: contain; }
  .p-hospital header { padding: 4px 10px 4px 14px; gap: 6px; }
  .p-hospital header > svg { width: 21px; }
  .p-hospital h2 { font-size: 16px; }
  .p-hospital header span { font-size: 11px; text-wrap: balance; margin-left: 0; }
  .p-hospital__content { display: flex; flex-direction: column; min-height: min-content; }
  .p-hospital__display { flex: 1; min-height: 435px; }
  .p-hospital__display:has(.p-hospital__transfer) { min-height: 468px; }
  .p-hospital aside { flex: none; border-radius: 0; margin: 0; padding: 8px 12px; gap: 8px; display: grid; grid-template-columns: minmax(0, 1fr) auto; }
  .p-hospital aside h3, .p-hospital__list svg { display: none; }
  .p-hospital aside .p-switch { grid-column: 1; grid-row: 1; min-width: 0; }
  .p-hospital .p-switch button { font-size: 13px; min-height: 38px; }
  .p-hospital__search { min-width: 0; }
  .p-switch + .p-hospital__search { grid-column: 1 / -1; }
  .p-hospital__search input { height: 38px; font-size: 16px; }
  .p-hospital__search svg { top: 10px; }
  .p-hospital__copy { grid-column: 2; grid-row: 1; min-height: 38px; font-size: 13px; padding: 0 10px; }
  .p-hospital__list { grid-column: 1 / -1; display: flex; gap: 8px; overflow-x: auto; padding-block: 4px; margin-block: -4px; }
  .p-hospital__list button { flex: none; min-height: 50px; width: auto; max-width: 75vw; margin: 0; gap: 7px; padding: 5px 12px; border-radius: 12px; }
  .p-hospital__number { font-size: 16px; }
  .p-hospital__list strong, .p-hospital__list small { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 14px; }
  .p-hospital__list button span { min-width: 0; }
  .p-hospital__list { scroll-snap-type: x proximity; scroll-padding: 5px; }
  .p-hospital__list button { scroll-snap-align: start; }
  .p-hospital__list small { margin: 0; font-size: 12px; }
  .p-hospital__destination { padding: 12px 14px; gap: 6px; }
  .p-hospital__title { flex: 1; border-width: 3px; padding-left: 10px; }
  .p-hospital__title h3 { font-size: 19px; }
  .p-hospital__title p { font-size: 14px; }
  .p-hospital__trip { padding: 8px 12px 10px; font-size: 13px; }
  .p-hospital__route { flex-wrap: nowrap; text-align: left; gap: 8px; }
  .p-hospital__route div { justify-content: flex-start; gap: 1px 8px; }
  .p-hospital__route div > span:first-child { width: 100%; }
  .p-hospital__transfer { gap: 1px; }
  .p-hospital__route.is-cross { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 0 6px; }
  .p-hospital__route.is-cross > div { display: contents; }
  .p-hospital__route.is-cross div > span:first-child { grid-area: 1 / 1; }
  .p-hospital__route.is-cross strong { grid-area: 2 / 1; }
  .p-hospital__route.is-cross > button { grid-area: 1 / 2 / 3; }
  .p-hospital__route.is-cross .p-hospital__transfer { grid-area: 3 / 1 / 4 / -1; justify-content: center; }
  .p-hospital__notice { font-size: 11px; }
}
@media (min-width: 836px) and (max-height: 610px), (min-width: 560px) and (max-height: 510px) {
  .p-hospital { width: 100%; height: 100dvh; border-radius: 0; }
  .p-hospital header { padding-block: 0; }
  .p-hospital__destination { padding: 4px 12px; }
  .p-hospital__locate, .p-hospital__route > button { min-height: 35px; font-size: 12px; padding-inline: 10px; }
  .p-hospital__content { grid-template-columns: clamp(184px, 28vw, 246px) minmax(0, 1fr); }
  .p-hospital__list button { min-height: 55px; padding: 6px 8px; gap: 7px; }
  .p-hospital__list strong { font-size: 14px; }
  .p-hospital__list small { font-size: 12px; margin: 0; }
  .p-hospital__list svg { display: none; }
  .p-hospital__number { font-size: 16px; }
  .p-hospital__title h3 { font-size: 17px; }
  .p-hospital__title p, .p-hospital__route { font-size: 13px; }
  .p-hospital__trip { padding: 0 6px 4px; }
  .p-hospital__notice { font-size: 11px; margin-top: 2px; }
  .p-hospital__route { flex-wrap: nowrap; gap: 3px 8px; }
  .p-hospital__route div { gap: 0 6px; }
  .p-hospital__route div > span:first-child { display: none; }
  .p-hospital__route .p-hospital__transfer { gap: 0; }
  .p-hospital__panel { overflow: auto; }
  .p-hospital__content { min-height: 315px; }
  .p-hospital aside { margin: 6px; gap: 8px; padding: 8px; }
  .p-hospital aside h3 { display: none; }
}
@media (max-width: 360px) {
  .p-hospital__route.is-cross .p-hospital__transfer { gap: 0; font-size: 12px; }
  .p-hospital__transfer button { padding-inline: 2px; }
}
@media (max-width: 559px) and (max-height: 660px) {
  .p-hospital__destination { padding: 6px 12px; }
  .p-hospital__route > button { padding-inline: 10px; }
  .p-hospital__transfer button { min-height: 27px; }
  .p-hospital__title h3 { font-size: 17px; }
  .p-hospital header { position: sticky; top: 0; z-index: 3; background: var(--surface); }
  .p-hospital header button { height: 38px; }
}
@media (min-width: 560px) and (max-width: 760px) and (max-height: 510px) {
  .p-hospital header { padding: 0 12px; }
  .p-hospital h2 { font-size: 16px; }
  .p-hospital .p-switch button { font-size: 12px; padding-inline: 2px; }
  .p-hospital__search input { padding-left: 29px; font-size: 13px; }
  .p-hospital__search svg { left: 7px; width: 15px; }
}
.p-hospital__unmapped { font-size: 13px; margin-top: 3px; font-weight: 600; color: var(--ink); }
.p-hospital.is-walking .p-hospital__panel { overflow: hidden; padding: 0; }
.p-hospital.is-walking .p-hospital__content { display: flex; flex-direction: column; min-height: 0; }
.p-hospital.is-walking .p-hospital__display { flex: 1; min-height: 0; }
</style>
