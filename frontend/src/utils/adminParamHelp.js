/**
 * 管理端运行时参数的简洁人话说明（供表单标签旁 ? 提示使用）。
 * 后端 remark 偏技术口径，页面上只展示简短易懂的说明；未登记的键自动回落到 p.remark。
 */
const PARAM_TIPS = {
  'retrieve.top-k': '每次检索初筛的候选切片数，越大覆盖越广',
  'retrieve.top-n': '精排后最终提供给模型参考的切片数',
  'guide.ask.max-rounds': '信息不足时最多追问轮数，超限后直接给出建议',
  'guide.low-confidence.threshold': '低于此值计入低置信度盲区，不参与采纳率统计',
  'profile.tag.max': '健康档案每类标签最多可选条数',
  'profile.text.max': '健康档案单个补充项的字数上限',
  'profile.text.total.max': '健康档案全部补充项的总字数上限',
  'chunk.target.length': '文档切分时优先靠近的目标字数',
  'chunk.max.length': '单条切片的最大字数，须大于等于目标长度',
  'chunk.model.min.length': '无标题长文达到此字数时启用智能分段，须大于等于上限',
  'kb.parent.enabled': '开启后按标题小节与父块上限聚合父块提供完整上下文，关闭则仅生成平铺切片',
  'kb.parent.max_length': '同一小节内聚合父块的最大字数，超过则拆分为多个父块窗口',
  'term.extract.enabled': '文档切分完成时是否提取医学术语；关闭可跳过模型抽取步骤，明显缩短入库耗时',
  'term.manual.review': '开启后新提取的术语需在术语白名单页面确认才生效；关闭则提取后立即生效',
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
