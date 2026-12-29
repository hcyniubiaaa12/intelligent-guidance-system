<script setup>
import { vReveal } from '../../components/patient/visit/scrollMotion'
import { Icon } from '../../components/patient/visit/Icon'
import { useVisit } from '../../components/patient/visit/portal'
import { computed, ref, nextTick, onMounted, toRef } from 'vue'
import { bodyName, detailOf, focusOf } from '../../utils/visitIndex'
import VisitJourney from '../../components/patient/visit/VisitJourney.vue'
import ClinicIntro from '../../components/patient/visit/ClinicIntro.vue'
import BodyMap from '../../components/patient/visit/BodyMap.vue'
import SymptomIndex from '../../components/patient/visit/SymptomIndex.vue'
import PhotoPanels from '../../components/patient/visit/PhotoPanels.vue'
import TitleReveal from '../../components/patient/visit/TitleReveal.vue'
import { visitCards } from '../../components/patient/visit/content'

const { state, load, book, go } = useVisit()
const area = toRef(state, 'area')
const stillFigure = ref(false)
const bodyMap = ref(null)
const preview = ref('')
const group = computed(() => focusOf(area.value))
const chosen = computed(() => bodyName(area.value))
const landing = ref(null)
async function pick(id) {
  const overviewChanged = !!area.value !== !!id
  if (id) state.selection = null
  area.value = id
  if (overviewChanged && matchMedia('(max-width:820px)').matches) {
    await nextTick()
    const el = landing.value
    if (el && scrollY > 0)
      scrollTo({
        top: 0,
        behavior: matchMedia('(prefers-reduced-motion:reduce)').matches ? 'instant' : 'smooth'
      })
  }
}
onMounted(load)
const details = computed(() => detailOf(area.value))
</script>
<template>
  <section ref="landing" class="landing wide" aria-label="人体导览" :class="{ zoomed: area }">
    <div class="landing-main">
      <div v-if="!area" class="intro-copy">
        <TitleReveal :rows="['您今天', '哪里不舒服？']" />
        <p v-if="stillFigure" class="lead">
          点选人体图或标签放大部位，<br class="desktop-break" />可以切换正面或背面。
        </p>
        <p v-else class="lead">
          点击人体图，放大不舒服的部位，<br class="desktop-break" />左右拖动可以查看背面。
        </p>
        <div class="under-links">
          <a class="line-link light" href="/chat" @click.prevent="go('chat')"
            >预约挂号 <Icon name="MoveRight" size="19"
          /></a>
          <a class="line-link light" href="/departments" @click.prevent="go('departments')"
            >查找科室 <Icon name="MoveRight" size="19"
          /></a>
        </div>
      </div>
      <div v-else class="intro-copy focus-copy" aria-live="polite">
        <div class="part-trail">
          <button class="part-back" @click="pick('')">
            <span><Icon name="ArrowLeft" size="17" /></span> 全部部位
          </button>
          <template v-if="group !== area">
            <span aria-hidden="true">/</span>
            <button :aria-label="'返回' + bodyName(group)" @click="pick(group)">{{ bodyName(group) }}</button>
          </template>
        </div>
        <TitleReveal :key="area" :rows="[chosen]" />
        <p class="lead">
          {{ area === 'torso' ? '选择一个具体部位。' : group !== area ? '预约挂号时将带入已选部位，您可以继续补充。' : details.length ? '点选图中或下方的部位，进一步定位。' : '预约挂号时，您可以补充具体情况。' }}
        </p>
        <div class="detail-parts" v-if="details.length" role="group" aria-label="细分部位">
          <button
            v-for="part in details"
            :key="part.id"
            :aria-pressed="part.id === area"
            :class="{ preview: preview === part.id }"
            @pointerenter="bodyMap?.shade(part.id, $event)"
            @pointerleave="bodyMap?.shade()"
            @focus="bodyMap?.shade(part.id, $event)"
            @blur="bodyMap?.shade()"
            @click="pick(part.id)"
          >
            {{ part.name }} <Icon name="ArrowRight" size="16" />
          </button>
        </div>
        <a v-if="area !== 'torso'" class="line-link light" href="/chat" @click.prevent="book('', '', area)">
          预约挂号 <Icon name="MoveRight" size="19" />
        </a>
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
        <BodyMap ref="bodyMap" v-model:preview="preview" :active="area" @pick="pick" @static="stillFigure = true" />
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
  <SymptomIndex />
  <section class="paper section-block" id="visit-guide" tabindex="-1" aria-labelledby="guide-title">
    <div class="wrap">
      <div v-reveal class="section-head">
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
  <ClinicIntro />
  <VisitJourney />
