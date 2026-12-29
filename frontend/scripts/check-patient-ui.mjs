// 患者端 UI 静态规范守卫（零依赖，随 `npm run check` 与 pre-commit 常驻）。
// 令牌值本身不写死在脚本里：以 patient.css 的 .patient-root 为唯一事实源，改配色只需改 patient.css。
import assert from 'node:assert/strict'
import { readdirSync, readFileSync } from 'node:fs'
import { join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const FRONTEND_DIR = resolve(fileURLToPath(import.meta.url), '../..')

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

function walk(dir, exts) {
  const res = []
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) res.push(...walk(full, exts))
    else if (exts.some((ext) => entry.name.endsWith(ext))) res.push(full)
  }
  return res.sort()
}

function rel(file) {
  return relative(FRONTEND_DIR, file).replace(/\\/g, '/')
}

function stripCssComments(css) {
  return css.replace(/\/\*[\s\S]*?\*\//g, '')
}

function stripHtmlComments(html) {
  return html.replace(/<!--[\s\S]*?-->/g, '')
}

function extractSections(src, tag) {
  if (tag !== 'template') {
    const re = new RegExp(`<${tag}\\b[^>]*>([\\s\\S]*?)<\\/${tag}>`, 'gi')
    return [...src.matchAll(re)].map((m) => m[1]).join('\n')
  }
  const tokRe = /<\/?template\b[^>]*>/gi
  const parts = []
  let depth = 0
  let bodyStart = -1
  for (const m of src.matchAll(tokRe)) {
    const tok = m[0]
    if (tok.startsWith('</')) {
      if (depth > 0) {
        depth--
        if (depth === 0 && bodyStart !== -1) {
          parts.push(src.slice(bodyStart, m.index))
          bodyStart = -1
        }
      }
    } else if (!/\/>\s*$/.test(tok)) {
      if (depth === 0) bodyStart = m.index + tok.length
      depth++
    }
  }
  return parts.join('\n')
}

function extractRuleBlocks(css) {
  const clean = stripCssComments(css)
  const blocks = []
  // 匹配非 @ 规则块的顶级选择器及其声明体（允许简单单层嵌套）
  for (const m of clean.matchAll(/(?:^|\n|\})\s*([^{}@\n][^{}@]*)\{([^{}]*)\}/g)) {
    blocks.push({ selector: m[1].trim(), body: m[2] })
  }
  return blocks
}

function findMatchingBrace(str, openIdx) {
  let depth = 0
  for (let i = openIdx; i < str.length; i++) {
    if (str[i] === '{') depth++
    else if (str[i] === '}') {
      depth--
      if (depth === 0) return i
    }
  }
  return -1
}

function findAtBlocks(css, headerRe) {
  const clean = stripCssComments(css)
  const flags = headerRe.flags.includes('g') ? headerRe.flags : `${headerRe.flags}g`
  const re = new RegExp(headerRe.source, flags)
  const blocks = []
  for (const m of clean.matchAll(re)) {
    const braceOpen = m.index + m[0].length - 1
    const braceClose = findMatchingBrace(clean, braceOpen)
    if (braceClose !== -1) {
      blocks.push({
        start: m.index,
        end: braceClose + 1,
        body: clean.slice(braceOpen + 1, braceClose)
      })
    }
  }
  return blocks
}

function stripAtBlocks(css, headerRe) {
  const clean = stripCssComments(css)
  const blocks = findAtBlocks(clean, headerRe)
  if (!blocks.length) return clean
  let out = ''
  let pos = 0
  for (const b of blocks) {
    if (b.start < pos) continue
    out += clean.slice(pos, b.start)
    pos = b.end
  }
  return out + clean.slice(pos)
}

function findRulesForSelector(blocks, targetSelector) {
  return blocks.filter((b) =>
    b.selector.split(',').map((s) => s.trim()).includes(targetSelector)
  )
}

const patientCssPath = join(FRONTEND_DIR, 'src/styles/patient.css')
const patientCss = readFileSync(patientCssPath, 'utf8')
const patientCssClean = stripCssComments(patientCss)

const patientVueFiles = [
  ...walk(join(FRONTEND_DIR, 'src/views/patient'), ['.vue']),
  ...walk(join(FRONTEND_DIR, 'src/components/patient'), ['.vue'])
]
const patientAndLoginVueFiles = [
  ...patientVueFiles,
  join(FRONTEND_DIR, 'src/views/common/Login.vue')
]
const visitCssFile = join(FRONTEND_DIR, 'src/styles/visit.css')
const patientCodeFiles = [
  ...patientAndLoginVueFiles,
  ...walk(join(FRONTEND_DIR, 'src/components/patient/visit'), ['.js']),
  ...walk(join(FRONTEND_DIR, 'src/utils'), ['.js']).filter((f) =>
    ['agentBooking.js', 'agentCheckpoint.js', 'agentStatus.js', 'bodyMap.js',
      'candidateMerge.js', 'chatBody.js', 'conclusion.js', 'datePicker.js',
      'loginForm.js', 'recentVisits.js', 'registerState.js', 'scrollbar.js', 'sessionHistory.js', 'visitIndex.js'].some((n) => f.endsWith(n))
  )
]

