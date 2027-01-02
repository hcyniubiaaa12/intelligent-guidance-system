import assert from 'node:assert/strict'

// 只用于本地测试构建。真实页面点击、SSE 消费、设置存取和跳转照常执行；
// 用隔离上下文控制系统焦点、通知回执与音频设备，避免操作开发机的权限或发出实际挂号请求。
function installDevices() {
  window.pushes = []
  window.tones = []
  window.tabState = 'focused'
  Object.defineProperty(document, 'hidden', { get: () => window.tabState === 'hidden' })
  document.hasFocus = () => window.tabState === 'focused'
  window.Notification = class {
    static permission = 'granted'
    constructor(title, options) {
      this.data = { title, ...options }
      window.pushes.push(this)
      if (!window.holdReceipt) queueMicrotask(() => this.onshow?.())
    }
    close() { this.closed = true; this.onclose?.() }
  }
  // 记录真正启动的音符，不能只校验设置值或 "silent" 参数。
  window.AudioContext = class extends AudioContext {
    createOscillator() {
      const osc = super.createOscillator()
      osc.start = () => window.tones.push(osc.type)
      osc.stop = () => {}
      return osc
    }
  }
}

export async function checkNotificationDelivery(browser, url, { openPage, signIn, signOut, endCase, card }) {
  async function start(settings, tab = 'focused', holdRead) {
    const state = await openPage(browser, url, 1280, 820, false, 'chat')
    const { page } = state
    state.settings = { notifyProfileCandidate: 'off', turnDoneNotify: 'always', ...settings }
    if (settings.notifyProfileCandidate) await page.clock.install()
    await page.addInitScript(installDevices)
    await page.reload()
    if (holdRead) {
      await page.evaluate(() => localStorage.setItem('patient_settings_v1:test_user',
        JSON.stringify({ turnDoneNotify: 'always', companionVisible: true })))
      await page.route('**/api/settings', async route => {
        await holdRead
        return route.fallback()
      })
    }
    const baseline = state.settings.notifyProfileCandidate !== 'off' && page.waitForResponse(r => r.url().endsWith('/pending-ids'))
    await signIn(page)
    await baseline
    await page.evaluate(v => { window.tabState = v }, tab)
    const button = name => page.getByRole('button', { name, exact: true })
    const notice = page.locator('.patient-notices .notice')
    const clickPush = () => page.evaluate(() => window.pushes.at(-1).onclick())
    async function channels(count, tones, app, pet = '') {
      const actual = await page.evaluate(() => ({
        pushes: window.pushes.map(p => p.data), tones: window.tones,
        app: [...document.querySelectorAll('.notice-text strong')].map(el => el.innerText),
        pet: [...document.querySelectorAll('.pet-reply .pet-status')].map(el => el.innerText.trim())
      }))
      const generic = { title: '医向导', body: '您有一条新提醒，打开医向导查看。', silent: true }
      assert.deepEqual(actual, {
        pushes: Array(count).fill(generic), tones, app: app ? [app] : [], pet: pet ? [pet] : []
      }, JSON.stringify({ settings, tab, actual }))
    }
    return { state, page, button, notice, channels, clickPush }
  }

  const ring = ['triangle', 'triangle']
  const drop = ['sine', 'sine']
  const chime = [...ring, 'triangle']
  const booking = { recordId: card.recordId, deptId: 'b', deptName: '普通外科', registerSource: 'agent', modifiable: true }
  const events = {
    reply: [['info', { content: '测试信息' }]],
    followup: [['question', { content: '测试追问' }]],
    card: [['result', card]],
    booking: [['tool_result', { tool: 'register_dept', ok: true, payload: booking }], ['info', { content: '代挂成功' }]]
  }
  async function send(state, button, event) {
    state.events = [['session', { sessionId: 'test-session', firstTurn: true }], ...events[event], ['done', {}], ['done', {}]]
    await button('饭后胃胀').click()
    await button('发送').click()
    await state.page.locator({ card: '.p-card__alert', booking: '.p-booking__modify' }[event] || '.p-ai__text').first().waitFor()
    await state.page.locator('.pet-progress').waitFor({ state: 'hidden' })
  }
  const quietHere = { turnDoneNotify: 'unfocused' }
  const off = { turnDoneNotify: 'off' }
  // 慢 GET 前不能依据首屏旧缓存发通知，成功后按本人偏好至多补发一次。
  for (const allowed of [false, true]) {
    let release
    const read = new Promise(resolve => { release = resolve })
    const { state, page, button, channels } = await start({
      colorMode: 'dark', companionVisible: true, turnDoneNotify: allowed ? 'always' : 'off'
    }, 'blurred', read)
    await send(state, button, 'reply')
    await channels(0, [], '')
    release()
    await page.locator('.patient-root[data-theme="dark"]').waitFor()
    if (allowed) await page.locator('.pet-reply').waitFor()
    await channels(+allowed, allowed ? ring : [], '', allowed ? '已回复' : '')
    await endCase(state)
  }
  // 同一账号的另一个标签页关闭通知后，已有桌面通知和摘要也应同步撤销。
  {
    const { state, page, button, channels } = await start({ companionVisible: true })
    await send(state, button, 'reply')
    await channels(1, ring, '', '已回复')
    const second = await page.context().newPage()
    await second.goto(url + 'settings/notifications')
    await second.getByRole('button', { name: '轮次完成通知' }).click()
    const saved = second.waitForRequest(r => r.method() === 'PATCH' && r.url().endsWith('/api/settings'))
    await second.getByRole('option', { name: '关闭', exact: true }).click()
    assert.deepEqual((await saved).postDataJSON(), { turnDoneNotify: 'off' })
    await page.locator('.pet-reply').waitFor({ state: 'detached' })
    assert.equal(await page.evaluate(() => window.pushes[0].closed), true)
    await endCase(state)
  }
  console.log('✓ 首次读取前不误发，跨标签页关闭通知后同步撤销桌面和伙伴摘要')
  // 触发事件、聚焦态、偏好变更、系统通知数、启动的音符、站内提醒、伙伴摘要。
  for (const [event, tab, overrides, count, tones, app, pet] of [
    ['reply', 'focused', quietHere, 0, [], '', '已回复'],
    ['reply', 'blurred', quietHere, 1, ring, '', '已回复'],
    ['reply', 'hidden', { ...quietHere, notifySound: 'drop' }, 1, drop, '', '已回复'],
    ['reply', 'focused', { notifySound: 'chime' }, 1, chime, '', '已回复'],
    ['reply', 'hidden', { notifySound: 'mute', notifyCompanion: false }, 1, [], '', ''],
    ['reply', 'focused', { companionVisible: false }, 1, ring, '', ''],
    ['reply', 'hidden', off, 0, [], '', ''],
    ['followup', 'focused', {}, 1, ring, '', '等待补充'],
    ['followup', 'hidden', { notifyFollowup: false }, 0, [], '', ''],
    ['card', 'focused', {}, 1, ring, '', '已生成导诊建议'],
    ['booking', 'focused', {}, 1, ring, '挂号记录已更新', '已完成挂号'],
    ['booking', 'focused', quietHere, 0, [], '挂号记录已更新', '已完成挂号'],
    ['booking', 'hidden', { notifyBookingConfirm: false }, 0, [], '', ''],
    ['booking', 'hidden', off, 0, [], '', ''],
    ['booking', 'focused', { notifyVisitCare: 'off' }, 1, ring, '', '已完成挂号']
  ]) {
    const { state, page, button, channels, clickPush, notice } = await start({ companionVisible: true, ...overrides }, tab)
    await send(state, button, event)
    await channels(count, tones, app, pet)
    if (count && app) {
      await clickPush()
      await page.locator('dialog.p-hospital .p-hospital__title h3').filter({ hasText: '普通外科' }).waitFor()
      await button('关闭医院导览').click()
      assert.equal(await notice.count(), 0)
    } else if (count && event === 'followup') {
      await button('新建对话').click()
      await clickPush()
      await page.locator('.p-card__alert').waitFor()
      assert.equal(state.calls.filter(k => k === 'GET /api/records/sessions/test-session').length, 1)
    }
    await endCase(state)
  }
  console.log('✓ 轮次完成、追问、导诊卡与代挂，前台、失焦与隐藏，声音、伙伴、去重和通知跳转')

  // 手动挂号和改科独立于对话开关。提交流程走线上相同的按钮，只替换后端响应。
  for (const modify of [false, true]) {
    for (const care of ['push_and_app', 'in_app', 'off']) {
      const { state, page, button, notice, channels } = await start({
        ...off, notifyBookingConfirm: false, notifyVisitCare: care
      })
      if (modify) state.agent = booking
      await send(state, button, modify ? 'booking' : 'card')
      await channels(0, [], '')
      await page.locator(modify ? '.p-booking__modify' : '.p-conc__go').click()
      await page.locator('.p-dept').filter({ hasText: '全科医学科' }).first().click()
      await page.locator('.p-reg__dockbtn').click()
      await page.locator(modify ? '.p-reg__done' : '.p-conc__visit').waitFor()
      assert.deepEqual(state.writes, [{ recordId: card.recordId, deptId: 'c' }])
      const push = care === 'push_and_app'
      await channels(+push, push ? ring : [], care === 'off' ? '' : '挂号记录已更新')
      if (care !== 'off') {
        await notice.getByRole('button', { name: '查看科室 3D 位置' }).click()
        await page.locator('dialog.p-hospital .p-hospital__title h3').filter({ hasText: '全科医学科' }).waitFor()
        await button('关闭医院导览').click()
        assert.equal(await notice.count(), 0)
      }
      await endCase(state)
    }
  }
  for (const failure of [{ code: 1000 }, { code: 200, data: {} }]) {
    const { state, page, button, channels } = await start(off)
    await send(state, button, 'card')
    await page.locator('.p-conc__go').click()
    await page.locator('.p-dept').nth(2).click()
    await page.route('**/api/chat/register', route => route.fulfill({ json: failure }))
    await page.locator('.p-reg__dockbtn').click()
    await button('查询挂号状态').waitFor()
    await channels(0, [], '')
    await endCase(state)
  }
  console.log('✓ 挂号与改科三种通知方式，提交失败、结果不完整、跳转我的挂号和回放不重复提醒')

  const candidateTitle = '健康档案有待确认项'
  const pending = '/api/memory/candidates/pending-ids'
  async function poll(state, ids, minute = false) {
    const { page } = state
    state.candidates = ids.map(id => ({ id, field: 'allergy', op: 'add', value: '仅可在档案内查看' }))
    const response = page.waitForResponse(r => r.url().endsWith(pending))
    if (minute) await page.clock.fastForward(60000)
    else await page.evaluate(() => window.dispatchEvent(new Event('focus')))
    await (await response).finished()
    await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => resolve())))
  }
  for (const kind of ['push', 'in_app', 'off']) {
    const { state, page, button, clickPush, channels, notice } = await start({ ...off, notifyProfileCandidate: kind }, 'hidden')
    const reads = () => state.calls.filter(k => k.endsWith(pending)).length
    if (kind === 'off') {
      await page.clock.fastForward(60000)
      await page.evaluate(() => { window.tabState = 'focused'; window.dispatchEvent(new Event('focus')) })
      assert.equal(reads(), 0)
      await channels(0, [], '')
    } else {
      if (kind === 'in_app') {
        await page.clock.fastForward(60000)
        assert.equal(reads(), 1, '仅站内的候选通知在隐藏时应暂停轮询')
        await page.evaluate(() => { window.tabState = 'focused' })
      }
      const push = kind === 'push'
      await poll(state, ['a', 'b'], true)
      await channels(+push, push ? ring : [], push ? '' : candidateTitle)
      assert.ok(!state.calls.includes('GET /api/memory'))
      await page.evaluate(() => { window.tabState = 'focused' })
      await poll(state, ['b', 'a'])
      await poll(state, ['a'])
      await channels(+push, push ? ring : [], push ? '' : candidateTitle)
      if (push) await clickPush()
      else await notice.getByRole('button', { name: '查看待确认项' }).click()
      await page.getByRole('tab', { name: /待确认/, selected: true }).waitFor()
      await button('关闭健康档案').click()
      assert.equal(await notice.count(), 0)
      await page.route('**' + pending, route => route.fulfill({ json: { code: 1000 } }), { times: 1 })
      await poll(state, ['a', 'c'])
      await channels(+push, push ? ring : [], '')
      await poll(state, ['a', 'c'])
      await channels(push ? 2 : 0, push ? [...ring, ...ring] : [], push ? '' : candidateTitle)
      await poll(state, [])
      assert.equal(await notice.count(), 0)
      if (push) assert.ok(await page.evaluate(() => window.pushes.at(-1).closed), '已无待确认项，旧桌面提醒也应关闭')
      assert.deepEqual(state.profileWrites, [])
    }
    await endCase(state)
  }
  console.log('✓ 候选三种方式、后台轮询与聚焦检查、失败恢复、去重、清空及待确认页跳转')

  // 另一窗口处理、在档案中直接查看时，迟到的轮询和系统回执都不能再弹出旧消息。
  {
    const { state, page, button, notice } = await start({ notifyProfileCandidate: 'push' })
    await page.evaluate(() => { window.holdReceipt = true })
    await poll(state, ['a'])
    assert.equal(await page.evaluate(() => window.pushes.length), 1)
    let finish
    const late = new Promise(resolve => { finish = resolve })
    await page.route('**' + pending, async route => {
      await late
      await route.fulfill({ json: { code: 200, data: ['a'] } })
    }, { times: 1 })
    const started = page.waitForRequest(r => r.url().endsWith(pending))
    await page.evaluate(() => window.dispatchEvent(new Event('focus')))
    await started
    state.candidates.push({ id: 'b', field: 'allergy', op: 'add', value: '已查看的第二项' })
    await button('健康档案').click()
    await page.getByRole('tab', { name: /待确认/ }).click()
    await page.getByText('已查看的第二项', { exact: true }).first().waitFor()
    assert.ok(await page.evaluate(() => window.pushes[0].closed && !window.pushes[0].onshow))
    const responded = page.waitForResponse(r => r.url().endsWith(pending))
    finish()
    await (await responded).finished()
    await button('关闭健康档案').click()
    await page.clock.fastForward(5000)
    await poll(state, ['a', 'b'])
    assert.equal(await page.evaluate(() => window.pushes.length), 1)
    assert.equal(await notice.count(), 0)
    await poll(state, ['c'])
    assert.equal(await page.evaluate(() => window.pushes.length), 2)
    await signOut(page)
    await page.clock.fastForward(60000)
    assert.equal(await page.evaluate(() => window.pushes.at(-1).closed), true)
    assert.equal(await notice.count(), 0)
    await endCase(state)
  }
  console.log('✓ 档案主动查看、在途轮询、延迟回执与退出登录后均不补发旧消息')

  {
    const { state, page, button, notice, clickPush, channels } = await start({ notifyProfileCandidate: 'push' })
    await send(state, button, 'reply')
    await button('健康档案').click()
    await page.getByRole('dialog', { name: '健康档案' }).waitFor()
    await clickPush()
    await page.clock.fastForward(8100)
    await button('关闭健康档案').click()
    await channels(1, ring, '医向导已回复')
    const view = notice.getByRole('button', { name: '查看对话' })
    await view.hover()
    await view.focus()
    await page.mouse.move(50, 50)
    await page.clock.fastForward(8100)
    assert.equal(await notice.count(), 1, '鼠标移走后仍有键盘焦点，不应收起提醒')
    await view.click()
    await notice.waitFor({state: 'hidden'})
    await endCase(state)
  }
  {
    const { state, page, button, notice, channels } = await start({ notifyProfileCandidate: 'in_app' })
    await poll(state, ['a'])
    await notice.hover()
    await page.clock.fastForward(8100)
    await channels(0, [], candidateTitle)
    await page.mouse.move(20, 20)
    await page.evaluate(() => { window.tabState = 'hidden'; document.dispatchEvent(new Event('visibilitychange')) })
    await page.clock.fastForward(8100)
    assert.equal(await notice.count(), 1)
    await page.evaluate(() => { window.tabState = 'focused'; window.dispatchEvent(new Event('focus')) })
    await page.clock.fastForward(8100)
    assert.equal(await notice.count(), 0, '回到前台后自动收起')
    await send(state, button, 'booking')
    await notice.getByRole('button', { name: '查看科室 3D 位置' }).click()
    await page.locator('dialog.p-hospital .p-hospital__title h3').filter({ hasText: '普通外科' }).waitFor()
    await button('关闭医院导览').click()
    assert.ok(await page.evaluate(() => window.pushes.at(-1).closed), '查看站内消息后应同步关闭桌面副本')
    await endCase(state)
  }
  // 切回标签页（visibilitychange）应立刻复查待确认项；对话完成后短间隔补查并在命中新增后取消剩余重试。
  {
    const { state, page, button, notice, channels } = await start({ ...off, notifyProfileCandidate: 'in_app' }, 'hidden')
    const reads = () => state.calls.filter(k => k.endsWith(pending)).length
    await page.evaluate(() => { window.tabState = 'hidden'; document.dispatchEvent(new Event('visibilitychange')) })
    assert.equal(reads(), 1)
    state.candidates = [{ id: 'tab-back', field: 'allergy', op: 'add', value: '切回标签页新增项' }]
    const onVisible = page.waitForResponse(r => r.url().endsWith(pending))
    await page.evaluate(() => { window.tabState = 'focused'; document.dispatchEvent(new Event('visibilitychange')) })
    await (await onVisible).finished()
    await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => resolve())))
    await channels(0, [], candidateTitle)
    await notice.getByRole('button', { name: '关闭提醒' }).click()
    const beforeTurn = reads()
    await send(state, button, 'reply')
    const firstRetry = page.waitForResponse(r => r.url().endsWith(pending))
    await page.clock.fastForward(3000)
    await (await firstRetry).finished()
    assert.equal(reads(), beforeTurn + 1)
    await channels(0, [], '')
    state.candidates.push({ id: 'after-turn', field: 'allergy', op: 'add', value: '龙虾' })
    const secondRetry = page.waitForResponse(r => r.url().endsWith(pending))
    await page.clock.fastForward(5000)
    await (await secondRetry).finished()
    await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => resolve())))
    assert.equal(reads(), beforeTurn + 2)
    await channels(0, [], candidateTitle)
    await page.clock.fastForward(7000)
    assert.equal(reads(), beforeTurn + 2, '命中新增后应取消剩余补查计时器')
    await endCase(state)
  }
  console.log('✓ 切回标签页立刻复查，对话结束后短间隔补查并在命中新增后取消剩余重试')
  console.log('✓ 避让已打开的弹层，鼠标、键盘、切后台暂停倒计时，查看后清除另一渠道的副本')
}

