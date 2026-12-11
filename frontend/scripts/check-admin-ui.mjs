// 管理端 UI 静态规范守卫（零依赖，随 `npm run check` 与 pre-commit 常驻）。
// 色板与令牌本身不写死：从 admin.css（.admin-root）与 element-override.css（:root）动态比对。
import assert from 'node:assert/strict'
import { readdirSync, readFileSync } from 'node:fs'
import { join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const FRONTEND_DIR = resolve(fileURLToPath(import.meta.url), '../..')
const REPO_ROOT = resolve(FRONTEND_DIR, '..')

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
  return relative(REPO_ROOT, file).replace(/\\/g, '/')
}

function stripCssComments(css) {
  return css.replace(/\/\*[\s\S]*?\*\//g, '')
}

function stripHtmlComments(html) {
  return html.replace(/<!--[\s\S]*?-->/g, '')
}

function stripJsComments(js) {
  return js.replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '')
}

function extractSections(src, tag) {
  const re = new RegExp(`<${tag}\\b[^>]*>([\\s\\S]*?)<\\/${tag}>`, 'gi')
  const parts = []
  for (const m of src.matchAll(re)) parts.push(m[1])
  return parts.join('\n')
}

function extractVars(css, blockRe) {
  const m = stripCssComments(css).match(blockRe)
  assert.ok(m, `未找到目标 CSS 作用域块: ${blockRe}`)
  const map = new Map()
  for (const decl of m[1].matchAll(/(--[a-z0-9-]+)\s*:\s*([^;]+);/g)) {
    map.set(decl[1], decl[2].trim())
  }
  return map
}

const adminVueFiles = walk(join(FRONTEND_DIR, 'src/views/admin'), ['.vue'])
const adminCodeFiles = [
  ...adminVueFiles,
  ...['adminParamHelp.js', 'evidenceReplay.js', 'markdownTable.js', 'pager.js'].map((n) =>
    join(FRONTEND_DIR, 'src/utils', n)
  )
]

check('双作用域令牌对称：admin.css(.admin-root) 与 element-override.css(:root) 变量键与值一致', () => {
  const adminCss = readFileSync(join(FRONTEND_DIR, 'src/styles/admin.css'), 'utf8')
  const overrideCss = readFileSync(join(FRONTEND_DIR, 'src/styles/element-override.css'), 'utf8')

  const adminVars = extractVars(adminCss, /\.admin-root\s*\{([\s\S]*?)\n\}/)
  const overrideVars = extractVars(overrideCss, /:root\s*\{([\s\S]*?)\n\}/)

  const missingInRoot = []
  const mismatchVal = []
  for (const [key, val] of adminVars) {
    if (key.startsWith('--side')) continue
    if (!overrideVars.has(key)) missingInRoot.push(key)
    else if (overrideVars.get(key) !== val) mismatchVal.push(`${key}: admin=${val} vs root=${overrideVars.get(key)}`)
  }

  const extraInRoot = []
  for (const key of overrideVars.keys()) {
    if (key.startsWith('--el-')) continue
    if (!adminVars.has(key)) extraInRoot.push(key)
  }

  assert.deepEqual(missingInRoot, [], `element-override.css :root 缺少以下 admin.css 令牌（EP 弹层会失效）: ${missingInRoot.join(', ')}`)
  assert.deepEqual(extraInRoot, [], `element-override.css :root 存在未同步到 admin.css 的令牌: ${extraInRoot.join(', ')}`)
  assert.deepEqual(mismatchVal, [], `admin.css 与 element-override.css 同名令牌值不一致:\n${mismatchVal.join('\n')}`)
})

check('文案降噪禁露技术词：管理端模板与参数提示不暴露底层实现术语', () => {
  const forbidden = /\b(sys_config|application-local(?:\.yml)?|pgvector|MinIO|DocumentMind|ES)\b/g
  const hits = []
  for (const file of adminVueFiles) {
    const tpl = stripHtmlComments(extractSections(readFileSync(file, 'utf8'), 'template'))
    const m = tpl.match(forbidden)
    if (m) hits.push(`${rel(file)}: ${[...new Set(m)].join(', ')}`)
  }
  const helpJs = stripJsComments(readFileSync(join(FRONTEND_DIR, 'src/utils/adminParamHelp.js'), 'utf8'))
  const hm = helpJs.match(forbidden)
  if (hm) hits.push(`frontend/src/utils/adminParamHelp.js: ${[...new Set(hm)].join(', ')}`)

  assert.deepEqual(hits, [], `管理端禁止向界面暴露底层存储/组件实现词:\n${hits.join('\n')}`)
})

