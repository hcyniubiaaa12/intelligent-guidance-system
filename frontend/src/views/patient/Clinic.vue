<script setup>
import { vReveal } from '../../components/patient/visit/scrollMotion'
import { Icon } from '../../components/patient/visit/Icon'
import { useVisit } from '../../components/patient/visit/portal'
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { landmarks, spaceCards, questions, number } from '../../components/patient/visit/content'
import PhotoPanels from '../../components/patient/visit/PhotoPanels.vue'
import TitleReveal from '../../components/patient/visit/TitleReveal.vue'
import painting from '../../assets/patient/visit/waterCare.webp'
const { map, openTour, go, load } = useVisit()
const router = useRouter()
onMounted(load)
const active = ref(0),
  expanded = ref(0),
  track = ref(null)
const motion = () => (matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth')
function mark(index) {
  active.value = index
  const list = track.value
  if (list && list.scrollWidth > list.clientWidth) {
    const item = list.children[index]
    list.scrollTo({ left: item.offsetLeft - list.children[0].offsetLeft, behavior: motion() })
  }
}
function reach(index) {
  mark(index)
  const list = track.value
  const rect = list.getBoundingClientRect()
  if (rect.bottom > innerHeight || rect.top < 100) {
    const header = document.querySelector('.mast').offsetHeight
    window.scrollBy({
      top: rect.top < 100 ? rect.top - header - 18 : rect.bottom - innerHeight + 22,
      behavior: motion()
    })
  }
}
function trackScroll() {
  const list = track.value
  if (list.scrollWidth <= list.clientWidth) return
  let min = Infinity,
    found = 0
  const center = list.scrollLeft + list.clientWidth / 2
  for (const [i, card] of Array.from(list.children).entries()) {
    const distance = Math.abs(center - card.offsetLeft - card.offsetWidth / 2)
    if (distance < min) {
      min = distance
      found = i
    }
  }
  active.value = found
}
function action(where) {
  if (where === 'map') openTour()
  else if (where === 'outpatient' || where === 'emergency')
    router.push({ path: '/departments', query: { building: where } })
  else go(where)
}
function alter(i, delta) {
  const next = (i + delta + 4) % 4
  mark(next)
  track.value.children[next].focus({ preventScroll: true })
}
</script>
<template>
  <div class="campus">
    <div class="wrap">
      <div class="crumb"><a href="/" @click.prevent="go('home')">首页</a><i>/</i>走进医院</div>
      <div class="campus-title">
        <TitleReveal :rows="['走进医院，', '先熟悉就诊路线']" />
        <p>点选插画里的编号，认识门诊楼、急诊楼和院内服务。出发前，您可以在 3D 医院里先走一遍。</p>
      </div>
      <div class="art" role="group" aria-label="院区示意图">
        <div class="map-art">
          <img
            :src="painting"
            alt="医院大门前的斑马线，左侧为门诊楼，右侧为急诊楼，右前方是服务点。院区水彩示意图。"
            width="1774"
            height="887"
            draggable="false"
          />
          <button
            v-for="(p, i) of landmarks"
            :key="p.title"
            class="dot"
            :style="{ '--px': p.x + '%', '--py': p.y + '%' }"
            :aria-controls="'landmark-' + i"
            :aria-pressed="i === active"
            :aria-label="number(i + 1) + ' ' + p.title"
            @focus="mark(i)"
            @pointerenter="
              (e) => {
                if (e.pointerType === 'mouse') mark(i)
              }
            "
            @click="reach(i)"
          >
            {{ number(i + 1) }}<span class="tip" aria-hidden="true">{{ p.title }}</span>
          </button>
        </div>
      </div>
      <div
        ref="track"
        class="locations-track"
        @scroll.passive="trackScroll"
        role="group"
        aria-label="院区位置"
      >
        <button
          v-for="(p, i) of landmarks"
          :key="p.title"
          :id="'landmark-' + i"
          class="location"
          :class="{ on: active === i }"
          @pointerenter="
            (e) => {
              if (e.pointerType === 'mouse') active = i
            }
          "
          @focus="mark(i)"
          @keydown.left.prevent="alter(i, -1)"
          @keydown.right.prevent="alter(i, 1)"
          @click="action(p.action)"
        >
          <small>{{ number(i + 1) }}</small
          ><span class="spot-name">{{ p.title }}</span>
          <span class="spot-summary">{{ p.text }}</span>
          <span class="spot-action">{{ p.link }} <Icon name="MoveRight" size="16" /></span>
        </button>
      </div>
      <div class="map-caption">
        <p class="fine">院区插画与路线均为模拟，实际位置以院内标识为准。</p>
        <div class="track-arrows">
          <button aria-label="上一处" @click="mark((active + 3) % 4)">
            <Icon name="ChevronLeft" size="17" />
          </button>
          <button aria-label="下一处" @click="mark((active + 1) % 4)">
            <Icon name="ChevronRight" size="17" />
          </button>
        </div>
      </div>
    </div>
    <div class="runner" aria-label="院内常用位置">
      <div class="run-line">
        <template v-for="n in 3" :key="n">
          <span
            v-for="(name, i) of [
              '门诊服务中心',
              '门诊药房',
              '检验科',
              '医学影像科',
              '急诊内科',
              '急诊外科',
              '急诊儿科'
            ]"
            :key="name"
            :aria-hidden="n !== 1"
          >
            <i></i>{{ name }}
          </span>
        </template>
      </div>
    </div>
    <section class="paper section-block" id="visit-spaces" tabindex="-1" aria-labelledby="space-title">
      <div class="wrap">
        <div v-reveal class="section-head">
          <p class="kicker">院内空间</p>
          <h2 id="space-title">从门诊大厅，<strong>到科室门口</strong></h2>
          <p>先认一认沿途的服务台、电梯和候诊区。进入 3D 导览后，可以自己走，也可以跟随指引前往科室。</p>
        </div>
        <PhotoPanels title="院内空间图集" :items="spaceCards" interiors />
        <button class="line-link" @click="map('门诊服务中心')">
          从服务中心开始导览 <Icon name="MoveRight" size="19" />
        </button>
      </div>
    </section>
    <section class="faq" id="visit-faq" tabindex="-1" aria-labelledby="question-title">
      <div class="wrap faq-grid">
        <div v-reveal class="section-head">
          <p class="kicker">就诊须知</p>
          <h2 id="question-title">您可能<strong>想了解</strong></h2>
          <a class="line-link" href="/departments" @click.prevent="go('departments')"
            >查看科室导航 <Icon name="MoveRight" size="17"
          /></a>
        </div>
        <div class="qa-list">
          <article v-for="([q, a], i) of questions" :key="q">
            <h3>
              <button
                :aria-controls="'answer-' + i"
                :aria-expanded="expanded === i"
                @click="expanded = expanded === i ? -1 : i"
              >
                <small>{{ number(i + 1) }}</small
                >{{ q }}<span aria-hidden="true"></span>
              </button>
            </h3>
            <div
              :id="'answer-' + i"
              class="answer"
              :class="{ shown: expanded === i }"
              :aria-hidden="expanded !== i"
            >
              <div>
                <p>{{ a }}</p>
              </div>
            </div>
          </article>
        </div>
      </div>
    </section>
  </div>
