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

async function openPage(browser, url, width, height, noGPU = false, entry = 'chat') {
  const page = await browser.newPage({
    viewport: { width, height }, locale: 'zh-CN', reducedMotion: 'reduce',
    isMobile: width < 600, hasTouch: width < 600
  })
  page.setDefaultTimeout(10000)
  const state = { page, calls: [], writes: [], errors: [], unexpected: [], failDirectory: false }
  page.on('pageerror', e => state.errors.push(e.message))
  page.on('console', m => { if (m.type() === 'error') state.errors.push(m.text()) })
  if (noGPU) await page.addInitScript(() => {
    const native = HTMLCanvasElement.prototype.getContext
    HTMLCanvasElement.prototype.getContext = function (type, ...rest) {
      return type === 'webgl2' ? null : native.call(this, type, ...rest)
    }
  })
  await page.route(url + 'api/**', route => {
    const req = route.request()
    const key = req.method() + ' ' + new URL(req.url()).pathname
    state.calls.push(key)
    const reply = data => route.fulfill({ json: { code: 200, data } })
    switch (key) {
      case 'POST /api/auth/login':
        return reply({ nickname: '测试', role: 'patient', token: 'test-only' })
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
  await page.locator(entry === 'chat' ? '.p-studio__starter' : '.landing').first().waitFor()
  assert.equal(await page.locator('dialog.p-hospital').count(), 0, '进入页面不应自动开启导览')
  return state
}

async function openGuide(page) {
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
  await page.close()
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
  const records = async () => {
    if (!page.url().endsWith('/chat')) await banner('预约挂号').click()
    await button('打开会话列表').click()
    await page.getByRole('link', { name: /查看全部记录/ }).click()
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
    assert.equal(await page.locator('.site-pin:visible').count(), 4)
    await button('放大头部').click()
    await button('眼部').click()
    await page.getByRole('heading', { name: '眼部', exact: true }).waitFor()
    await button('全部部位').click()
    await button('咳嗽').click()
    await button('风湿免疫科').click()
    assert.equal(await page.locator('dialog[open]').count(), 0)
    assert.equal(await page.locator('.relation path').count(), 1)
    assert.equal(await overview.locator('h3').textContent(), '风湿免疫科')
    await overview.getByRole('button', { name: '预约挂号' }).click()
    await page.waitForURL(url+'chat')
    assert.match(await page.locator('.consult-choice').innerText(), /风湿免疫科/)
    await button('移除关注科室').click()
  } else {
    await banner('预约挂号').click()
    await page.waitForURL(url+'chat')
  }
  assert.equal(await draft.inputValue(), '', '只查科室不应自动带入示例症状')
  assert.equal(await page.locator('.consult-steps,.p-steps,.consult-layout aside').count(), 0)
  assert.equal(await page.locator('.consult-layout').evaluate(el => getComputedStyle(el).gridTemplateColumns.split(' ').length), 1)
  await button('在人体图上选择').click()
  const surface = page.locator('.p-studio .figure-stage')
  await surface.locator(mobile ? '.body-poster' : 'canvas:not(.preparing)').waitFor()
  const knee = '正面 左膝'
  await button(knee).click()
  assert.equal(await draft.inputValue(), '左膝不舒服。')
  await button('更多部位').click()
  const detail = page.locator('.p-map__box')
  const selected = name => detail.getByRole('button',{name,exact:true}).getAttribute('aria-pressed')
  assert.equal(await selected(knee), 'true')
  if (mobile) await detail.getByRole('tab', { name: '背面' }).click()
  assert.equal(await selected('背面 左膝'), 'true')
  await button('确认部位').click()
  assert.equal(await draft.inputValue(), '左膝不舒服。')
  await button('重选').click()
  assert.equal(await draft.inputValue(), '')
  await banner('智能导诊首页').click()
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
  await page.waitForURL(url + 'chat')
  assert.equal(await draft.inputValue(), '腹部不舒服。')
  await button('今天开始').click()
  await draft.fill('腹部不舒服，今天开始。测试补充')
  await banner('智能导诊首页').click()
  await button('全部部位').waitFor()
  await banner('预约挂号').click()
  assert.equal(await draft.inputValue(), '腹部不舒服，今天开始。测试补充')
  await go('症状索引')
  await page.waitForURL(url + '#symptoms')
  await button('膝盖疼').click()
  if (!mobile) assert.equal(await page.locator('.relation path').count(), 2)
  await button(mobile ? '查看风湿免疫科位置' : '风湿免疫科').click()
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
  await overview.getByRole('button', { name: '预约挂号' }).click()
  assert.equal(await draft.inputValue(), '膝盖疼')
  await button('持续两三天').click()
  assert.equal(await draft.inputValue(), '膝盖疼，持续两三天。')
  await button('移除关注科室').click()
  await go('症状索引')
  await button('咳嗽').click()
  await overview.getByRole('button', { name: '清除选择' }).click()
  assert.equal(await page.locator('.visit-index [aria-pressed="true"]').count(), 0)
  await button('咳嗽').click()
  await banner('预约挂号').click()
  assert.equal(await page.locator('.consult-choice').count(), 0)
  assert.equal(await draft.inputValue(), '咳嗽')
  assert.ok(await draft.isDisabled(), '咳嗽不能推断患者自述部位')
  await button('喉部').click()
  assert.ok(await draft.isEnabled())
  assert.match(await draft.inputValue(), /咳嗽.*喉/)
  assert.doesNotMatch(await draft.inputValue(), /发闷|疼/)
  await go('就诊指南')
  await button('01 选择部位').click()
  assert.equal(await button('01 选择部位').getAttribute('aria-expanded'), 'true')
  await go('走进医院')
  await page.waitForURL(url + '#clinic')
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
  await noOverflow()
  assert.ok(await draft.isDisabled())
  assert.match(await page.locator('.consult-choice').innerText(), /耳鼻咽喉科/)
  await button('肚子疼').click()
  const content = await draft.inputValue()
  await button('发送，需先登录').click()
  await button('关闭登录窗口').click()
  assert.equal(await draft.inputValue(), content)
  assert.deepEqual(calls, [])
  await records()
  await page.waitForURL(u => u.pathname === '/login' && u.searchParams.get('redirect') === '/records')
  await button('关闭登录窗口').click()
  await page.waitForURL(url + 'chat')
  assert.equal(await draft.inputValue(), content)
  await records()
  await page.waitForURL(u => u.pathname === '/login')
  state.hasRecord = true
  await page.locator('#u').fill('test_user')
  await page.locator('#p').fill('test_input')
  await page.locator('.p-login__submit').click()
  await page.waitForURL(url + 'records')
  await banner('预约挂号').click()
  await page.waitForURL(url + 'chat')
  assert.equal(await draft.inputValue(), content, '登录查看记录后可返回草稿，不能自动发送')
  await records()
  await button('挂号历史').click()
  await page.locator('.p-i').first().click()
  await page.waitForURL(url + 'chat')
  await page.locator('.p-chat__lock').waitFor()
  assert.match(await page.locator('.p-chat__thread').innerText(), /测试信息/)
  await go('科室导航')
  await page.waitForURL(url + 'departments')
  await search.fill('消化内科')
  await page.getByText('门诊楼 3 层 A 区', { exact: true }).waitFor()
  assert.equal(await entries.count(), 1, '同名示意科室不得覆盖登记位置')
  await button('查看消化内科的 3D 位置').click()
  assert.equal(await routeTitle.innerText(), '消化内科')
  assert.equal(await page.locator('.p-hospital__title p').innerText(), '门诊楼 3 层 A 区')
  await closeGuide(page)
  await noOverflow()

  // 持有凭证但目录不可用时可重试。身份过期后不得在另一个账号恢复旧草稿。
  await records()
  state.failDirectory = true
  await go('科室导航')
  await page.locator('.locations .fine button').click()
  await button('消化内科预约挂号').click()
  await button('肚子疼').click()
  await draft.fill('仅旧账号可见的测试草稿')
  state.expireDirectory = true
  await go('科室导航')
  await page.waitForURL(u => u.pathname === '/login')
  await page.locator('#u').fill('other_user')
  await page.locator('#p').fill('test_input')
  await page.locator('.p-login__submit').click()
  await page.waitForURL(url + 'departments')
  await banner('预约挂号').click()
  assert.equal(await draft.inputValue(), '')
  assert.ok(await draft.isDisabled())
  assert.equal(await page.locator('.consult-choice').count(), 0)
  await button('打开会话列表').click()
  await button('退出登录').click()
  await page.waitForURL(url)
  await page.locator('.landing').waitFor()
  assert.equal(await page.locator('.landing.zoomed').count(), 0)
  assert.equal(calls.filter(key=>key==='POST /api/auth/logout').length,1)
  assert.ok(!calls.includes('POST /api/chat/message'))
  assert.deepEqual(writes, [])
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
  for (const label of ['手臂', '头部', '腿部', '腰背']) {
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
  await page.mouse.up()
  await button('放大腰背').waitFor()
  assert.equal(await button('背面').getAttribute('aria-pressed'), 'true')
  assert.equal(await page.locator('.zoomed').count(), 0, '拖动不应误选部位')
  await button('正面').click()
  await button('放大躯干').click()
  await button('腹部').click()
  await button('上腹').click()
  await page.getByRole('heading', { name: '上腹' }).waitFor()

  // 两行感受选项也应与人体图、发送栏同屏，避免选区展开后出现额外滚动。
  await page.setViewportSize({ width: 1920, height: 920 })
  const header = page.getByRole('banner')
  await header.getByRole('link', { name: '预约挂号' }).click()
  await button('继续选部位').click()
  await page.locator('.p-studio canvas:not(.preparing)').waitFor()
  assert.equal(await page.locator('.p-composer__input').inputValue(), '上腹不舒服。')
  await page.waitForFunction(() => {
    const thread = document.querySelector('.p-chat__thread')
    return thread.scrollHeight <= thread.clientHeight + 1
  })
  await header.getByRole('link', { name: '智能导诊首页' }).click()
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
  // 直接打开对话页不应下载 Three，连正常的游客预览也不访问受保护的科室接口。
  assert.equal(await page.evaluate(() => performance.getEntriesByType('resource')
    .some(entry => /\/(viewer|three-core|three-renderer)-/.test(entry.name))), false)
  const launcher = page.getByRole('button', { name: '打开菜单' })
  if (noGPU) {
    // 导览入口位于菜单内。所有尺寸都可从单栏对话打开，不遮挡交互区。
    for (const [width, height] of [[320, 568], [390, 844], [560, 360], [768, 600], [1024, 768], [1280,720], [1440, 900]]) {
      await page.setViewportSize({ width, height })
      await launcher.click({ trial: true })
      const collisions = await launcher.evaluate(el => {
        const a = el.getBoundingClientRect()
        return Array.from(document.querySelectorAll('.p-chat__topbar > *, .mast nav, .mast .book-now'))
          .filter(other => {
            const b = other.getBoundingClientRect()
            return b.width && a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
          }).map(other => other.innerText || other.getAttribute('aria-label'))
      })
      assert.deepEqual(collisions, [], width + 'px 的菜单入口遮挡了原有操作')
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
      await launcher.click()
      await page.getByRole('button', { name: '3D 医院导览' }).click({trial:true})
      await page.getByRole('button', { name: '关闭菜单' }).click()
      if (height>=720) {
        await page.getByRole('button',{name:'在人体图上选择'}).click()
        await page.locator('.p-studio .body-poster').waitFor()
        await page.waitForFunction(()=>{
          const canvas=document.querySelector('.p-studio__figure').getBoundingClientRect()
          const thread=document.querySelector('.p-chat__thread').getBoundingClientRect()
          return canvas.top>=thread.top && canvas.bottom<=thread.bottom
        })
        await page.getByRole('button',{name:'收起人体图'}).click()
      }
    }
    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto(url + 'chat#hospital-demo')
    await page.locator('.p-scene__fallback').waitFor()
    await closeGuide(page)
    await page.goto(url + 'chat#hospital')
    await page.locator('.p-scene__fallback').waitFor()
    await closeGuide(page)
    await page.waitForURL(url + 'chat')
    await page.locator('.p-studio__starter').first().click()
    const input = page.locator('.p-composer__input')
    const draft = await input.inputValue()
    await openGuide(page)
    await page.locator('.p-scene__fallback').waitFor()
    assert.equal(page.url(), url + 'chat#hospital')
    await page.goBack()
    await page.locator('dialog.p-hospital').waitFor({ state: 'detached' })
    assert.equal(await input.inputValue(), draft)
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
  const state = await openPage(browser, url, width, height)
  const { page } = state
  const send = page.locator('.p-composer__send')
  const input = page.locator('.p-composer__input')
  assert.ok(await send.isDisabled())
  await page.locator('.p-studio__starter').first().click()
  await page.locator('.p-studio__times button').first().click()
  const draft = await input.inputValue()
  assert.ok(draft.length)
  await send.click()
  await page.locator('#u').fill('test_user')
  await page.locator('#p').fill('test_input')
  await page.locator('.p-login__submit').click()
  await page.locator('.p-login').waitFor({ state: 'detached' })
  assert.equal(await input.inputValue(), draft)
  assert.ok(!state.calls.includes('POST /api/chat/message'))
  await send.click()
  assert.equal(await page.locator('.p-card__alert').innerText(), '测试提醒')
  assert.equal(await page.locator('dialog.p-hospital').count(), 0)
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
  await visit(browser, url, false)
  await visit(browser, url, true)
  console.log('✓ 首页选区、症状连线、草稿、图集、急诊楼、真实目录覆盖、记录鉴权及回放')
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
