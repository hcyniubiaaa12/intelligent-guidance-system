/**
 * 接受「待确认」档案候选后，把事实并回（或移除出）「我填写的」表单缓存的纯函数。
 *
 * - add（默认）：
 *   - 过敏：去重追加进 allergyTags；
 *   - 用药：若已有同名条目，则清除 endedOn（停药复服恢复为「至今」），并在 startedOn 为空时回填 occurredOn；
 *     不存在同名条目时追加新条目；
 *   - 手术：若已有同名条目且 occurredOn 为空时回填 occurredOn；不存在时追加新条目。
 * - remove：
 *   - 过敏：从 allergyTags 及 allergyOther 分词中精确移除；
 *   - 用药：从 medicationEntries 及 medicationOther 分词中精确移除；
 *   - 手术：从 surgeryEntries 及 surgeryOther 分词中精确移除。
 */
function removeFromOtherText(raw, target) {
  if (!raw || typeof raw !== 'string') return raw
  return raw
    .split(/[、,，;；]/)
    .map((part) => part.trim())
    .filter((part) => part && part !== target)
    .join('、')
}

export function mergeAcceptedCandidate(form, fact) {
  if (!form || !fact) return
  const value = String(fact.value || '').trim()
  if (!value) return

  if (fact.op === 'remove') {
    if (fact.field === 'allergy') {
      if (Array.isArray(form.allergyTags)) {
        form.allergyTags = form.allergyTags.filter((tag) => String(tag || '').trim() !== value)
      }
      if (typeof form.allergyOther === 'string') {
        form.allergyOther = removeFromOtherText(form.allergyOther, value)
      }
      return
    }
    if (fact.field === 'medication') {
      if (Array.isArray(form.medicationEntries)) {
        form.medicationEntries = form.medicationEntries.filter(
          (entry) => String(entry?.value || '').trim() !== value
        )
      }
      if (typeof form.medicationOther === 'string') {
        form.medicationOther = removeFromOtherText(form.medicationOther, value)
      }
      return
    }
    if (fact.field === 'surgery') {
      if (Array.isArray(form.surgeryEntries)) {
        form.surgeryEntries = form.surgeryEntries.filter(
          (entry) => String(entry?.value || '').trim() !== value
        )
      }
      if (typeof form.surgeryOther === 'string') {
        form.surgeryOther = removeFromOtherText(form.surgeryOther, value)
      }
    }
    return
  }

  const month = String(fact.occurredOn || '').trim()

  if (fact.field === 'allergy') {
    if (!Array.isArray(form.allergyTags)) form.allergyTags = []
    if (!form.allergyTags.includes(value)) {
      form.allergyTags.push(value)
    }
    return
  }

  if (fact.field === 'medication') {
    if (!Array.isArray(form.medicationEntries)) form.medicationEntries = []
    const existing = form.medicationEntries.find((e) => String(e?.value || '').trim() === value)
    if (existing) {
      if (existing.endedOn) {
        existing.endedOn = ''
      }
      if (!existing.startedOn && month) {
        existing.startedOn = month
      }
    } else {
      form.medicationEntries.push({ value, startedOn: month, endedOn: '' })
    }
    return
  }

  if (fact.field === 'surgery') {
    if (!Array.isArray(form.surgeryEntries)) form.surgeryEntries = []
    const existing = form.surgeryEntries.find((e) => String(e?.value || '').trim() === value)
    if (existing) {
      if (!existing.occurredOn && month) {
        existing.occurredOn = month
      }
    } else {
      form.surgeryEntries.push({ value, occurredOn: month })
    }
  }
}
