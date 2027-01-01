// npm run test:patient。使用本机 Chrome（或 CHROME_BIN），只访问本次构建和合成的接口响应。
import assert from 'node:assert/strict'
import { chromium } from 'playwright-core'
import { preview } from 'vite'

const directory = [
  { id: 'a', name: '消化内科', location: '门诊楼 3 层 A 区' },
  { id: 'b', name: '普通外科', location: '门诊楼 2 层 C 区' },
  { id: 'c', name: '全科医学科', location: '门诊楼 1 层 B 区' },
  { id: 'd', name: '其他门诊', location: '其他院区 2 号楼' },
  { id: 'er', name: '急诊病房', location: '急重症救治中心大楼 12 楼' }
]
const card = {
  recordId: 'test-record', deptId: 'a', dept: '消化内科', confidence: .8,
  top3: directory.slice(0, 3).map(({ id, name }, i) => ({ deptId: id, name, pct: [80, 15, 5][i] })),
  alerts: [{ level: 'hard', text: '测试提醒' }]
}

async function openPage(browser, url, width, height, noGPU = false, entry = '') {
  const context = await browser.newContext({
    viewport: { width, height }, locale: 'zh-CN', reducedMotion: 'reduce',
    isMobile: width < 600, hasTouch: width < 600
  })
  const page = await context.newPage()
  page.setDefaultTimeout(10000)
  const state = { page, calls: [], writes: [], errors: [], unexpected: [], failDirectory: false }
  state.profile = { revision: 0, allergyTags: [] }
  state.profileWrites = []
  state.candidates = []
  page.on('pageerror', e => state.errors.push(e.message))
  page.on('console', m => { if (m.type() === 'error') state.errors.push(m.text()) })
  if (noGPU) await page.addInitScript(() => {
    const native = HTMLCanvasElement.prototype.getContext
    HTMLCanvasElement.prototype.getContext = function (type, ...rest) {
      return type === 'webgl2' ? null : native.call(this, type, ...rest)
    }
  })
  await page.context().route(url + 'api/**', route => {
    const req = route.request()
    const key = req.method() + ' ' + new URL(req.url()).pathname
    state.calls.push(key)
    if (key === 'POST /api/chat/message') state.message = req.postDataJSON()
    const reply = data => route.fulfill({ json: { code: 200, data } })
    switch (key) {
      case 'POST /api/auth/register':
      case 'POST /api/auth/login':
        return reply({ username: 'test_user', nickname: '测试', role: state.admin ? 'admin' : 'patient', token: 'test-only' })
      case 'GET /api/admin/dashboard/overview':
        return reply({ kpis: [], trend: [], topDepts: [] })
      case 'GET /api/admin/dashboard/records':
        return reply({ records: [], total: 0, current: 1, size: 10 })
      case 'GET /api/admin/kb/depts':
      case 'GET /api/profile/tags':
        return reply([])
      case 'GET /api/profile':
        return reply({
          ...state.profile,
          options: { genders: [{ value: 'female', label: '女' }, { value: 'male', label: '男' }], ageRanges: [] }
        })
      case 'PUT /api/profile': {
        const data = req.postDataJSON()
        state.profileWrites.push(data)
        if (data.revision !== state.profile.revision) {
          return route.fulfill({ json: { code: 2011, message: '档案已更新，本次改动未保存。' } })
        }
        state.profile = { ...data, revision: data.revision + 1 }
        return reply({ revision: state.profile.revision })
      }
      case 'GET /api/memory':
        return reply({
          memoryEnabled: false, preferences: [], backgrounds: [], candidates: state.candidates, limits: {},
          lastExtractFailedAt: state.memoryFailedAt || null
        })
      case 'PUT /api/memory/setting':
        return reply(null)
      case 'POST /api/memory/candidates/test-allergy/accept':
        state.profile.allergyTags.push(state.candidates.shift().value)
        state.profile.revision++
        return reply(null)
      case 'GET /api/records/activity': {
        if (!state.testActivity) {
          state.unexpected.push(key)
          return route.abort()
        }
        if (state.failActivity) {
          state.failActivity = false
          return route.fulfill({ json: { code: 1000, message: '模拟加载失败' } })
        }
        const year = Number(new URL(req.url()).searchParams.get('year') || 2026)
        return reply({
          username: 'test_user', nickname: '测试', firstYear: 2024, year, today: '2026-12-31',
          longestConversationSeconds: 1658, completedBookings: year === 2026 ? 3 : 1,
          totalTokens: year === 2026 ? 1678 : null, peakTokens: year === 2026 ? 1400 : null,
          longestStreak: year === 2026 ? 2 : null,
          days: year === 2026 ? [
            { date: '2026-12-30', tokens: 278, missingCalls: 0 },
            { date: '2026-12-31', tokens: 1400, missingCalls: 0 }
          ] : []
        })
      }
      case 'GET /api/records/sessions':
        if (state.hasRecord) return reply({
          days: [{ date: '2026-01-01', sessions: [{
            id: 'test-session', firstComplaint: '测试信息', startedAt: '2026-01-01T13:00:00', questionCount: 1,
            booked: true, actualDept: '全科医学科'
          }] }],
          archivedDays: [], totalSessions: 1, totalBooked: 1
        })
        return reply({ days: [], archivedDays: [], totalSessions: 0, totalBooked: 0 })
      case 'GET /api/chat/restriction':
        return reply({ muted: false })
      case 'POST /api/auth/logout':
        state.revoked = req.headers().authorization
        return reply(null)
      case 'GET /api/chat/depts':
        if (state.expireDirectory) {
          state.expireDirectory = false
          return route.fulfill({ json: { code: 2000, message: '模拟身份过期' } })
        }
        if (state.failDirectory) {
          state.failDirectory = false
          return route.fulfill({ json: { code: 1000, message: '模拟目录读取失败' } })
        }
        return reply(directory)
      case 'POST /api/chat/message': {
        const events = state.agent ? [
          ['session', { sessionId: 'test-session', firstTurn: false }],
          ['tool_result', { tool: 'register_dept', ok: true, payload: state.agent }],
          ['info', { content: '测试代挂成功' }], ['done', {}]
        ] : [
          ['session', { sessionId: 'test-session', firstTurn: true }], ['result', card], ['done', {}]
        ]
        const body = events.map(([type, data]) => 'event: ' + type + '\ndata: ' + JSON.stringify(data) + '\n\n').join('')
        return route.fulfill({ contentType: 'text/event-stream', body })
      }
      case 'GET /api/chat/register-status':
        if (state.agent) return reply({
          booked: true, modifiable: true, registerSource: 'agent', recDeptId: card.deptId, recTop3: card.top3,
          actualDeptId: state.agent.deptId, actualDept: state.agent.deptName, actualDeptLocation: state.agent.location
        })
        return reply({
          booked: !!state.writes.length, recDeptId: card.deptId, recTop3: card.top3,
          actualDeptId: state.writes.at(-1)?.deptId, actualDept: state.writes.length ? '全科医学科' : null
        })
      case 'PUT /api/chat/register':
      case 'POST /api/chat/register': {
        const data = req.postDataJSON()
        state.writes.push(data)
        const dest = directory.find(r => r.id === data.deptId)
        return reply({
          sessionId: 'test-session', deptId: dest.id, deptName: dest.name, location: dest.location,
          registerSource: req.method() === 'PUT' ? 'agent_modified' : 'manual', modifiable: false
        })
      }
      case 'GET /api/records/sessions/test-session':
        return reply({
          session: { id: 'test-session', status: 'closed', booked: true, actualDept: '全科医学科' },
          messages: [{ role: 'user', content: '测试信息', questionNo: 1 }],
          cards: [{ ...card, booked: true, actualDept: '全科医学科', afterMessageIndex: 0 }]
        })
      default:
        state.unexpected.push(key)
        return route.abort()
    }
  })
  await page.goto(url + entry)
  await page.locator(entry ? '.p-login[open]' : '.landing').first().waitFor()
  assert.equal(await page.locator('dialog.p-hospital').count(), 0, '进入页面不应自动开启导览')
  return state
}

async function signIn(page) {
  await page.locator('.p-login[open]').waitFor()
  assert.equal(await page.locator('.desk, .p-composer__input').count(), 0)
  await page.locator('#u').fill('test_user')
  await page.locator('#p').fill('test_input')
  await page.locator('.p-login__submit').click()
  await page.locator('.desk').waitFor()
  await page.locator('.p-login').waitFor({state:'detached'})
  assert.equal(await page.locator('.mast,.site-menu,.foot,.go-home,a[href="/"]').count(), 0)
  assert.equal(await page.getByText(/返回首页|返回人体图|演示账号|布局切换器/).count(), 0)
}
async function openRail(page) {
  const open = page.getByRole('button', { name: '打开侧栏' })
  if (await open.isVisible()) await open.click()
}
async function signOut(page) {
  await openRail(page)
  await page.getByRole('button', { name: '账户菜单' }).click()
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await page.locator('.landing').waitFor()
}
async function openGuide(page) {
  if (await page.locator('.desk').count()) {
    await openRail(page)
    await page.getByRole('button', { name: '3D 医院导览' }).click()
    return
  }
  await page.getByRole('button', { name: '打开菜单' }).click()
  await page.getByRole('dialog', { name: '就诊菜单' }).getByRole('button', { name: '3D 医院导览' }).click()
}

async function closeGuide(page) {
  await page.keyboard.press('Escape')
  await page.locator('dialog.p-hospital').waitFor({ state: 'detached' })
  await page.waitForURL(url => !url.hash.startsWith('#hospital'))
}

async function loseWebGL(canvas) {
  return canvas.evaluate(el => {
    const extension = el.getContext('webgl2').getExtension('WEBGL_lose_context')
    extension?.loseContext()
    return !!extension
  })
}

async function endCase({ page, unexpected, errors }) {
  assert.deepEqual(unexpected, [])
  assert.deepEqual(errors, [])
  await page.context().close()
}

