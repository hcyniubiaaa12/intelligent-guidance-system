import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { chromium } from 'playwright-core'
import { preview } from 'vite'

// 桌面端回归。只用构造的数据，拦截所有接口，包括模型探测和配置写入。
const depts = '心血管内科 普外科 骨科 神经内科 呼吸与危重症医学科 消化内科 内分泌科 肾内科 妇产科 儿科 眼科 耳鼻喉科'.split(' ').map((name, i) => ({
  id: String(i + 1), name, location: '门诊楼 ' + (i % 4 + 1) + 'F ' + (i % 2 ? '西' : '东') + '区',
  enabled: [6, 9].includes(i) ? 0 : 1, docCount: 19 - i, chunkCount: 256 - i * 18
}))
function overview(days) {
  const trend = Array.from({ length: days }, (_, i) => ({
    date: '2026-12-' + String(31 - days + i).padStart(2, '0'),
    registered: [98, 143, 108, 166, 122, 155, 147][i % 7],
    unregistered: [26, 55, 42, 71, 43, 60, 50][i % 7]
  }))
  const total = trend.reduce((n, day) => n + day.registered + day.unregistered, 0)
  return {
    kpis: [
      { label: '导诊转化', value: total + ' 次', ring: '73%', pct: .73, note: '已挂号 939 次' },
      { label: '推荐采纳率（Top-1）', value: '86.0%', ring: '86%', pct: .86, note: '代挂 104 / 改科 8' },
      { label: '低置信度盲区', value: '32 条', ring: '32', pct: .025 },
      { label: '知识库待处理', value: '3 项', ring: '3', pct: .01, link: '/admin/kb' }
    ],
    trend,
    topDepts: depts.slice(0, 8).map((d, i) => {
      const count = [236, 188, 162, 128, 112, 104, 96, 88][i]
      return { deptId: d.id, name: d.name, count, pct: Math.round(count / total * 1000) / 10, chunkCount: d.chunkCount }
    })
  }
}
const records = depts.slice(0, 10).map((d, i) => ({
  id: d.id, time: '2026-12-30T' + (20 - i) + ':26:18',
  complaint: ['胸闷、气短 2 天，活动后加重', '右下腹疼痛，伴恶心', '右膝关节疼痛 2 周，活动后加重', '头痛三天，时有眩晕', '反复咳嗽、咳痰 1 周，无发热'][i % 5],
  recDept: d.name, confidence: 93 - 3 * i, actualDept: i % 4 === 3 ? '—' : d.name,
  registerSource: ['manual', 'agent', 'agent_modified', null][i % 4], result: ['top-1 命中', 'top-3 命中', '未命中', '未反馈'][i % 4],
  tone: ['ok', 'plain', 'warn', 'plain'][i % 4], hasEvidence: !i
}))
const evidence = JSON.stringify({
  retrieved: [{ chunk_id: '101', rank: 1, score: .923, title: '科室介绍', content: '用于回放的测试片段' }],
  model_cited: [1]
})
const chunk = { id: '1', title: '科室位置', seq: 1, chunkType: 'table', content: '| 科室 | 位置 |\n|---|---|\n| 心血管内科 | 一楼 |' }
const createdAt = '2026-12-30T15:25:00'
const docs = [
  { id: '1', title: '门诊就诊指南', status: 'done', chunkTotal: 32 },
  { id: '2', title: '科室介绍及门诊时间', status: 'parsing', task: { stage: 'parse', done: 42 } },
  { id: '3', title: '门诊常见问题', status: 'failed', reprocessable: true, failType: 'retryable', failReason: '上次任务超时' },
  { id: '4', title: '就诊须知', status: 'failed', reprocessable: true, failType: 'fatal', failReason: '文件损坏'.repeat(128) },
  { id: '5', title: '心血管内科就诊流程', status: 'parsing', task: { stage: 'embed', done: 25, total: 40 } },
  { id: '6', title: 'appointment'.repeat(22) + '.pdf', status: 'done', chunkTotal: 18 }
].map(row => ({ ...row, createdAt, deptName: depts[0].name, deptId: '1' }))
const hits = { windowMinutes: 60, bannedHits: 0, watchHits: 1 }
const users = ['春风', '青山', '夏雨', '清泉', '明月', '白云'].map((nickname, i) => ({
  id: String(i + 1), nickname, username: 'user00' + (i + 1), role: 'patient', createdAt,
  status: i === 2 ? 'banned' : 'normal', hits, muteUntil: i === 1 ? createdAt : null
}))
const words = ['违规广告', '非法推广', '营销链接', '导流信息'].map((word, i) => ({
  word, id: String(i + 1), type: i % 2 ? 'watch' : 'banned', enabled: i !== 2, hitCount: 18 - i
}))
const param = (key, label, value) => ({ key, label, value: String(value), defaultValue: String(value), type: value < 1 ? 'decimal' : 'int' })
const parameters = {
  'kb/params': [
    param('chunk.target.length', '目标切片长度（字）', 400), param('chunk.max.length', '单切片上限（字）', 800),
    param('chunk.model.min.length', '模型切触发长度（字）', 1200), param('kb.parent.max_length', '父块上限（字）', 1500)
  ],
  'sensitive-words/rules': [
    param('sensitive.window.minutes', '统计窗口（分钟）', 60), param('sensitive.banned.warn.count', '禁止词警告阈值（词次）', 10),
    param('sensitive.banned.mute.count', '禁止词禁言阈值（词次）', 30), param('sensitive.watch.warn.count', '观察词警告阈值（词次）', 25),
    param('sensitive.mute.minutes', '禁言时长（分钟）', 60)
  ],
  'llm/params': [
    param('retrieve.top.k', '向量召回 Top-K', 20), param('retrieve.top.n', '重排后 Top-N', 5),
    param('chat.ask.max.rounds', '追问轮数上限', 3), param('guide.low.confidence', '低置信度分流阈值', .5),
    param('profile.tag.max', '档案标签条数上限', 10), param('profile.text.max', '档案自由文本字数上限', 100),
    param('profile.text.total.max', '档案自由文本合计上限', 300)
  ]
}
const calls = []
const errors = []
let uploadedPolls = null
function response(req) {
  const { pathname, searchParams: q } = new URL(req.url())
  const path = pathname.replace('/api/admin/', '')
  const verb = req.method()
  calls.push({ verb, path, q })
  if (verb === 'POST' && path === 'kb/docs') {
    assert.match(req.headers()['content-type'], /^multipart\/form-data/)
    uploadedPolls = 0
    docs.unshift({ id: '7', title: 'b.md', status: 'parsing', createdAt, deptName: depts[0].name, task: { stage: 'parse', done: 0 } })
    return { docId: '7', taskId: '1' }
  }
  if (verb === 'POST' && path === 'kb/depts') {
    const dept = req.postDataJSON()
    depts.push({ ...dept, enabled: Number(dept.enabled), id: '13', docCount: 0, chunkCount: 0 })
    return null
  }
  if (verb === 'PUT' && path === 'kb/params') {
    const { items } = req.postDataJSON()
    for (const { key, value } of items) parameters[path].find(p => p.key === key).value = value
    return true
  }
  if (verb === 'POST' && path === 'llm/probe') {
    return ['chat', 'embedding', 'rerank'].map(kind => ({ kind, ok: true, latencyMs: 42 }))
  }
  assert.equal(verb, 'GET', path)
  const list = (records, total = records.length) => ({ current: Number(q.get('current') || 1), total, records })
  if (parameters[path]) return parameters[path]
  switch (path) {
    case 'dashboard/overview': return overview(Number(q.get('days')))
    case 'dashboard/records': {
      const f = q.get('filter')
      const rows = f === 'miss' ? records.slice(0, 1) : records
      return list(rows, f === 'miss' ? 1 : 1286)
    }
    case 'dashboard/records/1/evidence': return { ...records[0], evidence }
    case 'dashboard/records/export/count': {
      const count = q.has('startDate') ? 0 : { 7: 1286, 30: 5466, 90: 15000 }[q.get('days')]
      return { count, maxRows: 10000, exceeded: count > 10000 }
    }
    case 'kb/depts': return depts
    case 'kb/docs': {
      if (uploadedPolls !== null && docs[0]?.id === '7') {
        if (uploadedPolls === 0) {
          docs[0] = { ...docs[0], status: 'parsing', task: { stage: 'parse', done: 0 } }
        } else if (uploadedPolls === 1) {
          docs[0] = { ...docs[0], status: 'parsing', task: { stage: 'parse', done: 68 } }
        } else {
          docs[0] = { ...docs[0], status: 'done', chunkTotal: 9, task: { stage: 'done', status: 'success', total: 9, done: 9 } }
        }
        uploadedPolls++
      }
      return list(docs.filter(d => !q.get('status') || d.status === q.get('status')))
    }
    case 'kb/docs/1/parent-blocks': return list([{ ...chunk, children: [chunk] }])
    case 'kb/docs/1/chunks': return list([chunk])
    case 'kb/docs/6/parent-blocks': return list([])
    case 'kb/docs/6/chunks': return list([{ ...chunk, title: '历史文档切片' }])
    case 'users': return list(users.filter(u => u.nickname.includes(q.get('keyword') || '')))
    case 'users/1/violations': return { ...hits, words: [{ ...words[1], count: 1, lastAt: createdAt }], records: [] }
    case 'sensitive-words': return list(words.filter(w => !q.get('type') || w.type === q.get('type')))
    case 'llm/models': return {
      chatModel: 'deepseek-chat', chatKeySet: true, chatBaseUrl: 'https://api.deepseek.com',
      embeddingModel: 'text-embedding-v4', embeddingDim: 1024, embeddingKeySet: true,
      rerankModel: 'qwen3-rerank', rerankKeySet: true, rerankBaseUrl: 'https://dashscope.aliyuncs.com'
    }
    default: throw new Error('未模拟接口 ' + path)
  }
}

