/* AI 书单草稿会话内状态：跨卡片共享同 draftId 的最新版本与保存结果。
 *
 * 只在当前页面会话内生效（刷新后历史卡片以落库快照为准；保存接口按 draftId 幂等，
 * 重复点击不会创建第二份书单）。卡片据此把旧版本折叠为「已更新」、保存后统一切换已保存态。
 */
import { reactive } from 'vue'

// draftId → { latestRevision, saved: { id, title, completedCount } | null, superseded }
const draftStates = reactive({})

const keyOf = (draftId) => (draftId == null ? '' : String(draftId))

const ensureState = (draftId) => {
  const key = keyOf(draftId)
  if (!draftStates[key]) {
    draftStates[key] = { latestRevision: 0, saved: null, superseded: false }
  }
  return draftStates[key]
}

/** 登记草稿版本：只保留最大版本，避免异步到达顺序把最新版本覆盖回旧版本 */
export const registerDraftRevision = (draftId, revision) => {
  if (draftId == null) return
  const state = ensureState(draftId)
  const rev = Number(revision) || 1
  if (rev > state.latestRevision) state.latestRevision = rev
}

/** 标记草稿已保存：所有同 draftId 的预览卡统一切换为已保存态 */
export const markDraftSaved = (draftId, payload) => {
  if (draftId == null || !payload) return
  const state = ensureState(draftId)
  state.saved = {
    id: payload.id ?? payload.listId ?? null,
    title: payload.title || '',
    completedCount: payload.completedCount ?? 0,
  }
}

/** 标记草稿已作废（重新生成替代旧草稿时） */
export const markDraftSuperseded = (draftId) => {
  if (draftId == null) return
  ensureState(draftId).superseded = true
}

/** 读取草稿状态（响应式对象引用；不存在返回 null） */
export const draftStateOf = (draftId) => (draftId == null ? null : draftStates[keyOf(draftId)] || null)

/** 保存工具确认返回值 → 同步已保存态（结果来自服务端保存接口/授权确认返回） */
export const syncDraftFromSaveResult = (toolName, result) => {
  if (toolName !== 'saveBookListDraft' || !result || result.success === false || result.draftId == null) return
  markDraftSaved(result.draftId, {
    id: result.listId ?? result.id,
    title: result.bookListTitle || result.title,
    completedCount: result.completedCount,
  })
}

/** 工具事件 data（JSON 字符串）→ 登记版本/同步保存态；解析失败静默忽略 */
export const syncDraftFromToolPayload = (toolName, dataJson) => {
  if (!dataJson || typeof dataJson !== 'string') return
  let snap
  try {
    snap = JSON.parse(dataJson.replace(/…$/, ''))
  } catch {
    return
  }
  if (snap?.type === 'booklist_preview' && snap.draftId != null) {
    registerDraftRevision(snap.draftId, snap.revision)
  }
  if (toolName === 'saveBookListDraft') {
    syncDraftFromSaveResult(toolName, snap)
  }
}