async function patientActivity(browser, url, mobile) {
  const state = await openPage(browser, url, mobile ? 390 : 1440, mobile ? 844 : 900, false, 'chat')
  state.hasRecord = true
  state.testActivity = true
  state.failActivity = !mobile
  const { page, calls } = state
  const button = name => page.getByRole('button', { name, exact: true })
  await signIn(page)
  await openRail(page)
  assert.equal(await button('我的挂号').innerText(), '我的挂号')
  await button('账户菜单').click()
  await page.locator('.account-name small').filter({ hasText: '@test_user' }).waitFor()
  assert.ok(!calls.includes('GET /api/records/activity'))
  if (mobile) await page.locator('.account-name').tap()
  else await button('个人资料').click()
  const dialog = page.getByRole('dialog', { name: '个人资料' })
  if (!mobile) await button('重新加载').click()
  await dialog.locator('.matrix').first().waitFor()
  assert.equal(await dialog.locator('.band').count(), mobile ? 2 : 1)
  assert.equal(await dialog.locator('.cell').count(), 365)
  assert.equal(await dialog.locator('dt').last().innerText(), '已完成挂号次数')
  assert.equal(await dialog.locator('dt').count(), 5)
  assert.deepEqual(await dialog.locator('dd .sr-only').allTextContents(), ['1,678', '1,400', '27', '38', '2', '3'])
  const tip = dialog.getByRole('tooltip')
  const last = dialog.locator('.cell').last()
  if (mobile) await last.tap()
  else await last.focus()
  await tip.waitFor()
  assert.match(await tip.innerText(), /1,400 Token/)
  if (!mobile) {
    await page.keyboard.press('ArrowUp')
    assert.match(await tip.innerText(), /278 Token/)
  }
  for (const label of ['每周', '累计总量']) {
    await button(label).click()
    assert.equal(await dialog.locator('.bar').count(), 53)
    await dialog.locator('.bar').last().focus()
    assert.match(await tip.innerText(), /1,678 Token/)
  }
  await button('选择统计年份').click()
  await button('2024 年').click()
  await dialog.locator('.year').filter({ hasText: '2024' }).waitFor()
  await button('每天').click()
  assert.equal(await dialog.locator('.cell').count(), 366)
  assert.equal(await dialog.locator('dd').first().innerText(), '—')
  assert.ok(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth))
  await page.keyboard.press('Escape')
  await dialog.waitFor({ state: 'detached' })
  assert.ok(await button('账户菜单').evaluate(el => document.activeElement === el))
  await button('账户菜单').click()
  await button('退出登录').click()
  await page.locator('.landing').waitFor()
  assert.equal(await page.evaluate(() => localStorage.getItem('username')), null)
  await endCase(state)
}

async function profileHistory(browser, url) {
  const state = await openPage(browser, url, 1440, 900, false, 'chat')
  const { page } = state
  const medications = [
    { value: '药甲', startedOn: '2022-01', endedOn: '2022-03' },
    { value: '药甲', startedOn: '2023-01', endedOn: null }
  ]
  const surgeries = [
    { value: '手术甲', occurredOn: '2021-04' },
    { value: '手术甲', occurredOn: '2023-04' }
  ]
  state.profile = {
    revision: 1, allergyTags: [], medicationEntries: medications.slice(0, 1),
    surgeryEntries: surgeries.slice(0, 1), medicationOther: '药甲', surgeryOther: '手术甲'
  }
  state.candidates = [{ id: 'test-allergy', op: 'add', field: 'allergy', value: '花粉' }]
  await signIn(page)
  await openRail(page)
  await page.getByRole('button', { name: '健康档案', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: '健康档案' })
  const choice = name => dialog.getByRole('button', { name, exact: true })
  await choice('女').click()
  // 另一页补录同名、不同月份的条目。接受候选时不能顺带允许旧表单覆盖这两条。
  Object.assign(state.profile, { revision: 2, medicationEntries: medications, surgeryEntries: surgeries })
  await dialog.getByRole('tab', { name: /待确认/ }).click()
  const refresh = page.waitForResponse(r => r.url().endsWith('/api/profile') && r.request().method() === 'GET')
  await choice('接受').click()
  await refresh
  await dialog.getByRole('tab', { name: /我的资料/ }).click()
  const save = page.waitForResponse(r => r.url().endsWith('/api/profile') && r.request().method() === 'PUT')
  await choice('保存').click()
  await save
  assert.equal(state.profileWrites[0].revision, 1, '旧草稿不能采用含另一页新病史的版本')
  assert.equal(state.profile.revision, 3)
  await dialog.getByRole('alert').filter({ hasText: '档案已更新' }).waitFor()
  await choice('撤销改动').click()
  await dialog.locator('.p-hp__entry').nth(3).waitFor()
  assert.equal(await dialog.locator('.p-hp__entry').count(), 4)
  await choice('女').click()
  await choice('保存').click()
  await dialog.locator('.p-hp__saved').waitFor()
  assert.deepEqual(state.profile.medicationEntries, medications)
  assert.deepEqual(state.profile.surgeryEntries, surgeries)
  assert.deepEqual(state.profile.allergyTags, ['花粉'])
  await choice('关闭健康档案').click()
  await dialog.waitFor({ state: 'hidden' })

  // 打开时的记忆请求最后才返回。期间另一页已接受该候选，本页冲突后的读回应优先。
  let capture
  const slowRead = new Promise(resolve => { capture = resolve })
  await page.route(url + 'api/memory', capture, { times: 1 })
  await page.getByRole('button', { name: '健康档案', exact: true }).click()
  const delayed = await slowRead
  await choice('男').click()
  state.profile.allergyTags.push('尘螨')
  state.profile.revision++
  const latest = page.waitForResponse(r => r.url().endsWith('/api/memory'))
  await choice('保存').click()
  await latest
  await dialog.getByRole('tab', { name: /待确认/ }).click()
  const empty = dialog.getByText('暂时没有待确认的内容')
  await empty.waitFor()
  const stale = page.waitForResponse(r => r.request() === delayed.request())
  await delayed.fulfill({ json: { code: 200, data: {
    memoryEnabled: false, preferences: [], backgrounds: [], limits: {},
    candidates: [{ id: 'stale', op: 'add', field: 'allergy', value: '尘螨' }]
  } } })
  await (await stale).finished()
  await dialog.getByRole('tab', { name: /我的资料/ }).click()
  await dialog.getByRole('tab', { name: /待确认/ }).click()
  assert.ok(await empty.isVisible(), '旧记忆请求不可恢复已确认的候选')
  // 导诊记忆开关：紧凑纯滑块卡 + 一句浅灰说明，无开/关文字、无消息提示、无常驻暂停块、无抽取失败横幅
  state.memoryFailedAt = '2027-01-01T18:20:36'
  await dialog.getByRole('tab', { name: /导诊记忆/ }).click()
  await dialog.getByText('自动记录对话中的偏好与长期背景，用于后续导诊').waitFor()
  assert.equal(await dialog.locator('.p-mem__switch-label, .p-hp__toast, .p-mem__paused, .p-mem__notice, .p-mem__notice--below').count(), 0)
  const memSwitch = dialog.getByRole('switch', { name: '自动记忆' })
  assert.equal(await memSwitch.getAttribute('aria-checked'), 'false')
  await memSwitch.click()
  assert.equal(await memSwitch.getAttribute('aria-checked'), 'true')
  await memSwitch.click()
  assert.equal(await memSwitch.getAttribute('aria-checked'), 'false')
  assert.equal(await dialog.locator('.p-mem__switch-label, .p-hp__toast, .p-mem__paused, .p-mem__notice, .p-mem__notice--below').count(), 0)
  await dialog.getByText('暂时没有导诊记忆').waitFor()
  await endCase(state)
}

async function checkUprightFigure(page) {
  const faces = await page.locator('.p-map__face .p-body').evaluateAll(async elements => {
    return Promise.all(elements.map(async el => {
      const image = el.querySelector('img')
      await image.decode()
      const { left, width } = image.getBoundingClientRect()
      const center = left + width / 2
      const centerOf = part => {
        const r = el.querySelector('[data-piece="' + part + '"]').getBoundingClientRect()
        return { x: r.left + r.width / 2 - center, y: r.top + r.height / 2 }
      }
      const straight = ['head:c', 'neck:c', 'hip:c'].every(part => Math.abs(centerOf(part).x) < 1)
      const level = ['shoulder', 'hand', 'knee', 'foot'].every(part => {
        const a = centerOf(part + ':vl'), b = centerOf(part + ':vr')
        return a.x < 0 && b.x > 0 && Math.abs(a.x + b.x) < 1 && Math.abs(a.y - b.y) < 1
      })
      return straight && level && image.getAttribute('src') === el.querySelector('mask image').getAttribute('href')
    }))
  })
  assert.ok(faces.length && faces.every(Boolean), '选区应与直立人体图同帧，头颈髋居中，双肩和四肢对齐')
}

