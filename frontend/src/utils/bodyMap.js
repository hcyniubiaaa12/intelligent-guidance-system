/**
 * 部位声明的**纯规则**：图上「哪块区域 ↔ 哪个词」的映射、把选择拼成一句话与结构化声明。
 *
 * 这是本功能唯一能把全部规则用纯逻辑表达的地方——覆盖层的视觉、门禁的时机都无法自动化，
 * 但**规则的每一个分支都能在这里被断言**。所以覆盖层只管画与点，拼句一律走这里，
 * 页面里不允许出现第二份拼句实现。
 *
 * 三条不可从简的规则：
 *
 * ① **拼出的句子必须含术语词**（信息充足性门槛的要求）——这是本功能唯一要守的硬门槛。
 *    注意锚点在**句子**、不在**图**：图上写什么、这些词打哪来，都不是这条门槛管的事。
 *    （原有一道 `assertVocabulary` 自检把"图上的词必须落在词表内"当不变式，锚点移到句子后删除。）
 *
 * ② **方位只是前缀，不是新词**：术语表里没有左 / 右，但"左腹部 / 左上腹 / 左上肢"都含部位词，
 *    照样命中白名单。而「上腹 + 左」在临床上本来就写作「左上腹」——组合出来的词比口语更规范。
 *
 * ③ **全身性词不加方位前缀**："左皮肤"没有意义。
 *
 * 输出形状：`{ locations, sentence }`
 *   - `locations` —— **每块各自的**方位前缀 + 部位词，进请求的部位声明字段（**结构化、只装部位**）
 *   - `sentence`  —— 部位 + 感觉 +「，」，进患者那句话（`content`，患者可继续编辑）
 *
 * 为什么是两份而不是一份：患者随后可能改掉输入框里那句话，但"他在图上标过 X"这个事实始终为真。
 * 声明字段因此**不随患者的编辑变化**（见 Chat.vue 的提交处），且只在新会话首条输入携带一次。
 */

/**
 * 人体图自己的部位词表（29 词）——**人体图的字和词都是前端资产，自给自足、不调后端**。
 *
 * 唯一要留意的一条（是**对句子的要求**，不是取词关系）：拼出来的句子必须含医学术语才能过
 * 信息充足性门槛，所以这 29 词得与判定认得的部位术语是同一批——改这里之前先确认这一点。
 * 判定的词表（`medical_term`）与内容安全那套是后端的事，与人体图无关。
 */
export const PARTS = Object.freeze([
  '胸口', '胸', '上腹', '下腹', '腹部', '腹', '头', '颈', '肩', '腰', '背', '腿', '膝', '髋',
  '关节', '咽', '鼻', '耳', '皮肤', '胃', '心', '肺', '肠', '喉', '眼', '手', '脚', '上肢', '下肢'
])

/** 背面那张图上画的是背与腰；其余区域都在正面。覆盖层两处要问这件事，规则只写这一份。 */
const BACK_REGIONS = ['back', 'waist']

/**
 * 「形 ↔ 词」映射：**形是前端资产**（哪块区域画在哪），词都取自 {@link PARTS}（那份词清单的镜像）。
 *
 * `id` 是区域标识（SVG 上的 data-r）；`words` 是这块区域包含的部位词；`label` 是**图上命名**——
 * 这块在图上、读屏里、已选栏里写出来的那个字，取值恒为该区域的**首选落词**
 * （所以图上写的就是一个真能落下的词，`npm run check` 的 ④ 钉住"命名必须是自己可选词里的一员"）。
 *
 * **没有单独的"区域展示名"**：侧栏标题报的是**实际落下的词**（见 `landingWord`），图上与读屏写的
 * 是 `label`——两者都是"一个真能落下的词"。留一个只给内部看的书面区域名（"'下肢'/'足部'"）只会
 * 制造"这里说下肢、那里说腿"的第二份事实（工单 09 的口径）。
 *
 * **命名不随实时词表漂移**：管理员停用「腿」时图上仍写「腿」，只是落词回落到「下肢」。
 * 命名稳定优先——反过来的做法会让一次运营动作直接改写患者看到的解剖命名。
 *
 * 「腹」刻意不在任何区域里——它是「腹部」的单字形式，图上重复给会让患者以为点的是两处。
 */
