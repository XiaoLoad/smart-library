/* 书单模块前端共用常量与纯函数（页面、弹窗、AI 预览卡共用） */

export const BOOK_LIST_SOURCE_MANUAL = 0
export const BOOK_LIST_SOURCE_AI = 1

// 书单名称上限：与后端 BookListLimits.TITLE_MAX_LEN 保持一致，两端改动需同步
export const BOOK_LIST_TITLE_MAX_LEN = 60

export const AI_COUNT_MIN = 4
export const AI_COUNT_MAX = 12
export const AI_COUNT_DEFAULT = 6
export const AI_THEME_MAX_LEN = 50

// 生成数量快捷选项：先声明常量再组数组，避免散落魔法数字
const COUNT_OPTION_4 = 4
const COUNT_OPTION_6 = 6
const COUNT_OPTION_8 = 8
const COUNT_OPTION_10 = 10
const COUNT_OPTION_12 = 12
export const AI_COUNT_PRESETS = [COUNT_OPTION_4, COUNT_OPTION_6, COUNT_OPTION_8, COUNT_OPTION_10, COUNT_OPTION_12]
export const AI_THEME_PRESETS = ['中国近代史入门', '科幻小说', '哲学通识', '心理学入门', '经典文学']

export const READING_STATE = {
  NOT_STARTED: 'NOT_STARTED',
  PENDING_PICKUP: 'PENDING_PICKUP',
  READING: 'READING',
  COMPLETED: 'COMPLETED',
}

const READING_STATE_LABELS = {
  NOT_STARTED: '未开始',
  PENDING_PICKUP: '待取书',
  READING: '在读',
  COMPLETED: '已读完',
}

export const readingStateLabel = (state) => READING_STATE_LABELS[state] || '未开始'

export const sourceLabel = (source) => (source === BOOK_LIST_SOURCE_AI ? 'AI 推荐' : '自建书单')

/** 书单条目状态徽标样式类（已读完 / 在读 / 待取书 / 未开始） */
export const readingStateClass = (state) => {
  if (state === READING_STATE.COMPLETED) return 'is-done'
  if (state === READING_STATE.READING) return 'is-reading'
  if (state === READING_STATE.PENDING_PICKUP) return 'is-pending'
  return 'is-idle'
}

/** AI 预览草稿 → POST /booklist 保存入参（只提交服务端允许的字段） */
export const buildDraftSavePayload = (draft, overrides = {}) => {
  const stages = Array.isArray(draft?.stages) ? draft.stages : []
  return {
    title: (overrides.title ?? draft?.title ?? '').trim(),
    description: (overrides.description ?? draft?.description ?? '').trim(),
    guide: draft?.guide || '',
    source: BOOK_LIST_SOURCE_AI,
    generationMeta: draft?.meta || {},
    stages: stages.map((stage) => ({
      name: stage.name || '',
      goal: stage.goal || '',
      items: (Array.isArray(stage.items) ? stage.items : []).map((item) => ({
        bookId: item.bookId,
        reason: item.reason || '',
      })),
    })),
  }
}

/** AI 助手卡片「重新生成」入参：按原快照里的生成条件重试，旧快照缺字段时给安全默认值；
 *  带 draftId 时通知服务端作废旧草稿，避免旧版本卡片仍可保存 */
export const buildRegenerateParams = (snapshot) => {
  const meta = snapshot?.meta || {}
  const stages = Array.isArray(snapshot?.stages) ? snapshot.stages : []
  const total = stages.reduce((sum, s) => sum + (Array.isArray(s.items) ? s.items.length : 0), 0)
  const rawCount = Number(meta.requestedCount) || total || AI_COUNT_DEFAULT
  const count = Math.max(AI_COUNT_MIN, Math.min(AI_COUNT_MAX, rawCount))
  const theme = typeof meta.theme === 'string' && meta.theme.trim() ? meta.theme.trim() : undefined
  return {
    theme,
    count,
    includeRead: !!meta.includeRead,
    replaceDraftId: snapshot?.draftId ?? undefined,
  }
}

/**
 * 保存成功后的系统续跑回执：把真实保存结果带回 AI 对话上下文，
 * 让模型据此向读者确认并给出下一步建议，而不是继续停留在「未保存的草稿」语境。
 */
export const buildBookListSavedReceipt = (detail, snapshot) => {
  const title = detail?.title || snapshot?.title || '未命名书单'
  const total = detail?.totalCount ?? snapshot?.total ?? 0
  const completed = detail?.completedCount ?? 0
  const strategy = snapshot?.meta?.strategyLabel ? `，生成依据：${snapshot.meta.strategyLabel}` : ''
  const readPart = completed > 0 ? `，其中 ${completed} 本为历史已读、将直接计入完成` : ''
  return `读者已在 AI 书单预览卡片上点击「保存为书单」，书单已真实保存到读者的「我的书单」。`
    + `书单：《${title}》（ID: ${detail?.id}，共 ${total} 本${readPart}${strategy}）。`
    + '请向读者确认书单已保存成功，并简要说明下一步可以做什么（例如从阅读线第一本开始借阅、进入「我的书单」查看阅读进度）；'
    + '不要再次调用 generateBookList、adjustBookListDraft 或 saveBookListDraft，也不要把这条系统回执当成新的生成请求。'
}

/** 进度百分比（后端已计算，这里只做防御性夹取） */
export const clampPercent = (value) => {
  const n = Number(value)
  if (!Number.isFinite(n)) return 0
  return Math.max(0, Math.min(100, Math.round(n)))
}

/**
 * 导读 Markdown 轻量拆行：不渲染 HTML（避免 v-html 注入风险），
 * 只把标题行与列表项转成可读结构，正文保留换行。
 */
export const parseGuideLines = (text) => {
  if (!text) return []
  return String(text)
    .split(/\r?\n/)
    .map((raw) => {
      const line = raw.trim()
      if (!line) return { type: 'gap', text: '' }
      if (/^#{1,6}\s+/.test(line)) {
        return { type: 'heading', text: line.replace(/^#{1,6}\s+/, '').replace(/\*\*/g, '') }
      }
      const body = line.replace(/^[-*]\s+/, '• ').replace(/\*\*/g, '')
      return { type: 'text', text: body }
    })
}