</template>
<style scoped>
.landing {
  min-height: calc(100svh - var(--mast));
  display: flex;
  flex-direction: column;
}
.landing-main {
  display: grid;
  grid-template-columns: 50% 50%;
  min-height: max(505px, calc(100svh - var(--mast) - var(--strip)));
  flex: 1;
  align-items: stretch;
}
.intro-copy {
  align-self: center;
  padding: 15px 0 6svh;
  min-width: 0;
  max-width: 610px;
}
.landing .display {
  font-size: clamp(44px, min(4.65vw, 7.4svh), 60px);
  line-height: 1.24;
  letter-spacing: 0.13em;
}
.lead {
  max-width: 28em;
  margin: clamp(20px, 3.2svh, 32px) 0 clamp(28px, 4svh, 42px);
  color: var(--mist);
  font-weight: 320;
  font-size: clamp(17px, min(1.53vw, 2.54svh), 22px);
  line-height: 1.78;
  letter-spacing: 0.04em;
  animation: visit-arrive 0.7s 0.27s both;
}
.under-links {
  display: flex;
  gap: clamp(24px, 2.5vw, 48px);
  animation: visit-arrive 0.7s 0.42s both;
}
.line-link.light {
  font-size: 15px;
}
.focus-copy {
  padding-bottom: 3svh;
  max-width: min(600px, 38vw);
}
.focus-copy .display {
  font-size: clamp(38px, 3.35vw, 50px);
}
.focus-copy .lead {
  font-size: 17px;
  margin: 12px 0 19px;
}
.part-trail {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 18px;
  font-size: 14px;
}
.part-trail > span {
  color: var(--gold);
}
.part-trail > button:hover {
  color: var(--gold);
}
.part-back {
  display: inline-flex;
  gap: 12px;
  align-items: center;
  min-height: 42px;
  font-size: 14px;
  letter-spacing: 0.13em;
}
.part-back span {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  background: color-mix(in srgb, var(--ivory) 10%, transparent);
  border-radius: 50%;
  transition: transform 0.23s;
}
.part-back:hover span {
  transform: translateX(-4px);
}
.detail-parts {
  display: grid;
  margin: 0 0 23px;
}
.detail-parts button {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: clamp(41px, 6svh, 55px);
  font-size: 16px;
  letter-spacing: 0.13em;
  color: color-mix(in srgb, var(--ivory) 85%, transparent);
  border-bottom: 1px solid color-mix(in srgb, var(--ivory) 25%, transparent);
  transition:
    color 0.26s,
    font-weight 0.16s var(--ease);
}
.detail-parts button:is(.preview, :focus-visible, [aria-pressed='true']) {
  color: var(--ivory);
  font-weight: 700;
}
.detail-parts svg {
  color: var(--figure-line);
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
  left: 14%;
  top: 9.5%;
  display: flex;
  align-items: flex-start;
  color: color-mix(in srgb, var(--ivory) 85%, transparent);
  gap: 5px;
  font-size: clamp(15px, 1.25vw, 19px);
  letter-spacing: 0.07em;
  font-style: italic;
  font-weight: 320;
  pointer-events: none;
  z-index: 4;
  animation: visit-arrive 0.72s 0.72s both;
}
.draw-hint svg {
  color: var(--figure-line);
  width: 45px;
  height: 40px;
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
.next-strip {
  width: min(100%, 1152px);
  margin-inline: auto;
  border-top: 1px solid color-mix(in srgb, var(--ivory) 23%, transparent);
  min-height: var(--strip);
  display: flex;
  align-items: center;
  justify-content: center;
}
.next-strip a {
  display: grid;
  justify-items: center;
  gap: 5px;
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

@media (max-width: 1230px) {
  .draw-hint {
    left: 2%;
  }
  .landing-main {
    grid-template-columns: 44% 56%;
  }
}
@media (min-width: 821px) and (max-width: 1000px) {
  .draw-hint {
    left: 5%;
    font-size: 13px;
  }
  .landing .display {
    font-size: 4.86vw;
  }
  .lead {
    font-size: 16px;
  }
}
@media (min-width: 821px) and (max-height: 790px) {
  .next-strip svg {
    height: 30px;
  }
  .intro-copy {
    padding: 5px 0 14px;
  }
}
@media (max-width: 820px) {
  .landing-main {
    display: flex;
    flex-direction: column;
    min-height: 0;
    padding: clamp(16px, 2.36svh, 25px) 0 0;
  }
  .intro-copy {
    width: 100%;
    padding: 0;
    max-width: none;
  }
  .landing .display {
    font-size: clamp(31px, 8.12vw, 48px);
    line-height: 1.26;
    letter-spacing: 0.08em;
  }
  .lead,
  .focus-copy .lead {
    font-size: clamp(14px, 3.87vw, 17px);
    margin: 15px 0 18px;
    line-height: 1.81;
    letter-spacing: 0.016em;
  }
  .under-links {
    display: none;
  }
  .model-box {
    min-height: 375px;
    flex: 1 0 43svh;
  }
  .draw-hint {
    top: 2px;
    left: 57%;
    font-size: 14px;
  }
  .draw-hint svg {
    height: 32px;
    width: 39px;
    transform: scaleX(-1) rotate(-20deg);
    order: -1;
  }
  .part-trail,
  .part-back {
    font-size: 13px;
    gap: 8px;
  }
  .part-back span {
    height: 30px;
    width: 30px;
  }
  .detail-parts {
    grid-template-columns: repeat(6, minmax(0, 1fr));
    gap: 2vw;
    border-block: 1px solid color-mix(in srgb, var(--ivory) 22%, transparent);
    margin-bottom: 9px;
  }
  .detail-parts button {
    font-size: 14px;
    min-height: 44px;
    justify-content: center;
    border: 0;
  }
  .detail-parts svg {
    display: none;
  }
  .line-link.light {
    font-size: 14px;
  }
  /* 近景保留上方的标题和方向切换，下方两排按钮分别选择大部位、细分部位。 */
  .zoomed .landing-main {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    grid-template-rows: auto auto minmax(265px, 1fr) auto auto;
  }
  .zoomed .model-box {
    grid-area: 3/1/4/-1;
    min-height: 0;
  }
  .focus-copy {
    display: contents;
  }
  .focus-copy .part-trail {
    grid-area: 1/2;
    align-self: center;
    margin: 0;
  }
  .focus-copy .display {
    font-size: clamp(25px, 7.6vw, 36px);
    align-self: center;
    grid-area: 1/1;
  }
  .focus-copy .lead,
  .focus-copy .detail-parts {
    grid-column: 1/-1;
  }
  .focus-copy .detail-parts {
    order: 1;
  }
  .focus-copy .line-link {
    grid-column: 1/-1;
    order: 2;
    margin: 8px 0 10px;
  }
  .focus-copy .lead {
    margin-block: 15px 10px;
  }
  .next-strip a {
    display: flex;
    gap: 10px;
    justify-content: center;
    flex-wrap: wrap;
    align-items: center;
    font-size: 12px;
    padding-inline: 2px;
    letter-spacing: 0.025em;
  }
  .next-strip strong {
    font-size: 13px;
    letter-spacing: 0.1em;
  }
  .next-strip svg {
    height: 26px;
    width: 14px;
  }
}
@media (max-width: 820px) and (min-height: 740px) {
  .draw-hint {
    top: calc(3svh - 4px);
  }
  .zoomed .landing-main {
    padding-top: 4svh;
    grid-template-rows: auto auto minmax(300px, 1fr) auto auto;
  }
  .focus-copy .display {
    font-size: clamp(31px, 8.12vw, 44px);
  }
  .focus-copy .lead {
    max-width: 15em;
    min-height: 3.62em;
    word-break: keep-all;
    margin: 3svh 0 2.5svh;
  }
  .focus-copy .line-link {
    margin: 14px 0 19px;
  }
}
@media (min-width: 540px) and (max-width: 820px) {
  .desktop-break {
    display: none;
  }
  .intro-copy :deep(.display-row) {
    display: inline;
  }
  .landing .display {
    font-size: clamp(34px, 6.3vw, 48px);
  }
  .draw-hint {
    left: 190px;
  }
}
@media (max-width: 365px) {
  .draw-hint {
    left: auto;
    right: 0;
  }
}
@media (max-width: 540px) and (max-height: 680px) {
  .landing-main {
    padding-top: 8px;
  }
  .landing .display {
    font-size: clamp(25px, 4.58svh, 31px);
    line-height: 1.18;
  }
  .lead {
    font-size: 13px;
    line-height: 1.58;
    margin: 9px 0;
  }
  .model-box {
    min-height: 290px;
    flex-basis: 39svh;
  }
  .focus-copy .lead {
    margin-block: 3px;
    font-size: 13px;
  }
  .focus-copy .line-link {
    margin-bottom: 2px;
  }
  .next-strip a {
    padding-block: 6px;
  }
}
</style>
