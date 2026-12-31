import { buildGuidedSentence, sideLabel } from './bodyMap.js'
import { BUILDINGS, mapDepartments, previewDepartments, readLocation } from './hospitalLocation.js'

// 只映射用户明确选择的部位。咳嗽等没有明确部位的症状只带入原文。
export const parts = [
  { id: 'head', name: '头部', words: ['头'] },
  { id: 'neck', name: '颈肩', words: ['颈', '肩'] },
  { id: 'chest', name: '胸部', words: ['胸'] },
  { id: 'belly', name: '腹部', words: ['腹部'] },
  { id: 'arm', name: '手臂', words: ['上肢'] },
  { id: 'leg', name: '腿部', words: ['腿'] },
  { id: 'foot', name: '脚部', words: ['脚'] },
  { id: 'back', name: '腰背', words: ['腰', '背'] }
]
// “躯干”只是放大的入口，必须再点胸部或腹部才有部位声明。
export const detailParts = [
  // 细分位置保留在患者可编辑的文字中，parts 使用原有人体图能够回显的部位词。
  { id: 'forehead', name: '额头', parent: 'head', words: ['头'], specific: true },
  { id: 'eye', name: '眼部', parent: 'head', words: ['眼'] },
  { id: 'nose', name: '鼻部', parent: 'head', words: ['鼻'] },
  { id: 'ear', name: '耳部', parent: 'head', words: ['耳'] },
  { id: 'mouth', name: '嘴唇', parent: 'head', words: ['头'], specific: true },
  { id: 'throat', name: '咽喉', parent: 'head', words: ['咽', '喉'] },
  { id: 'nape', name: '颈部', parent: 'neck', words: ['颈'] },
  { id: 'shoulder', name: '肩部', parent: 'neck', words: ['肩'] },
  { id: 'hand', name: '手部', parent: 'arm', words: ['手'] },
  { id: 'knee', name: '膝盖', parent: 'leg', words: ['膝'] },
  { id: 'ankle', name: '脚踝', parent: 'foot', words: ['脚'], specific: true },
  { id: 'instep', name: '脚背', parent: 'foot', words: ['脚'], specific: true },
  { id: 'toes', name: '脚趾', parent: 'foot', words: ['脚'], specific: true },
  { id: 'upper', name: '上腹', parent: 'belly', words: ['上腹'] },
  { id: 'lower', name: '下腹', parent: 'belly', words: ['下腹'] },
  { id: 'waist', name: '腰部', parent: 'back', words: ['腰'] },
  { id: 'dorsal', name: '背部', parent: 'back', words: ['背'] }
]
const regionList = [...parts, ...detailParts]
const regionOf = (id) => regionList.find((p) => p.id === id)
export const bodyName = (id) => (id === 'torso' ? '躯干' : regionOf(id)?.name)
export const focusOf = (id) => regionOf(id)?.parent || id
export function detailOf(id) {
  const group = focusOf(id)
  if (group === 'torso') return parts.filter((p) => ['chest', 'belly', 'back'].includes(p.id))
  if (group === 'leg') return [regionOf('knee'), regionOf('foot')]
  return detailParts.filter((p) => p.parent === group)
}

// 首页示例用于查找相关科室，不生成导诊结论或挂号记录。
export const symptoms = {
  头痛: { words: ['头'], names: ['神经内科'] },
  鼻塞: { words: ['鼻'], names: ['耳鼻喉科'] },
  颈肩酸痛: { words: ['颈', '肩'], names: ['骨科'] },
  咳嗽: {
    words: [],
    names: ['呼吸内科', '耳鼻喉科'],
    // 备选部位只用于展示。患者点选后才写入草稿。
    places: [regionOf('throat'), { name: '胸口', words: ['胸口'] }]
  },
  饭后胃胀: { words: ['胃'], names: ['消化内科'] },
  皮肤发痒: { words: ['皮肤'], names: ['皮肤科'] },
  膝盖疼: { words: ['膝'], names: ['骨科', '风湿免疫科'] },
  腰背酸痛: { words: ['腰', '背'], names: ['骨科'] }
}
export const indexNames = Object.keys(symptoms)
export const indexDepts = ['消化内科', '神经内科', '呼吸内科', '风湿免疫科', '骨科', '皮肤科', '耳鼻喉科']

// 从科室反查时，只沿用用户刚刚点过、且与该科室相关的症状。
export function selectSymptom(sample) {
  if (!indexNames.includes(sample)) return null
  return { sample, department: '', source: 'symptom' }
}
export function selectDepartment(department, selection) {
  if (!indexDepts.includes(department)) return null
  const sample = selection?.sample
  const related = indexNames.includes(sample) && symptoms[sample].names.includes(department)
  return { sample: related ? sample : '', department, source: 'department' }
}
export function indexLinks(selection) {
  if (!selection) return []
  const { sample, department, source } = selection
  if (source === 'symptom') return symptoms[sample].names.map((name) => [sample, name])
  if (sample) return [[sample, department]]
  return symptomsForDepartment(department).map((name) => [name, department])
}

