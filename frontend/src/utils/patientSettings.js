// 患者端设置纯规则与元数据（字段名与后续后端 user_settings 表保持一一对应）。

export const SETTINGS_SECTIONS = Object.freeze(['appearance', 'notifications', 'companion'])

export const UI_FONT_RANGE = Object.freeze({ min: 12, max: 18 })
export const CONTENT_FONT_RANGE = Object.freeze({ min: 13, max: 22 })
export const COMPANION_SIZE_RANGE = Object.freeze({ min: 48, max: 120 })

export const COLOR_MODES = Object.freeze([
  { value: 'system', label: '跟随系统' },
  { value: 'light', label: '浅色' },
  { value: 'dark', label: '深色' }
])

export const FONT_FAMILIES = Object.freeze([
  {
    value: 'system',
    label: '系统',
    stack: "GuideLatin, GuideCN, 'PingFang SC', 'Microsoft YaHei UI', 'Microsoft YaHei', sans-serif"
  },
  {
    value: 'yahei',
    label: '微软雅黑',
    stack: "'Microsoft YaHei', 'Microsoft YaHei UI', 'PingFang SC', 'Noto Sans CJK SC', GuideCN, sans-serif"
  },
  {
    value: 'dengxian',
    label: '等线',
    stack: "DengXian, '等线', 'Hiragino Sans GB', 'Noto Sans SC', GuideCN, sans-serif"
  },
  {
    value: 'heiti',
    label: '经典黑体',
    stack: "SimHei, '黑体', 'Heiti SC', 'Noto Sans CJK SC', GuideCN, sans-serif"
  },
  {
    value: 'rounded',
    label: '柔和圆体',
    stack: "YouYuan, '幼圆', 'Yuanti SC', 'Hiragino Maru Gothic ProN', ui-rounded, GuideCN, sans-serif"
  },
  {
    value: 'serif',
    label: '人文宋体',
    stack: "'Songti SC', 'Noto Serif SC', 'Noto Serif CJK SC', STSong, SimSun, Georgia, serif"
  },
  {
    value: 'kaiti',
    label: '楷体',
    stack: "KaiTi, '楷体', 'Kaiti SC', STKaiti, 'Noto Serif SC', serif"
  },
  {
    value: 'fangsong',
    label: '仿宋',
    stack: "FangSong, '仿宋', STFangsong, 'Songti SC', 'Noto Serif SC', serif"
  },
  {
    value: 'mono',
    label: '清晰等宽',
    stack: "ui-monospace, 'Cascadia Mono', Consolas, 'SFMono-Regular', 'Noto Sans Mono CJK SC', NSimSun, monospace"
  }
])

export const TURN_NOTIFY_OPTIONS = Object.freeze([
  { value: 'unfocused', label: '仅在未聚焦时' },
  { value: 'always', label: '始终提醒' },
  { value: 'off', label: '关闭' }
])

export const SOUND_OPTIONS = Object.freeze([
  { value: 'default', label: '默认' },
  { value: 'chime', label: '杏林风铃' },
  { value: 'drop', label: '轻柔水滴' },
  { value: 'mute', label: '静音' }
])

export const PROFILE_NOTIFY_OPTIONS = Object.freeze([
  { value: 'push', label: '推送' },
  { value: 'in_app', label: '站内提醒' },
  { value: 'off', label: '关闭' }
])

export const VISIT_CARE_OPTIONS = Object.freeze([
  { value: 'push_and_app', label: '推送，站内' },
  { value: 'in_app', label: '仅站内' },
  { value: 'off', label: '关闭' }
])

