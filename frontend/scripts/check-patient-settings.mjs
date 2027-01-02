import assert from 'node:assert/strict'
import {
  COMPANIONS,
  DEFAULT_SETTINGS,
  FONT_FAMILIES,
  PROFILE_NOTIFY_OPTIONS,
  SOUND_OPTIONS,
  TURN_NOTIFY_OPTIONS,
  VISIT_CARE_OPTIONS,
  clampFontSize,
  getCompanionMeta,
  normalizeSettings,
  resolveEffectiveTheme,
  resolveFontStack,
  resolveSettingsSection,
  searchSettings,
  UI_FONT_RANGE,
  CONTENT_FONT_RANGE
} from '../src/utils/patientSettings.js'
import { resolvePatientNotice, resolveTurnNotification } from '../src/utils/turnNotify.js'
import { companionLayout } from '../src/utils/companionLayout.js'

// 默认值与非法输入兜底
assert.deepEqual(normalizeSettings(null), DEFAULT_SETTINGS)
assert.deepEqual(normalizeSettings({
  colorMode: 'neon',
  fontFamily: 'comic',
  uiFontSize: 99,
  contentFontSize: 3,
  turnDoneNotify: 'invalid',
  notifyBookingConfirm: 'yes',
  notifySound: 'beep',
  companionId: 'unknown',
  companionVisible: 1
}), {
  ...DEFAULT_SETTINGS,
  uiFontSize: UI_FONT_RANGE.max,
  contentFontSize: CONTENT_FONT_RANGE.min
})

assert.deepEqual(normalizeSettings({
  colorMode: 'dark',
  fontFamily: 'serif',
  uiFontSize: 16,
  contentFontSize: 18,
  turnDoneNotify: 'always',
  notifyBookingConfirm: false,
  notifyFollowup: false,
  notifyCompanion: false,
  notifySound: 'chime',
  notifyProfileCandidate: 'off',
  notifyVisitCare: 'in_app',
  companionId: 'qingnang',
  companionVisible: true
}), {
  ...DEFAULT_SETTINGS,
  colorMode: 'dark',
  fontFamily: 'serif',
  uiFontSize: 16,
  contentFontSize: 18,
  turnDoneNotify: 'always',
  notifyBookingConfirm: false,
  notifyFollowup: false,
  notifyCompanion: false,
  notifySound: 'chime',
  notifyProfileCandidate: 'off',
  notifyVisitCare: 'in_app',
  companionId: 'qingnang',
  companionVisible: true
})

assert.equal(clampFontSize('15.6', UI_FONT_RANGE, 14), 16)
assert.equal(clampFontSize('abc', CONTENT_FONT_RANGE, 15), 15)

// 颜色模式与字体栈
assert.equal(resolveEffectiveTheme('light', true), 'light')
assert.equal(resolveEffectiveTheme('dark', false), 'dark')
assert.equal(resolveEffectiveTheme('system', true), 'dark')
assert.equal(resolveEffectiveTheme('system', false), 'light')
assert.match(resolveFontStack('mono'), /monospace/)
assert.match(resolveFontStack('unknown'), /sans-serif/)
assert.deepEqual(FONT_FAMILIES.map(f => f.value), [
  'system', 'yahei', 'dengxian', 'heiti', 'rounded', 'serif', 'kaiti', 'fangsong', 'mono'
])
assert.equal(new Set(FONT_FAMILIES.map(f => f.stack)).size, FONT_FAMILIES.length)
for (const { value, stack, label } of FONT_FAMILIES) {
  assert.equal(normalizeSettings({ fontFamily: value }).fontFamily, value)
  assert.equal(resolveFontStack(value), stack)
  assert.ok(searchSettings(label).matchedKeys.has('fontFamily'))
}

// 「无」仅隐藏伙伴，保留选中的真实形象，避免向服务端写入 none。
assert.equal(resolveSettingsSection('notifications'), 'notifications')
assert.equal(resolveSettingsSection('other'), 'appearance')
assert.equal(COMPANIONS.length, 3)
assert.equal(COMPANIONS.some((c) => c.id === 'none'), false)
assert.equal(normalizeSettings({ companionId: 'none' }).companionId, 'xiaoxing')
assert.equal(getCompanionMeta('nuandeng').name, '暖灯')
assert.equal(getCompanionMeta('missing').id, 'xiaoxing')
assert.equal(normalizeSettings({ companionSize: 1 }).companionSize, 48)
assert.equal(normalizeSettings({ companionSize: 130 }).companionSize, 120)
assert.equal(normalizeSettings({ companionSize: null }).companionSize, 72)
const custom = normalizeSettings({
  companionId: 'custom', customCompanionBase: 'qingnang',
  customCompanionName: ' 小青 ', customCompanionGreeting: '见到你很高兴！'
})
assert.equal(getCompanionMeta(custom.companionId, custom).name, '小青')
assert.equal(getCompanionMeta(custom.companionId, custom).base, 'qingnang')
assert.equal(getCompanionMeta(custom.companionId, custom).greets[0], '见到你很高兴！')
for (const bad of [{ customCompanionBase: 'custom' }, { customCompanionName: ' ' },
  { customCompanionName: 'x'.repeat(13) }, { customCompanionGreeting: 'a\nb' }]) {
  assert.deepEqual(normalizeSettings({ ...custom, ...bad }), DEFAULT_SETTINGS)
}
assert.equal(searchSettings('伙伴大小').firstSection, 'companion')