// npm run test:patient:notifications，默认使用本机 Edge。保留原生 Notification、document.hasFocus
// 和浏览器显示回执。权限只授予本次测试的临时浏览器上下文及本地随机端口。
export async function checkNativeNotifications(browser, url, { openPage, signIn, endCase, card }) {
  const cases = []
  function add(event, options, push, toast = '', blur = false) {
    cases.push({ event, options, push, toast, blur })
  }
  const visitTitle = '挂号记录已更新'
  for (const [mode, active, away] of [['always', true, true], ['unfocused', false, true], ['off', false, false]]) {
    add('回复', { turnDoneNotify: mode }, active)
    add('回复', { turnDoneNotify: mode }, away, '', true)
  }
  for (const enabled of [true, false]) add('追问', { notifyFollowup: enabled }, enabled)
  for (const enabled of [true, false]) add('代挂', { notifyBookingConfirm: enabled }, enabled, enabled ? visitTitle : '')
  add('导诊建议', {}, true)
  for (const mode of ['push', 'in_app', 'off']) {
    add('档案候选', { notifyProfileCandidate: mode }, mode === 'push', mode === 'in_app' ? '健康档案有待确认项' : '')
  }
  for (const event of ['手动挂号', '改科']) {
    for (const mode of ['push_and_app', 'in_app', 'off']) {
      add(event, { turnDoneNotify: 'off', notifyBookingConfirm: false, notifyVisitCare: mode },
        mode === 'push_and_app', mode === 'off' ? '' : visitTitle)
    }
  }
  add('测试通知', { turnDoneNotify: 'off' }, true)

  const labels = {
    always: '始终提醒', unfocused: '仅在未聚焦时', off: '关闭',
    true: '开启', false: '关闭', push: '推送', in_app: '仅站内', push_and_app: '推送，站内'
  }
  for (const { event, options, push, toast, blur } of cases) {
    const state = await openPage(browser, url, 1360, 920, false, 'chat')
    const { page } = state
    state.settings = { notifySound: 'mute', turnDoneNotify: 'always', notifyProfileCandidate: 'off', ...options }
    await page.context().grantPermissions(['notifications'], { origin: new URL(url).origin })
    const polling = state.settings.notifyProfileCandidate !== 'off'
    const pendingRead = () => page.waitForResponse(r => r.url().endsWith('/pending-ids'))
    const initialRead = polling && pendingRead()
    await signIn(page)
    if (initialRead) await (await initialRead).finished()
    // 无头浏览器可能让多个标签同时持有焦点。使用同源子页面，实际点击页面外的按钮移走焦点。
    const host = url + 'focus-check'
    await page.route(host, route => route.fulfill({
      contentType: 'text/html; charset=UTF-8',
      body: '<!doctype html><button>移出焦点</button><iframe src="/chat" width="1280" height="830" style="display:block"></iframe>'
    }))
    const baseline = polling && pendingRead()
    await page.goto(host)
    if (baseline) await (await baseline).finished()
    const app = page.frameLocator('iframe')
    const button = name => app.getByRole('button', { name, exact: true })
    const focused = () => app.locator('body').evaluate(el => el.ownerDocument.hasFocus())
    await button('饭后胃胀').waitFor()
    if (event === '档案候选') {
      const previousReads = state.calls.filter(c => c.endsWith('/pending-ids')).length
      const updated = polling && pendingRead()
      state.candidates.push({ id: 'fixture', field: 'allergy', op: 'add', value: '合成测试数据' })
      await app.getByRole('textbox', { name: '导诊内容' }).click()
      if (updated) await (await updated).finished()
      else assert.equal(state.calls.filter(c => c.endsWith('/pending-ids')).length, previousReads)
    } else if (event !== '测试通知') {
      let finish
      state.holdMessage = new Promise(resolve => { finish = resolve })
      if (event === '代挂' || event === '改科') {
        state.agent = { recordId: card.recordId, deptId: 'b', deptName: '普通外科', registerSource: 'agent', modifiable: true }
      } else if (event === '回复' || event === '追问') {
        state.events = [['session', { sessionId: 'test-session', firstTurn: true }],
          [event === '追问' ? 'question' : 'info', { content: '测试回复' }], ['done', {}]]
      }
      await button('饭后胃胀').click()
      const started = page.waitForRequest(r => r.url().endsWith('/api/chat/message'))
      await button('发送').click()
      await started
      try {
        if (blur) await page.getByRole('button', { name: '移出焦点' }).click()
        assert.equal(await focused(), !blur, '完成事件前页面焦点错误')
      } finally {
        finish()
      }
      const result = state.agent ? '.p-booking__modify' : state.events ? '.p-ai__text' : '.p-card__alert'
      await app.locator(result).first().waitFor()
      if (event === '回复') assert.equal(await focused(), !blur, '完成事件后页面焦点错误')
      if (event === '手动挂号' || event === '改科') {
        const modify = event === '改科'
        await app.locator(modify ? '.p-booking__modify' : '.p-conc__go').click()
        await app.locator('.p-dept').filter({ hasText: '全科医学科' }).first().click()
        await app.locator('.p-reg__dockbtn').click()
        await app.locator(modify ? '.p-reg__done' : '.p-conc__visit').waitFor()
        if (modify) await button('返回对话').click()
      }
    }
    const titles = app.locator('.patient-notices .notice-text strong')
    if (toast) await titles.filter({ hasText: toast }).waitFor()
    assert.deepEqual(await titles.allTextContents(), toast ? [toast] : [], event)
    await button('账户菜单').click()
    await button('设置').click()
    await button('通知').click()
    if (event === '测试通知') await button('测试通知').click()
    const status = app.getByRole('region', { name: '通知' }).getByRole('status')
    if (push) await status.filter({ hasText: /已确认显示|已使用站内提醒/ }).waitFor({ timeout: 6500 })
    const receipt = await status.innerText()
    const mode = options.notifyVisitCare ?? options.notifyProfileCandidate ?? options.notifyBookingConfirm ??
      options.notifyFollowup ?? options.turnDoneNotify
    const setting = event === '测试通知' ? '轮次通知关闭' : labels[mode]
    const label = [event, setting, blur ? '失焦' : '聚焦'].filter(Boolean).join(' · ')
    assert.match(receipt, push ? /浏览器已确认显示/ : /已允许桌面通知/, label + ' ' + receipt)
    await endCase(state)
    console.log('✓', label, push ? receipt : '未推送', toast)
  }
  console.log('✓ 浏览器原生通知 ' + cases.length + ' 项通过，收到 ' + cases.filter(c => c.push).length + ' 条显示回执')
}
