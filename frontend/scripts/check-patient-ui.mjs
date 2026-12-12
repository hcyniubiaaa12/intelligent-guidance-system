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
  const re = new RegExp(`<${tag}\\b[^>]*>([\\s\\S]*?)<\\/${tag}>`, 'gi')
  const parts = []
  for (const m of src.matchAll(re)) parts.push(m[1])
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
const patientCodeFiles = [
  ...patientVueFiles,
  ...walk(join(FRONTEND_DIR, 'src/utils'), ['.js']).filter((f) =>
    ['agentBooking.js', 'agentCheckpoint.js', 'agentStatus.js', 'bodyMap.js',
      'candidateMerge.js', 'chatBody.js', 'conclusion.js', 'datePicker.js',
      'loginScene3d.js', 'recentVisits.js', 'registerState.js', 'scrollbar.js'].some((n) => f.endsWith(n))
  )
]

const rootMatch = patientCssClean.match(/\.patient-root\s*\{([\s\S]*?)\n\}/)
const patientTokens = new Set(
  [...(rootMatch ? rootMatch[1] : '').matchAll(/(--[a-z0-9-]+)\s*:/g)].map((m) => m[1])
)

check('单作用域令牌：patient.css 仅在 .patient-root 定义令牌且禁止 :root', () => {
  assert.ok(rootMatch, 'patient.css 缺少 .patient-root { ... } 令牌作用域')
  assert.ok(patientTokens.size >= 10, `patient.css .patient-root 令牌数量过少: ${patientTokens.size}`)
  assert.equal(/(^|\n)\s*:root\b/.test(patientCssClean), false, 'patient.css 禁止定义 :root（避免与管理端变量撞名）')
  assert.ok(/prefers-reduced-motion/.test(patientCssClean), 'patient.css 必须包含 prefers-reduced-motion 降级规则')
})

check('零硬编码色值与令牌定义完整：患者端组件 <style> 不写裸 #hex / rgb() 且 var(--*) 均已定义', () => {
  const rawColorHits = []
  const undefVarHits = []

  for (const file of patientVueFiles) {
    const src = readFileSync(file, 'utf8')
    const style = stripCssComments(extractSections(src, 'style'))
    if (!style) continue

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

  for (const file of patientVueFiles) {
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

console.log(`\n✓ 患者端 UI 静态守卫 ${count} 项检查全部通过`)
