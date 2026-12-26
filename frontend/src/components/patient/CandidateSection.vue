<template>
  <div class="p-hp__panel" role="region" aria-label="待确认">
    <header class="p-hp__phd">
      <div class="p-hp__phdtext">
        <span class="p-hp__eb">待 确 认</span>
        <h2 class="p-hp__h">还没写进档案的健康信息</h2>
        <p class="p-hp__lead">
          系统从对话里听到了这些。确认之前，它们不会参与回答。
        </p>
      </div>
    </header>

    <div class="p-hp__scroll">
      <p v-if="state === 'loading'" class="p-hp__state">正在读取待确认的内容…</p>

      <div v-else-if="state === 'failed'" class="p-hp__failed">
        <p class="p-hp__state">待确认内容加载失败，请重试</p>
        <button type="button" class="p-hp__retry" @click="$emit('retry')">重试</button>
      </div>

      <template v-else>
        <p v-if="actionError" class="p-cand__err" role="alert">{{ actionError }}</p>

        <div v-if="!items.length" class="p-cand__empty">
          <p class="p-cand__emptyt">没有待确认的内容。</p>
          <p class="p-cand__emptys">
            以后系统从对话里听到过敏、用药或手术，会先放在这里等您确认——确认之前不会写进档案。
          </p>
        </div>

        <article
          v-for="item in items"
          :key="item.id"
          class="p-cand__card"
          :class="{ 'is-conflict': isConflict(item) }"
        >
          <div class="p-cand__meta">
            <span class="p-cand__field">{{ item.fieldLabel || fieldLabel(item.field) }}</span>
            <!-- 比较标签：矛盾用危险色、补充详情用浅青主色、新增用中性浅灰（严禁占用杏色） -->
            <span class="p-cand__flag" :class="`is-${relationOf(item)}`">
              {{ item.relationLabel || relationLabel(item) }}
            </span>
            <span v-if="item.occurredOn" class="p-cand__month">{{ item.occurredOn }}</span>
          </div>

          <!-- 编辑态：先改再收（remove 卡片禁改）。值可改，月份与原话是抽取事实，不改 -->
          <div v-if="!isRemove(item) && editingId === item.id" class="p-cand__edit">
            <label class="p-cand__sr" :for="`cand-edit-${item.id}`">修改候选内容</label>
            <input
              :id="`cand-edit-${item.id}`"
              ref="editInput"
              v-model="editingValue"
              class="p-cand__input"
              type="text"
              maxlength="60"
              :disabled="busy"
              @keydown.enter.prevent="accept(item, editingValue)"
              @keydown.esc="cancelEdit"
            />
            <div class="p-cand__editfoot">
              <span class="p-cand__counter">{{ trimmedEdit.length }} / 60</span>
              <div class="p-cand__acts">
                <button
                  type="button"
                  class="p-cand__act p-cand__act--primary"
                  :disabled="!canAcceptEdit"
                  @click="accept(item, editingValue)"
                >{{ busy ? '保存中…' : '按这个接受' }}</button>
                <button type="button" class="p-cand__act" :disabled="busy" @click="cancelEdit">取消</button>
              </div>
            </div>
          </div>

          <template v-else>
            <p class="p-cand__value">{{ isRemove(item) ? `建议移除 · ${item.value}` : item.value }}</p>
            <p v-if="isConflict(item)" class="p-cand__conflictline">
              {{ item.compareNote
                ? `对比当时档案：${item.compareNote}`
                : (isRemove(item)
                  ? '对话中否认或停用了档案里已有的这一项，确认后将从档案移除。'
                  : '档案里写着相反的表述，核对一下再决定。') }}
            </p>
            <p v-else-if="item.compareNote" class="p-cand__note">
              对比当时档案：{{ item.compareNote }}
            </p>
            <p v-if="item.sourceQuote" class="p-cand__quote">「{{ item.sourceQuote }}」</p>

            <div class="p-cand__acts">
              <button
                type="button"
                class="p-cand__act p-cand__act--primary"
                :disabled="busy"
                @click="accept(item)"
              >{{ busy ? '处理中…' : (isRemove(item) ? '确认移除' : '接受') }}</button>
              <button
                v-if="!isRemove(item)"
                type="button"
                class="p-cand__act"
                :disabled="busy"
                @click="startEdit(item)"
              >改一下</button>
              <button
                type="button"
                class="p-cand__act p-cand__act--danger"
                :disabled="busy"
                @click="reject(item)"
              >{{ isRemove(item) ? '保留档案' : '拒绝' }}</button>
            </div>
          </template>
        </article>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'
import { acceptCandidate, rejectCandidate } from '../../api/memory'

