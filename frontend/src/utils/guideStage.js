/**
 * 整页进度（① 描述情况 → ② 看建议 → ③ 去挂号）的**纯派生**。
 *
 * 为什么抽出来：进度步号原先散在 Chat.vue 模板里（三条 `:class` 各写一遍判据），
 * 而新版要求"全流程只此一处、且首屏起常驻"——把"给什么状态 → 第几步"收成一条纯规则，
 * 模板只渲染，判据可被 `check-guide-stage.mjs` 钉住。
 *
 * 输入是**前端自己的会话事实**（与请求体 / 后端无关）：
 *   hasConclusion 出过结论卡（会话里有 result）
 *   isBooked      本轮已挂号
 * 回放只读态喂同样两样，步号语义一致（翻旧账看到的就是那次走到了第几步）。
 *
 * 判据单调：挂号 → 3；否则出结论 → 2；否则 → 1（含"还没声明部位 / 已声明未出结论"，
 * 二者都属"描述情况"这一步，故不进参数）。
 */
export function guideStep({ hasConclusion = false, isBooked = false } = {}) {
  if (isBooked) return 3
  if (hasConclusion) return 2
  return 1
}

/**
 * 某一步在进度条里的呈现态：`'done'`（已完成，显示 ✓）/ `'now'`（当前步）/ `'todo'`（未开始）。
 *
 * 为什么要这一步而不直接把步号塞模板：进度条过去靠「步号比当前小 ⇒ 完成」渲染 ✓，
 * 于是走到最后一步（挂号）时它只是"当前"，永远不会变成 ✓——可挂号恰恰是**全流程走完**，
 * 这一步应该完成。`complete=true` 表示旅程结束，此时没有"当前步"，三步全 done。
 *
 * 两页各自的入参：
 *   对话页  current=guideStep(...)，complete=isBooked（本轮已挂号即走完）
 *   挂号页  current=3（恒在「去挂号」这一步），complete=done（锁定成功后走完）
 */
export function stepState(n, { current, complete = false } = {}) {
  if (complete) return 'done'
  if (n < current) return 'done'
  if (n === current) return 'now'
  return 'todo'
}

/** 步号 → 权威称谓文案（导诊/挂号一套，禁分诊/陪诊/模拟挂号，见 check-patient-ui 守卫） */
export const GUIDE_STEPS = Object.freeze([
  { n: 1, label: '描述情况' },
  { n: 2, label: '看建议' },
  { n: 3, label: '去挂号' }
])