// 拖到屏幕四角、改大小和唤起软键盘时，气泡和菜单都不能越过可见视口。
for (const viewport of [
  { left: 0, top: 0, width: 1440, height: 900 },
  { left: 0, top: 0, width: 320, height: 640 },
  { left: 0, top: 0, width: 568, height: 320 },
  { left: 0, top: 0, width: 820, height: 700 },
  { left: 0, top: 0, width: 1024, height: 768 },
  { left: 12, top: 160, width: 390, height: 350 }
]) {
  const positions = [-500, 180, 5000].flatMap(left => [-30, 260, 2000].map(top => ({ left, top })))
  for (const size of [48, 72, 120]) for (const mode of ['home', 'menu', 'compose']) {
    for (const page of ['chat', 'settings']) for (const position of [null, ...positions]) {
      const pos = companionLayout(viewport, size, position, page, mode)
      const x = pos.left + pos.panelLeft
      const y = pos.panelTop == null ? pos.top - 8 - pos.panelHeight : pos.top + pos.panelTop
      assert.ok(pos.left >= viewport.left && pos.left + size <= viewport.left + viewport.width)
      assert.ok(pos.top >= viewport.top && pos.top + size <= viewport.top + viewport.height)
      assert.ok(x >= viewport.left && x + pos.panelWidth <= viewport.left + viewport.width)
      assert.ok(y >= viewport.top && y + pos.panelHeight <= viewport.top + viewport.height)
    }
  }
}

// 对话轮次通知分流（响铃、桌面通知与伙伴气泡）
assert.deepEqual(
  resolveTurnNotification('card', { ...DEFAULT_SETTINGS, turnDoneNotify: 'unfocused', companionVisible: true, notifyCompanion: true }, true),
  { shouldSound: false, shouldDesktop: false, companionTip: '导诊建议已生成，可查看科室位置或前往挂号。' }
)
assert.deepEqual(
  resolveTurnNotification('card', { ...DEFAULT_SETTINGS, turnDoneNotify: 'always', notifySound: 'chime', companionVisible: false }, true),
  { shouldSound: true, shouldDesktop: true, companionTip: '' }
)
assert.deepEqual(
  resolveTurnNotification('card', { ...DEFAULT_SETTINGS, turnDoneNotify: 'unfocused', notifySound: 'default', companionVisible: true, notifyCompanion: false }, false),
  { shouldSound: true, shouldDesktop: true, companionTip: '' }
)
assert.deepEqual(
  resolveTurnNotification('followup', { ...DEFAULT_SETTINGS, turnDoneNotify: 'always', notifyFollowup: false, companionVisible: true }, false),
  { shouldSound: false, shouldDesktop: false, companionTip: '' }
)
assert.deepEqual(
  resolveTurnNotification('booking', { ...DEFAULT_SETTINGS, turnDoneNotify: 'always', notifyBookingConfirm: false, companionVisible: true }, false),
  { shouldSound: false, shouldDesktop: false, companionTip: '' }
)
assert.deepEqual(
  resolveTurnNotification('reply', { ...DEFAULT_SETTINGS, turnDoneNotify: 'off', companionVisible: true, notifyCompanion: true }, false),
  { shouldSound: false, shouldDesktop: false, companionTip: '' }
)

