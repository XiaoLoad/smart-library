/* AI 助手页 · 文案映射与纯函数（无状态，composable 与组件共用） */

/** 工具名 → 动作短语。前面接「正在」即是进行时状态，如「正在检索馆藏图书…」 */
export const TOOL_LABELS = {
  // 通用工具（读者 + 管理员）
  queryCategories: '查询图书分类',
  queryBooks: '检索馆藏图书',
  semanticSearchBooks: '按主题检索图书',
  queryHotBooks: '查询热门排行',
  queryAnnouncements: '查询公告',
  searchLibraryRules: '检索馆方知识库',
  // 读者工具
  queryMyBorrows: '查询借阅记录',
  queryMyFines: '查询罚款记录',
  queryBorrowQuota: '查询借阅额度',
  queryMyNotifications: '查询通知消息',
  recommendBooks: '推荐图书',
  generateBookList: '生成推荐书单',
  adjustBookListDraft: '调整推荐书单',
  saveBookListDraft: '保存书单',
  listMyBookLists: '查看我的书单',
  getMyBookListDetail: '查看书单详情',
  updateBookListInfo: '修改书单信息',
  updateBookListStage: '修改书单阶段',
  addBookListItems: '添加书单图书',
  updateBookListItem: '调整书单书目',
  removeBookListItem: '移除书单图书',
  deleteBookList: '删除书单',
  applyBorrow: '提交借阅申请',
  renewMyBorrow: '续借图书',
  requestReturn: '申请归还',
  cancelMyBorrow: '取消借阅',
  // 管理员工具
  adminQueryBorrows: '查询全馆借阅',
  adminQueryFines: '查询全馆罚款',
  adminQueryUsers: '查询读者信息',
  adminQueryStats: '统计馆藏概览',
  adminQueryAnalytics: '馆内数据分析',
  adminCounterProcess: '办理柜台业务',
  adminCounterProcessBatch: '批量办理柜台业务',
  adminUrgeOverdue: '催还逾期',
  adminCancelPickup: '取消待取书记录',
}
export const toolLabel = (name) => TOOL_LABELS[name] || name

/** 工具名 → 类别（过程汇总按类别合并计数，比动作短语更粗） */
const TOOL_KINDS = {
  queryCategories: '查询分类',
  queryBooks: '检索馆藏',
  semanticSearchBooks: '检索馆藏',
  queryHotBooks: '查询排行',
  queryAnnouncements: '查询公告',
  queryMyBorrows: '查询借阅',
  queryMyFines: '查询罚款',
  queryBorrowQuota: '查询额度',
  queryMyNotifications: '查询通知',
  recommendBooks: '推荐图书',
  generateBookList: '生成书单',
  adjustBookListDraft: '调整书单',
  saveBookListDraft: '保存书单',
  listMyBookLists: '查看书单',
  getMyBookListDetail: '查看书单',
  updateBookListInfo: '编辑书单',
  updateBookListStage: '编辑书单',
  addBookListItems: '编辑书单',
  updateBookListItem: '编辑书单',
  removeBookListItem: '编辑书单',
  deleteBookList: '删除书单',
  applyBorrow: '提交借阅',
  renewMyBorrow: '办理续借',
  requestReturn: '办理归还',
  cancelMyBorrow: '取消借阅',
  adminQueryBorrows: '查询借阅',
  adminQueryFines: '查询罚款',
  adminQueryUsers: '查询读者',
  adminQueryStats: '统计概览',
  adminQueryAnalytics: '数据分析',
  adminCounterProcess: '柜台办理',
  adminCounterProcessBatch: '批量办理',
  adminUrgeOverdue: '催还逾期',
  adminCancelPickup: '取消借阅',
}
const toolKind = (name) => TOOL_KINDS[name] || toolLabel(name)

/**
 * 过程块的折叠汇总：「思考 12.4 秒，检索馆藏 ×2、查询借阅」。
 * 工具按类别计数取前两类；既没有思考耗时也没有工具时退回步数。
 */
export const processSummary = (m) => {
  const counts = new Map()
  for (const t of m.toolEvents || []) {
    if (t.phase !== 'end') continue
    const kind = toolKind(t.name)
    counts.set(kind, (counts.get(kind) || 0) + 1)
  }
  const parts = []
  if (m.reasoningSeconds != null) parts.push(`思考 ${m.reasoningSeconds} 秒`)
  if (counts.size) {
    const ranked = [...counts.entries()].sort((a, b) => b[1] - a[1]).slice(0, 2)
    parts.push(ranked.map(([kind, n]) => (n > 1 ? `${kind} ×${n}` : kind)).join('、'))
  }
  if (!parts.length) {
    const n = (m.timeline || []).length
    return n ? `处理过程，共 ${n} 步` : '已完成处理'
  }
  return parts.join('，')
}

