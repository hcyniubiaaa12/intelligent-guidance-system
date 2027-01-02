/**
 * 管理端运行时参数的简洁人话说明（供表单标签旁 ? 提示使用）。
 * 后端 remark 偏技术口径，页面上只展示简短易懂的说明；未登记的键自动回落到 p.remark。
 */
const PARAM_TIPS = {
  'retrieve.top.k': '每次检索初筛的候选切片数，越大覆盖越广',
  'retrieve.top.n': '精排后最终提供给模型参考的切片数',
  'chat.ask.max.rounds': '信息不足时最多追问轮数，超限后直接给出建议',
  'guide.low.confidence': '低于此值计入低置信度盲区，不参与采纳率统计',
  'profile.tag.max': '健康档案每类标签最多可选条数',
  'profile.text.max': '健康档案单个补充项的字数上限',
  'profile.text.total.max': '健康档案全部补充项的总字数上限',
  'chunk.structure.enabled': '开启后按标题划分小节边界，父块在小节内聚合；关闭后跨标题按窗口连续聚合',
  'chunk.semantic.enabled': '开启后按句间词汇重合度识别主题断点，语义切分后不再追加重叠前缀',
  'chunk.llm.enabled': '开启后无标题超长正文会先调用模型给出分段边界，并逐字校验不丢字',
  'chunk.target.length': '递归切分时优先靠近的目标字数，同时作为模型切分过碎校验基准',
  'chunk.max.length': '递归子块允许的最大字数，须大于等于目标切片长度',
  'chunk.recursive.overlap_chars': '递归切分时相邻子块保留的前块尾部重叠字数，须小于递归子块最大长度',
  'chunk.semantic.min_chars': '语义分块开始判断主题断点的最小字数，须不大于语义子块最大长度',
  'chunk.semantic.max_chars': '语义分块时单个子块的硬上限字数',
  'chunk.semantic.similarity_threshold': '句间词汇重合度低于该阈值时断开为新语义块，范围 0–1',
  'chunk.parent.semantic_min_chars': '父块语义聚合时开始判断主题断点的最小字数，须不大于父块语义最大长度',
  'chunk.parent.semantic_max_chars': '父块语义聚合时的最大字数',
  'chunk.model.min.length': '无标题长文达到此字数时启用大模型智能分段，须大于等于递归子块最大长度',
  'chunk.llm.max_chars': '单次送给智能切块模型的最大字符数，超长时先递归预拆再分段送入',
  'kb.parent.max_length': '聚合父块的最大字数，超过则拆分为多个父块窗口',
  'chunk.parent.overlap_chars': '父块递归裁切时保留的重叠字数，须小于父块最大长度',
  'sensitive.window.minutes': '统计违规触发次数的最近时间范围',
  'sensitive.banned.warn.count': '时间窗口内命中禁止词达到此次数触发警告',
  'sensitive.banned.mute.count': '时间窗口内命中禁止词达到此次数自动禁言，须大于警告阈值',
  'sensitive.watch.warn.count': '时间窗口内命中观察词达到此次数触发警告（不禁言）',
  'sensitive.mute.minutes': '自动禁言持续时长，到期自动恢复'
}

export function paramTip(param) {
  if (!param) return ''
  return PARAM_TIPS[param.key] || param.remark || ''
}

export function paramConstraint(param) {
  if (!param) return ''
  const parts = []
  if (param.range) parts.push(`范围 ${param.range}`)
  if (param.defaultValue !== undefined && param.defaultValue !== '') {
    parts.push(`默认 ${param.defaultValue}`)
  }
  return parts.join(' · ')
}
