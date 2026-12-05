/**
 * 档案候选接受合并纯规则自检 —— 接入 `npm run check` 与 pre-commit 硬闸。
 *
 * 验证边界 4：接受同名停药用药时清除 endedOn 恢复「至今」、缺月份时回填，
 * 已有月份不覆盖，以及 HealthProfileOverlay / CandidateSection 接线存在性。
 *
 * 用法：node scripts/check-candidate-merge.mjs
 */
import { readFileSync } from 'node:fs'
import { mergeAcceptedCandidate } from '../src/utils/candidateMerge.js'

let passed = 0
const failures = []

function eq(actual, expected, what) {
  const a = JSON.stringify(actual)
  const e = JSON.stringify(expected)
  if (a === e) { passed++; return }
  failures.push(`${what}\n      期望 ${e}\n      实际 ${a}`)
}

function ok(cond, what) {
  if (cond) { passed++; return }
  failures.push(what)
}

function emptyForm() {
  return { allergyTags: [], medicationEntries: [], surgeryEntries: [] }
}

/* ---------- 1. 过敏：新增与去重 ---------- */
const f1 = emptyForm()
mergeAcceptedCandidate(f1, { field: 'allergy', value: ' 青霉素 ', occurredOn: '' })
mergeAcceptedCandidate(f1, { field: 'allergy', value: '青霉素', occurredOn: '' })
eq(f1.allergyTags, ['青霉素'], '过敏：去重且保留 trim 后文本')

/* ---------- 2. 用药：新增、停药复服清 endedOn、缺月份回填、已有月份不覆盖 ---------- */
const f2 = {
  allergyTags: [],
  medicationEntries: [
    { value: '氯吡格雷', startedOn: '2023-01', endedOn: '2024-06' },
    { value: '二甲双胍', startedOn: '', endedOn: '' },
    { value: '阿司匹林', startedOn: '2022-05', endedOn: '' }
  ],
  surgeryEntries: []
}
mergeAcceptedCandidate(f2, { field: 'medication', value: '氯吡格雷', occurredOn: '2024-09' })
eq(f2.medicationEntries[0], { value: '氯吡格雷', startedOn: '2023-01', endedOn: '' },
  '停药复服：清除 endedOn 恢复至今，保留原 startedOn')

mergeAcceptedCandidate(f2, { field: 'medication', value: '二甲双胍', occurredOn: '2024-03' })
eq(f2.medicationEntries[1], { value: '二甲双胍', startedOn: '2024-03', endedOn: '' },
  '用药缺开始月份：回填 occurredOn')

mergeAcceptedCandidate(f2, { field: 'medication', value: '阿司匹林', occurredOn: '2024-01' })
eq(f2.medicationEntries[2], { value: '阿司匹林', startedOn: '2022-05', endedOn: '' },
  '已有在用开始月份：不覆盖原有 startedOn')

mergeAcceptedCandidate(f2, { field: 'medication', value: '氨氯地平', occurredOn: '2024-08' })
eq(f2.medicationEntries[3], { value: '氨氯地平', startedOn: '2024-08', endedOn: '' },
  '新用药：追加条目')

/* ---------- 3. 手术：缺月份回填、已有月份不覆盖、新增 ---------- */
const f3 = {
  allergyTags: [],
  medicationEntries: [],
  surgeryEntries: [
    { value: '阑尾切除术', occurredOn: '' },
    { value: '胆囊切除术', occurredOn: '2021-05' }
  ]
}
mergeAcceptedCandidate(f3, { field: 'surgery', value: '阑尾切除术', occurredOn: '2020-08' })
eq(f3.surgeryEntries[0], { value: '阑尾切除术', occurredOn: '2020-08' }, '手术缺月份：回填 occurredOn')

mergeAcceptedCandidate(f3, { field: 'surgery', value: '胆囊切除术', occurredOn: '2023-01' })
eq(f3.surgeryEntries[1], { value: '胆囊切除术', occurredOn: '2021-05' }, '手术已有月份：不覆盖')

