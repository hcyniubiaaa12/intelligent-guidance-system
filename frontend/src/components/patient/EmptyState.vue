<template>
  <div class="p-hello">
    <div class="p-hello__hd">
      <img class="p-hello__art" :src="guideArt" alt="导诊员" width="150" height="200">
      <div class="p-hello__greet">
        <h2 class="p-hello__t">您好，我是您的导诊助手</h2>
        <p class="p-hello__lead">先在人体图上点一下哪里不舒服。</p>
      </div>
    </div>

    <!-- 等待态：一屏一件事——只有「选不适部位」这一个主操作。
         快捷词、示例句、三格说明、"说不清"文字链都不再出现在首屏（"说不清"的出口保留在浮层底部）。 -->
    <button v-if="stage === 'awaiting'" type="button" class="p-hello__pick" @click="emit('pickPart')">
      <span class="p-hello__pickic" aria-hidden="true">
        <svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor"><ellipse cx="12" cy="4.6" rx="2.6" ry="2.9"/><path d="M8.2 8.6c1.1-.6 2.4-.9 3.8-.9s2.7.3 3.8.9c1 .5 1.5 1.5 1.5 2.6v4.2c0 .6-.5 1-1 1h-.6l-.5 5.6c-.1.6-.6 1-1.2 1h-4c-.6 0-1.1-.4-1.2-1l-.5-5.6h-.6c-.5 0-1-.4-1-1v-4.2c0-1.1.5-2.1 1.5-2.6z"/></svg>
      </span>
      <span class="p-hello__pickt">
        <b>选不适部位</b>
        <small>点人体图 · 大约 10 秒</small>
      </span>
      <span class="p-hello__pickar" aria-hidden="true">→</span>
    </button>

    <!-- 锁定回执：选没选都算完成「声明」这一步，这里给的是确认反馈，不是新入口。 -->
    <div v-else class="p-hello__locked">
      <div class="p-hello__lockedrow">
        <HumanBodyFigure
          v-if="locations.length"
          class="p-hello__minibody"
          :face="lockedFace"
          :selected="id => lockedRegions.includes(id)"
          :enabled="() => true"
          :side-of="lockedSideOf"
          :show-sides="false"
        />
        <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" aria-hidden="true"><path d="M4 12.5l5 5L20 6.5"/></svg>
        <span>
          <template v-if="partLabel"><b>位置已锁定：{{ partLabel }}</b> —— 接着说一句就行，剩下来的我来问。</template>
          <template v-else><b>没选位置，直接描述也行</b> —— 我会边听边判断该往哪个科靠。</template>
        </span>
      </div>
      <button type="button" class="p-hello__relink" @click="emit('rechoose')">位置选错了？重新选</button>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import guideArt from '../../assets/patient/guide-assistant.png'
import { regionsOfLocations, sidesOfLocations } from '../../utils/bodyMap'
import HumanBodyFigure from './HumanBodyFigure.vue'

/**
 * 首屏（空状态）：一张有锚点的欢迎卡——插画 + 问候 + 唯一主操作。
 *
 * **一屏一件事**：等待态只给「选不适部位」一个实心主操作，不再摆三格说明、示例句、
 * 快捷主诉与"说不清"文字链来分散注意（这些入口此前让患者先在一堆并列项里自己找主按钮）。
 * 锁定后换成一行确认回执 + 「重新选」，把"你刚才选了什么"交代清楚。
 *
 * "说不清在哪儿"的出口**没有删**——它保留在选部位浮层底部（选不到部位的患者仍需那条路）。
 */
