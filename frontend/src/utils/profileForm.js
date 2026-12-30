// 旧版三个补充框的分隔符与后端候选追加逻辑一致。
function splitOther(raw) {
  return String(raw || '')
    .split(/[、,，;；]/)
    .map((part) => part.trim())
    .filter(Boolean)
}

// 同名用药可以分多段，同名手术可以在不同月份发生。结构化记录按名称和全部日期去重。
// 旧补充文本没有日期，只有名称尚未出现时才补一条无日期记录。
function datedEntries(entries, other, dateFields) {
  const result = []
  const seen = new Set()
  const names = new Set()
  for (const entry of entries || []) {
    const value = (entry?.value || '').trim()
    const dates = dateFields.map(field => (entry?.[field] || '').trim())
    const key = JSON.stringify([value, ...dates])
    if (!value || seen.has(key)) continue
    seen.add(key)
    names.add(value)
    result.push({ value, ...Object.fromEntries(dateFields.map((field, i) => [field, dates[i]])) })
  }
  for (const value of splitOther(other)) {
    if (names.has(value)) continue
    names.add(value)
    result.push({ value, ...Object.fromEntries(dateFields.map(field => [field, ''])) })
  }
  return result
}

export function readIntoForm(data) {
  const mergeUnique = (list) => [...new Set(list.map((v) => String(v || '').trim()).filter(Boolean))]
  return {
    gender: data.gender || '',
    birthYear: data.birthYear == null ? '' : String(data.birthYear),
    birthMonth: data.birthMonth == null ? '' : String(data.birthMonth),
    birthDay: data.birthDay == null ? '' : String(data.birthDay),
    allergyTags: mergeUnique([...(data.allergyTags || []), ...splitOther(data.allergyOther)]),
    medicationEntries: datedEntries(data.medicationEntries, data.medicationOther, ['startedOn', 'endedOn']),
    surgeryEntries: datedEntries(data.surgeryEntries, data.surgeryOther, ['occurredOn'])
  }
}