export const REGIONS = Object.freeze([
  { id: 'head', label: '头', words: ['头', '眼', '鼻', '耳', '咽', '喉'] },
  { id: 'neck', label: '颈', words: ['颈'] },
  { id: 'shoulder', label: '肩', words: ['肩'] },
  { id: 'chest', label: '胸口', words: ['胸', '胸口'] },
  { id: 'abd', label: '腹部', words: ['上腹', '腹部', '下腹'] },
  { id: 'hip', label: '髋', words: ['髋'] },
  { id: 'back', label: '背', words: ['背'] },
  { id: 'waist', label: '腰', words: ['腰'] },
  { id: 'arm', label: '上肢', words: ['上肢'] },
  { id: 'hand', label: '手', words: ['手'] },
  { id: 'leg', label: '腿', words: ['腿', '下肢'] },
  { id: 'knee', label: '膝', words: ['膝'] },
  { id: 'foot', label: '脚', words: ['脚'] }
])

/**
 * 全身性词：挂"全身性的"那一段，**不加方位前缀**。
 * 图上画不出"整张皮肤哪儿都不舒服"，所以给的是词而不是区域。
 */
export const GLOBAL_WORDS = Object.freeze(['皮肤', '关节'])

/**
 * 「感觉」一排是**前端自持**，无法与后端同源。
 *
 * 原因：术语表里的症状词全是「部位 + 症状」的复合词（腹痛 / 胸痛 / 头痛 / 腰痛），
 * **没有"绞痛 / 刺痛"这类纯形容词**。硬要塞进术语表就得为它们单造一批 type=symptom 的词，
 * 而那批词进了白名单就会开始参与信息充足性判定与检索聚合——为一个输入框的便利去动判定口径，
 * 不划算。不影响判定：句子里已经有部位词兜住命中。
 */
export const FEELINGS = Object.freeze(['疼', '胀', '酸', '麻', '灼热', '绞痛', '刺痛', '说不上来'])

/**
 * 「说不上来」是感觉里的**未作答占位项**，不是一种感觉：它是"说不清"的显式表达。
 * 所以它可与其他感觉并存（"疼，说不上来别的"），但**绝不进句子**——进了就是
 * "腹部说不上来，"这种读不通的东西。
 */
export const FEELING_UNSURE = '说不上来'

/** 哪一侧：单选。都是前缀不是新词（见文件头规则②） */
export const SIDES = Object.freeze(['左', '右', '两侧'])

/** 没选感觉时的回落词：用"不舒服"而不是"疼"——不是所有不适都疼 */
const DEFAULT_FEELING = '不舒服'

/**
 * 常见主诉快捷词：点了**直接打开图并预选**对应区域，让必填变成省事而不是拦路。
 *
 * 只保留能明确对应一个体表区域的 5 个。**「发热咳嗽」刻意不在列**——它对应不了任何
 * 体表区域（发热是全身症状、咳嗽的器官在图上又不给），留着它等于给必填开了一条后门：
 * 患者点了它、绕过选图，门禁就形同虚设。这类主诉走「说不清在哪儿」出口才对。
 *
 * `region` 是 REGIONS 里的区域 id（预选后右栏直接列出这块的细分词）；`word` 是预选中的部位词，
 * 必须都在 {@link PARTS} 里——皮肤是全身词（走 GLOBAL_WORDS，没有区域）。
 */
export const QUICK_PICKS = Object.freeze([
  { label: '肚子疼', region: 'abd', word: '腹部' },
  { label: '头疼', region: 'head', word: '头' },
  { label: '胸口闷', region: 'chest', word: '胸口' },
  { label: '腰部酸痛', region: 'waist', word: '腰' },
  { label: '皮肤起疹', region: null, word: '皮肤' }
])

/** 只转述患者点选的症状。疼痛性质、气短或瘙痒等细节需本人另选。 */
export const QUICK_PICK_DEFAULTS = Object.freeze({
  腹部: '疼',
  头: '疼',
  胸口: '发闷',
  腰: '酸痛',
  皮肤: '起疹'
})

