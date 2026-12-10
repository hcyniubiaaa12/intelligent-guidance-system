// 管理端切片抽屉 Markdown 表格解析纯规则自检（零依赖，随 `npm run check` 与 pre-commit 常驻）。
import assert from 'node:assert/strict'
import { parseChunkBlocks, hasMarkdownTable } from '../src/utils/markdownTable.js'

let count = 0
function check(name, fn) {
  fn()
  count++
  console.log(`✓ ${name}`)
}

check('标准 4 列表格解析出 headers 与全部数据行', () => {
  const sample = [
    '| 疼痛特征与诱因|常见伴随症状|首选推荐科室|需鉴别的科室与红旗提示|',
    '| ---|---|---|---|',
    '| 胸骨后闷痛压榨感|左肩下颌放射|心血管内科|持续超20分钟直奔急诊科|',
    '| 沿单侧肋间带状分布针|数日后同侧皮肤冒出成|皮肤科|出疹后72小时内抗病|'
  ].join('\n')

  assert.equal(hasMarkdownTable(sample), true)
  const blocks = parseChunkBlocks(sample)
  assert.equal(blocks.length, 1)
  assert.deepEqual(blocks[0], {
    type: 'table',
    headers: ['疼痛特征与诱因', '常见伴随症状', '首选推荐科室', '需鉴别的科室与红旗提示'],
    rows: [
      ['胸骨后闷痛压榨感', '左肩下颌放射', '心血管内科', '持续超20分钟直奔急诊科'],
      ['沿单侧肋间带状分布针', '数日后同侧皮肤冒出成', '皮肤科', '出疹后72小时内抗病']
    ]
  })
})

check('跨页续表孤行 + 尾部分隔行（如 #8）：按数据行渲染而非空表头', () => {
  const fragment = [
    '| 刺灼痛|簇水疱不过中线||毒可降低后遗神经痛|',
    '| ---|---|---|---|'
  ].join('\n')

  assert.equal(hasMarkdownTable(fragment), true)
  const blocks = parseChunkBlocks(fragment)
  assert.deepEqual(blocks, [
    {
      type: 'table',
      headers: [],
      rows: [['刺灼痛', '簇水疱不过中线', '', '毒可降低后遗神经痛']]
    }
  ])
})

check('混排文本与表格：按出现顺序拆出 text 与 table 块并补齐缺列', () => {
  const mixed = [
    '先看主要症状：',
    '',
    '| 科室 | 处理要点 |',
    '| :--- | ---: |',
    '| 心内科 | 首选心电图 |',
    '| 皮肤科 |',
    '',
    '注意排查急症。'
  ].join('\n')

  const blocks = parseChunkBlocks(mixed)
  assert.equal(blocks.length, 3)
  assert.deepEqual(blocks[0], { type: 'text', text: '先看主要症状：' })
  assert.deepEqual(blocks[1], {
    type: 'table',
    headers: ['科室', '处理要点'],
    rows: [
      ['心内科', '首选心电图'],
      ['皮肤科', '']
    ]
  })
  assert.deepEqual(blocks[2], { type: 'text', text: '注意排查急症。' })
})

check('单元格内转义竖线 \\| 保持完整，且普通正文里的单竖线不误判为表格', () => {
  const escaped = [
    '| 条件 | 说明 |',
    '| --- | --- |',
    '| A \\| B | 二选一 |'
  ].join('\n')
  const blocks = parseChunkBlocks(escaped)
  assert.deepEqual(blocks[0].rows, [['A | B', '二选一']])

  assert.equal(hasMarkdownTable('普通句子里包含 A | B 的分隔符。'), false)
  assert.equal(hasMarkdownTable(''), false)
  assert.equal(hasMarkdownTable(null), false)
})

console.log(`\n✓ Markdown 表格解析纯规则 ${count} 组断言全部通过`)