check('交互文案与原生控件禁用：不出现加空格汉字，不使用原生 <select>/<input type=file>', () => {
  const spacedHits = []
  const nativeHits = []
  for (const file of adminVueFiles) {
    const tpl = stripHtmlComments(extractSections(readFileSync(file, 'utf8'), 'template'))
    const sm = tpl.match(/[\u4e00-\u9fa5] [\u4e00-\u9fa5] [\u4e00-\u9fa5]/g)
    if (sm) spacedHits.push(`${rel(file)}: ${sm.join(' / ')}`)
    if (/<select\b|<input\b[^>]*type\s*=\s*["']?file["']?/i.test(tpl)) nativeHits.push(rel(file))
  }
  assert.deepEqual(spacedHits, [], `管理端模板禁止使用空格撑开中文字符距:\n${spacedHits.join('\n')}`)
  assert.deepEqual(nativeHits, [], `管理端禁止使用原生 <select>/<input type=file>（统一用 EP 组件）:\n${nativeHits.join('\n')}`)
})

check('双端物理隔离：管理端禁止 import 患者端模块', () => {
  const hits = []
  for (const file of adminCodeFiles) {
    const src = readFileSync(file, 'utf8')
    if (/from\s+['"][^'"]*(?:\/patient\/|views\/patient|components\/patient|patient\.css)/i.test(src)) {
      hits.push(rel(file))
    }
  }
  assert.deepEqual(hits, [], `管理端违反物理隔离，禁止引入患者端代码或样式:\n${hits.join('\n')}`)
})

check('参数帮助键齐平：adminParamHelp.js 精确覆盖 SysConfigAdminService 全部受管参数键', () => {
  const sysConfigSvc = readFileSync(
    join(REPO_ROOT, 'backend/auth/src/main/java/com/guide/auth/service/SysConfigService.java'),
    'utf8'
  )
  const keyConstMap = new Map()
  for (const m of sysConfigSvc.matchAll(/public\s+static\s+final\s+String\s+(KEY_[A-Z0-9_]+)\s*=\s*"([^"]+)"\s*;/g)) {
    keyConstMap.set(m[1], m[2])
  }

  const adminSvc = readFileSync(
    join(REPO_ROOT, 'backend/auth/src/main/java/com/guide/auth/service/SysConfigAdminService.java'),
    'utf8'
  )
  const specsBlock = adminSvc.match(/private\s+static\s+final\s+List<ParamSpec>\s+SPECS\s*=\s*List\.of\(([\s\S]*?)\)\s*;/)
  assert.ok(specsBlock, '未找到 SysConfigAdminService.SPECS 定义')

  const backendManagedKeys = new Set()
  for (const m of specsBlock[1].matchAll(/new\s+ParamSpec\(\s*(?:SysConfigService\.(KEY_[A-Z0-9_]+)|"([^"]+)")/g)) {
    const key = m[1] ? keyConstMap.get(m[1]) : m[2]
    assert.ok(key, `无法解析 ParamSpec 键常量: ${m[0]}`)
    backendManagedKeys.add(key)
  }

  const helpJs = stripJsComments(readFileSync(join(FRONTEND_DIR, 'src/utils/adminParamHelp.js'), 'utf8'))
  const tipsBlock = helpJs.match(/const\s+PARAM_TIPS\s*=\s*\{([\s\S]*?)\}/)
  assert.ok(tipsBlock, '未找到 adminParamHelp.js 的 PARAM_TIPS')

  const frontendKeys = new Set([...tipsBlock[1].matchAll(/['"]([^'"]+)['"]\s*:/g)].map((m) => m[1]))

  const missingInFrontend = [...backendManagedKeys].filter((k) => !frontendKeys.has(k))
  const staleInFrontend = [...frontendKeys].filter((k) => !backendManagedKeys.has(k))

  assert.deepEqual(missingInFrontend, [], `adminParamHelp.js 缺少后端受管键: ${missingInFrontend.join(', ')}`)
  assert.deepEqual(staleInFrontend, [], `adminParamHelp.js 存在后端白名单外的过期键: ${staleInFrontend.join(', ')}`)
})

console.log(`\n✓ 管理端 UI 静态守卫 ${count} 项检查全部通过`)