/**
 * 「待确认」：档案候选的确认流（工单 09）。
 *
 * <p>**受控展示组件**：候选与记忆来自同一份 `GET /memory` 读回体，由
 * `HealthProfileOverlay` 统一读取后经 `data` 下发；三页的左栏徽标才不会各算一份。
 * 写操作仍在这里发起，成功后 `emit('refresh')` 让父组件重拉。
 *
 * <p>候选是模型从对话里听出来的**二手健康事实**（过敏 / 用药 / 手术）。患者确认之前它不参与
 * 任何回答——接受后才写进「您填写的」那些档案列。三条交互口径：
 * - 接受可以直接按原值，也可以「改一下」再收（听错字时能纠正）；
 * - 拒绝后同一值不再提议（后端落候选时按 rejected 过滤）；
 * - 冲突行（档案同类别自由文本写着相反的表述）置顶并标「待确认 · 冲突」，提醒先核对。
 *
 * <p>接受成功后**向父组件抛 accepted**：父组件把这条事实并进「您填写的」表单缓存，
 * 否则患者随后点「保存」会拿旧表单把刚确认的值覆盖掉。
 */
const props = defineProps({
  /** `GET /memory` 的读回体；加载失败时为 null */
  data: { type: Object, default: null },
  /** loading / ready / failed */
  state: { type: String, default: 'loading' }
})
const emit = defineEmits(['refresh', 'retry', 'accepted'])

const items = computed(() => props.data?.candidates || [])
// 任一写操作进行中：串行执行，避免两次点击互相覆盖
const busy = ref(false)
const actionError = ref('')

const editingId = ref('')
const editingValue = ref('')
const editInput = ref(null)

const trimmedEdit = computed(() => editingValue.value.trim())
const canAcceptEdit = computed(() => trimmedEdit.value.length > 0 && !busy.value)

function messageOf(e, fallback) {
  return e?.message || fallback
}

function fieldLabel(field) {
  if (field === 'allergy') return '过敏史'
  if (field === 'medication') return '用药'
  if (field === 'surgery') return '手术'
  return '健康信息'
}

function isRemove(item) {
  return item?.op === 'remove'
}

function isConflict(item) {
  return Boolean(isRemove(item) || item?.conflict || item?.relation === 'conflict')
}

function relationOf(item) {
  if (isConflict(item)) return 'conflict'
  if (item?.relation === 'supplement') return 'supplement'
  return 'new'
}

function relationLabel(item) {
  const rel = relationOf(item)
  if (rel === 'conflict') return '与档案矛盾'
  if (rel === 'supplement') return '补充详情'
  return '新增'
}

function startEdit(item) {
  if (busy.value || isRemove(item)) return
  actionError.value = ''
  editingId.value = item.id
  editingValue.value = item.value || ''
  nextTick(() => {
    // ref 在 v-for 里会被收集成数组；两种形态都兼容，焦点落在值输入框上
    const el = Array.isArray(editInput.value) ? editInput.value[0] : editInput.value
    el?.focus?.()
  })
}

function cancelEdit() {
  editingId.value = ''
  editingValue.value = ''
}

/**
 * 接受：edited 省略 = 按原值；给了值 = 先改再收。
 * 成功后才把事实抛给父组件（写档案已在后端完成）。
 */
async function accept(item, edited) {
  if (busy.value) return
  const removing = isRemove(item)
  const value = (removing || edited === undefined) ? null : String(edited || '').trim()
  if (value !== null && !value) return
  busy.value = true
  actionError.value = ''
  try {
    await acceptCandidate(item.id, value)
    editingId.value = ''
    editingValue.value = ''
    emit('accepted', {
      op: removing ? 'remove' : 'add',
      field: item.field,
      value: value === null ? item.value : value,
      occurredOn: item.occurredOn || ''
    })
    emit('refresh')
  } catch (e) {
    actionError.value = messageOf(e, '接受没成功，请重试')
  } finally {
    busy.value = false
  }
}

async function reject(item) {
  if (busy.value) return
  cancelEdit()
  busy.value = true
  actionError.value = ''
  try {
    await rejectCandidate(item.id)
    emit('refresh')
  } catch (e) {
    actionError.value = messageOf(e, '拒绝没成功，请重试')
  } finally {
    busy.value = false
  }
}
</script>

<style scoped>
/* 待确认页：候选卡 + 行内编辑。页头与滚动区走 patient.css §3.11 的共享件。 */
.p-cand__err {
  margin: 0 0 16px;
  padding: 12px 16px;
  border-left: 4px solid var(--alert);
  border-radius: var(--r-sm);
  background: var(--alert-soft);
  font-family: var(--sans);
  font-size: 12px;
  line-height: 1.85;
  color: var(--alert);
}