</template>
<style scoped>
.campus-title {
  display: grid;
  grid-template-columns: 57% 1fr;
  align-items: end;
  margin-bottom: clamp(32px, 3.3vw, 64px);
}
.campus-title .display {
  line-height: 1.36;
  letter-spacing: 0.075em;
  font-size: clamp(38px, 4.08vw, 72px);
}
.campus-title p {
  text-wrap: balance;
  color: var(--cloud);
  line-height: 1.82;
  font-size: clamp(16px, 1.26vw, 23px);
  letter-spacing: 0.02em;
  max-width: 95%;
  font-weight: 315;
  animation: visit-arrive 0.62s 0.48s both;
  padding-bottom: 0.3em;
}
.art {
  background: var(--ivory);
  overflow: hidden;
  border-radius: clamp(22px, 2.2vw, 46px);
  padding: clamp(9px, 0.85vw, 19px);
  animation: visit-arrive 0.6s 0.28s both;
}
.map-art {
  position: relative;
  border-radius: clamp(15px, 1.6vw, 30px);
  overflow: hidden;
  background: var(--ivory);
  isolation: isolate;
}
.map-art img {
  display: block;
  width: 100%;
  height: auto;
  mask-image: radial-gradient(
    ellipse 76% 77% at 50% 49%,
    var(--mask-black) 71%,
    color-mix(in srgb, var(--mask-black) 67%, transparent) 91%,
    transparent
  );
}
.dot {
  --px: 0%;
  --py: 0%;
  position: absolute;
  left: var(--px);
  top: var(--py);
  transform: translate(-50%, -50%);
  width: clamp(42px, 3.35vw, 63px);
  height: auto;
  aspect-ratio: 1;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--navy);
  color: var(--ivory);
  font-size: clamp(14px, 1vw, 19px);
  font-weight: 550;
  letter-spacing: 0.025em;
  box-shadow: 0 4px 16px color-mix(in srgb, var(--navy) 17%, transparent);
  transition:
    background 0.33s,
    color 0.33s,
    box-shadow 0.32s;
}
.dot[aria-pressed='true'] {
  background: var(--ivory);
  color: var(--navy);
  box-shadow:
    0 0 0 6px color-mix(in srgb, var(--white) 53%, transparent),
    0 4px 21px color-mix(in srgb, var(--navy) 25%, transparent);
}
.dot:after {
  content: '';
  position: absolute;
  inset: 0;
  border: 1px solid color-mix(in srgb, var(--white) 60%, transparent);
  border-radius: 50%;
  opacity: 0;
}
.dot[aria-pressed='true']:after {
  animation: pulse 2.4s ease-out infinite;
}
@keyframes pulse {
  from {
    opacity: 1;
    transform: scale(1.1);
  }
  to {
    opacity: 0;
    transform: scale(1.84);
  }
}
.tip {
  opacity: 0;
  pointer-events: none;
  position: absolute;
  bottom: calc(100% + 12px);
  font-size: 14px;
  white-space: nowrap;
  border-radius: 6px;
  background: var(--navy);
  color: var(--ivory);
  padding: 7px 13px;
  font-weight: 420;
  letter-spacing: 0.09em;
  transition: 0.2s;
}
.dot:is(:focus-visible, :hover) .tip {
  opacity: 1;
}
.locations-track {
  display: flex;
  position: relative;
  gap: clamp(12px, 1.2vw, 25px);
  margin: clamp(28px, 3.7vw, 63px) 0 16px;
}
.location {
  display: flex;
  flex: 1 1 0;
  min-width: 0;
  border-radius: clamp(20px, 1.7vw, 38px);
  padding: clamp(18px, 1.65vw, 34px);
  text-align: left;
  flex-direction: column;
  min-height: clamp(213px, 15.7vw, 310px);
  background: color-mix(in srgb, var(--white) 9%, transparent);
  border: 1px solid color-mix(in srgb, var(--ivory) 30%, transparent);
  transition:
    color 0.34s,
    background 0.44s;
}
.location.on {
  color: var(--navy);
  background: var(--ivory);
}
.location small {
  font-weight: 510;
  font-size: 13px;
  letter-spacing: 0.08em;
}
.spot-name {
  font-size: clamp(18px, 1.42vw, 31px);
  font-weight: 510;
  letter-spacing: 0.055em;
  margin: 13px 0 8px;
}
.spot-summary {
  text-wrap: pretty;
  font-size: clamp(14px, 1.1vw, 20px);
  line-height: 1.72;
  opacity: 0.87;
  font-weight: 320;
  letter-spacing: 0.02em;
  margin-bottom: 19px;
}
.spot-action {
  width: fit-content;
  display: flex;
  gap: 7px;
  align-items: center;
  padding-bottom: 3px;
  border-bottom: 1px solid currentColor;
  margin-top: auto;
  font-size: clamp(14px, 1.08vw, 20px);
  font-weight: 420;
  letter-spacing: 0.04em;
}
.map-caption {
  display: flex;
  align-items: center;
  justify-content: space-between;
  color: var(--mist);
  padding: 0 0 30px;
}
.track-arrows {
  display: none;
}
.runner {
  border-top: 1px solid color-mix(in srgb, var(--white) 27%, transparent);
  overflow: hidden;
  padding: 19px 0;
  font-size: 15px;
  letter-spacing: 0.15em;
  color: var(--ivory);
}
.run-line {
  display: flex;
  width: max-content;
  animation: marquee 48s linear infinite;
}
.run-line:hover {
  animation-play-state: paused;
}
.run-line span {
  white-space: nowrap;
  display: flex;
  gap: 20px;
  align-items: center;
  margin-right: 39px;
}
.run-line i {
  width: 12px;
  height: 12px;
  display: block;
  background: var(--gold);
  clip-path: polygon(
    35% 0,
    65% 0,
    65% 35%,
    100% 35%,
    100% 65%,
    65% 65%,
    65% 100%,
    35% 100%,
    35% 65%,
    0 65%,
    0 35%,
    35% 35%
  );
}
@keyframes marquee {
  to {
    transform: translateX(-33.33333%);
  }
}
.faq {
  background: var(--ivory);
  color: var(--ink);
  padding: clamp(54px, 7vw, 135px) 0;
}
.faq-grid {
  display: grid;
  grid-template-columns: 40% 60%;
}
.faq-grid .line-link {
  margin-top: 22px;
}
.qa-list {
  border-top: 1px solid color-mix(in srgb, var(--navy) 26%, transparent);
}
.qa-list article {
  border-bottom: 1px solid color-mix(in srgb, var(--navy) 26%, transparent);
}
.qa-list button {
  display: flex;
  gap: 16px;
  align-items: center;
  width: 100%;
  font-weight: 430;
  letter-spacing: 0.04em;
  font-size: clamp(16px, 1.37vw, 25px);
  padding: 24px 0;
  text-align: left;
}
.qa-list small {
  font-size: 14px;
  font-weight: 500;
  color: var(--bronze);
}
.qa-list button span {
  margin-left: auto;
  position: relative;
  width: 17px;
  height: 1px;
  background: currentColor;
  flex-shrink: 0;
}
.qa-list button span:before {
  content: '';
  position: absolute;
  inset: 0;
  background: currentColor;
  transform: rotate(90deg);
  transition: transform 0.24s;
}
.qa-list button[aria-expanded='true'] span:before {
  transform: rotate(0);
}
.answer {
  display: grid;
  grid-template-rows: 0fr;
  transition: grid-template-rows 0.38s var(--ease);
}
.answer.shown {
  grid-template-rows: 1fr;
}
.answer div {
  overflow: hidden;
}
.answer p {
  padding: 0 22px 26px 33px;
  line-height: 1.9;
  font-size: clamp(15px, 1.17vw, 22px);
  font-weight: 330;
  color: var(--ink-2);
}
@media (max-width: 820px) {
  .campus-title,
  .faq-grid {
    display: block;
  }
  .campus-title .display {
    font-size: clamp(29px, 6.9vw, 48px);
  }
  .campus-title p {
    margin-top: 16px;
    font-size: 15px;
    max-width: none;
  }
  .art {
    margin-inline: -1.1vw;
    padding: 7px;
  }
  .dot {
    width: 37px;
    font-size: 13px;
  }
  .tip {
    display: none;
  }
  .map-art img {
    height: auto;
    aspect-ratio: 2;
  }
  @supports not selector(::-webkit-scrollbar) {
    .locations-track {
      scrollbar-width: none;
    }
  }
  .locations-track::-webkit-scrollbar {
    display: none;
  }
  .locations-track {
    overflow-x: auto;
    overscroll-behavior-inline: contain;
    scroll-snap-type: x mandatory;
    gap: 11px;
    margin: 17px calc(-1 * var(--paper-margin)) 11px;
    padding: 0 var(--paper-margin);
    scroll-padding-inline: var(--paper-margin);
  }
  .location {
    flex: 0 0 min(79vw, 303px);
    min-height: 191px;
    scroll-snap-align: start;
  }
  .location:focus-visible {
    outline-offset: -3px;
  }
  .map-caption {
    gap: 8px;
  }
  .map-caption .fine {
    font-size: 12px;
  }
  .track-arrows {
    display: flex;
    gap: 6px;
  }
  .track-arrows button {
    border: 1px solid color-mix(in srgb, var(--white) 40%, transparent);
    width: 35px;
    height: 35px;
    border-radius: 50%;
    display: grid;
    place-items: center;
  }
  .runner {
    font-size: 13px;
  }
  .faq-grid .line-link {
    margin-top: 8px;
  }
  .qa-list {
    margin-top: 26px;
  }
  .qa-list button {
    gap: 10px;
    font-size: 15px;
    padding: 20px 0;
  }
  .answer p {
    font-size: 14px;
    padding-left: 25px;
  }
}
</style>
