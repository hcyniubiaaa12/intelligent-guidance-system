<script setup>
import { Icon } from '../../components/patient/visit/Icon'
import { useVisit } from '../../components/patient/visit/portal'
import { computed, ref, nextTick, onMounted, toRef } from 'vue'
import { bodyName, addressOf } from '../../utils/visitIndex'
import BodyMap from '../../components/patient/visit/BodyMap.vue'
import SymptomIndex from '../../components/patient/visit/SymptomIndex.vue'
import PhotoPanels from '../../components/patient/visit/PhotoPanels.vue'
import TitleReveal from '../../components/patient/visit/TitleReveal.vue'
import { visitCards } from '../../components/patient/visit/content'

const { state, load, book, map, department, go } = useVisit()
const area = toRef(state, 'area')
const stillFigure = ref(false)
const chosen = computed(() => bodyName(area.value))
function pick(id) {
  area.value = id
}
onMounted(load)
const detail = ref(null),
  preview = ref(null)
async function inspect(item) {
  preview.value = item
  await nextTick()
  detail.value.showModal()
}
function openPreview(action) {
  detail.value.close()
  if (action === 'map') map(preview.value)
  else book(preview.value)
}
</script>
<template>
  <section class="landing wide" aria-label="人体导览" :class="{ zoomed: area }">
    <div class="landing-main">
      <div v-if="!area" class="intro-copy">
        <TitleReveal :rows="['您今天', '哪里不舒服？']" />
        <p v-if="stillFigure" class="lead">
          点选人体图旁的部位标签，<br class="desktop-break" />切换正面或背面查看。
        </p>
        <p v-else class="lead">
          在人体图上点选不舒服的部位，<br class="desktop-break" />左右拖动可以查看背面。
        </p>
        <div class="under-links">
          <a class="line-link light" href="/chat" @click.prevent="book('', '', area)"
            >预约挂号 <Icon name="MoveRight" size="19"
          /></a>
          <a class="line-link light" href="/departments" @click.prevent="go('departments')"
            >查找科室 <Icon name="MoveRight" size="19"
          /></a>
        </div>
      </div>
      <div v-else class="intro-copy focus-copy" :key="area" aria-live="polite">
        <button class="part-back" @click="pick('')"><Icon name="ArrowLeft" size="19" /> 全部部位</button>
        <TitleReveal :rows="[chosen]" />
        <p class="lead">
          已选中{{ chosen }}。进入预约挂号后，<br class="desktop-break" />可以在对话中补充具体情况。
        </p>
        <a class="line-link light" href="/chat" @click.prevent="book('', '', area)"
          >预约挂号 <Icon name="MoveRight" size="20"
        /></a>
      </div>
      <div class="model-box">
        <div v-if="!area" class="draw-hint" aria-hidden="true">
          点这里
          <svg width="53" height="47" viewBox="0 0 53 47" fill="none">
            <path
              d="M1 6C28 1 43 21 38 42M30 33L38 43L46 34"
              stroke="currentColor"
              stroke-width="1.4"
              stroke-linecap="round"
            />
          </svg>
        </div>
        <BodyMap :active="area" @pick="pick" @static="stillFigure = true" />
      </div>
    </div>
    <div class="next-strip">
      <a href="/#symptoms" @click.prevent="go('symptoms')">
        <span>不知道挂哪个科室？</span>
        <strong>按症状找科室</strong>
        <svg height="56" width="20" viewBox="0 0 20 56" fill="none" aria-hidden="true">
          <path d="M10 0V53M2 45L10 53L18 45" stroke="currentColor" stroke-width="1.35" />
        </svg>
      </a>
    </div>
  </section>
  <SymptomIndex @inspect="inspect" />
  <section class="paper section-block" id="visit-guide" tabindex="-1" aria-labelledby="guide-title">
    <div class="wrap">
      <div class="section-head">
        <p class="kicker">我们的导诊方式</p>
        <h2 id="guide-title">选好科室，<strong>找到诊室</strong></h2>
        <p>
          先在人体图上找到不舒服的部位，或按常见症状查看相关科室。选好科室后，您可以在对话里预约挂号，再跟着
          3D 导览从医院大门走到诊室。
        </p>
      </div>
      <PhotoPanels title="就诊指南" :items="visitCards" />
      <a class="line-link" href="/clinic" @click.prevent="go('clinic')"
        >走进医院 <Icon name="MoveRight" size="18"
      /></a>
    </div>
  </section>
  <dialog ref="detail" class="dept-preview" aria-labelledby="dept-preview-title" @click.self="detail.close()">
    <section v-if="preview">
      <div class="menu-label">
        <span class="kicker">科室信息</span>
        <button class="round" aria-label="关闭科室信息" autofocus @click="detail.close()">
          <Icon name="X" size="22" />
        </button>
      </div>
      <h2 id="dept-preview-title">{{ preview }}</h2>
      <p><Icon name="MapPin" size="21" />{{ addressOf(department(preview)) }}</p>
      <div class="preview-links">
        <button class="line-link" @click="openPreview('map')">
          查看 3D 路线 <Icon name="ArrowUpRight" size="18" />
        </button>
        <button class="line-link" @click="openPreview('book')">
          预约挂号 <Icon name="MoveRight" size="18" />
        </button>
      </div>
    </section>
  </dialog>