/** 按解剖区域推荐的高频临床感受词（首屏画布直选二拍引导使用，纯前端呈现层词表） */
export const REGION_FEELINGS = Object.freeze({
  head: Object.freeze(['晕', '跳痛', '胀痛', '昏沉']),
  neck: Object.freeze(['酸胀僵硬', '转头受限', '连带肩背酸', '咽喉异物感']),
  shoulder: Object.freeze(['酸痛抬臂难', '僵硬发紧', '受凉加重']),
  chest: Object.freeze(['心慌', '气短', '深呼吸时刺痛', '咳嗽']),
  abd: Object.freeze(['隐隐作痛', '胀', '反酸', '阵发绞痛', '饭后加重']),
  hip: Object.freeze(['走路酸痛', '久坐起立疼', '活动受限']),
  back: Object.freeze(['酸胀发紧', '牵扯痛', '久坐加重']),
  waist: Object.freeze(['发僵', '弯腰受限', '腿发麻', '久站加重']),
  arm: Object.freeze(['酸痛乏力', '发麻', '活动疼']),
  hand: Object.freeze(['手指发麻', '关节肿痛', '晨起僵硬']),
  leg: Object.freeze(['酸胀乏力', '抽筋发麻', '水肿发沉']),
  knee: Object.freeze(['上下楼疼', '受凉酸痛', '轻微肿胀']),
  foot: Object.freeze(['脚底脚跟疼', '崴伤肿痛', '发麻发凉'])
})

/** 全身性不适词对应的推荐感受 */
export const GLOBAL_FEELINGS = Object.freeze({
  皮肤: Object.freeze(['瘙痒', '发红', '脱皮', '范围扩大']),
  关节: Object.freeze(['酸痛', '晨起僵硬', '活动时有响声'])
})

/** 首屏二拍引导的可选持续时长 */
export const GUIDED_DURATIONS = Object.freeze(['今天开始', '持续两三天', '一周以上', '反复发作'])

const FALLBACK_FEELINGS = Object.freeze(['疼', '胀', '酸', '麻'])
const SIDE_CYCLE = Object.freeze(['', '左', '右', '两侧'])

/** 没选部位时的话（"说不清在哪儿"那条出口走的就是它） */
export const NO_LOCATION_HINT = '还没选，先点一下图上不舒服的位置'

/** 按 id 取区域；未知 id 返回 null（不抛——图上多点一下不该弄崩页面） */
export function regionById(id) {
  return REGIONS.find((r) => r.id === id) || null
}

/** 哪个区域包含这个词（每个词只属于一个区域）。不属于任何区域（皮肤 / 关节这类全身词）⇒ null */
export function regionOfWord(word) {
  return REGIONS.find((r) => r.words.includes(word)) || null
}

/** 该词是否全身性（决定加不加方位前缀） */
export function isGlobalWord(word) {
  return GLOBAL_WORDS.includes(word)
}

/**
 * 这块区域当前的方位：`''`（不标）/ `'左'` / `'右'` / `'两侧'`。
 *
 * **方位是每块一份**（`sides` 以**区域 id** 为键——不能按词存：换细分词"腹部→上腹"时方位会丢）。
 * 为什么改掉"全局一份"：全局一份时"点另一块"必然要么覆盖、要么被覆盖，患者说的
 * "上肢两侧、腿左侧"这种话在模型里根本表达不出来（2026-10-11 四轮 grill 的根因）。
 */
export function sideOfRegion(regionId, sides = {}) {
  return (regionId && sides[regionId]) || ''
}

/** 某个词的方位；全身词永远空（"左皮肤"没有意义） */
export function sideOfWord(word, sides = {}) {
  if (isGlobalWord(word)) return ''
  return sideOfRegion(regionOfWord(word)?.id, sides)
}

/** 这块区域画在哪一面：「背面」还是「正面」。点图与快捷词预选都要问，规则只写这一份。 */
export function faceOfRegion(regionId) {
  return BACK_REGIONS.includes(regionId) ? 'back' : 'front'
}

/**
 * 已选里**属于这块区域**的词——即"这块现在记下了什么"。
 *
 * 覆盖层有三处要问同一件事（这块选没选 / 点了这块现在记着什么 / 细分词要跟哪几个比），
 * 所以规则只写这一份（"同一份事实只允许一处拼装"）。区域不存在 ⇒ 空数组，不抛。
 */
export function pickedWordsOf(regionId, picked = []) {
  const region = regionById(regionId)
  if (!region) return []
  const arr = Array.isArray(picked) ? picked : []
  return arr.filter((w) => region.words.includes(w))
}