const props = defineProps({
  /** awaiting = 还没声明（等待态）；locked = 已声明（选了或点了"说不清"都算） */
  stage: {
    type: String,
    default: 'awaiting',
    validator: (v) => ['awaiting', 'locked'].includes(v)
  },
  /** 已声明的部位串（如「左腹部」）；空串 = 走了"说不清"出口 */
  partLabel: { type: String, default: '' },
  locations: { type: Array, default: () => [] }
})
const emit = defineEmits(['pickPart', 'rechoose'])
const lockedRegions = computed(() => regionsOfLocations(props.locations))
const lockedFace = computed(() => lockedRegions.value.length && lockedRegions.value.every(id => ['back', 'waist'].includes(id)) ? 'back' : 'front')
// 回执按**当时那份声明**把图点亮；缩略图小，关掉左右方位字（与浮层同一口径）。
const lockedSides = computed(() => sidesOfLocations(props.locations))
const lockedSideOf = (id) => lockedSides.value[id] || ''
</script>

<style scoped>
/* ---------- 首屏：欢迎卡（插画 + 问候 + 单一主操作 / 锁定回执）。见 spec `patient-flow-guidance`。 ---------- */
.p-hello { display: flex; flex-direction: column; width: 100%; max-width: 560px; margin: 0 auto; }

.p-hello__hd { display: flex; align-items: center; gap: 18px; }
.p-hello__art { flex: none; width: 150px; height: 200px; object-fit: contain; display: block; }
.p-hello__greet { min-width: 0; }
.p-hello__t { font-size: 26px; font-weight: 600; letter-spacing: .01em; line-height: 1.4; }
.p-hello__lead { margin-top: 6px; font-size: 14px; line-height: 1.8; color: var(--ink-2); }

/* 唯一主操作（等待态）：这一屏唯一的实心主色块——它是必填的第一步 */
.p-hello__pick {
  display: flex;
  align-items: center;
  gap: 14px;
  width: 100%;
  margin-top: 24px;
  padding: 16px 20px;
  border: 0;
  border-radius: var(--r-md);
  background: var(--leaf);
  color: var(--on-accent);
  font-family: var(--sans);
  text-align: left;
  cursor: pointer;
  box-shadow: var(--sh-primary);
  transition: filter .18s ease, transform .18s ease, box-shadow .18s ease;
}
.p-hello__pick:hover { filter: brightness(.95); transform: translateY(-1px); }
.p-hello__pick:hover .p-hello__pickar { transform: translateX(3px); }
.p-hello__pick:focus-visible { outline: 2px solid var(--leaf-deep); outline-offset: 2px; }
.p-hello__pickic {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 38px;
  height: 38px;
  border-radius: var(--r-sm);
  background: var(--accent-wash);
}
.p-hello__pickt { flex: 1; min-width: 0; }
.p-hello__pickt b { display: block; font-size: 16px; font-weight: 600; }
.p-hello__pickt small { display: block; margin-top: 3px; font-size: 12px; color: var(--on-accent-muted); }
.p-hello__pickar { flex: none; font-size: 20px; opacity: .9; transition: transform .18s ease; }

/* 锁定回执：完成信号 + 重选入口 */
.p-hello__locked { margin-top: 24px; }
.p-hello__lockedrow {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 15px;
  border-radius: var(--r-sm);
  background: var(--leaf-soft);
  color: var(--leaf-deep);
  font-size: 13px;
  line-height: 1.7;
}
.p-hello__lockedrow svg { flex: none; }
.p-hello__lockedrow .p-hello__minibody { width: 24px; height: 56px; margin-top: 0; }
.p-hello__lockedrow b { font-weight: 600; }
.p-hello__relink {
  min-height: 44px; /* 触控目标 ≥ 44px */
  margin-top: 6px;
  padding: 0 2px;
  background: none;
  border: 0;
  border-bottom: 1px dashed var(--line-2);
  font-family: var(--sans);
  font-size: 12px;
  color: var(--ink-3);
  cursor: pointer;
  transition: color .18s ease, border-color .18s ease;
}
.p-hello__relink:hover { color: var(--leaf-deep); border-color: var(--leaf); }

@media (max-width: 480px) {
  /* 窄屏竖排：插画在上、问候在下，主操作保持全宽，避免插画把标题挤到很窄 */
  .p-hello__hd { flex-direction: column; align-items: flex-start; gap: 10px; }
  .p-hello__art { width: 120px; height: 160px; }
  .p-hello__t { font-size: 23px; }
}
</style>