// 桌面通知按聚焦状态分流。站内提醒独立于轮次配置，代挂成功时合并两个渠道。
for (const focused of [true, false]) {
  for (const turnDoneNotify of ['always', 'unfocused', 'off']) {
    const on = turnDoneNotify === 'always' || (turnDoneNotify === 'unfocused' && !focused)
    const s = { ...DEFAULT_SETTINGS, turnDoneNotify }
    const turn = resolvePatientNotice('reply', s, focused)
    assert.equal(turn.desktop, on)
    assert.equal(turn.sound, on)
    assert.equal(resolvePatientNotice('reply', { ...s, notifySound: 'mute' }, focused).sound, false)
    for (const kind of ['followup', 'booking', 'visit', 'candidate']) {
      const decision = resolvePatientNotice(kind, { ...s, notifyFollowup: false, notifyBookingConfirm: false,
        notifyProfileCandidate: 'off', notifyVisitCare: 'off' }, focused)
      assert.ok(!decision.inApp && !decision.desktop && !decision.sound && !decision.companionTip)
    }
    const profile = resolvePatientNotice('candidate', { ...s, notifyProfileCandidate: 'in_app' }, focused)
    assert.ok(profile.inApp && !profile.desktop)
    const visit = resolvePatientNotice('visit', { ...s, notifyVisitCare: 'in_app' }, focused)
    assert.ok(visit.inApp && !visit.desktop)
    const booked = resolvePatientNotice('booking', s, focused)
    assert.equal(booked.desktop, on)
    assert.equal(booked.inApp, turnDoneNotify !== 'off')
    const suppressed = resolvePatientNotice('booking', { ...s, notifyBookingConfirm: false }, focused)
    assert.ok(!suppressed.inApp && !suppressed.desktop && !suppressed.sound && !suppressed.companionTip)
    const manual = resolvePatientNotice('visit', s, focused)
    assert.ok(manual.desktop && manual.inApp)
  }
}
assert.equal(searchSettings('弹窗').firstSection, 'notifications')

// 全部通知偏好交叉验证。每个事件独立声明允许的渠道，避免新增选项落在默认分支而无人察觉。
const modes = {
  always: [true, true],
  unfocused: [false, true],
  off: [false, false]
}
const profileChannels = { push: 'desktop', in_app: 'app', off: '' }
const visitChannels = { push_and_app: 'desktop app', in_app: 'app', off: '' }
const sounds = { default: true, drop: true, chime: true, mute: false }
for (const [options, expected] of [[TURN_NOTIFY_OPTIONS, modes], [PROFILE_NOTIFY_OPTIONS, profileChannels],
  [VISIT_CARE_OPTIONS, visitChannels], [SOUND_OPTIONS, sounds]]) {
  assert.deepEqual(options.map(o => o.value).sort(), Object.keys(expected).sort())
}
const flags = [false, true]
let noticeCases = 0
for (const [mode, policy] of Object.entries(modes))
for (const [sound, audible] of Object.entries(sounds))
for (const [profile, candidate] of Object.entries(profileChannels))
for (const [care, visit] of Object.entries(visitChannels))
for (const focused of flags)
for (const booking of flags)
for (const followup of flags)
for (const companion of flags)
for (const visible of flags) {
  const state = { ...DEFAULT_SETTINGS, turnDoneNotify: mode, notifySound: sound, notifyProfileCandidate: profile,
    notifyVisitCare: care, notifyBookingConfirm: booking, notifyFollowup: followup,
    notifyCompanion: companion, companionVisible: visible }
  const desktop = policy[focused ? 0 : 1]
  const pet = visible && companion && mode !== 'off'
  const bookedVisit = booking && mode !== 'off' && visit.includes('app')
  // 主动测试独立于业务开关。候选、手动挂号不依赖轮次。代挂只发一条合并提醒。
  for (const [event, push, app, card] of [
    ['test', true, false, false],
    ['reply', desktop, false, pet],
    ['card', desktop, false, pet],
    ['followup', followup && desktop, false, followup && pet],
    ['booking', booking && desktop, bookedVisit, booking && pet],
    ['candidate', candidate === 'desktop', candidate === 'app', false],
    ['visit', visit.includes('desktop'), visit.includes('app'), false]
  ]) {
    const result = resolvePatientNotice(event, state, focused)
    assert.deepEqual([result.kind, result.desktop, result.inApp, result.sound, !!result.companionTip],
      [event === 'booking' && bookedVisit ? 'visit' : event, push, app, push && audible, card],
      JSON.stringify({ event, focused, mode, sound, profile, care, booking, followup, companion, visible }))
    noticeCases++
  }
}
console.log('✓ 通知偏好、聚焦状态、声音与伙伴可见性共 ' + noticeCases + ' 个事件组合')

// 左侧搜索过滤
assert.equal(searchSettings('').active, false)
const soundHit = searchSettings('提示音')
assert.equal(soundHit.active, true)
assert.equal(soundHit.firstSection, 'notifications')
assert.ok(soundHit.matchedKeys.has('notifySound'))
const sizeHit = searchSettings('界面字号')
assert.equal(sizeHit.firstSection, 'appearance')
assert.ok(sizeHit.matchedKeys.has('uiFontSize'))
const buddyHit = searchSettings('青囊')
assert.equal(buddyHit.firstSection, 'companion')

console.log('✓ 患者端设置纯规则、字号裁剪、主题切换、伙伴元数据与检索检查通过')