async function symptomEntry(browser, url, mobile) {
  const state = await openPage(browser, url, mobile ? 360 : 1280, mobile ? 760 : 800, true)
  const { page } = state
  const button = name => page.getByRole('button', { name, exact: true })
  const input = page.getByRole('textbox', { name: '导诊内容' })
  const map = page.getByRole('dialog', { name: '选择不适部位' })
  const quickNames = async () => {
    const list = page.locator('.quick-list')
    const title = await page.locator('.opening h1').boundingBox()
    const choices = await list.boundingBox()
    const composer = await page.locator('.p-composer__box.write').boundingBox()
    assert.ok(title.y + title.height <= choices.y && choices.y + choices.height <= composer.y,
      '快捷选项应位于提问标题下、输入框上，且不重叠')
    return (await list.getByRole('button').allInnerTexts()).map(s => s.trim())
  }
  const checkNoMap = async () => {
    assert.equal(await map.count(), 0)
    assert.equal(await button('点选人体图').count(), 0)
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth))
  }
  if (mobile) {
    await page.getByRole('link', { name: '全部科室', exact: true }).click()
    await button('骨科预约挂号').click()
  } else {
    await button('骨科').click()
    assert.equal(await page.locator('.relation path').count(), 3)
    await button('带入膝盖疼').click()
    assert.equal(await page.locator('.relation path').count(), 1)
    assert.equal(await button('骨科').getAttribute('aria-pressed'), 'true')
    assert.equal(await button('膝盖疼').getAttribute('aria-pressed'), 'true')
    await button('膝盖疼').click()
    assert.equal(await page.locator('.relation path').count(), 3)
    await button('先描述症状').click()
  }
  await signIn(page)
  await button('关注科室 · 骨科').waitFor()
  assert.deepEqual(await quickNames(), ['膝盖疼', '腰背酸痛', '颈肩酸痛', '其他部位'])
  if (mobile) {
    const portrait = page.viewportSize()
    await page.setViewportSize({ width: 568, height: 320 })
    await page.waitForFunction(() => {
      const choices = document.querySelector('.quick-list').getBoundingClientRect()
      const send = document.querySelector('.p-composer__send').getBoundingClientRect()
      return choices.top >= 0 && choices.bottom < send.top && send.bottom <= innerHeight
    })
    await page.setViewportSize(portrait)
  }
  assert.equal(await input.inputValue(), '')
  assert.ok(await button('发送').isDisabled())
  await input.fill('下楼时明显')
  await input.press('Enter')
  await checkNoMap()
  assert.ok(await button('膝盖疼').evaluate(el => el === document.activeElement))
  await button('其他部位').click()
  await map.waitFor()
  assert.ok(await button('确认部位').isDisabled())
  await button('关闭人体图').click()
  assert.equal(await input.inputValue(), '下楼时明显')
  await button('持续时间').click()
  await button('持续两三天').click()
  await button('膝盖疼').click()
  assert.equal(await input.inputValue(), '膝盖疼，下楼时明显')
  await page.getByText('已选膝部', { exact: true }).waitFor()
  await checkNoMap()
  assert.ok(await button('发送').isEnabled())
  await button('修改部位').click()
  await map.getByRole('button', { name: '移除 膝' }).waitFor()
  assert.equal(await map.locator('.p-map__preview b').innerText(), '膝盖疼，下楼时明显，持续两三天。')
  await button('确认部位').click()
  await button('重选症状').click()
  assert.equal(await input.inputValue(), '下楼时明显')
  await button('腰背酸痛').click()
  assert.equal(await input.inputValue(), '腰背酸痛，下楼时明显')
  assert.equal(state.message, undefined)
  await button('发送').click()
  await page.locator('.p-composer__ctxnote').waitFor()
  assert.deepEqual(state.message, { content: '腰背酸痛，下楼时明显，持续两三天。', parts: ['腰', '背'] })
  assert.equal(await button('修改部位').count(), 0)
  await signOut(page)

  await button('膝盖疼').click()
  await button('带着症状去导诊').click()
  await signIn(page)
  assert.equal(await page.locator('.write-preferred').count(), 0)
  assert.equal(await input.inputValue(), '膝盖疼')
  await checkNoMap()
  await input.fill('我左膝盖疼了三天')
  assert.ok(await button('发送').isEnabled())
  await button('修改部位').click()
  assert.equal(await map.locator('.p-map__preview b').innerText(), '我左膝盖疼了三天')
  await button('确认部位').click()
  assert.equal(await input.inputValue(), '我左膝盖疼了三天')
  await input.fill('换成肩膀疼')
  assert.ok(await button('发送').isDisabled())
  await signOut(page)

  await button('咳嗽').click()
  await page.getByRole('banner').getByRole('link', { name: '预约挂号' }).click()
  await signIn(page)
  assert.equal(await page.locator('.write-preferred').count(), 0)
  assert.deepEqual(await quickNames(), ['咽喉', '胸口', '其他部位'])
  assert.ok(await button('发送').isDisabled())
  await input.press('Enter')
  await checkNoMap()
  await button(mobile ? '胸口' : '咽喉').click()
  await checkNoMap()
  assert.equal(await input.inputValue(), '咳嗽')
  assert.ok(await button('发送').isEnabled())
  await button('发送').click()
  await page.locator('.p-composer__ctxnote').waitFor()
  assert.deepEqual(state.message, { content: '咳嗽', parts: mobile ? ['胸口'] : ['咽', '喉'] })
  assert.equal(await page.locator('.p-composer__ctxchip').innerText(), mobile ? '胸口' : '咽喉')
  assert.equal(state.calls.filter(c => c === 'POST /api/chat/message').length, 2)
  assert.deepEqual(state.writes, [])
  await endCase(state)
}

