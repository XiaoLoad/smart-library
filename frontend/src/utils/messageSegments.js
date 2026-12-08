/* 助手消息分段：正文与内联卡片按出现顺序交替（chat 页与悬浮球面板共用，纯函数）
 *
 * 卡片出现在哪由模型决定：会出卡片的工具结果带一个卡片编号（c1、c2…），模型在回答里希望卡片
 * 出现的位置单独写一行引用标记 [卡片 c1]，前端据此把正文切成文本段，卡片插在标记处。
 * - 流式期间：卡片在模型写下它的标记时才出现，工具一返回先不出——这一轮只要点了名，
 *   没点名的就是模型不打算展示的结果（探路查询、被后续查询取代的结果），不该占着回答的开头。
 *   标记写在句子中间的吸附到这句句末；结尾没传完的标记先不渲染，避免闪出半截「[卡片 c」
 * - 流结束：后端下发最终版面（layout 事件，[卡片序号, 偏移] 的数组，数组顺序即展示顺序），
 *   卡片按它排，实时视图与落库内容一致。整轮一个标记都没写时，后端把全部卡片按调用时机排进版面；
 *   没进版面的卡片不再显示
 * - 授权卡（单张、批量、历史只读）：用户必须点它，不能等标记。一发出就显示，先跟在已写出的正文后面，
 *   标记一到就固定到标记处；没被点名的留在末尾。批量授权卡是流结束才发出的，始终排最后
 * - 历史回放：偏移取自落库快照里的 anchor（已是最终版面）；旧记录没有该字段，排在正文开头
 *
 * 后端 AnswerLayout.java 是同一套标记写法与句末吸附的最终版，改动需两边同步。
 */