/** 可视化快照 type → 卡片标题 */
export const GEN_CARD_TITLES = {
  book_grid: '馆藏图书',
  rank_list: '借阅排行',
  quota_bar: '借阅额度',
  category_grid: '分类分布',
  announce_list: '公告',
  borrow_table: '借阅记录',
  fine_table: '罚款记录',
  user_table: '读者列表',
  stats_dashboard: '馆藏统计',
  analytics_result: '数据分析',
  booklist_preview: 'AI 推荐书单',
  booklist_summary: '我的书单',
  booklist_saved: '书单详情',
}
export const GEN_UI_TYPES = new Set(Object.keys(GEN_CARD_TITLES))
export const genCardTitle = (card) => GEN_CARD_TITLES[card._genType] || '数据'

/** 快照 JSON 字符串 → 对象。失败或被截断时返回 null，由 AiGenUi 回落为原始 JSON 视图 */
export const parseSnapshot = (dataJson) => {
  if (!dataJson || typeof dataJson !== 'string') return null
  try {
    // 截断快照末尾的 "…" 需先去除再解析
    return JSON.parse(dataJson.replace(/…$/, ''))
  } catch {
    return null
  }
}

/** 工具快照带可视化 type 时打标，提升为一级内联卡片 */
export const markInlineGen = (card) => {
  const snap = parseSnapshot(card.data)
  if (snap && GEN_UI_TYPES.has(snap.type)) {
    card._inlineGen = true
    card._genType = snap.type
  }
}

/** 落库的工具快照数组 → toolEvents 形态（历史消息据此重建内联卡片）。
 *  anchor 是卡片之前的正文字符数，决定卡片排在哪段文字后面；旧记录没有该字段，排在正文开头。
 *  kind=card_decision 的记录是授权决策（见 parseStoredCardDecisions），不是查询快照，不在此列 */
export const parseStoredSnapshots = (snapshotsJson) => {
  if (!snapshotsJson || typeof snapshotsJson !== 'string') return []
  try {
    const arr = JSON.parse(snapshotsJson)
    if (!Array.isArray(arr)) return []
    return arr
      .filter((rec) => rec && rec.kind !== 'card_decision')
      .map((rec, i) => ({
        name: rec.tool || '',
        phase: 'end',
        detail: '',
        data: rec.data ? JSON.stringify(rec.data) : null,
        _inlineGen: true,
        _genType: rec.type || '',
        anchor: Number.isInteger(rec.anchor) && rec.anchor >= 0 ? rec.anchor : 0,
        // 落库的偏移已是最终版面；快照按展示顺序存，数组下标即同一位置上的先后
        _final: true,
        _order: i,
        // 快照是查询时点数据：历史卡片带时点角标，不参与检索联动
        _fromHistory: true,
        _snapshotTime: rec.createTime || '',
        expanded: false,
      }))
  } catch {
    return []
  }
}

/** 快照通道里 kind=card_decision 的记录 → 只读历史授权卡。
 *  anchor 是卡片在定稿正文里的位置（决策回执时回传）：有它的排回原处，旧记录没有，排在回答末尾 */
export const parseStoredCardDecisions = (snapshotsJson) => {
  if (!snapshotsJson || typeof snapshotsJson !== 'string') return []
  try {
    const arr = JSON.parse(snapshotsJson)
    if (!Array.isArray(arr)) return []
    return arr
      .filter((rec) => rec && rec.kind === 'card_decision')
      .map((rec, i) => {
        const placed = Number.isInteger(rec.anchor) && rec.anchor >= 0
        return {
          kind: 'auth',
          tool: rec.tool || '',
          title: rec.title || '',
          rows: Array.isArray(rec.rows) ? rec.rows : [],
          state: rec.state || 'expired',
          batch: rec.batch === true,
          createTime: rec.createTime || '',
          // 落库的偏移已是最终版面；同一位置上的几张按数组先后
          anchor: placed ? rec.anchor : undefined,
          _final: placed,
          _order: i,
          _fromHistory: true,
        }
      })
  } catch {
    return []
  }
}

/** 落库的知识库引用来源（[{sourceNo, docTitle, snippet}]）→ 视图模型里的 ragSources。
 *  知识库检索是工具调用，来源在对话过程中才产生，随助手消息一起落库；旧消息没有这一列，按没有引用处理 */
export const parseStoredRagSources = (ragSourcesJson) => {
  if (!ragSourcesJson || typeof ragSourcesJson !== 'string') return []
  try {
    const arr = JSON.parse(ragSourcesJson)
    if (!Array.isArray(arr)) return []
    return arr
      .filter((s) => s && s.docTitle)
      .map((s) => ({
        sourceNo: Number(s.sourceNo) || null,
        docTitle: s.docTitle,
        snippet: s.snippet || '',
      }))
  } catch {
    return []
  }
}

/* ---------- 授权卡文案 ---------- */