/**
 * 结构化声明：**每块各自的方位前缀 + 部位词**（全身词不加前缀，未标方位的块也不加）。
 * 这是随首条输入提交一次的部位声明字段，只装部位——感觉留在患者那句话的文本里。
 * 没选部位 ⇒ 空数组，首轮输入框保持禁用。
 */
export function declarationLocations(picked = [], sides = {}) {
  return normalizeWords(picked).map((w) => {
    const side = sideOfWord(w, sides)
    return side ? side + w : w
  })
}

/**
 * 拼成患者那句话：部位段（顿号连接）+ 感觉 +「，」。
 *
 * 结尾那个「，」是刻意的——患者要在后面接着补"两天了，一阵一阵的"，
 * 句子本身就是主诉的开头。感觉里已过滤掉"说不上来"；一个感觉都没选时回落成「不舒服」。
 * 没选部位 ⇒ 空串（页面此时不该允许提交）。
 */
export function sentence(picked = [], feelings = [], sides = {}) {
  const locations = declarationLocations(picked, sides)
  if (!locations.length) return ''
  const feels = (Array.isArray(feelings) ? feelings : [])
    .filter((f) => typeof f === 'string' && f !== FEELING_UNSURE)
  // 快捷项带入的「疼」在细化为「隐隐作痛」等描述后无需再写一遍，保留原选择供撤销。
  const details = feels.some(f => f.endsWith('痛')) ? feels.filter(f => f !== '疼') : feels
  return locations.join('、') + (details.length ? details.join('、') : DEFAULT_FEELING) + '，'
}

/**
 * 画布直选引导句：在基础部位+感觉句后按需追加持续时长。
 * 未选部位 ⇒ 空串；无时长 ⇒ 与 `sentence()` 完全一致。
 */
export function buildGuidedSentence(picked = [], feelings = [], sides = {}, duration = '') {
  const base = sentence(picked, feelings, sides)
  if (!base) return ''
  const dur = typeof duration === 'string' ? duration.trim() : ''
  return dur ? `${base}${dur}，` : base
}

/** 获取快捷起步词的默认临床感受 */
export function quickPickMeta(word) {
  return QUICK_PICK_DEFAULTS[word] || ''
}

/**
 * 按已选位置列表（倒序优先最近新增部位）推荐最贴切的临床感受词。
 * 识别不到或空列表时回落基础感受词表。
 */
export function suggestedFeelingsFor(locations = []) {
  const arr = Array.isArray(locations) ? locations : []
  for (let i = arr.length - 1; i >= 0; i--) {
    const raw = typeof arr[i] === 'string' ? arr[i].trim() : ''
    if (!raw) continue
    const word = raw.replace(/^(两侧|左|右)/, '')
    const reg = regionOfWord(word)
    if (reg && REGION_FEELINGS[reg.id]) return REGION_FEELINGS[reg.id]
    if (GLOBAL_FEELINGS[word]) return GLOBAL_FEELINGS[word]
  }
  return FALLBACK_FEELINGS
}

/** 细分位置仍沿用该区域的感受。最后一个部位移除时一并清空，避免下次误带。 */
export function relevantFeelings(picked, feelings) {
  if (!picked.length) return []
  const allowed = new Set(FEELINGS)
  for (const word of picked) {
    const region = regionOfWord(word)
    const quick = quickPickMeta(region?.label || word)
    if (quick) allowed.add(quick)
    for (const f of suggestedFeelingsFor([word])) allowed.add(f)
  }
  return normalizeWords(feelings).filter(f => allowed.has(f))
}

/** 中心/对称部位快捷轮换方位：'' → 左 → 右 → 两侧 → '' */
export function cycleRegionSide(current = '') {
  const idx = SIDE_CYCLE.indexOf(current)
  return SIDE_CYCLE[(idx + 1) % SIDE_CYCLE.length]
}

/**
 * 「位置已锁定」回执里的部位串（如「左腹部」）：结构化声明的展示形态。
 * 未声明部位时返回空串。
 */
export function pickedLabel(picked = [], sides = {}) {
  const locations = declarationLocations(picked, sides)
  return locations.length ? locations.join('、') : ''
}