export const COMPANIONS = Object.freeze([
  {
    id: 'xiaoxing',
    name: '小杏',
    tag: '杏林小鹿',
    desc: '戴着听诊器的暖金小鹿，圆润温和，陪你整理症状与就诊路线。',
    greets: [
      '你好呀，我是小杏！哪里不舒服都可以慢慢说给我听。',
      '先选好不适部位再发问，导诊建议会更贴合你的情况哦。',
      '侧栏的「3D 医院导览」可以帮你找科室位置。'
    ]
  },
  {
    id: 'qingnang',
    name: '青囊',
    tag: '青玉葫芦',
    desc: '源自传统青玉药囊的小精灵，沉稳利落，常伴健康档案与挂号确认。',
    greets: [
      '我是青囊。想问诊时，可以在这里新建对话。',
      '就诊前记得核对健康档案里的过敏史与近期用药记录。',
      '挂号完成后，可以在「我的挂号」里随时复查科室位置。'
    ]
  },
  {
    id: 'nuandeng',
    name: '暖灯',
    tag: '四瓣花光灵',
    desc: '化自医向导四瓣花标识的小光灵，轻快灵动，点亮每一次就医路径。',
    greets: [
      '叮！暖灯报到，想新建对话还是去 3D 医院看看路线？',
      '按下 Alt+Shift+P 就能立刻找到我，随时待命！',
      '希望今天一切顺利，有任何不适都可以随时向医向导咨询。'
    ]
  }
])

export const DEFAULT_SETTINGS = Object.freeze({
  colorMode: 'light',
  fontFamily: 'system',
  uiFontSize: 14,
  contentFontSize: 15,
  turnDoneNotify: 'unfocused',
  notifyBookingConfirm: true,
  notifyFollowup: true,
  notifyCompanion: true,
  notifySound: 'default',
  notifyProfileCandidate: 'push',
  notifyVisitCare: 'push_and_app',
  companionId: 'xiaoxing',
  companionVisible: false,
  companionSize: 72,
  customCompanionBase: 'xiaoxing',
  customCompanionName: '',
  customCompanionGreeting: ''
})

const validValues = {
  colorMode: new Set(COLOR_MODES.map((o) => o.value)),
  fontFamily: new Set(FONT_FAMILIES.map((o) => o.value)),
  turnDoneNotify: new Set(TURN_NOTIFY_OPTIONS.map((o) => o.value)),
  notifySound: new Set(SOUND_OPTIONS.map((o) => o.value)),
  notifyProfileCandidate: new Set(PROFILE_NOTIFY_OPTIONS.map((o) => o.value)),
  notifyVisitCare: new Set(VISIT_CARE_OPTIONS.map((o) => o.value)),
  companionId: new Set(COMPANIONS.map((c) => c.id))
}

function pickEnum(raw, key) {
  return typeof raw === 'string' && validValues[key].has(raw) ? raw : DEFAULT_SETTINGS[key]
}

export function clampFontSize(raw, range, fallback) {
  const text = typeof raw === 'number' ? raw : String(raw ?? '').trim()
  if (text === '') return fallback
  const n = Number(text)
  if (!Number.isFinite(n)) return fallback
  return Math.max(range.min, Math.min(range.max, Math.round(n)))
}

function pickBool(raw, fallback) {
  return typeof raw === 'boolean' ? raw : fallback
}

function displayText(value, max) {
  if (typeof value !== 'string' || value.length > max || /[\u0000-\u001f\u007f-\u009f]/.test(value)) return ''
  return value.trim()
}

// 统一兜底与区间裁剪：本地缓存损坏、缺字段或后续接入服务端老数据时均保持合法。
export function normalizeSettings(raw) {
  const src = raw && typeof raw === 'object' ? raw : {}
  const name = displayText(src.customCompanionName, 12)
  const greeting = displayText(src.customCompanionGreeting, 60)
  const hasCustom = !!(name && greeting && validValues.companionId.has(src.customCompanionBase))
  return {
    colorMode: pickEnum(src.colorMode, 'colorMode'),
    fontFamily: pickEnum(src.fontFamily, 'fontFamily'),
    uiFontSize: clampFontSize(src.uiFontSize, UI_FONT_RANGE, DEFAULT_SETTINGS.uiFontSize),
    contentFontSize: clampFontSize(src.contentFontSize, CONTENT_FONT_RANGE, DEFAULT_SETTINGS.contentFontSize),
    turnDoneNotify: pickEnum(src.turnDoneNotify, 'turnDoneNotify'),
    notifyBookingConfirm: pickBool(src.notifyBookingConfirm, DEFAULT_SETTINGS.notifyBookingConfirm),
    notifyFollowup: pickBool(src.notifyFollowup, DEFAULT_SETTINGS.notifyFollowup),
    notifyCompanion: pickBool(src.notifyCompanion, DEFAULT_SETTINGS.notifyCompanion),
    notifySound: pickEnum(src.notifySound, 'notifySound'),
    notifyProfileCandidate: pickEnum(src.notifyProfileCandidate, 'notifyProfileCandidate'),
    notifyVisitCare: pickEnum(src.notifyVisitCare, 'notifyVisitCare'),
    companionId: hasCustom && src.companionId === 'custom' ? 'custom' : pickEnum(src.companionId, 'companionId'),
    companionVisible: pickBool(src.companionVisible, DEFAULT_SETTINGS.companionVisible),
    companionSize: clampFontSize(src.companionSize, COMPANION_SIZE_RANGE, DEFAULT_SETTINGS.companionSize),
    customCompanionBase: hasCustom ? src.customCompanionBase : DEFAULT_SETTINGS.customCompanionBase,
    customCompanionName: hasCustom ? name : '',
    customCompanionGreeting: hasCustom ? greeting : ''
  }
}