export function visitDraft({ area = '', sample = '', department = '' } = {}) {
  const item = Object.hasOwn(symptoms, sample) ? symptoms[sample] : null
  const part = regionOf(area)
  const locations = [...(item?.words || part?.words || [])]
  const specific = !item && part?.specific ? part.name : ''
  const sentence = item ? sample : buildGuidedSentence(specific ? [specific] : locations)
  return { locations, sentence, sample: item ? sample : '', department, ...(specific ? { specific } : {}) }
}

// 选了时长也保留患者原本点选的症状，不把「膝盖疼」改写成重复的「膝不舒服。膝盖疼」。
// 若患者手动改了开头，仍由 replaceDeclaredSentence 保留原文。
export function visitSentence(sample, result) {
  const item = Object.hasOwn(symptoms, sample) ? symptoms[sample] : null
  if (!item || !result?.locations?.length) return result?.sentence || ''
  const same =
    result.locations.length === item.words.length &&
    result.locations.every((loc, i) => loc.replace(/^(左|右|两侧)/, '') === item.words[i])
  if (!same) {
    const words = result.locations.map((loc) => loc.replace(/^(左|右|两侧)/, ''))
    // 改选其他部位后不保留已删除部位的描述。
    if (item.words.some((word) => !words.includes(word))) return result.sentence
    return sample + '，' + result.sentence
  }
  const side = result.locations.length === 1 ? result.locations[0].match(/^(左|右|两侧)/)?.[0] || '' : ''
  // 带时间前缀的症状单列方位，避免把「左」拼到「饭后」前。
  const complaint = side && !sample.startsWith(item.words[0]) ? sample + '（' + sideLabel(side) + '）' : side + sample
  const feelings = (result.feelings || []).filter((word) => !sample.includes(word))
  return [complaint, ...feelings, result.duration].filter(Boolean).join('，') + '。'
}

export const wings = Object.entries(BUILDINGS).map(([key, b]) => [key, b.name])
const reference = previewDepartments()
const aliases = new Map(reference.flatMap((d) => (d.aliases || []).map((name) => [name, d.name])))
const canonical = (name) => aliases.get(name) || name
// 首页的连线和对话里的快捷症状共用同一份关联，兼容目录中的「耳鼻咽喉科」。
export function symptomsForDepartment(department) {
  const target = canonical(department)
  return indexNames.filter((sample) => symptoms[sample].names.some((name) => canonical(name) === target))
}

const normalize = (value) =>
  String(value || '')
    .normalize('NFKC')
    .toUpperCase()
    .replace(/\s/g, '')
    .replaceAll('耳鼻咽喉', '耳鼻喉')
    .replace(/^(?:新院区)?急重症(?:救治|诊疗)中心(?:大楼)?/, '急诊楼')
    .replace(/^(?:新院区)?(门诊|急诊)(?:大楼|楼)/, '$1楼')
    .replace(/第?(\d+)(?:楼|层|F)/g, '$1F')
    .replace(/^(门诊|急诊)(?=\d)/, '$1楼')

// 同名或别名的示意位置不得替换系统登记地址。
export function directoryRows(directory) {
  const registered = mapDepartments(directory || []).map((d) => ({
    ...d,
    aliases: reference.find((p) => canonical(d.name) === p.name)?.aliases || []
  }))
  const liveNames = new Set(registered.map((row) => canonical(row.name)))
  return [...registered, ...reference.filter((row) => !liveNames.has(row.name))].sort(
    (a, b) =>
      Number(!!a.preview) - Number(!!b.preview) ||
      BUILDINGS[a.building].x - BUILDINGS[b.building].x ||
      a.floor - b.floor
  )
}

export function findDepartment(rows, name) {
  const exact = rows.filter((item) => item.name === name)
  const matches = exact.length ? exact : rows.filter((item) => canonical(name) === canonical(item.name))
  // 重名时转科室导航，由用户核对位置，避免直接跳到第一个同名科室。
  return matches.length === 1 ? matches[0] : null
}

export function addressOf(row) {
  if (!row) return '请在科室导航核对位置'
  if (row.preview) return '示意 · ' + row.location
  return (row.location || '暂未登记位置') + (row.simulated ? ' · 路线示意' : '')
}

export function searchLocations(rows, query = '', wing = 'all') {
  const term = normalize(query).replace(/^(\d{1,2})$/, '$1F')
  const floor = term.match(/(\d+)F/)?.[1]
  return rows.filter((d) => {
    // 3D 模型会给无法识别的位置安排演示接待点，不能据此推断登记楼栋或楼层。
    const actual = readLocation(d.location)
    if (wing !== 'all' && actual.building !== wing) return false
    if (!term) return true
    if (floor && actual.floor !== Number(floor)) return false
    const full = actual.floor
      ? BUILDINGS[actual.building].name + actual.floor + 'F' + (actual.zone ? actual.zone + '区' : '')
      : ''
    return [d.name, d.location, canonical(d.name), ...(d.aliases || []), full].some((text) =>
      normalize(text).includes(term)
    )
  })
}

// 导览一次只使用一份目录，示意位置的 ID 不会进入挂号流程。
export function guideFor(row, peers, directory) {
  if (!row) return null
  const candidates = [...new Set([...peers.filter(Boolean), row])].filter(
    (p) => !!p.preview === !!row.preview
  )
  return {
    demo: !!row.preview,
    ...(row.preview ? {} : { directory }),
    initial: candidates.indexOf(row),
    candidates: candidates.map(({ id, name }) => ({ id, name }))
  }
}