mergeAcceptedCandidate(f3, { field: 'surgery', value: '胃镜检查', occurredOn: '' })
eq(f3.surgeryEntries[2], { value: '胃镜检查', occurredOn: '' }, '新手术：追加条目')

/* ---------- 4. 空白值空操作 ---------- */
const f4 = emptyForm()
mergeAcceptedCandidate(f4, { field: 'medication', value: '   ', occurredOn: '2024-01' })
eq(f4, emptyForm(), '空白候选值：不写任何字段')

/* ---------- 5. op = remove：同步清理过敏标签、自由文本、用药与手术条目 ---------- */
const f5 = {
  allergyTags: ['海鲜', '青霉素'],
  allergyOther: '芒果、花生',
  medicationEntries: [
    { value: '二甲双胍', startedOn: '2024-01', endedOn: '' },
    { value: '阿司匹林', startedOn: '2023-05', endedOn: '' }
  ],
  medicationOther: '降压药',
  surgeryEntries: [
    { value: '心脏手术', occurredOn: '2020-04' },
    { value: '阑尾切除术', occurredOn: '2018-01' }
  ],
  surgeryOther: '胆囊切除术、胃镜检查'
}
mergeAcceptedCandidate(f5, { op: 'remove', field: 'allergy', value: '海鲜' })
eq(f5.allergyTags, ['青霉素'], 'remove 过敏标签：精确移除海鲜')
mergeAcceptedCandidate(f5, { op: 'remove', field: 'allergy', value: '芒果' })
eq(f5.allergyOther, '花生', 'remove 过敏自由文本：精确摘除芒果并保留花生')
mergeAcceptedCandidate(f5, { op: 'remove', field: 'medication', value: '二甲双胍' })
eq(f5.medicationEntries, [{ value: '阿司匹林', startedOn: '2023-05', endedOn: '' }],
  'remove 用药条目：精确移除二甲双胍')
mergeAcceptedCandidate(f5, { op: 'remove', field: 'medication', value: '降压药' })
eq(f5.medicationOther, '', 'remove 用药自由文本：单项删空')
mergeAcceptedCandidate(f5, { op: 'remove', field: 'surgery', value: '心脏手术' })
eq(f5.surgeryEntries, [{ value: '阑尾切除术', occurredOn: '2018-01' }],
  'remove 手术条目：精确移除心脏手术')
mergeAcceptedCandidate(f5, { op: 'remove', field: 'surgery', value: '胃镜检查' })
eq(f5.surgeryOther, '胆囊切除术', 'remove 手术自由文本：精确摘除胃镜检查')

/* ---------- 6. 接线校验 ---------- */
const overlay = readFileSync(new URL('../src/components/patient/HealthProfileOverlay.vue', import.meta.url), 'utf8')
ok(/mergeAcceptedCandidate\(form\.value,\s*fact\)/.test(overlay),
  'HealthProfileOverlay.vue 必须调用 mergeAcceptedCandidate(form.value, fact)')

const candVue = readFileSync(new URL('../src/components/patient/CandidateSection.vue', import.meta.url), 'utf8')
ok(/compareNote/.test(candVue) && /is-supplement/.test(candVue) && /is-conflict/.test(candVue),
  'CandidateSection.vue 必须渲染比较标签与 compareNote 对照说明')
ok(/isRemove\(item\)/.test(candVue) && /建议移除/.test(candVue)
  && /确认移除/.test(candVue) && /保留档案/.test(candVue)
  && /!isRemove\(item\)/.test(candVue) && /op:\s*removing\s*\?\s*'remove'\s*:\s*'add'/.test(candVue),
  'CandidateSection.vue 必须支持 op=remove 展示、禁用编辑并下发 op')

if (failures.length) {
  console.error(`\n✗ ${failures.length} 条失败（${passed} 条通过）：\n`)
  for (const f of failures) console.error(`  ✗ ${f}\n`)
  process.exit(1)
}
console.log(`\n✓ 档案候选合并纯规则 ${passed} 条断言全部通过`)
