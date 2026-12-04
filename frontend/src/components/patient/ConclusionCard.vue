<template>
  <section class="p-card">
    <!-- 档案硬警报：先说冲突，再给结论。无 alerts 不渲染空条（工单 10） -->
    <div v-if="card.alerts && card.alerts.length" class="p-card__alerts">
      <p
        v-for="(a, i) in card.alerts.slice(0, 3)"
        :key="i"
        class="p-card__alert"
        :class="`p-card__alert--${a.level || 'hard'}`"
      >
        {{ a.text }}
      </p>
    </div>

    <div class="p-card__head">
      <div>
        <div class="p-eyebrow">给您的导诊结论</div>
        <div class="p-card__dept">{{ card.dept }}</div>
      </div>
      <div class="p-card__conf" :class="{ 'p-card__conf--low': isLow(card) }">
        {{ confText(card.confidence) }}
      </div>
    </div>

    <!-- 置信度条列表 Top3 -->
    <div class="p-bars">
      <div
        v-for="(c, k) in rankedTop3(card)"
        :key="c.deptId || c.name"
        class="p-bar"
        :class="{ 'p-bar--top': k === 0 }"
      >
        <span class="p-bar__rank">{{ k + 1 }}</span>
        <span class="p-bar__name">{{ c.name }}</span>
        <span class="p-bar__track"><span class="p-bar__fill" :style="{ width: (c.pct ?? 0) + '%' }" /></span>
        <span class="p-bar__pct">{{ c.pct == null ? '—' : c.pct + '%' }}</span>
      </div>
    </div>

    <p class="p-card__note">{{ card.note }}</p>

    <!-- 脚注区：判断依据（无引用片段时不渲染空标题） -->
    <div v-if="card.cites && card.cites.length" class="p-card__foot">
      <span class="p-eyebrow">判断依据</span>
      <p v-for="c in card.cites" :key="c.no" class="p-cite">
        <span class="p-cite__no">注{{ c.no }}</span>
        <span class="p-cite__title">{{ c.title }}</span>
        <span class="p-cite__body">{{ c.content }}</span>
      </p>
    </div>

    <!-- 健康档案：患者自述，不是医学证据。单独一行、标成「健康档案」，与「判断依据」分开 -->
    <p v-if="card.profileText" class="p-card__profile">
      已参考您的健康档案：{{ card.profileText }}
    </p>

    <p v-if="isLow(card)" class="p-card__lowhint">
      信息有限，结果仅供参考，建议进一步咨询医生。
    </p>

    <!-- 一键复制结论单（科室＋置信度＋依据），学 DS 的块级复制 -->
    <CopyButton
      class="p-card__copy"
      :copied="copied"
      aria-label="复制这条导诊结论"
      text="复制结论"
      @copy="copy"
    />

    <!-- 已挂号信息（实时与回放统一展示）：代挂且未改科可点「修改科室」，自挂或已改科一律只读锁定 -->
    <div v-if="card.booked" class="p-card__visit">
      <div class="p-card__visitmain">
        <span class="p-card__visittxt">
          就诊　{{ card.actualDept }}<template v-if="card.actualDeptLocation"> · {{ card.actualDeptLocation }}</template>
        </span>
        <span
          class="p-card__source"
          :class="card.modifiable ? 'p-card__source--agent' : 'p-card__source--locked'"
        >
          {{ bookedBadgeText }}
        </span>
      </div>
      <button
        v-if="card.modifiable"
        type="button"
        class="p-card__modify"
        @click="emit('modify')"
      >
        修改科室
      </button>
    </div>

    <!-- 签名部件：三步陪伴带。**只在实时对话且尚未挂号时出现**——回放或已挂号时，
         "接下来我陪您走这三步"已成为过去式 -->
    <div v-if="!replay && !card.booked" class="p-band">
      <div class="p-band__hd">接下来我陪您走这三步</div>
      <div class="p-band__row">
        <span class="p-band__n p-band__n--now">
          <span class="p-band__dot"></span><span class="p-band__t">① 拿到结论</span>
        </span>
        <span class="p-band__link"></span>
        <span class="p-band__n">
          <span class="p-band__dot"></span><span class="p-band__t">② 去挂号</span>
        </span>
        <span class="p-band__link"></span>
        <span class="p-band__n">
          <span class="p-band__dot"></span><span class="p-band__t">③ 确认完成</span>
        </span>
      </div>
    </div>

    <button
      v-if="!replay && !card.booked"
      class="p-btn p-card__go"
      :disabled="!canRegister"
      @click="emit('register')"
    >
      我陪您 · 去挂号
    </button>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue'
