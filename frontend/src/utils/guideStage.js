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

/** 步号 → 权威称谓文案（导诊/挂号一套，禁分诊/陪诊/模拟挂号，见 check-patient-ui 守卫） */
export const GUIDE_STEPS = Object.freeze([
  { n: 1, label: '描述情况' },
  { n: 2, label: '看建议' },
  { n: 3, label: '去挂号' }
])
