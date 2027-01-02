// 管理端切片抽屉 Markdown 表格解析工具（零依赖，仅解析数据结构供 Vue 模板安全插值渲染，绝不输出 HTML）。

const ESCAPED_PIPE = '\u0000'

function splitCells(line, allowSingleCol = false) {
  if (typeof line !== 'string') return null
  const trimmed = line.trim()
  if (!trimmed.startsWith('|') && !trimmed.includes('|')) return null

  const masked = trimmed.replace(/\\\|/g, ESCAPED_PIPE)
  if (!masked.includes('|')) return null

  // 只把形如 `| a | b |`（至少两边有表格边界感，或包含 ≥2 个分隔竖线）视作表格行，避免误伤正文里的单竖线 `A | B`
  const pipeCount = (masked.match(/\|/g) || []).length
  if (!masked.startsWith('|') && pipeCount < 2) return null

  let raw = masked
  if (raw.startsWith('|')) raw = raw.slice(1)
  if (raw.endsWith('|')) raw = raw.slice(0, -1)
  const cells = raw.split('|').map((c) => c.replaceAll(ESCAPED_PIPE, '|').trim())
  const minCols = allowSingleCol && masked.startsWith('|') ? 1 : 2
  return cells.length >= minCols ? cells : null
}

function isSeparatorRow(line, expectedCols) {
  const cells = splitCells(line)
  if (!cells) return false
  if (expectedCols && cells.length !== expectedCols) return false
  return cells.every((c) => /^:?-{2,}:?$/.test(c))
}

function padRow(cells, colCount) {
  if (cells.length === colCount) return cells
  const out = cells.slice(0, colCount)
  while (out.length < colCount) out.push('')
  return out
}

const MD_IMAGE_LINE = /^!\[([^\]]*)\]\(([^)\s]+)\)$/

/**
 * 将单个切片正文拆分为按原文顺序排列的 `{ type: 'text', text }`、
 * `{ type: 'table', headers, rows }` 与 `{ type: 'image', alt, src }` 块。
 */
export function parseChunkBlocks(content) {
  if (typeof content !== 'string' || !content) return []
  const lines = content.split(/\r?\n/)
  const blocks = []
  let textLines = []

  const flushText = () => {
    if (!textLines.length) return
    const text = textLines.join('\n').trim()
    textLines = []
    if (text) blocks.push({ type: 'text', text })
  }

  let i = 0
  while (i < lines.length) {
    const imgMatch = lines[i].trim().match(MD_IMAGE_LINE)
    if (imgMatch) {
      flushText()
      blocks.push({ type: 'image', alt: imgMatch[1].trim(), src: imgMatch[2].trim() })
      i++
      continue
    }

    const firstCells = splitCells(lines[i])
    if (firstCells && i + 1 < lines.length && isSeparatorRow(lines[i + 1], firstCells.length)) {
      flushText()
      const bodyRows = []
      let j = i + 2
      while (j < lines.length) {
        const rowCells = splitCells(lines[j], true)
        if (!rowCells || isSeparatorRow(lines[j])) break
        bodyRows.push(rowCells)
        j++
      }
      if (bodyRows.length > 0) {
        const colCount = Math.max(firstCells.length, ...bodyRows.map((r) => r.length))
        blocks.push({
          type: 'table',
          headers: padRow(firstCells, colCount),
          rows: bodyRows.map((r) => padRow(r, colCount))
        })
      } else {
        // 跨页断表末尾残段常出现「数据行 + 分隔行 |---|---|」（如 #8），无正文续行时按数据行展示，避免空表头
        blocks.push({
          type: 'table',
          headers: [],
          rows: [firstCells]
        })
      }
      i = j
      continue
    }

    // 无分隔线的连续多行管道表片段（至少 2 行且列数 ≥ 2）
    if (firstCells && !isSeparatorRow(lines[i])) {
      const headlessRows = [firstCells]
      let j = i + 1
      while (j < lines.length) {
        const nextCells = splitCells(lines[j])
        if (!nextCells || isSeparatorRow(lines[j])) break
        headlessRows.push(nextCells)
        j++
      }
      if (headlessRows.length >= 2) {
        flushText()
        const colCount = Math.max(...headlessRows.map((r) => r.length))
        blocks.push({
          type: 'table',
          headers: [],
          rows: headlessRows.map((r) => padRow(r, colCount))
        })
        i = j
        continue
      }
    }

    textLines.push(lines[i])
    i++
  }

  flushText()
  return blocks
}

/**
 * 判断切片内容中是否包含可解析展示的 Markdown 表格。
 */
export function hasMarkdownTable(content) {
  return parseChunkBlocks(content).some((b) => b.type === 'table')
}