</template>
<style scoped>
.dept-preview {
  background: var(--ivory);
  color: var(--navy);
  width: min(92%, 460px);
  border: 0;
  border-radius: 24px;
  padding: 0;
}
.dept-preview::backdrop {
  background: color-mix(in srgb, var(--night) 58%, transparent);
  backdrop-filter: blur(4px);
}
.dept-preview section {
  padding: clamp(21px, 4.6vw, 40px);
}
.dept-preview h2 {
  font-size: 30px;
  font-weight: 450;
  letter-spacing: 0.06em;
  margin: 14px 0;
}
.dept-preview p,
.preview-links {
  display: flex;
  align-items: center;
  gap: 8px;
  letter-spacing: 0.07em;
}
.preview-links {
  margin-top: 36px;
  justify-content: space-between;
  flex-wrap: wrap;
}
.preview-links button {
  font-size: 14px;
}

.landing {
  display: flex;
  flex-direction: column;
  min-height: calc(100svh - var(--mast));
}
.landing-main {
  display: grid;
  grid-template-columns: 45% 55%;
  flex: 1;
  align-items: stretch;
  min-height: max(493px, calc(100svh - var(--mast) - var(--strip)));
  padding: 0 0 20px;
}
.intro-copy {
  align-self: center;
  padding: 12px 0 6.7vh 0.2vw;
}
.landing .display {
  font-size: clamp(43px, min(5.14vw, 9.05svh), 99px);
  line-height: 1.29;
}
.lead {
  max-width: 28em;
  margin: clamp(24px, 4svh, 47px) 0 clamp(32px, 5.6svh, 65px);
  color: var(--mist);
  font-size: clamp(17px, min(1.64vw, 2.75vh), 27px);
  font-weight: 310;
  line-height: 1.94;
  letter-spacing: 0.045em;
  animation: visit-arrive 0.7s 0.27s both;
}
.under-links {
  display: flex;
  gap: clamp(27px, 3.3vw, 65px);
  animation: visit-arrive 0.67s 0.4s both;
}
.line-link.light {
  font-size: clamp(15px, 1.18vw, 21px);
}
.part-back {
  display: inline-flex;
  gap: 10px;
  align-items: center;
  color: var(--gold);
  margin-bottom: 30px;
  font-size: 16px;
  min-height: 42px;
}
.model-box {
  display: grid;
  position: relative;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
}
.draw-hint {
  position: absolute;
  left: 11%;
  top: 10%;
  display: flex;
  align-items: flex-start;
  color: color-mix(in srgb, var(--ivory) 80%, transparent);
  gap: 5px;
  font-size: clamp(14px, 1.18vw, 21px);
  letter-spacing: 0.07em;
  font-style: italic;
  font-weight: 320;
  pointer-events: none;
  z-index: 4;
  animation: visit-arrive 0.72s 0.72s both;
}
.draw-hint svg {
  color: var(--sand);
  margin-top: 8px;
  stroke-dasharray: 87;
  animation: trace 1.25s var(--ease) 0.85s both;
}
@keyframes trace {
  from {
    stroke-dashoffset: 87;
  }
  to {
    stroke-dashoffset: 0;
  }
}
.model-box:deep(.site-pin) {
  font-size: clamp(13px, 1vw, 18px);
}
.model-box:deep(.site-pin span) {
  background: color-mix(in srgb, var(--ink) 84%, transparent);
  border-color: color-mix(in srgb, var(--paper) 41%, transparent);
  letter-spacing: 0.14em;
}
.model-box:deep(.site-pin:hover span),
.model-box:deep(.site-pin:focus-visible span) {
  background: var(--ivory);
  color: var(--navy);
}
.model-box:deep(.feet-light) {
  opacity: 0.65;
}
.model-box:deep(.closeup .feet-light) {
  opacity: 0;
}
.model-box:deep(.drag-tip) {
  left: calc(100% + 19px);
}
.next-strip {
  border-top: 1px solid color-mix(in srgb, var(--ivory) 23%, transparent);
  min-height: var(--strip);
  display: flex;
  align-items: center;
  justify-content: center;
}
.next-strip a {
  display: grid;
  justify-items: center;
  gap: 9px;
  font-size: 13px;
  letter-spacing: 0.08em;
  font-weight: 320;
  color: var(--mist);
  padding: 11px 18px 12px;
}
.next-strip strong {
  color: var(--ivory);
  font-weight: 510;
  letter-spacing: 0.23em;
  font-size: 14px;
}
.next-strip svg {
  height: clamp(30px, 5.9svh, 64px);
  width: 22px;
  color: var(--sand);
  transition: transform 0.3s;
}
.next-strip a:hover svg {
  transform: translateY(5px);
}
@media (min-width: 1101px) {
  .landing-main {
    grid-template-columns: 50% 50%;
  }
  .intro-copy {
    padding: 0 0 10svh;
  }
  .landing .display {
    font-size: clamp(48px, min(4.87vw, 8.5svh), 99px);
  }
}
@media (min-width: 821px) and (max-width: 1100px) {
  .draw-hint {
    display: none;
  }
  .landing .display {
    font-size: 4.98vw;
  }
  .intro-copy {
    padding-bottom: 2vh;
  }
}
@media (min-width: 821px) and (max-height: 790px) {
  .draw-hint {
    display: none;
  }
  .landing-main {
    padding-bottom: 10px;
  }
  .next-strip a {
    gap: 5px;
  }
  .next-strip svg {
    height: 34px;
  }
}
@media (max-width: 820px) {
  .landing-main {
    display: flex;
    flex-direction: column;
    min-height: 0;
    padding: clamp(14px, 2.2svh, 29px) 0 10px;
  }
  .intro-copy {
    width: 100%;
    padding: 0;
    text-align: left;
    min-height: 0;
  }
  .landing .display {
    font-size: clamp(31px, 8.1vw, 48px);
    line-height: 1.26;
    letter-spacing: 0.055em;
  }
  .lead {
    font-size: clamp(14px, 3.68vw, 18px);
    margin: 14px 0;
    line-height: 1.78;
    letter-spacing: 0.012em;
    max-width: none;
  }
  .under-links {
    display: none;
  }
  .desktop-break {
    display: initial;
  }
  .model-box {
    min-height: 387px;
    flex: 1 0 46svh;
    margin: 0 -2.8vw;
  }
  .model-box:deep(.drag-tip) {
    font-size: 12px;
  }
  .model-box:deep(.site-pin span) {
    letter-spacing: 0.035em;
  }
  .next-strip a {
    gap: 5px;
    padding: 11px 20px 8px;
    display: flex;
    flex-wrap: wrap;
    justify-content: center;
    column-gap: 12px;
    font-size: 12px;
  }
  .next-strip strong {
    font-size: 13px;
    letter-spacing: 0.11em;
  }
  .next-strip svg {
    width: 12px;
    height: 29px;
  }
  .draw-hint {
    display: none;
  }
  .part-back {
    margin: 0 0 8px;
    font-size: 14px;
  }
  .focus-copy .lead {
    margin: 12px 0;
  }
  .zoomed .model-box {
    flex: 1 0 42svh;
    min-height: 308px;
  }
  .line-link.light {
    font-size: 14px;
  }
  .focus-copy .line-link {
    margin-bottom: 12px;
  }
}
@media (min-width: 490px) and (max-width: 820px) {
  .intro-copy {
    text-align: center;
  }
  .desktop-break {
    display: none;
  }
  .intro-copy :deep(.display-row) {
    display: inline;
  }
  .landing .display {
    font-size: clamp(34px, 7.3vw, 52px);
  }
  .landing-main {
    padding-top: 4svh;
  }
  .lead {
    font-size: clamp(14px, 2.8vw, 18px);
    margin: 17px auto 24px;
  }
}
@media (max-width: 369px) {
  .model-box {
    min-height: 370px;
  }
}
</style>