// 引用标记：[卡片 c1]。兼容全角括号、冒号、省略 c 及其大小写
const REF_RE = /[\[【]\s*卡片\s*[:：]?\s*c?\s*(\d+)\s*[\]】]/gi
// 结尾可能是没传完的标记（如「[卡片 c」）：先不渲染，等后续增量到了再判断
const REF_TAIL_RE = /[\[【][ \t]*(?:卡(?:片)?)?[ \t]*[:：]?[ \t]*c?[ \t]*\d*$/i
// 句末标点（英文标点是否算数另有判断，见 isSentenceEnd）
const SENTENCE_END = '。！？；：….!?;:'
// 句末标点之后常跟的收尾符号
const CLOSERS = '”’」』）)》\'"'
// 没被引用的卡片在「同一位置排先后」时排到最后：被引用的按引用出现的先后
const UNREFERENCED = 1e9
// 批量授权卡在没被引用的卡片里也排最后：它是流结束才发出的
const LAST = UNREFERENCED + 1

/** 去掉正文里的引用标记（复制、朗读用：流被中断时正文里可能还留着标记） */
export const stripCardMarkers = (text) => String(text || '').replace(REF_RE, '')

/**
 * 一条消息里的授权卡：单张（confirm 事件）、历史只读（决策已落库）、批量（batch_confirm 事件）。
 * 统一带 kind 标记，分段函数据此给它们「不隐藏、跟在正文后面」的待遇
 */
export const authCards = (msg) =>
  [...(msg.confirmCards || []), ...(msg.historyCards || []), ...(msg.batchConfirmCard ? [msg.batchConfirmCard] : [])]
    .filter(Boolean)
    .map((card) => {
      if (!card.kind) card.kind = 'auth'
      return card
    })

/**
 * 应用后端下发的最终版面：layout 是 [卡片序号, 偏移] 的数组，数组顺序即展示顺序。
 * 偏移以最终正文为准，之后卡片不再按流式时记下的位置排；
 * 不在版面里的卡片不再显示（模型点了名别的卡片、却没点它的结果，后端没有排它）
 */
export const applyLayout = (msg, layout) => {
  if (!Array.isArray(layout)) return
  // 授权卡也带序号、也进版面：按序号找卡片时要连它们一起找
  const cards = [...(msg.toolEvents || []), ...(msg.confirmCards || [])]
  const placed = new Set()
  layout.forEach(([seq, anchor], order) => {
    if (!Number.isInteger(seq) || !Number.isInteger(anchor)) return
    const card = cards.find((e) => e.seq === seq)
    if (!card) return
    card.anchor = anchor
    card._final = true
    card._order = order
    placed.add(seq)
  })
  for (const card of msg.toolEvents || []) {
    if (card._inlineGen && Number.isInteger(card.seq) && !placed.has(card.seq)) card._dropped = true
  }
}

/** 英文标点要后面跟空白或结尾才算句末——否则 http:// 里的冒号、检索串里的问号会被当成句末 */
const isSentenceEnd = (text, i) => {
  const c = text[i]
  if (!SENTENCE_END.includes(c)) return false
  if (c.charCodeAt(0) < 0x80) return i === text.length - 1 || /\s/.test(text[i + 1])
  return true
}

/** 偏移是否已在句子分界上：正文开头、紧跟换行，或前面（跳过空白）是句末标点或收尾符号 */
const isBoundary = (text, at) => {
  if (at <= 0) return true
  let j = at - 1
  while (j >= 0 && (text[j] === ' ' || text[j] === '\t')) j--
  if (j >= 0 && text[j] === '\n') return true
  let i = at - 1
  while (i >= 0 && /\s/.test(text[i])) i--
  return i >= 0 && (isSentenceEnd(text, i) || CLOSERS.includes(text[i]))
}

/**
 * 句末吸附：把偏移挪到它所在那句话的句末。偏移已在句子分界上则不动；
 * 往后找不到句末标点时贴到正文末尾。
 */
export const snapForward = (text, at) => {
  const a = Math.max(0, Math.min(at, text.length))
  if (isBoundary(text, a)) return a
  for (let i = a; i < text.length; i++) {
    if (text[i] === '\n') return i + 1
    if (isSentenceEnd(text, i)) {
      let end = i + 1
      while (end < text.length && CLOSERS.includes(text[end])) end++
      return end
    }
  }
  return text.length
}

/** 卡片被引用的位置：合并视图（cardIds）取组内最早的一处；没被引用返回 null */
const refOf = (card, refs) => {
  const ids = card.cardIds || (card.cardId ? [card.cardId] : [])
  let best = null
  for (const id of ids) {
    const digits = String(id).replace(/\D/g, '')
    const ref = digits ? refs.get(String(Number(digits))) : null
    if (ref && (!best || ref.at < best.at || (ref.at === best.at && ref.rank < best.rank))) best = ref
  }
  return best
}

/**
 * 正文 + 卡片 → 分段视图：文本段 { type: 'text', text } 与卡片段 { type: 'card', card } 交替。
 * 版面已定（_final）的卡片按偏移排；其余的排在模型引用它的位置，没被引用的先不出——
 * 授权卡（kind === 'auth'）例外：跟在已写出的正文后面。
 * 位置相同的卡片（同一轮并行调用，或引用标记写在相邻两行）被引用的按引用先后，其余按到达先后；
 * 纯空白的文本段不输出。
 */
export const buildSegments = (content, cards) => {
  const text = String(content || '')

  // 1) 引用标记：从正文里摘掉，记下每个编号首次出现的位置与先后
  const refs = new Map()
  let body = ''
  let last = 0
  for (const m of text.matchAll(REF_RE)) {
    body += text.slice(last, m.index)
    const key = String(Number(m[1]))
    if (!refs.has(key)) refs.set(key, { at: body.length, rank: refs.size })
    last = m.index + m[0].length
  }
  let tail = text.slice(last)
  const partial = REF_TAIL_RE.exec(tail)
  if (partial) tail = tail.slice(0, partial.index)
  body += tail

  // 2) 定位：版面已定的按偏移；流式期间的数据卡只在被引用时出现，授权卡跟在正文后面。标记写在句子中间的吸附到句末
  const placed = []
  ;(cards || []).forEach((card, i) => {
    if (card._dropped) return
    if (card._final) {
      placed.push({ card, i, at: Math.max(0, Math.min(card.anchor ?? 0, body.length)), rank: card._order ?? i })
      return
    }
    const ref = refOf(card, refs)
    if (card.kind === 'auth') {
      placed.push({
        card,
        i,
        at: ref ? snapForward(body, ref.at) : body.length,
        rank: ref ? ref.rank : card.batch || card.batchFlag ? LAST : UNREFERENCED,
      })
      return
    }
    if (ref) placed.push({ card, i, at: snapForward(body, ref.at), rank: ref.rank })
  })
  placed.sort((a, b) => a.at - b.at || a.rank - b.rank || a.i - b.i)

  const segments = []
  let from = 0
  for (const { card, at } of placed) {
    const cut = Math.min(Math.max(at, from), body.length)
    if (cut > from && body.slice(from, cut).trim()) {
      segments.push({ type: 'text', text: body.slice(from, cut) })
    }
    from = cut
    segments.push({ type: 'card', card })
  }
  if (from < body.length && body.slice(from).trim()) {
    segments.push({ type: 'text', text: body.slice(from) })
  }
  return segments
}