const rootMatch = patientCssClean.match(/\.patient-root\s*\{([\s\S]*?)\n\}/)
const patientTokens = new Set(
  [...(rootMatch ? rootMatch[1] : '').matchAll(/(--[a-z0-9-]+)\s*:/g)].map((m) => m[1])
)

check('单作用域令牌：patient.css 仅在 .patient-root 定义令牌、核心语义角色齐备且禁止 :root', () => {
  assert.ok(rootMatch, 'patient.css 缺少 .patient-root { ... } 令牌作用域')
  assert.ok(patientTokens.size >= 10, `patient.css .patient-root 令牌数量过少: ${patientTokens.size}`)
  const requiredTokens = [
    '--bg', '--stage', '--rail', '--surface', '--surface-soft',
    '--ink', '--ink-2', '--ink-3', '--line', '--line-2',
    '--leaf', '--leaf-deep', '--leaf-grad', '--leaf-soft', '--leaf-line',
    '--body-sel', '--body-sel-deep', '--body-sel-soft',
    '--apricot', '--alert'
  ]
  const missingTokens = requiredTokens.filter((t) => !patientTokens.has(t))
  assert.deepEqual(missingTokens, [], `patient.css .patient-root 缺少核心语义令牌: ${missingTokens.join(', ')}`)
  assert.equal(/(^|\n)\s*:root\b/.test(patientCssClean), false, 'patient.css 禁止定义 :root（避免与管理端变量撞名）')
  assert.ok(/prefers-reduced-motion/.test(patientCssClean), 'patient.css 必须包含 prefers-reduced-motion 降级规则')
})

