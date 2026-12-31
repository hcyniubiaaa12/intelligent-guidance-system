<script setup>
import { ref } from 'vue'
import { useVisit } from './portal'
import { Icon } from './Icon'
import { progress, useScrollMotion } from './scrollMotion'

const { go } = useVisit()
const steps = [
  ['选部位', '点选症状或人体图，', '确认不舒服的部位。'],
  ['说情况', '登录后进入导诊对话，', '补充症状和持续时间。'],
  ['看建议', '查看导诊建议，', '了解候选科室。'],
  ['去挂号', '核对科室，', '确认挂号。'],
  ['找诊室', '打开 3D 导览，', '跟着路线去诊室。']
]
const root = ref(null)
const actions = ref(null)
useScrollMotion(root, (el, bounds, height, still) => {
  const range = bounds.height - height
  const at = still || range <= 1 ? 1 : progress(-bounds.top / range)
  const rows = el.querySelectorAll('li')
  for (let i = 0; i < rows.length; i++) {
    rows[i].style.setProperty('--clarity', progress((at - i * 0.163) / 0.133).toFixed(3))
  }
  actions.value.style.setProperty('--clarity', progress((at - 0.85) / 0.15).toFixed(3))
})
function skip() {
  const focus = actions.value.querySelector('button')
  focus.focus({ preventScroll: true })
  root.value.scrollIntoView({ block: 'end', behavior: 'instant' })
}
</script>
<template>
  <section ref="root" class="journey" aria-labelledby="journey-title">
    <div class="wrap journey-display">
      <h2 class="kicker" id="journey-title">您的就诊流程</h2>
      <button class="skip" @click="skip">跳过流程动画</button>
      <ol>
        <li v-for="[tag, lead, end] of steps" :key="tag">
          <small>{{ tag }}</small>
          <p>
            {{ lead }}<strong>{{ end }}</strong>
          </p>
        </li>
      </ol>
      <div class="journey-cta" ref="actions">
        <div>
          <p>挂号仅记录科室选择，不分配实际号源。</p>
          <a href="/clinic#spaces" class="line-link" @click.prevent="go('spaces')"
            >了解院内服务 <Icon name="MoveRight" size="16"
          /></a>
        </div>
        <button class="book-now" @click="go('chat')"><span>预约挂号</span></button>
      </div>
    </div>
  </section>
</template>
<style scoped>
.journey {
  color: var(--navy);
  background: var(--ivory);
  height: 400svh;
}
.journey-display {
  position: sticky;
  top: 0;
  height: 100svh;
  display: grid;
  align-content: space-between;
  padding-block: clamp(34px, 6.5svh, 86px) clamp(30px, 5.52svh, 76px);
}
.kicker {
  color: var(--ink-2);
  font-weight: 460;
}
ol {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: clamp(14px, 2.73svh, 32px);
}
li,
.journey-cta {
  --clarity: 1;
  opacity: calc(0.14 + 0.86 * var(--clarity));
  filter: blur(calc(4px - 4px * var(--clarity)));
  transition:
    filter 0.24s cubic-bezier(0.2, 0.7, 0.3, 1),
    opacity 0.24s cubic-bezier(0.2, 0.7, 0.3, 1);
}
li {
  display: grid;
  grid-template-columns: 16.5% auto;
  align-items: baseline;
}
li small {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 14px;
  letter-spacing: 0.18em;
  font-weight: 430;
  color: var(--wire);
}
li small:before {
  content: '';
  height: 1px;
  width: 28px;
  background: currentColor;
}
li p {
  font-size: clamp(27px, min(3vw, 4svh), 38px);
  font-weight: 230;
  letter-spacing: 0.105em;
  line-height: 1.38;
}
li strong {
  font-weight: 540;
}
.journey-cta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  border-top: 1px solid color-mix(in srgb, var(--navy) 14%, transparent);
  padding-top: 21px;
  font-size: 14px;
  letter-spacing: 0.04em;
  font-weight: 340;
}
.journey-cta:focus-within {
  opacity: 1;
  filter: none;
}
.journey-cta .line-link {
  font-size: 13px;
}
.journey-cta .book-now {
  min-width: clamp(215px, 19vw, 329px);
  min-height: 50px;
  background: var(--navy);
  color: var(--ivory);
}
.journey-cta .book-now:is(:hover, :focus-visible) {
  color: var(--navy);
}
@media (max-width: 820px) {
  .journey-display {
    padding-block: clamp(38px, 6.2svh, 63px) 34px;
  }
  ol {
    gap: clamp(12px, 2.1svh, 21px);
  }
  li {
    grid-template-columns: 1fr;
    gap: 4px;
  }
  li small {
    font-size: 12px;
    gap: 8px;
    letter-spacing: 0.14em;
  }
  li small:before {
    width: 27px;
  }
  li p {
    font-size: clamp(17px, min(5.48vw, 2.48svh), 25px);
    letter-spacing: 0.055em;
    line-height: 1.22;
  }
  li strong {
    display: block;
  }
  .journey-cta {
    align-items: start;
    gap: 12px;
    flex-direction: column;
    font-size: 13px;
    padding-top: 16px;
  }
  .journey-cta .book-now {
    min-height: 44px;
    width: 100%;
  }
}
@media (prefers-reduced-motion: reduce), (max-height: 629px), (max-width: 820px) and (max-height: 715px) {
  .journey {
    height: auto;
  }
  .journey-display {
    position: static;
    height: auto;
    gap: 50px;
    padding-block: 64px;
  }
  li,
  .journey-cta {
    opacity: 1;
    filter: none;
    transition: none;
  }
  .skip {
    display: none;
  }
}
</style>
