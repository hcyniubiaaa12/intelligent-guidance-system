// 挂号页三态与同科禁用纯规则自检（零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import {
  resolveRegisterMode,
  resolveRecMeta,
  resolveInitialSelectedDept,
  getRegisterSubmitState,
  registerSourceLabel
} from '../src/utils/registerState.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('resolveRegisterMode：区分未挂号(create)、可改代挂(modify)、已锁定(locked)三态', () => {
  assert.equal(resolveRegisterMode(null), 'unknown')
  assert.equal(resolveRegisterMode({}), 'unknown')
  assert.equal(resolveRegisterMode({ booked: 'false' }), 'unknown')
  assert.equal(getRegisterSubmitState({ mode: 'unknown', recordId: 'rec', selectedDeptId: 'dept' }).disabled, true)
  assert.equal(resolveRegisterMode({ booked: false, modifiable: false }), 'create')
  assert.equal(
    resolveRegisterMode({ booked: true, registerSource: 'agent', modifiable: true }),
    'modify'
  )
  assert.equal(
    resolveRegisterMode({ booked: true, registerSource: 'manual', modifiable: false }),
    'locked'
  )
  assert.equal(
    resolveRegisterMode({ booked: true, registerSource: 'agent_modified', modifiable: false }),
    'locked'
  )
  // 防御：booked=true 但缺 modifiable 字段时一律按锁定处理，避免误暴露改科入口
  assert.equal(resolveRegisterMode({ booked: true, registerSource: 'agent' }), 'locked')
})

check('resolveRecMeta：路由 query 缺省时回落 register-status 的 recDeptId 与 recTop3', () => {
  assert.deepEqual(
    resolveRecMeta(
      { deptId: 'd-top1', rec: 'd-top1, d-top2, d-top3' },
      { recDeptId: 'd-other', recTop3: [{ deptId: 'd-other' }] }
    ),
    { recDeptId: 'd-top1', recOrder: ['d-top1', 'd-top2', 'd-top3'] }
  )

  // 从代挂成功卡或刷新进入，URL 无 deptId / rec 参数时回落 status 快照
  assert.deepEqual(
    resolveRecMeta(
      {},
      {
        recDeptId: 'd-cardio',
        recTop3: [
          { deptId: 'd-cardio', name: '心血管内科', pct: 82 },
          { deptId: 'd-resp', name: '呼吸内科', pct: 12 },
          { deptId: 'd-gi', name: '消化内科', pct: 6 }
        ]
      }
    ),
    { recDeptId: 'd-cardio', recOrder: ['d-cardio', 'd-resp', 'd-gi'] }
  )

  // Top3 顺序异常或遗漏主推时，显式 Top1 仍要排第一，保留所有有效备选。
  assert.deepEqual(resolveRecMeta({ deptId: 'd-a', rec: 'd-b, d-a, d-b' }, {}).recOrder, ['d-a', 'd-b'])
  assert.equal(resolveRecMeta({}, { recTop3: [{ deptId: 'd-a' }] }).recDeptId, '')

  // 老记录无 recTop3 但有 recDeptId 时，至少把 Top1 置顶
  assert.deepEqual(
    resolveRecMeta({}, { recDeptId: 'd-cardio', recTop3: [] }),
    { recDeptId: 'd-cardio', recOrder: ['d-cardio'] }
  )
})

check('resolveInitialSelectedDept：首次挂号预选推荐科室，改科态预选当前已挂科室', () => {
  const depts = [
    { id: 'd-cardio', name: '心血管内科' },
    { id: 'd-resp', name: '呼吸内科' }
  ]
  assert.equal(
    resolveInitialSelectedDept(depts, { mode: 'create', recDeptId: 'd-cardio', actualDeptId: null })?.id,
    'd-cardio'
  )
  assert.equal(
    resolveInitialSelectedDept(depts, { mode: 'modify', recDeptId: 'd-cardio', actualDeptId: 'd-resp' })?.id,
    'd-resp'
  )
  // 若当前已挂科室已停用不在启用列表中，返回 null 由患者另选
  assert.equal(
    resolveInitialSelectedDept(depts, { mode: 'modify', recDeptId: 'd-cardio', actualDeptId: 'd-disabled' }),
    null
  )
  assert.equal(
    resolveInitialSelectedDept(depts, { mode: 'locked', recDeptId: 'd-cardio', actualDeptId: 'd-cardio' }),
    null
  )
})

check('getRegisterSubmitState：改科态选中原科室时禁用提交并提示「当前已挂该科室，请选择其他科室」', () => {
  assert.deepEqual(
    getRegisterSubmitState({
      mode: 'modify',
      recordId: 'r1',
      selectedDeptId: 'd-cardio',
      actualDeptId: 'd-cardio',
      submitting: false
    }),
    {
      disabled: true,
      isSameDept: true,
      label: '确认修改科室',
      hint: '当前已挂该科室，请选择其他科室'
    }
  )

  assert.deepEqual(
    getRegisterSubmitState({
      mode: 'modify',
      recordId: 'r1',
      selectedDeptId: 'd-resp',
      actualDeptId: 'd-cardio',
      submitting: false
    }),
    {
      disabled: false,
      isSameDept: false,
      label: '确认修改科室',
      hint: ''
    }
  )

  assert.deepEqual(
    getRegisterSubmitState({
      mode: 'modify',
      recordId: 'r1',
      selectedDeptId: 'd-resp',
      actualDeptId: 'd-cardio',
      submitting: true
    }),
    {
      disabled: true,
      isSameDept: false,
      label: '正在为您修改…',
      hint: ''
    }
  )
})

check('getRegisterSubmitState：首次挂号态与锁定态的禁用口径', () => {
  assert.deepEqual(
    getRegisterSubmitState({
      mode: 'create',
      recordId: 'r1',
      selectedDeptId: 'd-cardio',
      actualDeptId: null,
      submitting: false
    }),
    {
      disabled: false,
      isSameDept: false,
      label: '确认挂号',
      hint: ''
    }
  )
  assert.equal(
    getRegisterSubmitState({
      mode: 'create',
      recordId: '',
      selectedDeptId: 'd-cardio',
      actualDeptId: null,
      submitting: false
    }).disabled,
    true
  )
  assert.equal(
    getRegisterSubmitState({
      mode: 'locked',
      recordId: 'r1',
      selectedDeptId: 'd-resp',
      actualDeptId: 'd-cardio',
      submitting: false
    }).disabled,
    true
  )
})

check('registerSourceLabel：挂号方式展示文案', () => {
  assert.equal(registerSourceLabel('manual'), '自挂')
  assert.equal(registerSourceLabel('agent'), '代挂')
  assert.equal(registerSourceLabel('agent_modified'), '代挂·已改')
  assert.equal(registerSourceLabel(null), '')
  assert.equal(registerSourceLabel('unknown'), '')
})

console.log(`\n✓ 挂号页三态与同科禁用纯规则 ${count} 组断言全部通过`)