import { cardText, confText, isLow, rankedTop3 } from '../../utils/conclusion'
import { copyToClipboard } from '../../utils/clipboard'
import CopyButton from './CopyButton.vue'

/**
 * 分诊结论卡（链路 A 的结论单，签名部件）。
 *
 * 卡体本身的样式（科室名、置信度块、Top3 并列条、判断依据、健康档案行）是**共享件**
 * `.p-card*`，见 `patient.css` §3.2；本组件只补三处页面私有的东西：
 * 复制按钮常显、就诊信息行、去挂号按钮的间距。
 *
 * 顶部三条并列候选的置信度条 = 侧栏标识里那三条横线，**与产品最强的记忆点同源**。
 *
 * 三处「只读」的口径由父页面用 props 决定，本组件不自己判断：
 * - `replay` 回放态：不出陪伴带、不出挂号按钮（翻旧账不该往前推流程）
 * - `canRegister` 只有**最新一张**卡能继续挂号（一个聊天页可先后承载多个会话与多张卡）
 */
const props = defineProps({
  /** 对话条目本身：{ recordId, card } —— 挂号跳转要 recordId 与 card 一起带走 */
  entry: { type: Object, required: true },
  /** 正在看历史（只读回放） */
  replay: { type: Boolean, default: false },
  /** 是否是最新一张卡（决定去挂号按钮可用） */
  canRegister: { type: Boolean, default: false }
})
const emit = defineEmits(['register', 'modify'])

const card = computed(() => props.entry.card)

const bookedBadgeText = computed(() => {
  if (card.value.modifiable) return '已代挂 · 可改 1 次'
  if (card.value.registerSource === 'agent_modified') return '代挂·已改 · 已锁定'
  return '已挂号 · 已锁定'
})

/** 复制态自己管：这张卡的复制与对话流里那些气泡的复制互不相干，1.5s 后复位 */
const copied = ref(false)
let timer = null
async function copy() {
  await copyToClipboard(cardText(card.value))
  copied.value = true
  clearTimeout(timer)
  timer = setTimeout(() => { copied.value = false }, 1500)
}

onBeforeUnmount(() => clearTimeout(timer))
</script>

<style scoped>
/* 结论卡的复制**常显**：卡是"交代"，hover 才出现会让人找不到 */
.p-card__copy { margin-top: 12px; opacity: 1; }
/* 已挂号就诊信息行（实时与回放统一：1px 实线与上方内容分开——它是"这次真的挂了号"的事实） */
.p-card__visit {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
  font-family: var(--sans);
  font-size: 12.5px;
  color: var(--ink-2);
}
.p-card__visitmain {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.p-card__visittxt {
  letter-spacing: .04em;
}
.p-card__source {
  padding: 4px 8px;
  border-radius: var(--r-full);
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1.3;
}
.p-card__source--agent {
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}
.p-card__source--locked {
  background: var(--rail);
  color: var(--ink-2);
}
.p-card__modify {
  flex: none;
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 8px 16px;
  border: 1px solid var(--leaf);
  border-radius: var(--r-sm);
  background: var(--surface);
  color: var(--leaf-deep);
  font-family: var(--sans);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background .18s ease, border-color .18s ease;
}
.p-card__modify:hover {
  background: var(--leaf-soft);
  border-color: var(--leaf-deep);
}
.p-card__modify:focus-visible {
  outline: none;
  box-shadow: 0 0 0 4px var(--leaf-glow);
}
/* 卡里最后那个主操作（陪伴带之后），与陪伴带保持一个档位的间距 */
.p-card__go { margin-top: 16px; }
</style>