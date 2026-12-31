import { buildGuidedSentence, replaceDeclaredSentence } from './bodyMap.js'
import { visitDraft, visitSentence } from './visitIndex.js'

export const quickSymptoms = ['头痛', '咳嗽', '饭后胃胀', '膝盖疼', '鼻塞', '皮肤发痒', '腰背酸痛', '颈肩酸痛']
export const durations = ['今天开始', '持续两三天', '一周以上', '记不清了']

export function emptyParts() {
  return { locations: [], sentence: '', feelings: [], duration: '' }
}

// 只核对已经点选的部位，手写内容不能产生新部位或改变左右侧。
export function editedParts(text, previous, sample = '') {
  const prefix = previous.sentence.replace(/[。，]$/, '')
  if (prefix && text.startsWith(prefix)) return previous
  if (!prefix && !previous.locations.length && !sample && text.trim()) return previous

  // 细分位置按原文核对（脚趾和脚踝都提交为“脚”）。快捷症状可能带前缀或多个部位。
  const cleared = emptyParts()
  if (text.trim() && previous.duration) cleared.duration = previous.duration
  const words = previous.specific ? [previous.specific] : previous.locations
  // 咳嗽的部位由患者另选，主诉里可以只有症状原文。
  const keepsSample = sample && text.includes(sample)
  if (!keepsSample && (!words.length || !words.every(word => text.includes(word)))) return cleared
  // 已改写的句子属于患者，后续修改部位时不能再替换它的开头。
  return { ...previous, sentence: '', feelings: [], source: '' }
}

export function locationLabels({ locations, specific }) {
  if (specific) return [specific]
  const joined = locations.join('')
  if (['咽喉', '颈肩', '腰背'].includes(joined)) return [joined]
  return locations.map(word => word.length === 1 ? word + '部' : word)
}

// 仅替换本人点选生成的前缀。不会用自由文本猜测部位或把科室示例塞进主诉。
function updateDraft(draft, previous, parts, sample) {
  const { sentence } = parts
  // 标点被手动编辑时仍能识别选中词，保留其余补充。
  const declared = draft.startsWith(previous.sentence)
    ? previous.sentence
    : previous.sentence.replace(/[。，]$/, '')
  const remainder = replaceDeclaredSentence(draft, declared, '')
  const extra = declared && remainder !== draft ? remainder.replace(/^[，,。]/, '') : remainder
  const prefix = sentence && extra.trim() && !sentence.endsWith('。') ? sentence + '，' : sentence
  const text = extra.trim() ? prefix + extra : sentence
  return { text, sample, parts: { ...parts, sentence: prefix } }
}

export function changeChoice(draft, previous, choice, sample = '') {
  const { locations = [], feelings = [], duration = previous.duration } = choice
  // 仅重开人体图核对选择时，不用默认描述覆盖手写感受。
  const unchanged = (a, b = []) => a.length === b.length && a.every((item, i) => item === b[i])
  if (unchanged(locations, previous.locations) && unchanged(feelings, previous.feelings)) {
    return { text: draft, sample, parts: { ...previous, duration } }
  }
  const source = sample || previous.source || ''
  const specific = locations.length === 1 && locations[0] === previous.locations[0] ? previous.specific : ''
  const description = buildGuidedSentence(specific ? [specific] : locations, feelings)
  const sentence = visitSentence(source, { locations, feelings, sentence: description })
  const parts = { locations, feelings, sentence, duration }
  // 继续细化同一位置时保留「饭后」等信息。改到无关位置时 visitSentence 会丢弃原症状。
  if (source && sentence.includes(source)) parts.source = source
  if (specific) parts.specific = specific
  if (!previous.sentence && (previous.locations.length || sample) && draft.trim()) {
    return { text: draft, sample: '', parts: { ...parts, sentence: '' } }
  }
  return updateDraft(draft, previous, parts, '')
}

export function selectQuick(draft, previous, current, name) {
  const sample = current === name ? '' : name
  const { locations, sentence } = visitDraft({ sample })
  if (sample && !previous.sentence && draft.includes(sample)) {
    return { text: draft, sample, parts: { ...emptyParts(), locations, duration: previous.duration } }
  }
  return updateDraft(draft, previous, { ...emptyParts(), locations, sentence, duration: previous.duration }, sample)
}

// 时长按钮单独显示，发送时只在首轮补入一次，不重复已写在输入框里的时间。
export function messageWithDuration(text, duration) {
  const content = text.trim()
  if (!duration || !content || content.includes(duration)) return content
  const value = duration === '记不清了' ? '记不清持续时间' : duration
  if (content.includes(value)) return content
  return content.replace(/[。，,！!]+$/, '') + '，' + value + '。'
}