// 首页和科室索引不提交主诉。登录也只解锁操作，仍需患者亲自发送。
async function visit(browser, url, mobile) {
  const state = await openPage(browser, url, mobile ? 390 : 1440, mobile ? 844 : 900, mobile, '')
  const { page, calls, writes } = state
  const button = name => page.getByRole('button', { name, exact: true })
  const banner = name => page.getByRole('banner').getByRole('link', { name, exact: true })
  const draft = page.locator('.p-composer__input')
  const drawer = page.getByRole('dialog', { name: '就诊菜单' })
  const go = async name => {
    await button('打开菜单').click()
    await drawer.getByRole('link', { name: new RegExp(name) }).click()
  }
  async function checkGate(label) {
    await page.locator('.p-login[open]').waitFor()
    if (label) assert.ok((await page.locator('.gate-lead').innerText()).includes(label))
    assert.equal(await draft.count(), 0, '游客不能提前挂载导诊工作区')
    assert.deepEqual(calls, [], '登录前不能读取患者数据或自动发起请求')
    await button('关闭登录窗口').click()
    await page.locator('.p-login').waitFor({state:'detached'})
  }
  const noOverflow = async () => assert.ok(await page.evaluate(() =>
    document.documentElement.scrollWidth <= document.documentElement.clientWidth
  ), '患者页面不能出现横向滚动条')
  const overview = page.locator('.choices')
  const routeTitle = page.locator('.p-hospital__title h3')
  assert.equal(await draft.count(), 0)
  assert.equal(await page.locator('.landing input, .landing textarea').count(), 0)
  assert.equal(await page.locator('header a[href="/records"],.site-menu a[href="/records"]').count(), 0)
  assert.equal(await page.locator('.visit-index [aria-pressed="true"]').count(), 0)
  assert.equal(await page.locator('.relation path,.dept-preview').count(), 0)
  if (!mobile) {
    await page.locator('.figure-stage canvas:not(.preparing)').waitFor()
    assert.equal(await page.locator('.site-pin:visible').count(), 5)
    await button('放大头部').click()
    await button('眼部').click()
    await page.getByRole('heading', { name: '眼部', exact: true }).waitFor()
    await button('全部部位').click()
    await button('咳嗽').click()
    await button('风湿免疫科').click()
    assert.equal(await page.locator('dialog[open]').count(), 0)
    assert.equal(await page.locator('.relation path').count(), 1)
    assert.equal(await overview.locator('h3').textContent(), '风湿免疫科')
    await overview.getByRole('button', { name: '先描述症状' }).click()
    await checkGate('风湿免疫科')
  } else {
    await banner('预约挂号').click()
    await checkGate()
  }
  if (mobile) {
    await page.locator('.no-model .body-poster').waitFor()
    await button('背面').click()
    await button('选择腰背').waitFor()
    await page.waitForFunction(() => document.querySelector('.body-poster')?.naturalWidth > 0)
    await button('正面').click()
    await button('选择腹部').click()
  } else {
    await page.locator('.figure-stage canvas:not(.preparing)').waitFor()
    await button('背面').click()
    await button('选择腰背').waitFor()
    await button('正面').click()
    await button('选择腹部').click()
  }
  await button('全部部位').waitFor()
  if (!mobile && await loseWebGL(page.locator('.figure-stage canvas'))) {
    await page.locator('.no-model .body-poster').waitFor()
    assert.equal(await button('选择腹部').getAttribute('aria-pressed'), 'true')
    await button('上腹').waitFor()
  }
  await noOverflow()
  assert.equal(await page.evaluate(() => performance.getEntriesByType('resource')
    .some(entry => /\/(HospitalGuide|viewer)-/.test(entry.name))), false)
  await banner('预约挂号').click()
  await checkGate('腹部')
  await button('全部部位').waitFor()
  await go('症状索引')
  await page.waitForURL(url + '#symptoms')
  await button('膝盖疼').click()
  if (!mobile) assert.equal(await page.locator('.relation path').count(), 2)
  assert.equal(await page.locator('[data-dept][aria-pressed="true"]').count(), 0)
  if (!mobile) assert.equal(await overview.locator('h3').innerText(), '膝盖疼')
  await button('查看骨科的 3D 路线').click()
  assert.equal(await routeTitle.innerText(), '骨科')
  await closeGuide(page)
  assert.equal(await page.locator('[data-dept][aria-pressed="true"]').count(), 0, '查看路线不能关注科室')
  await button(mobile ? '选择风湿免疫科' : '风湿免疫科').click()
  assert.equal(await overview.locator('h3').textContent(), '风湿免疫科')
  assert.equal(await page.locator('dialog[open]').count(), 0)
  if (!mobile) {
    assert.equal(await page.locator('.relation path').count(), 1)
    assert.equal(await button('风湿免疫科').getAttribute('aria-pressed'), 'true')
  }
  await noOverflow()
  await overview.getByRole('button', { name: '查看 3D 路线' }).click()
  assert.equal(await routeTitle.innerText(), '风湿免疫科')
  await closeGuide(page)
  assert.equal(page.url(), url + '#symptoms')
  await overview.getByRole('button', { name: '带着症状去导诊' }).click()
  await checkGate('膝盖疼')
  await button('咳嗽').click()
  await overview.getByRole('button', { name: '清除选择' }).click()
  assert.equal(await page.locator('.visit-index [aria-pressed="true"]').count(), 0)
  await button('咳嗽').click()
  await banner('预约挂号').click()
  await checkGate('咳嗽')
  await go('就诊指南')
  await button('01 选择部位').click()
  assert.equal(await button('01 选择部位').getAttribute('aria-expanded'), 'true')
  for (const entry of ['.mast nav', '.menu-pages', '#visit-guide', '.foot-links']) {
    const link = page.locator(entry).getByText('走进医院', { exact: true })
    assert.equal(await link.getAttribute('href'), '/clinic', entry + ' 应直达完整院区页')
  }
  if (mobile) await go('走进医院')
  else await banner('走进医院').click()
  await page.waitForURL(url + 'clinic')
  await page.locator('.campus .map-art').waitFor()
  assert.equal(await page.locator('.mast nav [aria-current="page"]').innerText(), '走进医院')
  assert.equal(await page.evaluate(() => window.scrollY), 0)
  assert.equal(await page.locator('.landing, .site-menu[open]').count(), 0)
  // 既有书签仍能进入首页的院区简介及五步导览。
  await page.goto(url + '#clinic')
  await page.locator('#visit-clinic').waitFor()
  assert.equal(await page.locator('.landing').count(), 1)
  assert.equal(await page.locator('#visit-clinic .painting img').count(), 2)
  assert.equal(await page.locator('.journey li').count(), 5)
  assert.equal(await page.locator('.journey-display').evaluate(el=>getComputedStyle(el).position),'static',
    '开启减少动态效果时不固定滚动区')
  await page.locator('.places button').click()
  await page.locator('dialog.p-hospital').waitFor()
  await closeGuide(page)
  await page.waitForURL(url + '#clinic')
  await page.getByRole('link',{name:'院内空间与常见问题'}).click()
  await page.waitForURL(url + 'clinic')
  await button('04 院内服务').click()
  await page.getByRole('button', { name: /走进院内空间/ }).click()
  await page.waitForURL(url + 'clinic#spaces')
  await button('02 电梯厅').click()
  assert.equal(await button('02 电梯厅').getAttribute('aria-expanded'), 'true')
  await page.keyboard.press('ArrowRight')
  assert.equal(await button('03 候诊区').getAttribute('aria-expanded'), 'true')
  const questions = page.locator('.qa-list h3 button')
  await questions.nth(1).click()
  assert.equal(await questions.first().getAttribute('aria-expanded'), 'false')
  assert.equal(await page.locator('#answer-1').getAttribute('aria-hidden'), 'false')
  await noOverflow()
  await button('03 急诊楼').click()
  await page.getByRole('button', { name: /查看急诊楼/ }).click()
  await page.waitForURL(url + 'departments?building=emergency')
  const search = page.getByRole('searchbox', { name: '搜索科室或位置' })
  await search.fill('１２Ｆ')
  const entries = page.locator('.entries article')
  assert.equal(await entries.count(), 1)
  assert.match(await entries.first().innerText(), /急诊病房/)
  await button('查看急诊病房的 3D 位置').click()
  assert.equal(await routeTitle.innerText(), '急诊病房')
  await closeGuide(page)
  assert.equal(await search.inputValue(), '１２Ｆ')
  assert.deepEqual(calls, [])
  await button('全部').click()
  await search.fill('耳鼻喉科')
  await button('耳鼻咽喉科预约挂号').click()
  await checkGate('耳鼻咽喉科')
  assert.equal(await search.inputValue(), '耳鼻喉科')
  await button('耳鼻咽喉科预约挂号').click()
  await signIn(page)
  await page.waitForURL(url + 'chat')
  assert.equal(await draft.inputValue(), '', '只查科室不应自动带入示例症状')
  assert.match(await page.locator('.write-preferred').innerText(), /耳鼻咽喉科/)
  assert.deepEqual((await page.locator('.quick-list button').allInnerTexts()).map(s => s.trim()), ['咳嗽', '鼻塞', '其他部位'])
  await button('移除关注科室').click()
  await button('换一批').waitFor()
  await noOverflow()

  // 从目录登录后回退不能显示导航页，也不能丢失工作区内的草稿。
  await draft.fill('尚未发送的补充')
  await page.goBack()
  await page.waitForURL(url + 'chat')
  assert.equal(await page.locator('.mast, .landing').count(), 0)
  assert.equal(await draft.inputValue(), '尚未发送的补充')
  await draft.fill('')
  await button('点选人体图').click()
  const detail = page.locator('.p-map__box')
  const knee = '正面 左膝'
  const selected = name => detail.getByRole('button',{ name, exact:true }).getAttribute('aria-pressed')
  await button(knee).click()
  await checkUprightFigure(page)
  if (mobile) assert.equal(await detail.locator('.p-map__bd').evaluate(el => el.scrollTop), 0, '单选膝部不应滚走正背面切换按钮')
  assert.equal(await selected(knee), 'true')
  await button('确认部位').click()
  assert.equal(await draft.inputValue(), '左膝不舒服。')
  await button('修改部位').click()
  await button('全部清空').click()
  assert.ok(await detail.evaluate(el => el.contains(document.activeElement)), '清空后焦点应留在人体图弹窗中')
  await page.keyboard.press('Escape')
  await detail.waitFor({ state: 'detached' })
  assert.ok(await button('修改部位').evaluate(el => document.activeElement === el), '关闭后焦点应回到修改部位入口')
  assert.equal(await draft.inputValue(), '左膝不舒服。', '取消未确认的清空操作应保留草稿')
  await button('修改部位').click()
  if (mobile) await detail.getByRole('tab', { name: '背面' }).click()
  assert.equal(await selected('背面 左膝'), 'true')
  await checkUprightFigure(page)
  await button('确认部位').click()
  await button('持续时间').click()
  await button('持续两三天').click()
  await draft.fill('左膝不舒服。额外的补充')
  await openRail(page)
  await page.locator('.rail-new').click()
  assert.equal(await draft.inputValue(), '')
  await openRail(page)
  await page.locator('.recent-items button').filter({hasText:'草稿'}).click()
  assert.equal(await draft.inputValue(), '左膝不舒服。额外的补充')
  assert.ok(await button('持续两三天').isVisible())
  await openRail(page)
  state.candidates = [
    { id: 'test-allergy', op: 'add', field: 'allergy', value: '花粉' },
    { id: 'other-allergy', op: 'add', field: 'allergy', value: '尘螨' }
  ]
  await button('健康档案').click()
  const profile = page.getByRole('dialog', { name: '健康档案' })
  await profile.locator('.p-hp__foot').waitFor()
  const choice = name => profile.getByRole('button', { name, exact: true })
  // 先留一项未保存的改动，再接受候选。回读新版本后两项要能一起保存。
  await choice('女').click()
  await profile.getByRole('tab', { name: /待确认/ }).click()
  const refresh = page.waitForResponse(r => r.url().endsWith('/api/profile') && r.request().method() === 'GET')
  await profile.getByRole('article').filter({ hasText: '花粉' }).getByRole('button', { name: '接受', exact: true }).click()
  await refresh
  await profile.getByRole('tab', { name: /我的资料/ }).click()
  await choice('保存').click()
  await profile.locator('.p-hp__saved').waitFor()
  assert.equal(state.profileWrites[0].revision, 1)
  assert.equal(state.profile.gender, 'female')
  assert.deepEqual(state.profile.allergyTags, ['花粉'])

  // 模拟另一页新增过敏项。旧页点保存并关闭时应保留草稿，不显示上一次的成功提示。
  await profile.getByText('有 1 条健康信息待确认').waitFor()
  state.profile.allergyTags.push(state.candidates.shift().value)
  state.profile.revision++
  await choice('男').click()
  await choice('关闭健康档案').click()
  await choice('保存并关闭').click()
  await profile.getByRole('alert').filter({ hasText: '档案已更新' }).waitFor()
  assert.equal(state.profileWrites[1].revision, 2)
  assert.equal(await choice('男').getAttribute('aria-pressed'), 'true')
  assert.equal(await profile.locator('.p-hp__saved').count(), 0)
  assert.equal(state.profile.gender, 'female')
  await choice('撤销改动').click()
  await profile.getByText('尘螨', { exact: true }).waitFor()
  assert.equal(await profile.getByText(/条健康信息待确认/).count(), 0)
  await profile.getByRole('tab', { name: /待确认/ }).click()
  await profile.getByText('暂时没有待确认的内容').waitFor()
  await profile.getByRole('tab', { name: /我的资料/ }).click()
  await choice('男').click()
  await choice('保存').click()
  await profile.locator('.p-hp__saved').waitFor()
  assert.equal(state.profileWrites[2].revision, 3)
  assert.deepEqual(state.profile.allergyTags, ['花粉', '尘螨'])
  await button('关闭健康档案').click()
  await profile.waitFor({ state: 'hidden' })
  assert.equal(await draft.inputValue(), '左膝不舒服。额外的补充')
  assert.ok(await button('持续两三天').isVisible())
  assert.equal(await page.locator('.mast,.site-menu,.foot').count(), 0)
  await openRail(page)
  // 另一个标签页完成挂号。当前页初次加载时还没有这条记录，打开弹窗应主动读取。
  state.hasRecord = true
  await button('我的挂号').click()
  const bookedRow = page.locator('.consult-history .p-i').filter({ hasText: '测试信息' })
  await bookedRow.waitFor()
  assert.equal(await bookedRow.count(), 1)
  await bookedRow.click()
  await page.locator('.p-chat__lock').waitFor()
  assert.match(await page.locator('.p-chat__thread').innerText(), /测试信息/)
  await noOverflow()
  await openRail(page)
  await button('历史对话').click()
  await page.getByRole('searchbox', { name: '搜索咨询内容' }).fill('额外的补充')
  await page.locator('.draft-row').click()
  assert.equal(await draft.inputValue(), '左膝不舒服。额外的补充')
  assert.ok(!calls.includes('POST /api/chat/message'))
  assert.deepEqual(writes, [])

  await page.reload()
  await page.locator('.desk').waitFor()
  assert.equal(await draft.inputValue(), '')
  for (const publicPath of ['', '#symptoms', 'clinic#spaces', 'departments', 'preview', 'login', 'admin']) {
    await page.goto(url + publicPath)
    await page.waitForURL(url + 'chat')
    await page.locator('.desk').waitFor()
    assert.equal(await page.locator('.mast,.foot,.landing').count(), 0)
  }
  await page.goto(url + 'records')
  await page.locator('.consult-history[open]').waitFor()
  await button('关闭记录').click()
  await page.waitForURL(url + 'chat')
  // 会话过期清除旧账号内容，重新认证不恢复旧的 3D 浮层。
  await draft.fill('仅旧账号可见的测试草稿')
  state.expireDirectory = true
  await openGuide(page)
  await page.waitForURL(u => u.pathname === '/login')
  await signIn(page)
  assert.equal(await draft.inputValue(), '')
  assert.equal(await page.locator('.write-preferred').count(), 0)
  await page.waitForURL(url + 'chat')
  assert.equal(await page.locator('dialog.p-hospital').count(), 0)
  await signOut(page)
  await page.waitForURL(url)
  assert.equal(await page.locator('.landing.zoomed').count(), 0)
  assert.equal(calls.filter(key=>key==='POST /api/auth/logout').length,1)
  assert.ok(!calls.includes('POST /api/chat/message'))
  assert.deepEqual(writes, [])
  await endCase(state)
}