const server = await preview({ configFile: false, preview: { host: '127.0.0.1', port: 0 } })
let browser
try {
  browser = await chromium.launch(process.env.CHROME_BIN ? { executablePath: process.env.CHROME_BIN } : { channel: 'chrome' })
  const page = await browser.newPage({ viewport: { width: 1536, height: 1024 }, locale: 'zh-CN' })
  page.setDefaultTimeout(6000)
  page.on('pageerror', e => errors.push(e.message))
  page.on('console', msg => { if (msg.type() === 'error') errors.push(msg.text()) })
  await page.addInitScript(() => Object.assign(localStorage, { token: 'test-only', role: 'admin', nickname: '管理员' }))
  await page.route(url => url.pathname.startsWith('/api/'), route => {
    try {
      return route.fulfill({ json: { code: 200, data: response(route.request()) } })
    } catch (e) {
      errors.push(e.message)
      return route.fulfill({ json: { code: 500, message: '测试接口不匹配' } })
    }
  })

  const button = (name, parent = page) => parent.getByRole('button', { name, exact: true })
  const radio = (name, parent = page) => parent.getByRole('radio', { name, exact: true })
  const nav = name => page.locator('.a-nav').getByRole('link', { name, exact: true }).click()
  const tab = name => page.locator('.a-tabs').getByRole('link', { name, exact: true }).click()
  const dialog = page.locator('.el-dialog:visible')
  const drawer = page.locator('.el-drawer:visible')
  const confirmation = page.locator('.el-message-box:visible')
  const rows = page.locator('main .el-table__body tr')
  const last = path => calls.findLast(c => c.path === path)?.q
  async function dismiss(overlay) {
    await page.keyboard.press('Escape')
    await overlay.waitFor({ state: 'hidden' })
  }
  async function checkLayer(layer, expectedWidth) {
    await layer.waitFor()
    const overflow = await layer.evaluate(async el => {
      // 等进场完成再测量，避免把抽屉滑入途中的位置当成最终位置。
      const root = el.closest('.el-overlay') || el
      await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))
      await Promise.allSettled(root.getAnimations({ subtree: true })
        .filter(a => Number.isFinite(a.effect.getComputedTiming().endTime)).map(a => a.finished))
      const parts = el.querySelectorAll('.el-drawer__header, .el-drawer__body, .el-dialog__body, .el-message-box__message')
      return [el, ...parts].filter(n => n.scrollWidth > n.clientWidth + 1).map(n => n.className)
    })
    assert.deepEqual(overflow, [], '弹层内容横向溢出')
    const { x, y, width, height } = await layer.boundingBox()
    const viewport = page.viewportSize()
    assert.ok(x >= 0 && y >= 0 && x + width <= viewport.width + 1 && y + height <= viewport.height + 1,
      '弹层超出视口 ' + JSON.stringify({ x, y, width, height, viewport }))
    if (expectedWidth) assert.equal(width, expectedWidth)
    if (layer === confirmation || layer === dialog) assert.ok(Math.abs(x + width / 2 - viewport.width / 2) <= 1)
    if (layer === confirmation) assert.ok(Math.abs(y + height / 2 - viewport.height / 2) <= 1)
    if (layer === drawer) assert.equal(x + width, viewport.width)
    if (layer === dialog) {
      assert.ok(await dialog.locator('.el-form-item').evaluateAll(items => items.every(item => {
        const label = item.querySelector('.el-form-item__label').getBoundingClientRect()
        const field = item.querySelector('.el-form-item__content').getBoundingClientRect()
        return label.right <= field.left + 1 && Math.abs(label.top - field.top) <= 1
      })), '表单标签应与对应输入区域并排对齐')
    }
  }
  async function cancelAction(trigger, title, cancel = '取消') {
    const start = calls.length
    await trigger.click()
    assert.equal(await confirmation.locator('.el-message-box__title').innerText(), title)
    await checkLayer(confirmation, 420)
    assert.equal(await confirmation.locator('.el-message-box__message').evaluate(el => getComputedStyle(el).fontSize), '14px')
    if (title === '封禁账号') await screenshot('ban-confirmation')
    await button(cancel, confirmation).click()
    await confirmation.waitFor({ state: 'hidden' })
    assert.ok(calls.slice(start).every(c => c.verb === 'GET'), title + ' 取消后不应写入')
  }
  async function checkSettingsLink(name, href) {
    const link = page.getByRole('link', { name, exact: true })
    assert.equal(await link.getAttribute('href'), href)
    assert.equal(await link.getAttribute('title'), name)
    assert.equal(await link.locator('a, button').count(), 0)
    const { width, height } = await link.boundingBox()
    assert.ok(width === height && width >= 32 && width <= 36, name + ' 应与工具栏图标等大')
    assert.equal(await link.evaluate(n => getComputedStyle(n).fontSize), '14px')
    return link
  }
  async function checkListTools(title, action) {
    const viewport = page.viewportSize()
    await page.setViewportSize({ width: 1024, height: 768 })
    const table = page.locator('.a-list > .el-table .el-table__body-wrapper .el-scrollbar__wrap')
    await page.waitForFunction(el => el.scrollWidth <= el.clientWidth + 1, await table.elementHandle())
    assert.ok(await table.locator('tr td:last-child .cell').evaluateAll(cells => cells.length && cells.every(cell =>
      cell.scrollWidth <= cell.clientWidth && cell.clientHeight <= 30
    )), title + ' 最窄桌面窗口也应显示完整的行操作')
    const tools = page.locator('.a-list-tools')
    assert.equal(await tools.getByRole('heading').innerText(), title)
    const labels = await tools.locator('button:visible, a:visible').allInnerTexts()
    assert.deepEqual(labels.map(t => t.trim()).filter(Boolean), action ? [action] : [], title + ' 仅常驻主要文字操作')
    assert.ok(await tools.evaluate(el => {
      const left = el.firstElementChild.getBoundingClientRect()
      const right = el.lastElementChild.getBoundingClientRect()
      return left.right < right.left && Math.abs(right.right - el.getBoundingClientRect().right) <= 1
        && el.scrollWidth <= el.clientWidth
    }), title + ' 标题居左、操作靠右且不溢出')
    await page.setViewportSize(viewport)
  }
  async function screenshot(name) {
    if (!process.env.ADMIN_SHOTS) return
    await page.mouse.move(1, 1)
    await page.locator('.el-message:visible').first().waitFor({ state: 'hidden' })
    await page.waitForTimeout(460)
    await page.screenshot({ path: join(process.env.ADMIN_SHOTS, name + '.png') })
  }
  async function verify(title, name) {
    await page.locator('main .a-panel').first().waitFor()
    assert.equal(await page.title(), title + ' · 医向导')
    assert.equal(await page.locator('.a-tab.is-current a').innerText(), title)
    assert.equal(await page.locator('vite-error-overlay, .admin-root :is(.a-tag, .el-tag, small, .el-badge)').count(), 0)
    assert.equal(await page.getByText('前往患者端').count(), 0)
    const sizes = await page.locator(
      '.a-nav__item, .a-tab a, .a-btn, .el-table .cell, .el-table .el-button, .a-query label, .param label, .param input'
    ).evaluateAll(nodes => [...new Set(nodes.filter(n => n.clientHeight).map(n => getComputedStyle(n).fontSize))])
    assert.deepEqual(sizes, ['14px'], title + ' 正文、菜单、表格与控件字号')
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), title + ' 页面溢出')
    assert.deepEqual(errors, [])
    await screenshot(name)
  }
  await page.goto(server.resolvedUrls.local[0] + 'admin/dashboard')
  await button('查看证据').waitFor()
  await page.locator('.trend__column').nth(6).waitFor()
  await verify('数据看板', 'dashboard')
  assert.equal((await page.locator('.a-brand').innerText()).trim(), '医向导')
  assert.equal(await page.locator('.a-brand__logo.blossom').count(), 1)
  assert.equal(await page.locator('.a-nav__item:visible').evaluateAll(els => els.length > 0 && els.every(el => el.dataset.slot === 'ripple-button')), true)
  await page.locator('.a-nav__toggle').click()
  await page.locator('.a-nav__toggle > span').waitFor({ state: 'attached' })
  await page.locator('.a-nav__toggle').click()
  assert.equal(calls.some(c => c.path.endsWith('/evidence')), false)
  await button('查看证据').click()
  await drawer.getByText('科室介绍').click()
  await checkLayer(drawer, 680)
  await drawer.getByText('用于回放的测试片段').waitFor()
  await button('原始快照', drawer).click()
  await drawer.locator('pre').filter({ hasText: 'model_cited' }).waitFor()
  await button('原始快照', drawer).click()
  await screenshot('evidence')
  await dismiss(drawer)
  await radio('近 7 天').press('ArrowRight')
  await page.locator('.trend__column').nth(29).waitFor()
  assert.equal(await page.locator('.trend__total').count(), 1)
  assert.equal(await page.locator('.trend__stack').evaluateAll(els => els.every(el => el.innerText.trim() === '')), true)
  assert.equal(await page.locator('.departments__count').evaluateAll(els => els.length > 0 && els.every(el => !el.innerText.includes('%'))), true)
  assert.equal(await page.locator('.departments__name.a-warning').count(), 0)
  assert.equal(await page.locator('.departments__row').first().evaluate(el => el.tagName), 'DIV')
  await page.locator('.dashboard-records').scrollIntoViewIfNeeded()
  const scrollBefore = await page.evaluate(() => window.scrollY)
  await radio('未命中或改科').click()
  await rows.first().waitFor()
  await page.waitForFunction(() => document.querySelectorAll('main .el-table__body tr').length === 1)
  assert.ok(Math.abs((await page.evaluate(() => window.scrollY)) - scrollBefore) <= 1, '切换筛选 Tab 不应造成页面跳动')
  assert.ok((await page.locator('.dashboard-records__table').boundingBox()).height >= 360)
  await radio('仅盲区').click()
  await page.waitForFunction(() => document.querySelectorAll('main .el-table__body tr').length === 10)
  await button('查看证据').waitFor()
  assert.equal(last('dashboard/records').get('filter'), 'blind')
  await button('导出 Excel').click()
  await dialog.getByText('5,466 条').waitFor()
  await checkLayer(dialog, 516)
  await screenshot('export')
  await radio('近 90 天', dialog).click()
  await dialog.getByText(/超过/).waitFor()
  assert.equal(await button('确认导出', dialog).isDisabled(), true)
  await radio('自定义日期', dialog).click()
  await dialog.getByPlaceholder('开始日期').waitFor()
  await dialog.getByText('暂无可导出的记录').waitFor()
  assert.equal(await button('确认导出', dialog).isDisabled(), true)
  const desktop = page.viewportSize()
  await page.setViewportSize({ width: 1280, height: 600 })
  await dialog.getByPlaceholder('开始日期').click()
  const calendar = page.locator('.el-picker__popper:visible')
  await checkLayer(calendar)
  assert.equal(await calendar.locator('.el-date-table td').first().evaluate(n => getComputedStyle(n).fontSize), '14px')
  await dismiss(calendar)
  await dismiss(dialog)
  await page.setViewportSize(desktop)
  await page.locator('.el-pagination .btn-next').click()
  await page.locator('.el-pagination li.is-active').getByText('2', { exact: true }).waitFor()
  const beforeResize = calls.length
  await page.locator('.el-pagination .el-select').click()
  await page.getByRole('option', { name: /20/ }).click()
  await page.locator('.el-pagination li.is-active').getByText('1', { exact: true }).waitFor()
  await button('查看证据').waitFor()
  const reloads = calls.slice(beforeResize).filter(c => c.path === 'dashboard/records')
  assert.deepEqual(reloads.map(c => [c.q.get('current'), c.q.get('size')]), [['1', '20']])
  console.log('✓ 看板、键盘切换日期、分页与筛选、按需回放、导出上限')

  await nav('科室管理')
  await rows.first().waitFor()
  await button('文档', rows.first()).click()
  await page.waitForURL('**/admin/kb?deptId=1')
  await rows.nth(5).waitFor()
  assert.equal(last('kb/docs').get('deptId'), '1')
  await verify('知识库管理', 'knowledge')
  await checkListTools('知识库管理', '上传文档')
  await checkSettingsLink('入库设置', '/admin/config/kb')
  assert.equal(await button('重新处理').count(), 1)
  assert.equal(await page.getByRole('progressbar').first().getAttribute('aria-valuenow'), '42')
  await cancelAction(button('重新处理'), '重新处理')
  await cancelAction(button('删除').last(), '删除文档')
  await button('查看失败原因').first().click()
  await page.getByText('上次任务超时').waitFor()
  await button('查看失败原因').last().click()
  const failure = page.locator('.el-popover:visible').filter({ hasText: '文件损坏' })
  await checkLayer(failure, 360)
  assert.ok(await failure.locator('.kb-error').evaluate(n => n.scrollHeight > n.clientHeight && getComputedStyle(n).overflowY === 'auto'))
  await button('查看切片').first().click()
  await drawer.locator('table').waitFor()
  assert.equal(await radio('原文', drawer).count(), 0)
  assert.equal(await drawer.getByRole('button', { name: '切片详情' }).count(), 0)
  assert.ok(await drawer.locator('.kb-chunk__type').first().innerText())
  assert.match(await drawer.locator('.kb-chunk__meta').first().innerText(), /^\d+\s*字$/)
  await drawer.getByText(/查看下属子块/).click()
  await drawer.locator('.kb-chunk--nested table').waitFor()
  await screenshot('chunks')
  await radio('平铺子块', drawer).click()
  await drawer.locator('table').waitFor()
  assert.ok(last('kb/docs/1/chunks'))
  await dismiss(drawer)
  await button('查看切片').last().click()
  await drawer.getByText(/历史文档切片/).waitFor()
  await checkLayer(drawer, 720)
  await drawer.locator('.el-drawer__close-btn').click()
  await drawer.waitFor({ state: 'hidden' })
  await page.locator('.a-query .el-select').nth(1).click()
  await page.getByRole('option', { name: '失败', exact: true }).click()
  await rows.nth(1).waitFor()
  assert.equal(await rows.count(), 2)
  await button('重置').click()
  await rows.nth(5).waitFor()
  await button('上传文档').click()
  await checkLayer(dialog, 536)
  await dialog.locator('.el-select').click()
  const deptOptions = page.locator('.el-select-dropdown:visible .el-select-dropdown__item')
  await deptOptions.first().waitFor()
  const optTexts = await deptOptions.allInnerTexts()
  assert.equal(optTexts.includes('内分泌科'), false, '上传下拉不应包含已停用科室')
  assert.equal(optTexts.includes('儿科'), false, '上传下拉不应包含已停用科室')
  assert.equal(optTexts.some(t => t.includes('已停用')), false)
  await dialog.locator('.el-dialog__title').click()
  const upload = dialog.locator('input[type=file]')
  for (const name of ['a.md', 'b.md']) {
    await upload.setInputFiles({ name, mimeType: 'text/markdown', buffer: Buffer.from('示例') })
    await dialog.getByText(name).waitFor()
  }
  await dismiss(dialog)
  await button('上传文档').click()
  await dialog.getByText('拖入文件或点击选择').waitFor()
  await dismiss(dialog)
  await page.locator('.a-query .el-select').nth(1).click()
  await page.getByRole('option', { name: '失败', exact: true }).click()
  await rows.nth(1).waitFor()
  await button('上传文档').click()
  await upload.setInputFiles({ name: 'b.md', mimeType: 'text/markdown', buffer: Buffer.from('示例') })
  await button('开始入库', dialog).click()
  await rows.first().getByText('b.md').waitFor()
  await rows.first().getByText('正在解析文档').waitFor()
  assert.equal(await rows.first().locator('.kb-progress').getAttribute('data-state'), 'indeterminate')
  assert.equal(last('kb/docs').has('status'), false)
  await dialog.waitFor({ state: 'hidden' })
  await rows.first().getByText('解析 68%').waitFor()
  assert.equal(await rows.first().getByRole('progressbar').getAttribute('aria-valuenow'), '68')
  await rows.first().getByText('9 片').waitFor()
  await rows.first().getByText('已完成').waitFor()
  console.log('✓ 知识库联动、阶段进度、自动轮询推进、重试条件、切片分组、表格与原文、单文件替换')

  await nav('科室管理')
  await rows.nth(9).waitFor()
  await verify('科室管理', 'departments')
  await checkListTools('科室管理', '新增科室')
  await page.locator('.el-pagination .btn-next').click()
  await rows.getByText('眼科').waitFor()
  await page.locator('#dept-name').fill('骨科')
  await page.locator('#dept-name').press('Enter')
  await rows.getByText('骨科').waitFor()
  assert.equal(await rows.count(), 1)
  await button('隐藏搜索').click()
  await page.locator('#dept-name').waitFor({ state: 'hidden' })
  await button('显示搜索').click()
  await button('新增科室').click()
  await checkLayer(dialog, 480)
  await dialog.getByRole('switch').click()
  assert.equal(await dialog.getByRole('switch').getAttribute('aria-checked'), 'false')
  await dismiss(dialog)
  await cancelAction(button('停用'), '停用科室')
  await button('编辑').click()
  await dialog.getByRole('switch').click()
  await cancelAction(button('保存', dialog), '停用科室')
  await checkLayer(dialog, 480)
  await dismiss(dialog)
  await tab('数据看板')
  await page.locator('.trend__column').nth(29).waitFor()
  assert.equal(await radio('仅盲区').getAttribute('aria-checked'), 'true')
  await tab('科室管理')
  await rows.getByText('骨科').waitFor()
  assert.equal(await rows.count(), 1)
  await button('重置').click()
  await rows.nth(9).waitFor()
  await button('新增科室').click()
  await dialog.locator('.el-select').first().click()
  await page.getByRole('option', { name: '中医科', exact: true }).click()
  await button('保存', dialog).click()
  await rows.getByText('中医科').waitFor()
  assert.equal(depts.at(-1).enabled, 1)
  console.log('✓ 科室分页、搜索与重置、切换页签、状态开关、取消停用、新增后定位')

  await page.locator('.el-overlay:visible').first().waitFor({ state: 'hidden' })
  await page.keyboard.press('Control+k')
  await dialog.locator('input:focus').waitFor()
  await checkLayer(dialog, 500)
  await page.keyboard.insertText('用户')
  await page.keyboard.press('Enter')
  await rows.getByText('春风').waitFor()
  await verify('用户管理', 'users')
  await checkListTools('用户管理')
  await checkSettingsLink('前往配置', '/admin/config/sensitive')
  await page.setViewportSize({ width: 1920, height: 920 })
  await cancelAction(button('封禁').first(), '封禁账号')
  await page.setViewportSize({ width: 1024, height: 640 })
  await cancelAction(button('解除禁言'), '解除禁言')
  await page.setViewportSize(desktop)
  await button('查看规则').click()
  await dialog.getByText('当前处置规则').waitFor()
  await checkLayer(dialog, 400)
  await dismiss(dialog)
  await button('明细').first().click()
  await drawer.getByText('非法推广').waitFor()
  await checkLayer(drawer, 680)
  await dismiss(drawer)
  await page.locator('#user-keyword').fill('春风')
  await button('搜索').click()
  await rows.getByText('春风').waitFor()
  assert.equal(await rows.count(), 1)
  await page.locator('#user-keyword').fill('')
  await rows.nth(5).waitFor()
  await page.locator('#user-keyword').fill('青山')
  await page.locator('#user-keyword').press('Enter')
  await rows.getByText('青山').waitFor()
  assert.equal(await rows.count(), 1)
  await page.locator('.um-search .el-input__clear').click()
  await rows.nth(5).waitFor()
  await nav('敏感词库')
  await rows.getByText('导流信息').waitFor()
  await verify('敏感词库', 'words')
  await checkListTools('敏感词库', '添加词条')
  await cancelAction(button('停用').first(), '停用词条')
  await cancelAction(button('转禁止词').first(), '转为禁止词')
  await cancelAction(button('删除').first(), '删除词条')
  await button('添加词条').click()
  await checkLayer(dialog, 480)
  await dialog.locator('input:focus').waitFor()
  await dismiss(dialog)
  const type = page.locator('.el-select').filter({ has: page.getByRole('combobox', { name: '词条类型' }) })
  await type.click()
  await page.getByRole('option', { name: '观察词' }).click()
  await rows.getByText('非法推广').waitFor()
  assert.equal(await rows.count(), 2)
  const more = button('更多操作')
  const moreItem = name => page.getByRole('menuitem', { name, exact: true })
  await more.press('Enter')
  await moreItem('批量导入').waitFor()
  assert.deepEqual(await page.getByRole('menuitem').allInnerTexts(), ['批量导入', '导出备份', '查看规则'])
  await screenshot('words-menu')
  await page.locator('[role="menuitem"]:focus').waitFor()
  await page.keyboard.press('Enter')
  await dialog.locator('textarea:focus').fill('示例词')
  await checkLayer(dialog, 480)
  await dismiss(dialog)
  assert.ok(await more.evaluate(el => el === document.activeElement))
  await more.click()
  await moreItem('查看规则').click()
  await dialog.getByText('当前处置规则').waitFor()
  await checkLayer(dialog, 400)
  assert.equal(await dialog.locator('dt').count(), parameters['sensitive-words/rules'].length)
  await dismiss(dialog)
  await more.click()
  const [backup] = await Promise.all([page.waitForEvent('download'), moreItem('导出备份').click()])
  assert.equal(backup.suggestedFilename(), 'sensitive-words-backup.txt')
  assert.equal(await readFile(await backup.path(), 'utf8'), words.map(w => w.word).join('\n'), '筛选后仍应备份完整词库')
  await type.click()
  await page.getByRole('option', { name: '全部类型' }).click()
  await rows.nth(3).waitFor()
  assert.equal(last('sensitive-words').has('type'), false)
  const settingsLink = await checkSettingsLink('前往配置', '/admin/config/sensitive')
  await settingsLink.press('Enter')
  await page.locator('.param').nth(4).waitFor()
  await verify('敏感词风控', 'sensitive')
  console.log('✓ 列表工具栏、用户筛选与明细、规则、词条类型、键盘导入、全量备份、风控配置')

  await button('收起侧栏').click()
  await page.locator('.a-side--collapsed').waitFor()
  const settings = button('系统配置')
  assert.ok((await settings.boundingBox()).height >= 40)
  await settings.click()
  await screenshot('collapsed')
  await page.getByRole('menuitem', { name: '模型与导诊' }).click()
  await page.locator('.param').nth(6).waitFor()
  await button('展开侧栏').click()
  await page.locator('.model-service').nth(2).waitFor()
  await verify('模型与导诊', 'models')
  assert.equal(calls.some(c => c.path === 'llm/probe'), false)
  await button('连通性测试').click()
  await page.getByText(/连通正常/).nth(2).waitFor()
  await nav('知识库入库')
  const target = page.getByLabel('目标切片长度（字）', { exact: true })
  await target.waitFor()
  await verify('知识库入库', 'ingest')
  await button('目标切片长度（字）的说明').click()
  await page.getByText(/文档切分时优先/).waitFor()
  await target.fill('455')
  await cancelAction(button('关闭知识库入库'), '放弃未保存的修改？', '继续编辑')
  assert.equal(await target.inputValue(), '455')
  await button('刷新当前页面').click()
  await checkLayer(confirmation, 420)
  await button('放弃修改', confirmation).click()
  await confirmation.waitFor({ state: 'hidden' })
  assert.equal(await target.inputValue(), '400')
  await target.fill('425')
  await button('保存配置（1）').click()
  await button('保存配置').waitFor()
  assert.equal(parameters['kb/params'][0].value, '425')
  assert.equal(await target.inputValue(), '425')
  await button('页签操作').click()
  await page.getByRole('menuitem', { name: '全部关闭' }).click()
  await page.locator('.trend__column').nth(29).waitFor()
  assert.equal(await page.locator('.a-tab').count(), 1)
  await page.getByRole('button', { name: /账号菜单/ }).click()
  await cancelAction(page.getByRole('menuitem', { name: '退出登录' }), '退出登录')
  console.log('✓ 桌面确认框、嵌套取消、表单对齐、日历、长文案及抽屉边界')
  console.log('✓ 折叠菜单、模型信息与手动探测、未保存提醒、刷新、配置保存回读、页签管理')

  await radio('近 7 天').click()
  await page.locator('.trend__column').nth(7).waitFor({ state: 'hidden' })
  await radio('全部').click()
  await button('查看证据').waitFor()
  await page.mouse.move(1, 1)
  await page.evaluate(() => window.scrollTo(0, 0))
  for (const [width, height] of [[1024, 768], [1280, 800], [1366, 768], [1920, 1080]]) {
    await page.setViewportSize({ width, height })
    await verify('数据看板', 'dashboard-' + width)
    if (width >= 1280) {
      const scroll = page.locator('.el-table__body-wrapper .el-scrollbar__wrap')
      await page.waitForFunction(node => node.scrollWidth <= node.clientWidth + 1, await scroll.elementHandle())
    }
    assert.ok(await page.locator('.metric').evaluateAll(nodes => nodes.every(n => n.scrollWidth <= n.clientWidth)))
  }
  await page.setViewportSize({ width: 1024, height: 768 })
  await page.route('**/api/admin/dashboard/overview*', route => {
    const data = overview(7)
    data.kpis[0].value = '12345678 次'
    data.kpis[1] = { label: '推荐采纳率（Top-1）', value: '—', ring: '—', pct: 0 }
    return route.fulfill({ json: { code: 200, data } })
  })
  await button('刷新当前页面').click()
  await page.locator('.metric__number').nth(1).filter({ hasText: '—' }).waitFor()
  assert.ok(await page.locator('.metric__number').evaluateAll(nodes => nodes.every(n => n.scrollWidth <= n.clientWidth)))
  const longError = '读取失败 ' + 'document'.repeat(60)
  await page.route('**/api/admin/users*', route => route.fulfill({ json: { code: 500, message: longError } }))
  await nav('用户管理')
  await checkLayer(page.locator('.el-message--error:visible'), 520)
  const empty = page.locator('.el-table__empty-text')
  assert.equal(await empty.innerText(), longError)
  assert.ok(await empty.evaluate(n => n.scrollWidth <= n.clientWidth && parseFloat(getComputedStyle(n).lineHeight) <= 24))
  assert.deepEqual(errors, [])
  console.log('✓ 桌面布局、长数字、无采纳样本、超长错误消息、控制台异常检查')
} catch (e) {
  console.error(errors, '最后一次请求', calls.at(-1))
  throw e
} finally {
  await browser?.close()
  server.httpServer.close()
}