check('零硬编码色值与令牌定义完整：患者端组件 <style> 不写裸 #hex / rgb() 且 var(--*) 均已定义', () => {
  const rawColorHits = []
  const undefVarHits = []

  for (const file of [...patientAndLoginVueFiles, visitCssFile]) {
    const src = readFileSync(file, 'utf8')
    const style = stripCssComments(file === visitCssFile ? src : extractSections(src, 'style'))
    if (!style) continue
    if (file === visitCssFile) assert.doesNotMatch(style, /(^|\n)\s*:root\b/, 'visit.css 禁止定义 :root')

    const rawMatches = style.match(/#[0-9a-fA-F]{3,8}\b|rgba?\([^)]+\)/g)
    if (rawMatches) {
      rawColorHits.push(`${rel(file)}: ${rawMatches.slice(0, 3).join(', ')}`)
    }

    const localDefs = new Set([...style.matchAll(/(--[a-z0-9-]+)\s*:/g)].map((m) => m[1]))
    for (const m of style.matchAll(/var\(\s*(--[a-z0-9-]+)/g)) {
      if (!patientTokens.has(m[1]) && !localDefs.has(m[1])) {
        undefVarHits.push(`${rel(file)}: ${m[1]}`)
      }
    }
  }

  assert.deepEqual(rawColorHits, [], `发现硬编码色值，请改用 patient.css 令牌:\n${rawColorHits.join('\n')}`)
  assert.deepEqual(undefVarHits, [], `引用了未在 patient.css .patient-root 定义的令牌:\n${undefVarHits.join('\n')}`)
})

check('权威称谓零残留：患者端模板与文案禁止残留「分诊」「陪诊」「模拟挂号」', () => {
  const hits = []
  for (const file of patientAndLoginVueFiles) {
    const tpl = stripHtmlComments(extractSections(readFileSync(file, 'utf8'), 'template'))
    const m = tpl.match(/分诊|陪诊|模拟挂号/g)
    if (m) hits.push(`${rel(file)}: ${[...new Set(m)].join('、')}`)
  }
  assert.deepEqual(hits, [], `患者端模板仍残留废弃称谓（统一使用「导诊」「挂号」）:\n${hits.join('\n')}`)
})

check('禁用原生控件：患者端模板禁止 <select> 与 <input type="date|month">', () => {
  const hits = []
  for (const file of patientAndLoginVueFiles) {
    const tpl = stripHtmlComments(extractSections(readFileSync(file, 'utf8'), 'template'))
    if (/<select\b|<input\b[^>]*type\s*=\s*["']?(date|month)["']?/i.test(tpl)) {
      hits.push(rel(file))
    }
  }
  assert.deepEqual(hits, [], `患者端禁止使用原生 <select>/<input type=date|month>:\n${hits.join('\n')}`)
})

check('共享类禁止二处定义外观：患者端组件不得重写 patient.css 的 .p-* 外观属性', () => {
  const sharedClasses = new Set([...patientCssClean.matchAll(/\.(p-[a-z0-9_-]+)/g)].map((m) => m[1]))
  const visualPropRe = /(?:^|;|\s)(background(?:-color|-image)?|border(?:-radius|-color|-width|-style)?|box-shadow|color|font-(?:size|weight|family))\s*:/i
  const hits = []

  for (const file of patientAndLoginVueFiles) {
    const style = extractSections(readFileSync(file, 'utf8'), 'style')
    if (!style) continue
    for (const block of extractRuleBlocks(style)) {
      const selectors = block.selector.split(',').map((s) => s.trim())
      for (const sel of selectors) {
        const bare = sel.match(/^\.(p-[a-z0-9_-]+)$/)
        if (bare && sharedClasses.has(bare[1]) && visualPropRe.test(block.body)) {
          hits.push(`${rel(file)}: ${sel} { ${block.body.trim().slice(0, 60)} }`)
        }
      }
    }
  }
  assert.deepEqual(hits, [], `禁止在页面组件重写 patient.css 共享类外观属性:\n${hits.join('\n')}`)
})

check('物理隔离与 401 单入口：患者端禁止 import admin/element-plus，http 与 sse 共用 authRedirect', () => {
  const crossHits = []
  for (const file of patientCodeFiles) {
    const src = readFileSync(file, 'utf8')
    if (/from\s+['"][^'"]*(?:\/admin\/|views\/admin|element-plus)/i.test(src)) {
      crossHits.push(rel(file))
    }
  }
  assert.deepEqual(crossHits, [], `患者端违反物理隔离，禁止引入 admin 或 element-plus:\n${crossHits.join('\n')}`)

  const httpJs = readFileSync(join(FRONTEND_DIR, 'src/api/http.js'), 'utf8')
  const sseJs = readFileSync(join(FRONTEND_DIR, 'src/utils/sse.js'), 'utf8')
  assert.match(httpJs, /from\s+['"][^'"]*authRedirect['"]/, 'http.js 必须引入 utils/authRedirect')
  assert.match(httpJs, /onUnauthorized\s*\(/, 'http.js 必须调用 onUnauthorized()')
  assert.match(sseJs, /from\s+['"][^'"]*authRedirect['"]/, 'sse.js 必须引入 utils/authRedirect')
  assert.match(sseJs, /onUnauthorized\s*\(/, 'sse.js 必须调用 onUnauthorized()')
})

check('助手正文：追问、资料和普通回复共用正文排版，保留文本转义与复制', () => {
  const chat = readFileSync(join(FRONTEND_DIR, 'src/views/patient/Chat.vue'), 'utf8')
  const tpl = stripHtmlComments(extractSections(chat, 'template'))
  const labels = extractSections(chat, 'script').match(/\breplyLabels\s*=\s*\{([^}]*)\}/)?.[1] || ''
  for (const role of ['ai', 'question', 'info']) {
    assert.match(labels, new RegExp('\\b' + role + '\\s*:'), role + ' 必须使用统一的助手正文')
  }
  assert.doesNotMatch(labels, /\bnotice\s*:/, '系统提示须独立展示')
  assert.match(tpl, /<div\b[^>]*v-else-if="replyLabels\[m\.type\]"[^>]*:aria-label=/, '助手正文应保留读屏说明')
  assert.doesNotMatch(tpl, /\bp-ask\b|\bp-ai__tag\b/, '普通回答不需要额外标题和强调色块')
  assert.equal((tpl.match(/class="p-ai__text"/g) || []).length, 1)
  assert.match(tpl, /class="p-ai__text">\s*\{\{\s*m\.content\s*\}\}/)
  assert.match(tpl, /<CopyButton[^>]*:content="m\.content"[^>]*:aria-label="[^"]*replyLabels\[m\.type\]/)

  // 仅限助手正文及其容器。警告、暂停操作和患者自己的气泡各自保留样式。
  const blocks = extractRuleBlocks(patientCssClean + '\n' + extractSections(chat, 'style'))
  assert.ok(findRulesForSelector(blocks, '.p-ai__text').some(({ body }) =>
    /\bwhite-space\s*:\s*(?:pre-wrap|pre-line|break-spaces)\b/.test(body)), '助手正文应支持原文换行')
  for (const { selector, body } of blocks) {
    if (!selector.split(',').some(s => /(?:^|[\s>])\.p-ai(?:__bd|__text)?$/.test(s.trim()))) continue
    for (const [, prop, value] of body.matchAll(/(?:^|;)\s*(background(?:-color|-image)?|border(?:-left|-inline-start)?|box-shadow)\s*:\s*([^;]+)/gi)) {
      assert.match(value.trim(), /^(?:none|transparent|0|initial|unset)(?:\s*!important)?$/i,
        selector + ' 的 ' + prop + ' 给普通回答添加了装饰，请保留纯正文')
    }
  }
})

check('系统提示：回放保留 notice 定性，流结束清掉空助手占位', () => {
  const chat = readFileSync(join(FRONTEND_DIR, 'src/views/patient/Chat.vue'), 'utf8')
  assert.match(chat, /v-else-if="m\.type === 'notice'"[^>]*class="p-notice"/)
  assert.match(chat, /class="p-notice__label">系统提示</)
  assert.match(chat, /\['user', 'question', 'info', 'notice'\]\.includes\(m\.role\)/)
  const done = chat.match(/onDone:\s*\(\)\s*=>\s*\{([\s\S]*?)\n\s*\},/)
  assert.ok(done, '必须保留 done 收尾入口')
  assert.match(done[1], /if \(turnErrored \|\| turnPaused\) return/)
  assert.match(done[1], /if \(bubble\.type === 'ai' && !bubble\.content\) chat\.removeEntry\(bubble\)/)
  assert.match(chat, /mute\.value\) return/)
  assert.match(chat, /<p class="p-mute__desc">\{\{ mute\.message \}\}<\/p>/)
})

check('禁言态：输入区换成禁用条，倒计时只信服务端并保留回查入口', () => {
  const chat = readFileSync(join(FRONTEND_DIR, 'src/views/patient/Chat.vue'), 'utf8')
  assert.match(chat, /v-if="mute"[^>]*class="p-composer__box p-composer__box--muted"/)
  assert.match(chat, /class="p-mute__title">暂时限制发言</)
  assert.match(chat, /\{\{ muteText \}\}/)
  assert.match(chat, /onMuted:\s*\(payload\)\s*=>/)
  assert.match(chat, /refreshRestriction\(true\)/)
  assert.match(chat, /getRestriction/)
})

check('3D 人体图 SVG ID 隔离：HumanBodyFigure 禁止静态 id 且须使用 useId()', () => {
  const figure = readFileSync(join(FRONTEND_DIR, 'src/components/patient/HumanBodyFigure.vue'), 'utf8')
  const tpl = stripHtmlComments(extractSections(figure, 'template'))
  const script = extractSections(figure, 'script')
  assert.match(script, /\buseId\s*\(/, 'HumanBodyFigure.vue 必须调用 useId() 隔离 SVG <defs> ID')
  assert.equal(/(?:^|\s)id\s*=\s*["']/.test(tpl), false, 'HumanBodyFigure.vue 禁止写静态 id="..."（多实例同屏会串色/失效）')
  assert.match(tpl, /:id="`\$\{uid\}-/, 'HumanBodyFigure.vue <defs> 元素必须使用 :id="`${uid}-...`"')
})

check('首屏水平引线防遮挡：.p-studio__pins / .p-studio__pin 禁接点击且仅外侧胶囊可点', () => {
  const emptySrc = readFileSync(join(FRONTEND_DIR, 'src/components/patient/EmptyState.vue'), 'utf8')
  const tpl = stripHtmlComments(extractSections(emptySrc, 'template'))
  const style = extractSections(emptySrc, 'style')

  assert.equal(
    /<button\b[^>]*class="[^"]*\bp-studio__pin(?:\s|")/i.test(tpl),
    false,
    'EmptyState.vue .p-studio__pin 外层不得是 <button>，防止水平引线横跨上臂遮挡 arm:vl 点击'
  )
  assert.match(
    tpl,
    /<button\b[^>]*class="[^"]*\bp-studio__pinpill(?:\s|")/i,
    'EmptyState.vue 引线外侧胶囊按钮须保留独立 <button class="p-studio__pinpill">'
  )

  const blocks = extractRuleBlocks(style)
  const pinsRule = findRulesForSelector(blocks, '.p-studio__pins')[0]
  const pinRule = findRulesForSelector(blocks, '.p-studio__pin')[0]
  const pillRule = findRulesForSelector(blocks, '.p-studio__pinpill')[0]
  assert.ok(pinsRule && /pointer-events\s*:\s*none\b/i.test(pinsRule.body), '.p-studio__pins 必须设置 pointer-events: none')
  assert.ok(pinRule && /pointer-events\s*:\s*none\b/i.test(pinRule.body), '.p-studio__pin 必须设置 pointer-events: none')
  assert.ok(pillRule && /pointer-events\s*:\s*auto\b/i.test(pillRule.body), '.p-studio__pinpill 必须设置 pointer-events: auto')
})

check('Chromium 121+ 滚动条保护：scrollbar-width/color 仅允许写在 Firefox @supports 兜底块内', () => {
  const supportsRe = /@supports\s+not\s+selector\(\s*::-webkit-scrollbar\s*\)\s*\{/
  assert.ok(supportsRe.test(patientCssClean), 'patient.css 必须保留 @supports not selector(::-webkit-scrollbar) 兜底块')

  const hits = []
  const cssAfterStrip = stripAtBlocks(patientCssClean, supportsRe)
  if (/\bscrollbar-(?:width|color)\s*:/i.test(cssAfterStrip)) {
    hits.push(rel(patientCssPath))
  }
  for (const file of patientAndLoginVueFiles) {
    const style = extractSections(readFileSync(file, 'utf8'), 'style')
    if (!style) continue
    const stripped = stripAtBlocks(style, supportsRe)
    if (/\bscrollbar-(?:width|color)\s*:/i.test(stripped)) {
      hits.push(rel(file))
    }
  }
  assert.deepEqual(hits, [], `禁止在 @supports not selector(::-webkit-scrollbar) 之外使用 scrollbar-width/color:\n${hits.join('\n')}`)
})

check('首页登录弹窗保留草稿，轮播只提供选图指示点，编辑时停止自动切换', () => {
  const chat = readFileSync(join(FRONTEND_DIR, 'src/views/patient/Chat.vue'), 'utf8')
  const login = readFileSync(join(FRONTEND_DIR, 'src/views/common/Login.vue'), 'utf8')
  const carousel = readFileSync(join(FRONTEND_DIR, 'src/components/patient/LoginCarousel.vue'), 'utf8')
  const modal = stripHtmlComments(extractSections(chat, 'template')).match(/<LoginDialog\b[^>]*>/)?.[0] || ''
  assert.match(modal, /v-if="loginOpen"/, '登录应在导诊首页打开')
  assert.match(modal, /:has-draft="[^"]*chat\.guestDraft"/, '弹窗应获知已有草稿')
  assert.match(modal, /@close="dismissLogin"/)
  assert.match(modal, /@authenticated="finishLogin"/)
  const form = stripHtmlComments(extractSections(login, 'template'))
  assert.match(form, /<dialog\b[\s\S]*<LoginCarousel\b[^>]*:editing="[^"]*\bediting\b[\s\S]*<form\b/)
  assert.match(extractSections(login, 'script'), /\.showModal\(\)/)

  const tpl = stripHtmlComments(extractSections(carousel, 'template'))
  const controls = tpl.match(/<button\b[^>]*>/gi) || []
  assert.ok(controls.length && controls.every(tag => /\bp-tour__dot\b/.test(tag) && /:aria-current=/.test(tag)),
    '轮播只保留标记当前图片的指示点，不显示方向或暂停按钮')
  const script = extractSections(carousel, 'script')
  const playing = script.match(/\bplaying\s*=\s*computed\(\s*\(\)\s*=>\s*([^)]+)\)/)?.[1] || ''
  assert.match(script, /prefers-reduced-motion:\s*reduce/)
  assert.match(playing, /!props\.editing\b/, '输入期间应停止自动切换')
  assert.match(playing, /!reduced\.value\b/, '减少动态效果时应停止自动切换')
  assert.match(playing, /!hidden\.value\b/, '页面进入后台时应停止自动切换')
  assert.match(script, /\bwatch\(\s*\[[^\]]*\bplaying\b[^\]]*\][\s\S]*?\bsetTimeout\([\s\S]*?\bclearTimeout\(/,
    '自动轮播应跟随播放条件启动并清理计时器')
})

check('游客态与 401 口径：发送按钮不按游客禁用，登出带 skipAuthRedirect 且 401 真值表严格收敛', () => {
  const chat = readFileSync(join(FRONTEND_DIR, 'src/views/patient/Chat.vue'), 'utf8')
  const chatTpl = stripHtmlComments(extractSections(chat, 'template'))
  const sendButtons = [...chatTpl.matchAll(/<button\b([^>]*)>([\s\S]*?)<\/button>/gi)]
    .filter((m) => /\bp-composer__send\b/.test(m[1]))
  assert.ok(sendButtons.length >= 1, 'Chat.vue 未找到 .p-composer__send 按钮')
  assert.doesNotMatch(chatTpl, /p-composer__hint--guest/, '游客发送时不再需要二次点击提示')
  assert.match(chatTpl, /@keydown\.enter\.exact="onEnter"/, '输入框回车应经过输入法检查')
  assert.match(chat, /function onEnter\(\w+\)\s*\{\s*if\s*\([^)]*\bisComposing\b[^)]*\)\s*return\s+[^}]*\bsend\(\)/,
    '中文输入法选词时应跳过发送')
  assert.match(chat, /function send\(text\)[\s\S]*?if \(user\.isGuest\)\s*\{\s*goLogin\(\)\s*return\s*\}/,
    '游客点击发送应直接打开登录弹窗，并在提交主诉前返回')
  for (const [, attrs] of sendButtons) {
    const disMatch = attrs.match(/:disabled="([^"]*)"/)
    if (disMatch) {
      assert.equal(/\bisGuest\b|\btoken\b/.test(disMatch[1]), false, `.p-composer__send :disabled 禁止引用 isGuest/token: ${disMatch[1]}`)
    }
  }
  assert.ok(
    sendButtons.some(([, attrs]) => /:disabled="chat\.streaming \|\| awaitingParts \|\| !draft\.trim\(\)"/.test(attrs)),
    'Chat.vue 发送按钮必须保留 :disabled="chat.streaming || awaitingParts || !draft.trim()"'
  )

  const authApi = readFileSync(join(FRONTEND_DIR, 'src/api/auth.js'), 'utf8')
  assert.match(authApi, /logout\s*\([\s\S]*skipAuthRedirect\s*:\s*true/, 'auth.js logout() 必须传入 skipAuthRedirect: true')

  const authRedirectSrc = readFileSync(join(FRONTEND_DIR, 'src/utils/authRedirect.js'), 'utf8')
  const body = authRedirectSrc
    .replace(/^\s*import\s+[^\n]+\n/gm, '')
    .replace(/export\s+function\s+onUnauthorized\b/, 'function onUnauthorized')
    .concat('\nreturn onUnauthorized;')
  const makeOnUnauthorized = new Function('router', 'useUserStore', 'useChatStore', body)

  const cases = [
    { name: 'public+guest', pub: true, guest: true, path: '/', fullPath: '/', expectReset: 0, expectPush: null },
    { name: 'public+expired', pub: true, guest: false, path: '/', fullPath: '/?q=1', expectReset: 1, expectPush: { path: '/login', query: { redirect: '/?q=1' } } },
    { name: 'auth+guest', pub: false, guest: true, path: '/register', fullPath: '/register?recordId=9', expectReset: 1, expectPush: { path: '/login', query: { redirect: '/register?recordId=9' } } },
    { name: 'auth+expired', pub: false, guest: false, path: '/register', fullPath: '/register', expectReset: 1, expectPush: { path: '/login', query: { redirect: '/register' } } },
    { name: 'on-login', pub: false, guest: false, path: '/login', fullPath: '/login', expectReset: 1, expectPush: null }
  ]
  for (const c of cases) {
    let chatReset = 0
    let userLogout = 0
    const pushes = []
    const fn = makeOnUnauthorized(
      { currentRoute: { value: { meta: { public: c.pub }, path: c.path, fullPath: c.fullPath } }, push: (arg) => pushes.push(arg) },
      () => ({ isGuest: c.guest, logout: () => { userLogout++ } }),
      () => ({ reset: () => { chatReset++ } })
    )
    fn()
    assert.equal(chatReset, c.expectReset, `401 真值表 [${c.name}] chatReset 断言失败`)
    assert.equal(userLogout, c.expectReset, `401 真值表 [${c.name}] userLogout 断言失败`)
    assert.deepEqual(pushes, c.expectPush ? [c.expectPush] : [], `401 真值表 [${c.name}] router.push 断言失败`)
  }
})

check('首屏必选部位与对话期只读锁定：无直输跳过入口、对话禁重选人体图且发送按钮纯 SVG 图标', () => {
  const emptySrc = readFileSync(join(FRONTEND_DIR, 'src/components/patient/EmptyState.vue'), 'utf8')
  assert.equal(
    /p-studio__nextcue|已填入下方输入框|p-studio__freebtn|直接打字描述/.test(emptySrc),
    false,
    'EmptyState.vue 不得残留冗余提示条或跳过选部位的直输入口'
  )

  const chat = readFileSync(join(FRONTEND_DIR, 'src/views/patient/Chat.vue'), 'utf8')
  const chatTpl = stripHtmlComments(extractSections(chat, 'template'))
  assert.equal(/\bp-composer__map\b/.test(chatTpl), false, 'Chat.vue 对话区禁止保留「人体图选部位」入口')
  assert.match(chatTpl, /<BodyMapOverlay\b[^>]*v-if="isEmpty"/, 'Chat.vue <BodyMapOverlay> 仅允许在首轮 isEmpty 时挂载')
  assert.match(chatTpl, /<div\b[^>]*v-if="!isEmpty[^"]*"[^>]*class="[^"]*\bp-composer__ctx\b/, 'Chat.vue .p-composer__ctx 须带 !isEmpty 门控')
  assert.equal(/removeChipAt|调整部位/.test(chat), false, 'Chat.vue 对话期间只读部位横幅不得保留删改按钮')

  const sendButtons = [...chatTpl.matchAll(/<button\b([^>]*)>([\s\S]*?)<\/button>/gi)]
    .filter((m) => /\bp-composer__send\b/.test(m[1]))
  assert.ok(sendButtons.length >= 2, 'Chat.vue 应包含发送与暂停两态纯图标 .p-composer__send 按钮')
  for (const [, attrs, inner] of sendButtons) {
    assert.match(attrs, /:?aria-label\s*=/, '.p-composer__send 必须声明 aria-label')
    assert.match(inner, /<svg\b/i, '.p-composer__send 内部必须包含 SVG 图标')
    const visibleText = inner.replace(/<svg\b[\s\S]*?<\/svg>/gi, '').trim()
    assert.equal(visibleText, '', `.p-composer__send 禁止包含文字，仅保留纯图标（当前发现: "${visibleText}"）`)
  }
})

check('长对话中的卡片保持完整高度，避免内部的挂号与提醒被裁切', () => {
  const entries = findRulesForSelector(extractRuleBlocks(patientCssClean), '.p-thread > *')
  assert.ok(entries.some(({ body }) => /\bflex\s*:\s*(none|0\s+0\s+auto)\s*;|\bflex-shrink\s*:\s*0\s*;/.test(body)),
    '消息项不应收缩，须让 .p-thread 滚动')
})

check('结论卡信息层级：警报与档案独立前置，去挂号先于参考依据且依据默认折叠', () => {
  const card = readFileSync(join(FRONTEND_DIR, 'src/components/patient/ConclusionCard.vue'), 'utf8')
  const script = extractSections(card, 'script')
  const tpl = stripHtmlComments(extractSections(card, 'template'))

  assert.match(script, /\bcitesOpen\s*=\s*ref\(\s*false\s*\)/, 'ConclusionCard.vue citesOpen 必须默认折叠为 ref(false)')
  const idxAlerts = tpl.indexOf('p-card__alerts')
  const idxHead = tpl.indexOf('p-card__head')
  const idxProfile = tpl.indexOf('card.profileText')
  const idxDock = tpl.indexOf('p-conc__dock')
  const idxFoot = tpl.indexOf('p-conc__foot')
  assert.ok(idxAlerts !== -1 && idxHead !== -1 && idxProfile !== -1 && idxDock !== -1 && idxFoot !== -1, 'ConclusionCard.vue 缺少核心信息区段')
  assert.ok(
    idxAlerts < idxHead && idxHead < idxProfile && idxProfile < idxDock && idxDock < idxFoot,
    'ConclusionCard.vue DOM 顺序必须满足：硬警报 < 推荐科室 < 档案参考行 < 行动坞 < 判断依据'
  )
  const footHtml = tpl.slice(idxFoot)
  assert.match(footHtml, /v-if="citesOpen"[\s\S]*card\.cites/, 'ConclusionCard.vue .p-conc__foot 须用 v-if="citesOpen" 折叠 card.cites')
})

check('导诊单栏：对话播报当前进度，确认页渲染唯一步骤条，二者共用 guideStage', () => {
  for (const relPath of ['src/views/patient/Chat.vue', 'src/views/patient/SimRegister.vue']) {
    const src = readFileSync(join(FRONTEND_DIR, relPath), 'utf8')
    assert.match(src, /from\s+['"][^'"]*guideStage['"]/, `${relPath} 必须引入 utils/guideStage`)
    assert.match(src, /\bGUIDE_STEPS\b/, `${relPath} 必须使用 GUIDE_STEPS`)
    assert.doesNotMatch(src, /<ConsultSteps\b|consult-campus/, '导诊与挂号不可重复添加侧栏')
    if (relPath.endsWith('/Chat.vue')) {
      assert.match(src, /p-chat__progress[^>]*role="status"/, '对话页须以无障碍状态播报进度')
      assert.doesNotMatch(src, /class="p-steps\b/, '对话页不放步骤条')
    } else {
      assert.match(src, /class="p-steps\b/, '确认挂号页保留步骤条')
    }
  }
  const card = readFileSync(join(FRONTEND_DIR, 'src/components/patient/ConclusionCard.vue'), 'utf8')
  assert.equal(/\bp-band\b|\bp-steps\b|\bGUIDE_STEPS\b/.test(card), false, 'ConclusionCard.vue 禁止复现步骤条或 p-band')
})

check('容器查询与移动防裁切：@container 挂父包裹层、移动空态自然流且侧栏抽屉关闭态隐藏', () => {
  const emptyStyle = extractSections(readFileSync(join(FRONTEND_DIR, 'src/components/patient/EmptyState.vue'), 'utf8'), 'style')
  const emptyBlocks = extractRuleBlocks(emptyStyle)
  const wrapRule = findRulesForSelector(emptyBlocks, '.p-studio__wrap')[0]
  const studioRule = findRulesForSelector(emptyBlocks, '.p-studio')[0]
  assert.ok(wrapRule && /container-type\s*:\s*inline-size\b/i.test(wrapRule.body), 'EmptyState.vue .p-studio__wrap 必须声明 container-type: inline-size')
  assert.equal(Boolean(studioRule && /container-type\s*:/i.test(studioRule.body)), false, 'EmptyState.vue .p-studio 自身不得声明 container-type')

  const chatStyle = extractSections(readFileSync(join(FRONTEND_DIR, 'src/views/patient/Chat.vue'), 'utf8'), 'style')
  const chatMobileBodies = findAtBlocks(chatStyle, /@media\s*\(\s*max-width\s*:\s*767px\s*\)\s*\{/)
    .map((b) => b.body)
    .join('\n')
  const emptyComposerRule = findRulesForSelector(extractRuleBlocks(chatMobileBodies), '.p-chat__main.is-empty .p-composer')[0]
  assert.ok(
    emptyComposerRule && /position\s*:\s*static\b/i.test(emptyComposerRule.body),
    'Chat.vue @media (max-width: 767px) 内 .p-chat__main.is-empty .p-composer 必须声明 position: static'
  )

  const railStyle = extractSections(readFileSync(join(FRONTEND_DIR, 'src/components/patient/SideRail.vue'), 'utf8'), 'style')
  const railMobileBodies = findAtBlocks(railStyle, /@media\s*\(\s*max-width\s*:\s*767px\s*\)\s*\{/)
    .map((b) => b.body)
    .join('\n')
  const railMobileBlocks = extractRuleBlocks(railMobileBodies)
  const sideRule = findRulesForSelector(railMobileBlocks, '.p-chat__side')[0]
  const sideOpenRule = findRulesForSelector(railMobileBlocks, '.p-chat__side.is-open')[0]
  assert.ok(sideRule && /visibility\s*:\s*hidden\b/i.test(sideRule.body), 'SideRail.vue 手机抽屉关闭态 .p-chat__side 必须声明 visibility: hidden')
  assert.match(sideRule.body, /height\s*:\s*var\(--vv-height\)/, '手机抽屉须跟随对话页的可见高度，避免软键盘遮挡')
  assert.match(sideRule.body, /var\(--vv-offset\)/, '手机抽屉须跟随可见视口偏移，避免标题被裁切')
  assert.ok(sideOpenRule && /visibility\s*:\s*visible\b/i.test(sideOpenRule.body), 'SideRail.vue 手机抽屉展开态 .p-chat__side.is-open 必须声明 visibility: visible')
})

check('人体图首轮必选门禁与回显接线：门禁硬拦截、对话期保留只读横幅、关闭按钮复位与无双焦点环', () => {
  const chat = readFileSync(join(FRONTEND_DIR, 'src/views/patient/Chat.vue'), 'utf8')
  const chatTpl = stripHtmlComments(extractSections(chat, 'template'))
  assert.match(chatTpl, /<BodyMapOverlay\b[^>]*:initial="parts"/, 'Chat.vue 必须向 BodyMapOverlay 传入 :initial="parts"')
  assert.match(chatTpl, /<textarea\b[^>]*:disabled="awaitingParts"/, 'Chat.vue 输入框未选部位时必须 :disabled="awaitingParts"')
  const sendBody = chat.match(/function send\s*\([^)]*\)\s*\{([\s\S]*?)\n\}/)
  assert.ok(sendBody && /awaitingParts\.value/.test(sendBody[1]), 'Chat.vue send() 入口必须硬拦截 awaitingParts.value')
  assert.match(chat, /\breplaceDeclaredSentence\s*\(/, 'Chat.vue 必须调用 replaceDeclaredSentence() 替换旧部位声明句')
  const deliveredMatch = chat.match(/const markPartsDelivered\s*=\s*\(\)\s*=>\s*\{([\s\S]*?)\}/)
  assert.ok(
    deliveredMatch &&
    /partsSubmitted\.value\s*=\s*true/.test(deliveredMatch[1]) &&
    !/parts\.value\s*=/.test(deliveredMatch[1]),
    'Chat.vue markPartsDelivered 须标记已提交且保留 parts.value，确保对话期间顶部只读部位横幅持续可见'
  )

  const overlay = readFileSync(join(FRONTEND_DIR, 'src/components/patient/BodyMapOverlay.vue'), 'utf8')
  assert.match(
    overlay,
    /stateFromLocations\(\s*props\.initial\.locations\s*,\s*props\.initial\.feelings\s*\)/,
    'BodyMapOverlay.vue 必须使用 stateFromLocations(props.initial.locations, props.initial.feelings) 回显'
  )
  assert.equal(/说不清在哪儿|\bgiveUp\b/.test(overlay), false, 'BodyMapOverlay.vue 不得保留跳过选部位的「说不清在哪儿」出口')

  const cssBlocks = extractRuleBlocks(patientCssClean)
  const tagX = findRulesForSelector(cssBlocks, '.p-tag__x')[0]
  assert.ok(
    tagX &&
    /box-sizing\s*:\s*border-box\b/i.test(tagX.body) &&
    /padding\s*:\s*0\b/i.test(tagX.body) &&
    /border\s*:\s*0\b/i.test(tagX.body),
    'patient.css .p-tag__x 必须显式设置 box-sizing: border-box; padding: 0; border: 0'
  )

  for (const sel of ['.p-tagbox__in:focus-visible', '.p-composer__input:focus-visible']) {
    const rule = findRulesForSelector(cssBlocks, sel)[0]
    assert.ok(rule && /outline\s*:\s*(?:none|0)\b/i.test(rule.body), `patient.css ${sel} 必须禁用默认 outline（防止叠出双焦点环）`)
  }
})

console.log(`\n✓ 患者端 UI 静态守卫 ${count} 项检查全部通过`)