// 公共首页与登录后的功能页不能因其他标签页或浏览器历史而串用身份。
async function workspace(browser, url) {
  const state = await openPage(browser, url, 1280, 720, true)
  const { page } = state
  const other = await page.context().newPage()
  other.setDefaultTimeout(10000)
  await other.goto(url + 'clinic')
  await other.locator('.mast').waitFor()
  const button = name => page.getByRole('button', { name, exact: true })
  const input = page.locator('.p-composer__input')
  await button('选择腹部').click()
  await button('上腹').click()
  await page.locator('.mast .book-now').click()
  await signIn(page)
  await other.locator('.desk').waitFor()
  assert.equal(await other.locator('.mast').count(), 0)
  assert.equal(await other.locator('.p-composer__input').inputValue(), '')
  assert.equal(await input.inputValue(), '上腹不舒服。')
  await button('收起侧栏').click()
  await page.locator('.rail.is-small').waitFor()
  await button('展开侧栏').click()
  await button('持续时间').click()
  await button('持续两三天').click()
  await input.fill('我自己输入的症状')
  assert.ok(await button('发送').isDisabled(), '改掉首页带入的部位后，纯文字和时长不能单独发起问诊')
  for (const [width, height] of [[320, 568], [390, 844], [568, 320], [768, 600], [820, 820], [1024, 768], [1440, 900]]) {
    await page.setViewportSize({ width, height })
    await button(width <= 800 ? '打开侧栏' : '收起侧栏').waitFor()
    await page.locator('.p-composer__send').scrollIntoViewIfNeeded()
    for (const css of ['.desk', '.p-composer__box', '.write-bottom', '.p-composer__send']) {
      const box = await page.locator(css).boundingBox()
      assert.ok(box.x >= -1 && box.x + box.width <= width + 1, width + 'px 下控件溢出 ' + css)
    }
    if (width === 568) {
      await button('点选人体图').click()
      await page.locator('.p-map__tabs').waitFor()
      const body = await page.locator('.p-map__face .p-body').boundingBox()
      const panel = await page.locator('.p-map__bd').boundingBox()
      assert.ok(body.y >= panel.y && body.y + body.height <= panel.y + panel.height, '横屏应完整显示人体图')
      await button('关闭人体图').click()
      await button('持续两三天').click()
      const list = await page.locator('.time-list').boundingBox()
      const frame = await page.locator('.start-frame').boundingBox()
      assert.ok(list.y >= frame.y && list.y + list.height <= frame.y + frame.height, '横屏时间选项不可被裁切')
      await button('一周以上').click()
      await button('一周以上').click()
      await button('持续两三天').click()
    }
    assert.ok(await page.locator('.write-bottom').evaluate(el => el.scrollWidth <= el.clientWidth + 1), '输入工具栏溢出 ' + width)
    if (width <= 800) {
      await openRail(page)
      await page.keyboard.press('Escape')
      await page.locator('.rail[inert]').waitFor({ state: 'attached' })
    }
  }
  assert.equal(await input.inputValue(), '我自己输入的症状')
  assert.equal(state.message, undefined)
  await input.dispatchEvent('keydown', { key: 'Enter', isComposing: true })
  assert.equal(await page.locator('.p-map__box').count(), 0, '输入法选词时不打开人体图')
  await input.press('Enter')
  await page.getByRole('dialog', { name: '选择不适部位' }).waitFor()
  assert.ok(await button('确认部位').isDisabled())
  await button('关闭人体图').click()
  assert.equal(await input.inputValue(), '我自己输入的症状')
  assert.ok(await button('发送').isDisabled())
  await button('点选人体图').click()
  await button('正面 左膝').click()
  await button('确认部位').click()
  assert.equal(await input.inputValue(), '左膝不舒服。我自己输入的症状')
  assert.ok(await button('发送').isEnabled())
  await input.fill('左膝走路疼，晚上更明显')
  assert.ok(await button('发送').isEnabled(), '保留原部位改写感受，无需重选')
  assert.equal(state.message, undefined, '选好部位仅更新草稿，等待患者确认发送')
  await input.press('Enter')
  await page.locator('.p-card__alert').waitFor()
  assert.deepEqual(state.message, { content: '左膝走路疼，晚上更明显，持续两三天。', parts: ['左膝'] })
  await page.setViewportSize({ width: 320, height: 568 })
  await button('打开侧栏').waitFor()
  await input.fill('补充'.repeat(250))
  const counter = await page.locator('.char-count').boundingBox()
  const textBox = await input.boundingBox()
  assert.ok(counter.x >= textBox.x + textBox.width, '追问字数不能覆盖输入区')
  await openRail(page)
  await page.locator('.rail-new').click()
  await input.fill('新的主诉')
  assert.ok(await button('发送').isDisabled(), '新的咨询不能沿用上次的部位')
  await other.locator('.p-composer__input').fill('旧账号不应保留的文字')
  await signOut(page)
  await other.locator('.landing').waitFor()
  assert.equal(await other.locator('.desk,.p-composer__input').count(), 0)
  await other.close()
  await endCase(state)
}

async function patientSignup(browser, url) {
  const state = await openPage(browser, url, 390, 844, true)
  const { page } = state
  await page.getByRole('button', { name: '咳嗽', exact: true }).click()
  await page.locator('.mast .book-now').click()
  const gate = page.locator('.p-login[open]')
  await gate.locator('#u').click()
  for (const id of ['u', 'p']) {
    const input = gate.locator('#' + id)
    assert.ok(await input.evaluate(el => document.activeElement === el &&
      getComputedStyle(el).outlineStyle === 'none' && getComputedStyle(el.parentElement).boxShadow !== 'none'
    ), '登录输入框只保留外层焦点提示')
    await page.keyboard.press('Tab')
  }
  assert.ok(await gate.getByRole('button', { name: '显示密码' }).evaluate(el =>
    document.activeElement === el && getComputedStyle(el).outlineStyle !== 'none'), '键盘操作时按钮需要焦点提示')
  await gate.locator('.p-login__submit').click()
  assert.match(await gate.getByRole('alert').innerText(), /请输入用户名/)
  assert.deepEqual(state.calls, [])
  assert.equal(await page.evaluate(() => performance.getEntriesByType('resource')
    .some(entry => /\/(Chat|AdminLayout|HospitalGuide)-/.test(entry.name))), false)
  assert.equal(await gate.locator('.gate-kicker').count(), 0)
  assert.equal(await gate.getByRole('heading', { name: '登录医向导', exact: true }).count(), 1)
  await gate.getByRole('button', { name: '注册账号' }).click()
  await gate.getByRole('heading', { name: '注册账号', exact: true }).waitFor()
  assert.equal(await gate.locator('#u').getAttribute('placeholder'), '2–32 个字符')
  await gate.locator('#u').fill('a')
  await gate.locator('#p').fill('123456')
  await gate.locator('.p-login__submit').click()
  assert.match(await gate.getByRole('alert').innerText(), /2–32/)
  await gate.locator('.p-login__optional').click()
  await gate.locator('#n').fill('测试')
  await signIn(page)
  assert.ok(state.calls.includes('POST /api/auth/register'))
  assert.equal(await page.locator('.p-composer__input').inputValue(), '咳嗽')
  assert.equal(state.message, undefined, '注册后应当等待患者确认发送')
  assert.deepEqual(state.writes, [])
  await endCase(state)
}