/** 同一条回复里与本卡同类（同工具）、仍待确认的其余卡：「本轮其余同类授权一并确认」的本地范围 */
export const pendingSiblings = (msg, card) =>
  (msg?.confirmCards || []).filter((c) => c !== card && c.tool === card.tool && c.state === 'pending')

/** 上面那张卡的张数：只有还有同类待确认卡时，一并确认的勾选项才显示 */
export const countPendingSiblings = (msg, card) => pendingSiblings(msg, card).length

const AUTH_STATE_TEXT = {
  pending: '待确认',
  submitting: '办理中',
  confirmed: '已办理',
  cancelled: '已取消',
  expired: '已失效',
  failed: '办理失败',
}
const AUTH_HISTORY_TEXT = {
  confirmed: '已办理',
  cancelled: '已取消',
  expired: '已过期',
  failed: '办理失败',
}

/** 眉标：单笔授权卡随状态切换，让人一眼看出「还需要我操作」还是「已经处理完」 */
export const authEyebrow = (card, batch, history) => {
  if (history) {
    const stateText = AUTH_HISTORY_TEXT[card.state] || card.state
    return `${card.batch || batch ? '批量授权' : '授权'} · ${stateText}`
  }
  if (batch) {
    if (card.state === 'pending') return `${card.count} 项操作等你确认`
    if (card.state === 'submitting') return '正在批量办理'
    if (card.state === 'confirmed') return '批量办理完成'
    if (card.state === 'cancelled') return '本批操作已取消'
    return '批量授权失效'
  }
  return {
    pending: '需要你确认',
    submitting: '正在办理',
    confirmed: '已确认',
    cancelled: '已取消',
    expired: '授权失效',
    failed: '办理失败',
  }[card.state] || '需要你确认'
}

/** 印章文字 */
export const authStamp = (card, history) =>
  (history ? AUTH_HISTORY_TEXT : AUTH_STATE_TEXT)[card.state] || card.state

/* ---------- 时间 ---------- */

const pad = (n) => String(n).padStart(2, '0')

/** 后端时间串（2026-11-16T23:33:42 或空格分隔）→ Date，非法时返回 null */
export const parseTime = (t) => {
  if (!t) return null
  const d = t instanceof Date ? t : new Date(String(t).replace(' ', 'T'))
  return Number.isNaN(d.getTime()) ? null : d
}

const startOfDay = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime()

export const dayKey = (t) => {
  const d = parseTime(t)
  return d ? `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}` : ''
}

/** 距今天几个自然日（今天 0、昨天 1）；非法时间返回 -1 */
const daysAgo = (t) => {
  const d = parseTime(t)
  if (!d) return -1
  return Math.round((startOfDay(new Date()) - startOfDay(d)) / 86400000)
}

/** 消息流里的日期分隔：今天 / 昨天 / 11月16日 / 2025年11月16日 */
export const dayLabel = (t) => {
  const d = parseTime(t)
  if (!d) return ''
  const n = daysAgo(t)
  if (n === 0) return '今天'
  if (n === 1) return '昨天'
  const md = `${d.getMonth() + 1}月${d.getDate()}日`
  return d.getFullYear() === new Date().getFullYear() ? md : `${d.getFullYear()}年${md}`
}

/** 会话栏的相对时间：刚刚 / 5 分钟前 / 14:30 / 昨天 / 3 天前 / 11月16日 */
export const relativeTime = (t) => {
  const d = parseTime(t)
  if (!d) return ''
  const n = daysAgo(d)
  if (n > 0) {
    if (n === 1) return '昨天'
    if (n < 7) return `${n} 天前`
    if (d.getFullYear() === new Date().getFullYear()) return `${d.getMonth() + 1}月${d.getDate()}日`
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
  }
  const diff = Date.now() - d.getTime()
  if (diff < 60000) return '刚刚'
  if (diff < 3600000) return `${Math.floor(diff / 60000)} 分钟前`
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export const CONV_GROUPS = ['今天', '最近 7 天', '更早']

/** 会话按创建时间归入分组 */
export const convGroup = (t) => {
  const n = daysAgo(t)
  return n <= 0 ? CONV_GROUPS[0] : n < 7 ? CONV_GROUPS[1] : CONV_GROUPS[2]
}

/** 轮次导轨卡片的时间：11-16 23:33 */
export const anchorTime = (t) => {
  const d = parseTime(t)
  return d ? `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}` : ''
}

/** 快照时点：今天显示时分，更早显示 月-日 时:分 */
export const formatSnapTime = (t) => {
  const d = parseTime(t)
  if (!d) return '历史'
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  return daysAgo(d) === 0 ? hm : `${d.getMonth() + 1}-${d.getDate()} ${hm}`
}

/** 秒 → m:ss */
export const clock = (sec) => `${pad(Math.floor(sec / 60))}:${pad(sec % 60)}`
