<script setup>
import { ref } from 'vue'
import { Icon } from './Icon'
import { useVisit } from './portal'
import { progress, useScrollMotion, vReveal } from './scrollMotion'
import painting from '../../../assets/patient/visit/waterCare.webp'

const { go, openTour } = useVisit()
const root = ref(null),
  art = ref(null)
const buildings = [
  ['02', '门诊楼', 'outpatient'],
  ['03', '急诊楼', 'emergency']
]

useScrollMotion(root, (el, bounds, height, still) => {
  const top = art.value.getBoundingClientRect().top
  const portrait = bounds.width <= 820
  const color = still
    ? 1
    : progress(portrait ? (0.82 * height - top) / (0.97 * height) : (1.04 * height - top) / (0.65 * height))
  const title = still ? 1 : progress((0.94 * height - bounds.top) / (0.49 * height))
  el.style.setProperty('--wipe', (color * 100).toFixed(2) + '%')
  el.style.setProperty('--reveal', title.toFixed(3))
})
</script>
<template>
  <section id="visit-clinic" ref="root" class="home-clinic" aria-labelledby="clinic-heading" tabindex="-1">
    <div class="wrap">
      <p class="kicker">走进医院</p>
      <h2 id="clinic-heading">先熟悉<strong>就诊路线</strong></h2>
      <p class="intro">从大门到诊室，提前看一遍怎么走。<br />院区和路线为示意，请以现场指引为准。</p>
      <div class="painting" ref="art">
        <img class="mono" width="1774" height="887" :src="painting" alt="" loading="lazy" draggable="false" />
        <img
          class="color"
          width="1774"
          height="887"
          :src="painting"
          alt="医院广场水彩示意图，左侧为门诊楼，右侧为急诊楼"
          loading="lazy"
          draggable="false"
        />
      </div>
      <div v-reveal class="places" role="group" aria-label="院区入口">
        <button @click="openTour">
          <small>01</small><span>从大门进入 3D 医院 <Icon name="ArrowUpRight" size="17" /></span>
        </button>
        <RouterLink
          v-for="[n, label, id] in buildings"
          :key="id"
          :to="{ path: '/departments', query: { building: id } }"
        >
          <small>{{ n }}</small
          ><span>{{ label }}科室 <Icon name="ArrowUpRight" size="17" /></span>
        </RouterLink>
      </div>
      <a class="line-link" href="/clinic" @click.prevent="go('hospitalDetails')"
        >院内空间与常见问题 <Icon name="MoveRight" size="18"
      /></a>
    </div>
  </section>
</template>
<style scoped>
.home-clinic {
  --wipe: 100%;
  --reveal: 1;
  --sweep: 0.24s cubic-bezier(0.2, 0.7, 0.3, 1);
  color: var(--navy);
  background: var(--ivory);
  padding: clamp(73px, 8.6vw, 112px) 0 38px;
}
.kicker {
  color: var(--ink-2);
  font-weight: 440;
}
h2 {
  font-size: clamp(38px, 3.7vw, 50px);
  font-weight: 260;
  line-height: 1.25;
  margin: 23px 0;
  letter-spacing: calc(0.3em - 0.17em * var(--reveal));
  opacity: var(--reveal);
  filter: blur(calc(5px - 5px * var(--reveal)));
  transition:
    letter-spacing var(--sweep),
    opacity var(--sweep),
    filter var(--sweep);
}
h2 strong {
  font-weight: 580;
}
.intro {
  color: var(--ink-2);
  font-size: clamp(16px, 1.4vw, 18px);
  line-height: 1.8;
  letter-spacing: 0.04em;
  font-weight: 330;
}
.painting {
  margin-top: clamp(35px, 3.2vw, 50px);
  display: grid;
  isolation: isolate;
  mix-blend-mode: multiply;
  mask-image:
    radial-gradient(ellipse 65% 65% at 50% 52%, var(--mask-black) 60%, transparent 100%),
    linear-gradient(transparent, var(--mask-black) 13%, var(--mask-black) 87%, transparent),
    linear-gradient(90deg, transparent, var(--mask-black) 8%, var(--mask-black) 92%, transparent);
  mask-composite: intersect;
}
.painting img {
  grid-area: 1/1;
  display: block;
  width: 100%;
  height: auto;
  transition: clip-path var(--sweep);
  user-select: none;
}
.mono {
  filter: grayscale(1) contrast(1.1) brightness(1.08);
  clip-path: inset(0 0 0 var(--wipe));
}
.color {
  clip-path: inset(0 calc(100% - var(--wipe)) 0 0);
}
.places {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: clamp(25px, 4vw, 57px);
  margin: 34px 0 39px;
}
.places > * {
  display: grid;
  gap: 9px;
  position: relative;
  text-align: left;
  padding: 13px 0;
  border-top: 1px solid color-mix(in srgb, var(--navy) 18%, transparent);
  color: var(--navy);
}
.places > :before {
  content: '';
  position: absolute;
  top: -1px;
  left: 0;
  width: 100%;
  height: 1px;
  background: var(--wire);
  transform: scaleX(0);
  transform-origin: left;
  transition: transform 0.57s var(--ease);
}
.places > :is(:hover, :focus-visible):before {
  transform: scaleX(1);
}
.places small {
  font-size: 22px;
  font-weight: 260;
  letter-spacing: 0.04em;
  color: var(--wire);
}
.places span {
  font-weight: 480;
  letter-spacing: 0.12em;
  font-size: 16px;
  display: flex;
  gap: 10px;
  align-items: center;
}
.places svg {
  transition: transform 0.35s var(--ease);
}
.places > :hover svg {
  transform: translate(3px, -3px);
}
@media (max-width: 820px) {
  .home-clinic {
    padding: 52px 0 31px;
  }
  h2 {
    font-size: clamp(24px, 6.3vw, 35px);
    margin: 16px 0;
  }
  .intro {
    font-size: clamp(13px, 3.65vw, 16px);
    letter-spacing: 0.01em;
  }
  .painting {
    margin: 24px calc(-1 * var(--paper-margin)) 0;
    height: clamp(256px, 54svh, 118vw);
    grid-template-rows: minmax(0, 1fr);
    grid-template-columns: minmax(0, 1fr);
    mask-image: linear-gradient(transparent, var(--mask-black) 10%, var(--mask-black) 85%, transparent);
  }
  .painting img {
    height: 100%;
    object-fit: cover;
    object-position: 54% 50%;
  }
  .places {
    display: flex;
    flex-direction: column;
    gap: 0;
    margin: 20px 0;
  }
  .places > * {
    display: flex;
    gap: 20px;
    align-items: center;
  }
  .places small {
    font-size: 17px;
  }
  .places span {
    flex: 1;
    justify-content: space-between;
    font-size: 14px;
  }
}
</style>