async function adminEntry(browser, url) {
  const state = await openPage(browser, url, 1280, 800, false, 'admin/depts')
  const { page } = state
  await page.waitForURL(u => u.pathname === '/login' && u.searchParams.get('redirect') === '/admin/depts')
  assert.equal(await page.locator('.desk,.a-side').count(), 0)
  await signIn(page)
  assert.equal(page.url(), url + 'chat', '患者登录不能沿管理端深链接进入后台')
  assert.ok(state.calls.every(key => !key.includes('/api/admin/')))
  await signOut(page)
  state.calls.length = 0
  state.admin = true
  await page.goto(url + 'admin/login?redirect=/admin/depts')
  await page.waitForURL(u => u.pathname === '/login' && u.searchParams.get('redirect') === '/admin/depts')
  async function signInAsAdmin() {
    await page.locator('#u').fill('staff_test')
    await page.locator('#p').fill('test_input')
    await page.locator('.p-login__submit').click()
  }
  await signInAsAdmin()
  await page.waitForURL(url + 'admin/depts')
  await page.locator('.dm-toolbar').waitFor()
  assert.equal(await page.title(), '科室管理 · 医向导')
  assert.ok(!state.calls.includes('GET /api/records/sessions'))
  assert.equal(await page.evaluate(() => performance.getEntriesByType('resource')
    .some(entry => /\/(Chat|HospitalGuide)-/.test(entry.name))), false)
  await page.locator('.a-side__user-btn').click()
  await page.getByText('退出登录', { exact: true }).click()
  await page.getByRole('button', { name: '退出', exact: true }).click()
  await page.waitForURL(url + 'login')
  await page.locator('.p-login[open]').waitFor()
  assert.equal(await page.evaluate(() => localStorage.getItem('token')), null)
  // 与患者相同的首页「预约挂号」入口。后台账号不应进入对话或携带所选部位。
  state.calls.length = 0
  await page.getByRole('button', { name: '关闭登录窗口' }).click()
  await page.waitForURL(url)
  await page.getByRole('button', { name: '选择脚部' }).click()
  await page.getByRole('banner').getByRole('link', { name: '预约挂号' }).click()
  await signInAsAdmin()
  await page.waitForURL(url + 'admin/dashboard')
  await page.locator('.a-side').waitFor()
  assert.equal(await page.title(), '数据看板 · 医向导')
  assert.equal(await page.locator('.mast,.desk,.p-login').count(), 0)
  assert.ok(!state.calls.some(key => /\/api\/(chat|records)\//.test(key)))
  await endCase(state)
}

// 直接点击人体轮廓，不能只验证标签按钮。三维图与静态图共用同一组全身坐标。
async function figureZoom(browser, url, mobile, noGPU) {
  const state = await openPage(browser, url, mobile ? 390 : 1265, mobile ? 844 : 712, noGPU)
  const { page } = state
  const stage = page.locator('.landing .figure-stage')
  const button = name => page.getByRole('button', { name, exact: true })
  await page.locator(noGPU ? '.no-model .body-poster' : '.figure-stage canvas:not(.preparing)').waitFor()
  const paint = () => page.evaluate(() => new Promise(done => requestAnimationFrame(() => requestAnimationFrame(() => done()))))
  const tap = async (x, y, zone) => {
    const rect = await stage.boundingBox()
    const dx = rect.x + rect.width * (rect.width < 540 ? 0.5 : 0.46) + x * rect.height / 18.45
    const dy = rect.y + rect.height * (0.5 - (y + 0.12) / 18.45)
    if (mobile) await page.touchscreen.tap(dx, dy)
    else await page.mouse.click(dx, dy)
    await page.locator('.figure-stage[data-zone="' + zone + '"]').waitFor()
    await paint()
    assert.equal(await stage.getAttribute('data-zone'), zone, '一次触摸只能选择一级部位')
  }
  await paint()
  await tap(0.1, 7.44, 'head')
  if (!mobile) {
    const pins = await stage.locator('.site-pin:visible span').evaluateAll(elements =>
      elements.map(el => el.getBoundingClientRect().toJSON())
    )
    assert.equal(pins.length, 6)
    const bounds = await stage.boundingBox()
    assert.ok(pins.every(rect => rect.y >= bounds.y && rect.bottom <= bounds.y + bounds.height &&
      rect.x >= bounds.x && rect.right <= bounds.x + bounds.width), '头部标签应随镜头重排')
    assert.ok(pins.every((rect, i) => pins.slice(i + 1).every(other =>
      rect.top >= other.bottom || rect.bottom <= other.top || rect.left >= other.right || rect.right <= other.left
    )), '头部标签不应重叠')
  }
  // 放大后直接点击眼睛。点击左侧标签可退一级，Escape 返回全身。
  const box = await stage.boundingBox()
  const scale = Math.min(box.height / 3.12, box.width / (mobile ? 3.06 : 3.65))
  const eyeX = box.x + box.width * (mobile ? 0.5 : 0.46) + 0.56 * scale
  const eyeY = box.y + box.height / 2 - 0.40 * scale
  if (mobile) await page.touchscreen.tap(eyeX, eyeY)
  else await page.mouse.click(eyeX, eyeY)
  await page.locator('.figure-stage[data-zone="eye"]').waitFor()
  assert.equal(await button('眼部').getAttribute('aria-pressed'), 'true')
  if (!mobile) {
    // 悬停在另一部位时同步提示列表，保留已选部位。左侧标签不能在按下时跳到右侧。
    await button('定位额头').hover()
    assert.ok(await button('额头').evaluate(el => +getComputedStyle(el).fontWeight >= 600))
    assert.equal(await button('定位额头').getAttribute('aria-pressed'), 'false')
    assert.equal(await button('定位眼部').getAttribute('aria-pressed'), 'true')
    for (const [name, key] of [['耳部', 'ear'], ['眼部', 'eye'], ['嘴唇', 'mouth']]) {
      await button('定位' + name).click()
      assert.equal(await stage.getAttribute('data-zone'), key)
    }
  }
  await button('返回头部').click()
  if (!mobile && !noGPU) {
    await paint()
    const x = box.x + box.width * 0.27
    const y = box.y + box.height * 0.45
    await page.mouse.move(x, y)
    await page.mouse.down()
    await page.mouse.move(x + box.width / 2, y, { steps: 6 })
    await page.mouse.up()
    await paint()
    assert.equal(await button('背面').getAttribute('aria-pressed'), 'true')
    assert.equal(await stage.locator('.site-pin:visible').count(), 0, '转到后脑后应保留角度并隐藏五官标记')
    await page.mouse.click(eyeX, eyeY)
    assert.equal(await stage.getAttribute('data-zone'), 'head', '不能隔着后脑点中五官')
  }
  await page.keyboard.press('Escape')
  await button('选择脚部').waitFor()
  // 三维手臂和静态正面角度不同，图中左侧的掌心不能落到指缝里。
  await button('选择手臂').click()
  await paint()
  const arms = await stage.boundingBox()
  const armScale = Math.min(arms.height / 8.67, arms.width / 11.36)
  const palmX = arms.x + arms.width * (mobile ? 0.5 : 0.46) - (noGPU ? 3.8 : 3.65) * armScale
  const palmY = arms.y + arms.height / 2 + 2.27 * armScale
  if (mobile) await page.touchscreen.tap(palmX, palmY)
  else await page.mouse.click(palmX, palmY)
  await page.locator('.figure-stage[data-zone="hand"]').waitFor()
  await button('全部部位').click()
  await paint()
  if (!mobile) {
    await button('选择腰背').click()
    await button('定位腰部').click()
    assert.equal(await stage.getAttribute('data-zone'), 'waist')
    await button('选择腰背').click()
    assert.equal(await stage.getAttribute('data-zone'), 'back')
    await button('选择腰背').click()
    assert.equal(await stage.getAttribute('data-zone'), '')
    await button('正面').click()
    await paint()
  }
  await tap(-1.24, -8.37, 'foot')
  await button('全部部位').click()
  await paint()
  await tap(1.49, -8.37, 'foot')
  if (mobile) await button('脚趾').click()
  else {
    await button('定位脚踝').click()
    assert.equal(await stage.getAttribute('data-zone'), 'ankle')
    await button('定位脚趾').click()
  }
  assert.equal(await stage.getAttribute('data-zone'), 'toes')
  assert.deepEqual(state.calls, [])
  await page.getByRole('banner').getByRole('link', { name: '预约挂号' }).click()
  await page.locator('.p-login[open]').waitFor()
  assert.match(await page.locator('.gate-lead').innerText(), /脚趾/)
  await signIn(page)
  assert.equal(await page.locator('.p-composer__input').inputValue(), '脚趾不舒服。')
  assert.equal(state.message, undefined)
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/chat/message')),
    page.locator('.p-composer__send').click()
  ])
  assert.deepEqual(state.message, { content: '脚趾不舒服。', parts: ['脚'] })
  await endCase(state)
}

// 使用正常动效的真实滚动与旋转，不能只在 reduced-motion 下验收最终静态帧。
async function motion(browser, url) {
  const state = await openPage(browser, url, 1440, 900, false, '')
  const { page } = state
  const button = name => page.getByRole('button', { name, exact: true })
  // 竖屏平板上，手部等靠近边缘的标注也必须完整显示。
  await page.setViewportSize({ width: 834, height: 1112 })
  await page.locator('.figure-stage canvas:not(.preparing)').waitFor()
  for (const label of ['手臂', '头部', '腿部', '脚部', '腰背']) {
    await button('选择' + label).click()
    await page.waitForFunction(() => {
      const stage = document.querySelector('.figure-stage').getBoundingClientRect()
      return Array.from(document.querySelectorAll('.site-pin')).every(pin => {
        const b = pin.getBoundingClientRect()
        return (
          !b.width ||
          (b.left >= stage.left && b.right <= stage.right && b.top >= stage.top && b.bottom <= stage.bottom)
        )
      })
    })
  }
  await button('全部部位').click()
  await button('正面').click()
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.emulateMedia({ reducedMotion: 'no-preference' })
  const canvas = page.locator('.figure-stage canvas:not(.preparing)')
  await canvas.waitFor()
  const rect = await canvas.boundingBox()
  const y = rect.y + rect.height * 0.45
  await page.mouse.move(rect.x + rect.width * 0.27, y)
  await page.mouse.down()
  await page.mouse.move(rect.x + rect.width * 0.76, y, { steps: 8 })
  await page.locator('.figure-stage.turning').waitFor()
  assert.equal(await button('放大头部').evaluate(el => getComputedStyle(el).pointerEvents), 'none')
  await page.mouse.up()
  await button('放大腰背').waitFor()
  assert.equal(await button('背面').getAttribute('aria-pressed'), 'true')
  assert.equal(await page.locator('.zoomed').count(), 0, '拖动不应误选部位')
  await button('正面').click()
  await button('放大躯干').click()
  await button('腹部').click()
  await button('上腹').click()
  await page.getByRole('heading', { name: '上腹' }).waitFor()

  await page.setViewportSize({ width: 1920, height: 920 })
  const header = page.getByRole('banner')
  await header.getByRole('link', { name: '预约挂号' }).click()
  await page.locator('.p-login[open]').waitFor()
  assert.match(await page.locator('.gate-lead').innerText(), /上腹/)
  await button('关闭登录窗口').click()
  await page.setViewportSize({ width: 1440, height: 900 })
  await button('全部部位').click()
  await page.mouse.move(4, 4)

  const panels = page.locator('.stories')
  await panels.scrollIntoViewIfNeeded()
  await panels.locator('.progress-line').waitFor()
  const showing = await panels.locator('[aria-expanded=true]').getAttribute('aria-label')
  await page.waitForFunction(
    name => document.querySelector('.stories [aria-expanded=true]')?.getAttribute('aria-label') !== name,
    showing
  )
  await button('02 对话挂号').focus()
  await page.keyboard.press('ArrowRight')
  assert.equal(await button('03 院内带路').getAttribute('aria-expanded'), 'true')
  await page.keyboard.press('Tab')

  for (const [width, height] of [
    [1440, 900],
    [390, 844]
  ]) {
    await page.setViewportSize({ width, height })
    const art = page.locator('.painting')
    const setTop = async percent =>
      art.evaluate((el, p) => {
        scrollTo(0, scrollY + el.getBoundingClientRect().top - innerHeight * p)
      }, percent)
    const wipe = async (min, max) =>
      page.waitForFunction(
        ([lo, hi]) => {
          const root = document.querySelector('#visit-clinic')
          const at = parseFloat(root.style.getPropertyValue('--wipe'))
          return at >= lo && at <= hi
        },
        [min, max]
      )
    await setTop(0.83)
    await wipe(0, 40)
    await setTop(0.49)
    await wipe(30, 90)
    const [grey, color] = await art.locator('img').evaluateAll(images =>
      images.map(el => {
        const { x, y, width, height } = el.getBoundingClientRect()
        return {
          x,
          y,
          width,
          height,
          filter: getComputedStyle(el).filter,
          clip: getComputedStyle(el).clipPath
        }
      })
    )
    assert.match(grey.filter, /grayscale/)
    assert.notEqual(grey.clip, 'none')
    assert.notEqual(color.clip, 'none')
    for (const key of ['x', 'y', 'width', 'height']) assert.equal(grey[key], color[key])
    await setTop(-0.19)
    await wipe(99, 100)
    await setTop(0.83)
    await wipe(0, 40)
    const journey = page.locator('.journey')
    const show = async fraction =>
      journey.evaluate((el, at) => {
        const b = el.getBoundingClientRect()
        scrollTo(0, scrollY + b.top + at * (b.height - innerHeight))
      }, fraction)
    await show(0.5)
    await page.waitForFunction(() => {
      const lines = document.querySelectorAll('.journey li')
      return (
        +lines[2].style.getPropertyValue('--clarity') === 1 &&
        +lines[4].style.getPropertyValue('--clarity') === 0
      )
    })
    assert.equal(
      await page.locator('.journey-display').evaluate(el => getComputedStyle(el).position),
      'sticky'
    )
    await show(0.98)
    await page.waitForFunction(
      () => +document.querySelector('.journey-cta').style.getPropertyValue('--clarity') > 0.8
    )
    await show(0.27)
    await button('跳过流程动画').focus()
    await page.keyboard.press('Enter')
    assert.ok(await page.locator('.journey-cta button').evaluate(el => document.activeElement === el))
    assert.equal(await page.locator('dialog[open]').count(), 0)
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
  }
  assert.deepEqual(state.calls, [])
  await endCase(state)
}

