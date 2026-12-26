// 挂号页三态与同科禁用纯规则（零框架依赖，供 SimRegister.vue 与 scripts/check-register-state.mjs 共用）。

/**
 * 根据 GET /api/chat/register-status 的返回结果判定挂号页模式：
 * - 'unknown'：没拿到有效的挂号标记，只能重查，不能发起写操作
 * - 'create'：尚未挂号，走首次确认挂号（POST /api/chat/register）
 * - 'modify'：已由代挂工具挂号且尚未修改过（booked && modifiable），可修改 1 次（PUT /api/chat/register）
 * - 'locked'：已锁定（manual / agent_modified / 缺 modifiable 的已挂记录），只读展示成功态
 */
export function resolveRegisterMode(status) {
  if (typeof status?.booked !== 'boolean') return 'unknown'
  if (!status.booked) return 'create'
  return status.modifiable === true ? 'modify' : 'locked'
}

/**
 * 解析推荐科室 Top1 与 Top3 顺序：
 * 优先采用路由 query（实时结论卡跳转）；缺失时回落 register-status 快照
 * （从代挂成功卡、历史回放或刷新页面进入挂号页时，仍能正确置顶并标示推荐与备选）。
 */
export function resolveRecMeta(query, status) {
  const queryDeptId = typeof query?.deptId === 'string' ? query.deptId.trim() : ''
  const statusDeptId = typeof status?.recDeptId === 'string' ? status.recDeptId.trim() : ''
  const recDeptId = queryDeptId || statusDeptId

  const rawRec = typeof query?.rec === 'string' ? query.rec : ''
  const fromQuery = rawRec
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)

  let order = fromQuery
  if (!order.length && Array.isArray(status?.recTop3)) {
    order = status.recTop3
      .map((item) => (typeof item?.deptId === 'string' ? item.deptId.trim() : ''))
      .filter(Boolean)
  }
  // 保留显式推荐为首项。仅有备选列表时不自行指定主推科室。
  const recOrder = [...new Set(recDeptId ? [recDeptId, ...order] : order)]
  return { recDeptId, recOrder }
}

/**
 * 科室列表加载完成后的初始选中项：
 * - create 态：预选推荐 Top1 科室（停用不在列表时为 null）
 * - modify 态：预选当前已挂科室，让患者一眼看到当前所挂并默认阻止同科误提交
 * - locked 态：null
 */
export function resolveInitialSelectedDept(depts, { mode, recDeptId, actualDeptId } = {}) {
  if (!Array.isArray(depts) || !depts.length) return null
  if (mode === 'modify') {
    if (!actualDeptId) return null
    return depts.find((d) => d?.id === actualDeptId) || null
  }
  if (mode === 'create') {
    if (!recDeptId) return null
    return depts.find((d) => d?.id === recDeptId) || null
  }
  return null
}

/**
 * 挂号页主提交按钮的禁用状态、按钮文案与辅助提示：
 * 改科态下选中当前已挂科室时禁用提交并提示「当前已挂该科室，请选择其他科室」，避免浪费唯一一次修改权。
 */
export function getRegisterSubmitState({
  mode,
  recordId,
  selectedDeptId,
  actualDeptId,
  submitting = false
} = {}) {
  if (mode === 'modify') {
    const isSameDept = Boolean(selectedDeptId && actualDeptId && selectedDeptId === actualDeptId)
    return {
      disabled: !recordId || !selectedDeptId || Boolean(submitting) || isSameDept,
      isSameDept,
      label: submitting ? '正在为您修改…' : '确认修改科室',
      hint: isSameDept ? '当前已挂该科室，请选择其他科室' : ''
    }
  }
  if (mode === 'create') {
    return {
      disabled: !recordId || !selectedDeptId || Boolean(submitting),
      isSameDept: false,
      label: submitting ? '正在为您登记…' : '确认挂号',
      hint: ''
    }
  }
  return {
    disabled: true,
    isSameDept: false,
    label: '',
    hint: ''
  }
}

/** 挂号方式枚举编码 → 患者端展示文案（与卡片 / 管理端看板一致） */
export function registerSourceLabel(registerSource) {
  switch (registerSource) {
    case 'manual':
      return '自挂'
    case 'agent':
      return '代挂'
    case 'agent_modified':
      return '代挂·已改'
    default:
      return ''
  }
}