/**
 * 重选部位时，把草稿开头**上一次注入的那句声明**换掉，而不是再叠一句。
 *
 * 为什么要这条：覆盖层会回显上次的选择，患者很可能原样再确认一次；若仍按"新句子拼在最前面"
 * 处理，草稿会变成「腹部疼，腹部疼，两天了」。声明句是程序写进去的前缀，替换它不碰患者正文。
 *
 *   oldSentence 为空            ⇒ 维持原行为：新声明拼在最前面（首次声明 / 游客草稿没存句子的路径）
 *   草稿以 oldSentence 开头      ⇒ 用新声明替换该前缀；新声明为空（清空选择）⇒ 整段撤掉
 *   草稿不以 oldSentence 开头    ⇒ 患者已经改过开头，原文不动（不再二次注入，免出现两段矛盾声明）
 */
export function replaceDeclaredSentence(draft = '', oldSentence = '', newSentence = '') {
  const text = typeof draft === 'string' ? draft : ''
  if (oldSentence && text.startsWith(oldSentence)) return newSentence + text.slice(oldSentence.length)
  if (newSentence && (!oldSentence || !text.trim())) return text.trim() ? newSentence + text : newSentence
  return text
}

/**
 * `declarationLocations` 的反向（连同感觉）：把已提交的声明还原成覆盖层的选择态。
 *
 * 用途是**重开人体图时回显上次的选择**（患者点了"人体图选部位"，不该看到一张空白图）。
 * 只认能落到图上的词：认不出的词跳过；方位只认左/右/两侧前缀；`act` 取第一个能落到图上的区域
 * （多块时先编辑它，其余的点一下就能切过去）。
 */
export function stateFromLocations(locations = [], feelings = []) {
  const picked = []
  const sides = {}
  for (const raw of normalizeWords(locations)) {
    const m = raw.match(/^(两侧|左|右)(.+)$/)
    const word = m ? m[2] : raw
    if (!PARTS.includes(word) || picked.includes(word)) continue
    picked.push(word)
    const region = regionOfWord(word)
    if (region && m) sides[region.id] = m[1]
  }
  const actRegion = picked.map(regionOfWord).find(Boolean) || null
  return {
    view: actRegion ? faceOfRegion(actRegion.id) : 'front',
    act: actRegion ? actRegion.id : null,
    picked,
    sides,
    feelings: relevantFeelings(picked, feelings)
  }
}

/**
 * `declarationLocations` 的**反向**：把已声明的部位串拆回「区域 → 方位」。
 *
 * 用途是**回放 / 回执**——锁定回执手里只有 `locations`，要按当时那份声明把图重新点亮。
 * 只认前缀；认不出区域的照常跳过（方位留空即"不标"）。
 */
export function sidesOfLocations(locations = []) {
  const out = {}
  for (const raw of normalizeWords(locations)) {
    const m = raw.match(/^(两侧|左|右)(.+)$/)
    if (!m) continue
    const region = regionOfWord(m[2])
    if (region) out[region.id] = m[1]
  }
  return out
}

/**
 * 把已提交的结构化位置反查回图上的区域 id。
 * 方位只是声明前缀，全身词没有对应的图块，因此只剥离左/右/两侧后匹配区域词。
 */
export function regionsOfLocations(locations = []) {
  const words = new Set(normalizeWords(locations).map(word => word.replace(/^(两侧|左|右)/, '')))
  return REGIONS.filter(region => region.words.some(word => words.has(word))).map(region => region.id)
}

/**
 * 方位在"已选"区里的显示名：「左」显示成「左侧」更像人话，「两侧」原样。
 * 纯展示，与拼句无关（拼句里前缀就是「左」本身，"左腹部"才规范）。
 */
export function sideLabel(side) {
  if (!side) return ''
  return side === '两侧' ? '两侧' : `${side}侧`
}

/**
 * 这块区域**当前会摆出来**的词（按人体图自己的 `PARTS` 对齐）。
 *
 * 人体图的字与词都由前端自持，所以今天的结果恒等于"这块区域的全部词"；留着这个函数是为了让
 * "区域表的词"与"人体图词表的词"**只在一处对齐**——区域表里混进 `PARTS` 没有的词时不会漏到界面上
 * （`npm run check` 另有一条断言钉住两者一致）。`available` 传空 ⇒ 回落到全量。
 */
export function visibleWords(region, available) {
  const allowed = new Set(Array.isArray(available) && available.length ? available : PARTS)
  return (region?.words || []).filter((w) => allowed.has(w))
}

/** 区域在当前词表下是否还有词可选（覆盖层用它决定图上那块要不要画出来） */
export function regionHasWords(region, available) {
  return visibleWords(region, available).length > 0
}