async function explore(browser, url, noGPU) {
  const state = await openPage(browser, url, 390, 844, noGPU)
  const { page } = state
  // 游客始终从首页进入示意院区，不读取登录后科室接口。
  assert.equal(await page.evaluate(() => performance.getEntriesByType('resource')
    .some(entry => /\/(viewer|HospitalGuide)-/.test(entry.name))), false)
  if (noGPU) {
    await page.goto(url + '#hospital-demo')
    await page.locator('.p-scene__fallback').waitFor()
    await closeGuide(page)
    await page.goto(url + '#hospital')
    await page.locator('.p-scene__fallback').waitFor()
    await closeGuide(page)
    await page.waitForURL(url)
  }
  await openGuide(page)
  if (noGPU) {
    await page.getByRole('region', { name: '楼层索引' }).getByText('消化内科').click()
  } else {
    await page.locator('.p-scene__floors').waitFor()
    assert.equal(await page.locator('.p-scene__floors [aria-pressed="true"]').innerText(), '院区')
    const canvas = page.locator('.p-scene canvas')
    const before = await canvas.screenshot()
    await page.getByRole('button', { name: '向左旋转' }).click()
    await page.waitForFunction(() => new Promise(resolve => requestAnimationFrame(() => resolve(true))))
    assert.notDeepEqual(await canvas.screenshot(), before)
    await page.getByRole('button', { name: '正门' }).click()
    await page.getByRole('button', { name: '展开模型' }).click()
    assert.equal(await page.locator('.p-hospital aside').isVisible(), false)
    await page.keyboard.press('Escape')
    await page.locator('.p-hospital aside').waitFor()
    await page.getByRole('button', { name: '傍晚光照' }).click()
    await page.getByRole('button', { name: '重置视角' }).click()
    const button = name => page.getByRole('button', { name, exact: true })
    await button('急诊楼').click()
    await page.getByRole('searchbox').fill('急诊药房')
    await button('1F 急诊收费处与药房 急诊楼 1 层').waitFor()
    await page.getByRole('searchbox').fill('输液室')
    await button('2F 急门诊输液中心 急诊楼 2 层').waitFor()
    await page.getByRole('searchbox').fill('急诊病房')
    await page.locator('.p-hospital__list button').click()
    assert.match(await page.locator('.p-hospital__title p').innerText(), /急诊楼 12 层/)
    await button('自由行走').click()
    await page.getByText('从医院大门进入', { exact: true }).waitFor()
    const stick = page.locator('.p-walk__stick')
    const position = page.locator('.p-walk__plan g').last()
    const gate = await position.getAttribute('transform')
    const box = await stick.boundingBox()
    const touch = await page.context().newCDPSession(page)
    await touch.send('Input.dispatchTouchEvent', {
      type: 'touchStart', touchPoints: [{ x: box.x + box.width / 2, y: box.y + box.height * .2, id: 1 }]
    })
    await page.waitForFunction(start => document.querySelector('.p-walk__plan g:last-child')?.getAttribute('transform') !== start, gate)
    await touch.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    await touch.detach()
    assert.notEqual(await position.getAttribute('transform'), gate)
    await button('回到院门').click()
    await page.waitForFunction(start => document.querySelector('.p-walk__plan g:last-child')?.getAttribute('transform') === start, gate)
    await button('自动带路').click()
    await button('切换带路速度').click()
    await page.getByText('前往中央电梯', { exact: true }).waitFor({ timeout: 45000 })
    await button('暂停带路').click()
    await page.keyboard.down('w')
    await page.getByText('点击客梯门叫梯', { exact: true }).waitFor({ timeout: 14000 })
    await page.keyboard.up('w')
    await canvas.click()
    await page.getByText('走进电梯', { exact: true }).waitFor()
    await page.keyboard.down('w')
    await page.locator('.p-walk__lift').waitFor()
    await page.keyboard.up('w')
    assert.ok(await button('乘电梯到 1 层').isDisabled())
    assert.ok(await button('乘电梯到 15 层').isEnabled())
    await button('乘电梯到 12 层').click()
    await page.getByText('已到楼层，可走出电梯', { exact: true }).waitFor({ timeout: 23000 })
    assert.equal(await page.locator('.p-walk__lift strong').innerText(), '12F')
    await button('自动带路').click()
    await button('完成漫游').waitFor({ timeout: 20000 })
    assert.equal(await page.locator('.p-walk__guide strong').innerText(), '已到达急诊病房')
    await button('去下一科室').click()
    await page.getByText('已设起点，请再选一个目的科室', { exact: true }).waitFor()
    assert.ok(await button('从院门出发').isVisible())
    await page.getByRole('searchbox').fill('消化')
    await page.locator('.p-hospital__list button').click()
    const transfers = page.locator('.p-hospital__transfer button')
    assert.equal(await transfers.count(), 4)
    await page.setViewportSize({ width: 320, height: 660 })
    // 窄屏的四个换乘点保持在同一行，起点和终点均要避开楼栋栏并可点击。
    const transferTops = await transfers.evaluateAll(nodes => nodes.map(n => n.getBoundingClientRect().top))
    assert.ok(Math.max(...transferTops) - Math.min(...transferTops) < 2)
    await page.locator('.p-scene__pin.is-active').click({ trial: true })
    await button('查看出发楼层路线').click()
    assert.equal(await page.locator('.p-scene__wings [aria-pressed="true"]').innerText(), '急诊楼')
    await page.locator('.p-scene__pin.is-origin').click({ trial: true })
    await page.setViewportSize({ width: 390, height: 844 })
    await button('自由行走').click()
    await page.getByText('急诊楼 · 12F', { exact: true }).waitFor()
    await page.keyboard.press('Escape')
    await button('查看到达楼层路线').click()
    assert.equal(await page.locator('.p-walk').count(), 0)
    assert.equal(await page.locator('.p-hospital__transfer [aria-pressed="true"]').innerText(), '门诊楼2F')
    await button('近看科室').click()
    const lost = await loseWebGL(canvas)
    if (lost) await page.locator('.p-scene__fallback').waitFor()
  }
  assert.equal(await page.locator('.p-hospital__title h3').innerText(), '消化内科')
  assert.match(await page.locator('.p-hospital__title p').innerText(), /2 层/)
  await closeGuide(page)
  assert.equal(await page.evaluate(() => document.activeElement?.getAttribute('aria-label')), '打开菜单')
  assert.deepEqual(state.calls, [])
  await endCase(state)
}

async function consultationWithCard(browser, url, width, height) {
  const state = await openPage(browser, url, width, height, false, 'chat')
  const { page } = state
  await page.waitForURL(u => u.pathname === '/login' && u.searchParams.get('redirect') === '/chat')
  assert.deepEqual(state.calls, [])
  await signIn(page)
  const send = page.locator('.p-composer__send')
  const input = page.locator('.p-composer__input')
  assert.ok(await send.isDisabled())
  assert.ok(await input.isEnabled())
  // 新手引导：位于欢迎标题上方，互动试选、联动健康档案、随时跳过且不发请求
  const guideBtn = page.getByRole('button', { name: /新手引导/ })
  await guideBtn.waitFor()
  const guideBox = await guideBtn.boundingBox()
  const openingBox = await page.locator('.opening').boundingBox()
  assert.ok(guideBox.y + guideBox.height <= openingBox.y + 1, '新手引导按钮应位于欢迎区上方')
  await guideBtn.click()
  const tourDialog = page.locator('.p-tour__card')
  await tourDialog.getByText('步骤 1 / 5').waitFor()
  // 验证聚光灯镂空窗口真正透出底层快捷症状，未被不透明容器盖住
  const hitInSpot = await page.evaluate(() => {
    const el = document.querySelector('.quick-list button')
    if (!el) return null
    const r = el.getBoundingClientRect()
    const topEl = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)
    return { ok: !!topEl && (topEl === el || el.contains(topEl)), tag: topEl?.tagName, cls: topEl?.className }
  })
  assert.ok(hitInSpot?.ok, `新手引导聚光灯中心点应直接命中快捷按钮，实际命中: ${JSON.stringify(hitInSpot)}`)
  const tourBg = await page.locator('.p-tour').evaluate(el => getComputedStyle(el).backgroundColor)
  assert.equal(tourBg, 'rgba(0, 0, 0, 0)', '引导层容器自身背景必须完全透明')
  await tourDialog.getByRole('button', { name: '帮我点选「饭后胃胀」试试' }).click()
  assert.equal(await input.inputValue(), '饭后胃胀')
  await page.getByText('已选胃部', { exact: true }).waitFor()
  await tourDialog.getByRole('button', { name: '下一步' }).click()
  await tourDialog.getByText('步骤 2 / 5').waitFor()
  await tourDialog.getByRole('button', { name: '下一步' }).click()
  await tourDialog.getByText('步骤 3 / 5').waitFor()
  await tourDialog.getByRole('button', { name: '打开健康档案看看' }).click()
  await page.getByRole('dialog', { name: '健康档案' }).waitFor()
  assert.equal(await tourDialog.count(), 0, '打开健康档案时引导遮罩应自动避让')
  await page.getByRole('button', { name: '关闭健康档案' }).click()
  await tourDialog.getByText('步骤 3 / 5').waitFor()
  await tourDialog.getByRole('button', { name: '跳过引导' }).click()
  assert.equal(await tourDialog.count(), 0)
  assert.equal(await input.inputValue(), '', '跳过引导后应还原演示填入前的空草稿')
  assert.ok(!state.calls.includes('POST /api/chat/message'))
  await page.getByRole('button',{name:'咳嗽',exact:true}).click()
  assert.equal(await input.inputValue(), '咳嗽')
  assert.ok(await send.isDisabled(), '无明确部位的快捷症状仍需选择部位')
  assert.match(await page.locator('.opening h1').innerText(), /咳嗽时，哪里不舒服/)
  await page.getByRole('button',{name:'重选症状',exact:true}).click()
  await page.getByRole('button',{name:'饭后胃胀',exact:true}).click()
  await page.getByRole('button',{name:'持续时间'}).click()
  await page.getByRole('button',{name:'今天开始'}).click()
  assert.equal(await input.inputValue(), '饭后胃胀')
  assert.ok(!state.calls.includes('POST /api/chat/message'))
  await send.click()
  assert.equal(await page.locator('.p-card__alert').innerText(), '测试提醒')
  assert.equal(await page.locator('dialog.p-hospital').count(), 0)
  assert.deepEqual(state.message, { content: '饭后胃胀，今天开始。', parts: ['胃'] })
  const locations = page.locator('.p-bar__name small')
  await locations.first().waitFor()
  assert.deepEqual(await locations.allTextContents(), directory.slice(0, 3).map(d => d.location))
  return state
}