/* 空态说清"为什么现在是空的"，不说成一句客套话 */
.p-cand__empty { padding: 8px 0; }
.p-cand__emptyt {
  margin: 0;
  font-family: var(--sans);
  font-size: 13.5px;
  font-weight: 600;
  color: var(--ink-2);
}
.p-cand__emptys {
  margin: 6px 0 0;
  font-family: var(--sans);
  font-size: 11.5px;
  line-height: 1.8;
  color: var(--ink-3);
}

/* ---------- 候选卡 ---------- */
/* 候选卡 = 一张区块卡（白底 + 浅描边，与记忆页的区块同语言，不另加阴影） */
.p-cand__card {
  padding: 16px 18px;
  margin-bottom: 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--sh-rest);
  transition: border-color .18s ease, box-shadow .18s ease;
}
.p-cand__card:last-child { margin-bottom: 0; }
.p-cand__card:hover { border-color: var(--line-2); }
/* 冲突卡：左侧危险色竖条 + 浅底，置顶（后端已排好）+ 与「处置提示」同一套警示语言 */
.p-cand__card.is-conflict {
  border-left: 3px solid var(--alert);
  background: var(--alert-soft);
}
.p-cand__meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 4px;
}
.p-cand__field {
  font-family: var(--sans);
  font-size: 10.5px;
  letter-spacing: .08em;
  color: var(--ink-2);
}
/* 比较标签胶囊：矛盾用危险色，补充详情用浅青主色，新增用中性浅灰；绝不占杏色 */
.p-cand__flag {
  padding: 4px 8px;
  border-radius: var(--r-full);
  font-family: var(--sans);
  font-size: 10.5px;
  line-height: 1.3;
}
.p-cand__flag.is-conflict {
  background: var(--surface);
  color: var(--alert);
}
.p-cand__flag.is-supplement {
  background: var(--leaf-soft);
  color: var(--leaf-deep);
}
.p-cand__flag.is-new {
  background: var(--bg);
  color: var(--ink-2);
}
.p-cand__month {
  margin-left: auto;
  font-family: var(--sans);
  font-size: 10.5px;
  color: var(--ink-3);
  font-variant-numeric: tabular-nums;
}
.p-cand__value {
  margin: 0 0 4px;
  font-family: var(--sans);
  font-size: 15px;
  line-height: 1.7;
  font-weight: 600;
  color: var(--ink);
  overflow-wrap: anywhere;
}
.p-cand__conflictline {
  margin: 0 0 4px;
  font-family: var(--sans);
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--alert);
}
.p-cand__note {
  margin: 0 0 4px;
  font-family: var(--sans);
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--ink-2);
}
/* 原话出处：与追问 / 依据 / 记忆同一条「引用」语言（左侧 2px 浅青竖线 + 缩进） */
.p-cand__quote {
  margin: 0 0 4px;
  padding-left: 11px;
  border-left: 2.5px solid var(--leaf-line);
  font-family: var(--sans);
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--ink-2);
}

/* ---------- 编辑 ---------- */
.p-cand__edit {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.p-cand__input {
  width: 100%;
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--surface);
  font-family: var(--sans);
  font-size: 13.5px;
  color: var(--ink);
  box-sizing: border-box;
}
.p-cand__input:focus { outline: none; border-color: var(--leaf); }
.p-cand__editfoot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.p-cand__counter {
  font-family: var(--sans);
  font-size: 10.5px;
  color: var(--ink-3);
}
.p-cand__sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}

/* ---------- 动作 ---------- */
.p-cand__acts {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}
.p-cand__act {
  min-height: 44px; /* 触控目标 ≥ 44px */
  padding: 0 8px;
  border: 0;
  background: transparent;
  font-family: var(--sans);
  font-size: 12px;
  color: var(--leaf-deep);
  cursor: pointer;
  transition: color .18s ease, background .18s ease;
}
.p-cand__act:hover { text-decoration: underline; }
.p-cand__act:disabled {
  color: var(--ink-3);
  cursor: default;
  text-decoration: none;
}
.p-cand__act--primary {
  padding: 0 16px;
  border-radius: var(--r-sm);
  background: var(--leaf-grad);
  color: var(--on-accent);
}
.p-cand__act--primary:hover {
  background: var(--leaf-grad-hover);
  text-decoration: none;
}
.p-cand__act--primary:disabled {
  background: var(--line-2);
  color: var(--ink-3);
}
.p-cand__act--danger { color: var(--alert); }

@media (max-width: 720px) {
  .p-cand__card { padding: 14px; }
  .p-cand__input { font-size: 16px; }
}
</style>