export function resolveEffectiveTheme(colorMode, prefersDark) {
  if (colorMode === 'dark') return 'dark'
  if (colorMode === 'light') return 'light'
  return prefersDark ? 'dark' : 'light'
}

export function resolveFontStack(fontFamily) {
  return (FONT_FAMILIES.find((f) => f.value === fontFamily) || FONT_FAMILIES[0]).stack
}

export function resolveSettingsSection(section) {
  return SETTINGS_SECTIONS.includes(section) ? section : 'appearance'
}

export function getCompanionMeta(id, state) {
  if (id === 'custom' && state?.customCompanionName && state.customCompanionGreeting) {
    const base = getCompanionMeta(state.customCompanionBase)
    return {
      id, base: base.id, name: state.customCompanionName, tag: '自定义',
      greets: [state.customCompanionGreeting, ...base.greets.slice(1)]
    }
  }
  return COMPANIONS.find((c) => c.id === id) || COMPANIONS[0]
}

// 设置页左侧实时检索词表：输入关键字可定位对应分组与条目。
export const SETTINGS_SEARCH_INDEX = Object.freeze([
  { section: 'appearance', key: 'colorMode', text: '颜色模式 浅色 深色 跟随系统 主题 视觉风格 外观' },
  { section: 'appearance', key: 'fontFamily', text: '字体 菜单 对话 控件 外观 幼圆 ' + FONT_FAMILIES.map(f => f.label + ' ' + f.value).join(' ') },
  { section: 'appearance', key: 'uiFontSize', text: '界面字号 基础字号 字体大小 px 外观' },
  { section: 'appearance', key: 'contentFontSize', text: '内容字体大小 对话字号 阅读字号 字体大小 px 外观' },
  { section: 'notifications', key: 'desktopPermission', text: '浏览器通知 授权 权限 站内提醒 测试通知 桌面通知 弹窗' },
  { section: 'notifications', key: 'turnDoneNotify', text: '轮次完成通知 桌面通知 回复 提醒 通知 弹窗 未聚焦 始终' },
  { section: 'notifications', key: 'notifyBookingConfirm', text: '启用代挂确认通知 挂号 改科 提醒 通知' },
  { section: 'notifications', key: 'notifyFollowup', text: '启用追问提醒通知 补充症状 部位 提醒 通知' },
  { section: 'notifications', key: 'notifyCompanion', text: '启用智能伙伴通知 伙伴 提醒 通知' },
  { section: 'notifications', key: 'notifySound', text: '通知提示音 声音 音效 铃声 静音 试听 通知' },
  { section: 'notifications', key: 'notifyProfileCandidate', text: '健康档案候选更新 过敏 既往史 推送 通知' },
  { section: 'notifications', key: 'notifyVisitCare', text: '挂号与诊前关怀 复诊 路线 推送 通知' },
  { section: 'companion', key: 'companion', text: '智能伙伴 迷你界面 小杏 青囊 暖灯 快捷键 浮窗 自定义 创建智能伙伴 伙伴大小 缩放 问候语' }
])

export function searchSettings(query) {
  const q = String(query ?? '').trim().toLowerCase()
  if (!q) return { active: false, firstSection: null, matchedKeys: new Set() }
  const matched = SETTINGS_SEARCH_INDEX.filter((item) => item.text.toLowerCase().includes(q))
  return {
    active: true,
    firstSection: matched[0]?.section || null,
    matchedKeys: new Set(matched.map((item) => item.key))
  }
}