async function consult(browser, url, width, height) {
  const state = await consultationWithCard(browser, url, width, height)
  const { page } = state
  state.failDirectory = true
  await openGuide(page)
  const previewButton = page.getByRole('button', { name: '查看演示院区' })
  await previewButton.waitFor()
  await page.getByRole('button', { name: '重新加载', exact: true }).click()
  await page.locator('.p-hospital__title').waitFor()
  await closeGuide(page)
  state.failDirectory = true
  await openGuide(page)
  await previewButton.waitFor()
  const beforeDemo = state.calls.length
  await previewButton.click()
  await page.waitForURL(url => url.hash === '#hospital-demo')
  await page.locator('.p-hospital__title').waitFor()
  assert.match(await page.locator('.p-hospital header').innerText(), /参考莆田学院附属医院/)
  assert.equal(state.calls.length, beforeDemo)
  assert.deepEqual(state.writes, [])
  await closeGuide(page)
  const previousReads = state.calls.length
  await page.locator('button.p-bar').nth(1).click()
  const title = page.locator('.p-hospital__title h3')
  assert.equal(await title.innerText(), '普通外科')
  assert.equal(state.calls.length, previousReads)
  assert.equal(await page.locator('.p-scene__floors [aria-pressed="true"]').innerText(), '2F')
  await page.getByRole('button', { name: '设为起点' }).click()
  await page.locator('.p-hospital__list button').first().click()
  assert.equal(await title.innerText(), '消化内科')
  await page.getByRole('button', { name: '查看出发楼层路线' }).click()
  await page.locator('.p-scene__floors').waitFor()
  assert.equal(await page.locator('.p-scene__floors [aria-pressed="true"]').innerText(), '2F')
  await page.getByRole('button', { name: '全部科室' }).click()
  await page.locator('.p-hospital input').fill('其他院区')
  await page.locator('.p-hospital__list button').click()
  assert.match(await page.locator('.p-hospital__unmapped').innerText(), /无法核实.*其他院区 2 号楼/)
  assert.match(await page.locator('.p-hospital__title p').innerText(), /仅模拟/)
  assert.ok(await page.getByRole('button', { name: '自由行走' }).isVisible())
  await closeGuide(page)

  await page.locator('.p-conc__go').click()
  await page.locator('.p-dept').nth(2).click()
  assert.equal(await page.locator('dialog.p-hospital').count(), 0, '选择挂号科室不应自动启动 3D')
  const directoryCalls = () => state.calls.filter(c => c === 'GET /api/chat/depts').length
  const reads = directoryCalls()
  await page.locator('.p-reg__map').click()
  assert.equal(await title.innerText(), '全科医学科')
  await page.locator('.p-hospital__list button').first().click()
  await closeGuide(page)
  assert.equal(directoryCalls(), reads)
  assert.equal(await page.locator('.p-dept--on .p-dept__name').innerText(), '全科医学科')
  assert.deepEqual(state.writes, [])
  await page.locator('.p-reg__dockbtn').click()
  await page.locator('.p-conc__visit .p-map-link').click()
  assert.equal(await title.innerText(), '全科医学科')
  await closeGuide(page)
  assert.equal(state.calls.filter(c => c === 'GET /api/chat/register-status').length, 2)
  assert.deepEqual(state.writes, [{ recordId: 'test-record', deptId: 'c' }])
  assert.ok(await page.locator('.p-conc__visit .p-map-link').evaluate(el => el === document.activeElement))
  // 从已挂号的凭条重新进入时只读实际科室，地图里的选择不会再次提交。
  await page.goto(url + 'register?recordId=test-record')
  await page.locator('.p-reg__done').waitFor()
  assert.equal(await page.locator('dialog.p-hospital').count(), 0)
  await page.locator('.p-reg__map').click()
  assert.equal(await title.innerText(), '全科医学科')
  assert.equal(await page.locator('.p-hospital__title p').innerText(), '门诊楼 1 层 B 区')
  assert.equal(await page.locator('.p-scene__floors [aria-pressed="true"]').innerText(), '1F')
  await closeGuide(page)
  assert.deepEqual(state.writes, [{ recordId: 'test-record', deptId: 'c' }])
  assert.equal(state.calls.filter(c => c === 'POST /api/chat/register').length, 1)
  await endCase(state)
}

async function modifyAgentBooking(browser, url) {
  const state = await consultationWithCard(browser, url, 1024, 768)
  const { page } = state
  // 助手代挂第二推荐科室。两个入口均应定位实际科室，不用第一推荐科室或重复查询。
  state.agent = {
    recordId: card.recordId, deptId: 'b', deptName: '普通外科', location: directory[1].location,
    registerSource: 'agent', modifiable: true, isTop1: false
  }
  await page.locator('.p-composer__input').fill('请帮我挂普通外科')
  await page.locator('.p-composer__send').click()
  await page.locator('.p-booking__modify').waitFor()
  assert.deepEqual(state.message, { sessionId: 'test-session', content: '请帮我挂普通外科' }, '后续轮次不重复提交部位')
  assert.equal(await page.locator('dialog.p-hospital').count(), 0)
  const title = page.locator('.p-hospital__title h3')
  for (const entry of ['.p-booking__dept', '.p-conc__visit']) {
    await page.locator(entry + ' .p-map-link').click()
    assert.equal(await title.innerText(), '普通外科')
    assert.equal(await page.locator('.p-hospital__title p').innerText(), directory[1].location)
    await closeGuide(page)
  }
  assert.ok(!state.calls.includes('GET /api/chat/register-status'))
  await page.locator('.p-booking__modify').click()
  const selected = page.locator('.p-dept--on .p-dept__name')
  const submit = page.locator('.p-reg__dockbtn')
  assert.equal(await selected.innerText(), '普通外科')
  assert.ok(await submit.isDisabled())
  // 手动选中推荐列表外的急诊科室，地图内浏览其他目的地不应消耗一次改科机会。
  await page.locator('.p-dept').filter({ hasText: '急诊病房' }).click()
  assert.equal(await page.locator('dialog.p-hospital').count(), 0)
  await page.locator('.p-reg__map').click()
  assert.equal(await title.innerText(), '急诊病房')
  assert.equal(await page.locator('.p-scene__wings [aria-pressed="true"]').innerText(), '急诊楼')
  assert.equal(await page.locator('.p-scene__floors [aria-pressed="true"]').innerText(), '12F')
  await page.locator('.p-hospital__list button').first().click()
  assert.equal(await title.innerText(), '消化内科')
  await closeGuide(page)
  assert.equal(await selected.innerText(), '急诊病房')
  assert.deepEqual(state.writes, [])
  await submit.click()
  await page.locator('.p-reg__done').waitFor()
  assert.equal(await page.locator('dialog.p-hospital').count(), 0)
  await page.locator('.p-reg__map').click()
  assert.equal(await title.innerText(), '急诊病房')
  assert.equal(await page.locator('.p-scene__floors [aria-pressed="true"]').innerText(), '12F')
  await closeGuide(page)
  assert.deepEqual(state.writes, [{ recordId: card.recordId, deptId: 'er' }])
  assert.equal(state.calls.filter(c => c === 'PUT /api/chat/register').length, 1)
  await endCase(state)
}

const server = await preview({ configFile: false, preview: { host: '127.0.0.1', port: 0 } })
let browser
try {
  const url = server.resolvedUrls.local[0]
  browser = await chromium.launch(process.env.CHROME_BIN ? { executablePath: process.env.CHROME_BIN } : { channel: 'chrome' })
  await symptomEntry(browser, url, false)
  await symptomEntry(browser, url, true)
  console.log('✓ 科室快捷症状、部位确认、修改与锁定、咳嗽就地选部位、首页两处入口及首轮请求')
  await patientActivity(browser, url, false)
  await patientActivity(browser, url, true)
  console.log('✓ 个人资料菜单、按需读取、重试、日周累计、键盘与触屏、跨年挂号统计和退出清理')
  await profileHistory(browser, url)
  console.log('✓ 同名不同月份的用药与手术、跨页确认、重读保存与旧记忆响应')
  await adminEntry(browser, url)
  for (const mobile of [false, true]) {
    for (const noGPU of [false, true]) await figureZoom(browser, url, mobile, noGPU)
  }
  console.log('✓ 正常渲染与无 WebGL、桌面与触控、头部放大、眼部拾取、双脚近景及细分草稿')
  await patientSignup(browser, url)
  await workspace(browser, url)
  console.log('✓ 登录焦点、患者注册、按角色分流、跨标签页登录与退出、七种尺寸、横屏选图与时间、首轮必选部位与手写草稿保留')
  await visit(browser, url, false)
  await visit(browser, url, true)
  console.log('✓ 首页选区、症状连线、院区页直达、对话直立人体图、草稿、档案候选合并与旧版冲突、图集、急诊楼、真实目录覆盖、跨页挂号刷新、记录鉴权及回放')
  await motion(browser, url)
  console.log('✓ 人体旋转与细分部位、卡片轮播、双层着色回退、流程滚动与键盘跳过')
  await explore(browser, url, false)
  await explore(browser, url, true)
  console.log('✓ 游客预览、双楼旋转、摇杆、自动带路、点击厅门叫梯、手动乘梯至 12F、到达后跨楼接续、光照、无 WebGL 和渲染中断')
  await consult(browser, url, 1440, 900)
  await consult(browser, url, 390, 844)
  console.log('✓ 桌面和手机：草稿、导诊、告警、定位重试、跨层路线、手动开启、挂号隔离、回放和凭条定位')
  await modifyAgentBooking(browser, url)
  console.log('✓ 代挂备选科室、结论卡实际科室、跨楼改科与修改后凭条定位')
} finally {
  await browser?.close()
  server.httpServer.close()
}
