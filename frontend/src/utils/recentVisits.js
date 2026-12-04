/**
 * 近期就诊速览卡的纯派生逻辑（零依赖，可由 scripts/check-recent-visits.mjs 单独自检）。
 *
 * 约定：
 *  - 只认 `tool === 'recent_visits' && ok === true` 且 `payload.visits` 非空的工具结果；
 *  - 过滤掉既无实际科室又无推荐科室的空条目；
 *  - 无有效记录时返回空数组（前端不渲染空卡片）。
 */

export function extractRecentVisits(toolResult) {
  if (!toolResult || toolResult.tool !== 'recent_visits' || !toolResult.ok) return []
  return normalizeVisits(toolResult.payload?.visits)
}

export function normalizeVisits(list) {
  if (!Array.isArray(list) || !list.length) return []
  const out = []
  for (const item of list) {
    if (!item || typeof item !== 'object') continue
    const actualDept = typeof item.actualDept === 'string' ? item.actualDept.trim() : ''
    const recommendedDept = typeof item.recommendedDept === 'string' ? item.recommendedDept.trim() : ''
    if (!actualDept && !recommendedDept) continue
    out.push({
      sessionId: typeof item.sessionId === 'string' && item.sessionId.trim() ? item.sessionId.trim() : '',
      time: typeof item.time === 'string' ? item.time.trim() : '',
      actualDept: actualDept || recommendedDept,
      recommendedDept,
      followedRecommendation: Boolean(item.followedRecommendation)
    })
  }
  return out
}

/**
 * 条目副标：
 * - 采纳了推荐 → 轻主色胶囊「按推荐挂号」
 * - 改挂了其他科（且有原推荐科室）→ 弱灰字「原推荐 XX 科」
 * - 否则不显示冗余标签
 */
export function visitBadge(visit) {
  if (!visit) return null
  if (visit.followedRecommendation) {
    return { kind: 'followed', text: '按推荐挂号' }
  }
  if (visit.recommendedDept && visit.recommendedDept !== visit.actualDept) {
    return { kind: 'switched', text: `原推荐 ${visit.recommendedDept}` }
  }
  return null
}