/**
 * 点一下这块区域**实际会落下的那个词** = **首选落词 + 词表过滤后的回落**。
 *
 * 首选落词就是区域的 `label`；它不在可选词里时，回落到该区域剩下的第一个词。
 * **这条规则只有这一份实现**——图上命名直接读 `label`、覆盖层落词读这个函数，
 * 页面里不许再写第二份（"同一份事实只允许一处拼装"）。
 * 区域不存在 / 一个词都没得选 ⇒ null（覆盖层据此当"这块现在点不动"）。
 */
export function landingWord(regionId, available) {
  const region = regionById(regionId)
  if (!region) return null
  const words = visibleWords(region, available)
  if (!words.length) return null
  return words.includes(region.label) ? region.label : words[0]
}

/** 覆盖层初始状态：什么都没选 */
export function emptyState() {
  return { view: 'front', act: null, picked: [], sides: {}, feelings: [] }
}

/** 选择态的纯派生（覆盖层只管渲染这个结果的形状） */
export function selectWord(state, word) {
  return { ...state, picked: toggle(state.picked, word) }
}

/** 感觉可多选；"说不上来"不与其他感觉互斥——它表达的是"别的说不清"，不是"什么都不舒服" */
export function selectFeeling(state, feeling) {
  return { ...state, feelings: toggle(state.feelings, feeling) }
}

/** 给**某一块**显式定方位：`''`（不标）/ `'左'` / `'右'` / `'两侧'`；`''` 就把条目删掉 */
export function setRegionSide(state, regionId, side) {
  if (!regionId) return state
  const sides = { ...state.sides }
  if (side) sides[regionId] = side
  else delete sides[regionId]
  return { ...state, sides }
}

/**
 * 图上点某一块的某半边 ⇒ 这块该怎样（**这条规则只此一份实现**，覆盖层的 `activate` 只管照做）。
 *
 *   clicked = null（中心块，没有左右半边）  未选 ⇒ 选中；已选 ⇒ 取消
 *   未选                                     ⇒ 选中，方位 = 点的那一侧
 *   已选，当前 = 点的那一侧                    ⇒ 取消这块（同一侧再点一次直接取消）
 *   已选，当前 = 另一个单侧                    ⇒ 「两侧」（点另一半边 = 两边都疼）
 *   已选，当前 = 「两侧」                      ⇒ 只剩另一半边（点右 ⇒ 左、点左 ⇒ 右）
 *   已选，当前 = 未标                          ⇒ 点哪半边就记哪一侧
 *
 * 返回 `{ keep, side }`：`keep:false` = 把这块取消；否则保留，`side` 是这块的新方位。
 */
export function clickOutcome({ selected, current = '', clicked = null }) {
  if (!clicked) return { keep: !selected }
  if (!selected) return { keep: true, side: clicked }
  if (current === clicked) return { keep: false }
  if (current === '两侧') return { keep: true, side: clicked === '左' ? '右' : '左' }
  if (!current) return { keep: true, side: clicked }
  return { keep: true, side: '两侧' }
}

/**
 * 逐条删除：已选区每条都能单独删，删错一条不必全部重来。
 * **这块的方位跟着一起收走**——留着孤儿条目的话，患者重新选中这块时会"带着旧方位"回来。
 */
export function removeWord(state, word) {
  const region = regionOfWord(word)
  const sides = { ...state.sides }
  if (region) delete sides[region.id]
  return { ...state, picked: state.picked.filter((w) => w !== word), sides }
}

export function removeFeeling(state, feeling) {
  return { ...state, feelings: state.feelings.filter((f) => f !== feeling) }
}

export function clearAll() {
  return emptyState()
}

function toggle(list, item) {
  const arr = Array.isArray(list) ? list : []
  return arr.includes(item) ? arr.filter((x) => x !== item) : [...arr, item]
}

/** 去空白、丢空项、去重（后端与图上给的都是词，这里只做最基本的一致化） */
function normalizeWords(words) {
  const arr = Array.isArray(words) ? words : []
  const seen = new Set()
  const out = []
  for (const w of arr) {
    if (typeof w !== 'string') continue
    const word = w.trim()
    if (word && !seen.has(word)) {
      seen.add(word)
      out.push(word)
    }
  }
  return out
}
