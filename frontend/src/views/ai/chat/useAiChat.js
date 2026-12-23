/**
 * AI 助手页 · 会话与流式逻辑
 *
 * 自旧 views/ai/chat.vue 迁出。SSE 事件处理、多会话并行、排队、授权卡、分支等行为保持等价。
 * 有意的改动（只影响展示与可恢复性）：
 *  · 错误 / 中断 / 降级不再拼进正文，落在 msg.error / msg.degraded 上，由组件渲染成独立提示行
 *  · 新开一段思维链时向 timeline 插入 reason 节点，过程块得以按真实顺序合并展示思考与工具调用
 *  · 排队消息可取消；出错的最后一轮可以重试
 *  · 分支切换后显式重载。旧实现清空缓存后调用 switchConv，而它因会话 id 未变直接返回，界面会留白
 *  · 新建会话后同步写操作档位。旧实现此处沿用上一个会话的显示值
 */
import { ref, reactive, computed, nextTick, onMounted, onBeforeUnmount, onActivated } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi } from '@/api'
import { useUserStore } from '@/stores/user'
import { useBookEntryStore, ENTRY_SOURCES } from '@/stores/bookEntry'
import { createStreamRenderer } from '@/utils/streamRender'
import { renderMessageSegments } from '@/utils/markdown'
import { applyLayout } from '@/utils/messageSegments'
import { syncDraftFromSaveResult, syncDraftFromToolPayload } from '@/utils/bookListDraftState'
import { classifyAiError, describeWithAction, withRetry, AiErrorKind } from '@/utils/aiErrors'
import {
  markInlineGen, parseStoredSnapshots, parseStoredCardDecisions, parseStoredRagSources,
  anchorTime, dayKey, toolLabel, pendingSiblings,
} from './labels'

/** provide/inject 键：页面壳创建一份逻辑，子组件按需取用 */
export const AiChatKey = Symbol('ai-chat')

/** 批量删除分片大小：与后端 AiBatchDeleteRequest 的 @Size(max = 100) 保持一致，改动需两端同步 */
const BATCH_DELETE_CHUNK = 100

export function useAiChat() {
  const route = useRoute()
  const router = useRouter()
  const userStore = useUserStore()
  const entryStore = useBookEntryStore()
  /** 管理员身份（响应式；旧实现只在 setup 时取一次快照） */
  const isAdminUser = computed(() => userStore.isAdmin)

  /* ---------- 历史消息 → 视图模型 ---------- */
  const enrichMsg = (m) => {
    const msg = {
      ...m,
      _fromHistory: true, // 分支导航 / 编辑重发只对服务端已落库的消息开放
      // 落库的工具快照可重建内联数据卡片（含它在正文中的位置）
      toolEvents: parseStoredSnapshots(m.toolSnapshots),
      // 快照通道里 kind=card_decision 的记录重建为只读授权卡
      historyCards: parseStoredCardDecisions(m.toolSnapshots),
      // 思维链、过程旁白不落库，历史消息没有这些块
      reasoningSegments: [],
      reasoningOpen: false,
      reasoningStreaming: false,
      // 参考资料随助手消息落库：历史消息据此重建可点击的引用角标
      ragSources: parseStoredRagSources(m.ragSources),
      ragOpenIndex: -1,
      timeline: [],
      _timelineRunning: false,
      _timelineOpen: false,
      branchInfo: null,
      error: null,
    }
    // 正文按落库时的版面分段：文本段与内联卡片交替
    msg.segments = renderMessageSegments(msg, { final: true })
    return msg
  }

  /* ---------- 会话与消息状态 ---------- */
  const conversations = ref([])
  const currentConvId = ref(null)
  // 多会话并行：按会话缓存消息与分页状态，切走再切回时内存态即时恢复（不等接口）。
  // 并行流的增量写入各自会话的缓存，切换不打断任何一路流。
  // { messages, loadedCount, totalMessages, oldestLoadedId, hasMore }
  const convStates = reactive(new Map())
  const stateOf = (convId) => {
    let st = convStates.get(convId)
    if (!st) {
      st = reactive({ messages: [], loadedCount: 0, totalMessages: 0, oldestLoadedId: null, hasMore: false })
      convStates.set(convId, st)
    }
    return st
  }
  // 当前会话投影：组件读写都落到 convStates
  const messages = computed(() => convStates.get(currentConvId.value)?.messages ?? [])

  /** done 后单独拉取建议追问：只挂到该会话最新一条助手消息，失败静默（追问是增强能力） */
  const loadFollowUps = async (convId, msg) => {
    if (!convId || !msg) return
    try {
      const list = await aiApi.followUps(convId)
      const st = convStates.get(convId)
      if (!Array.isArray(list) || !list.length) return
      if (st && st.messages[st.messages.length - 1] === msg && !msg.error) {
        msg.followUps = list
      }
    } catch { /* 追问失败不影响主对话 */ }
  }
  const totalMessages = computed(() => convStates.get(currentConvId.value)?.totalMessages ?? 0)
  const oldestLoadedId = computed(() => convStates.get(currentConvId.value)?.oldestLoadedId ?? null)
  const hasMore = computed(() => convStates.get(currentConvId.value)?.hasMore ?? false)

  const input = ref('')
  // 每会话一路独立流：key = 会话 ID，value = 该会话当前流的 AbortController
  const streamingMap = reactive(new Map())
  const currentStreaming = computed(() => currentConvId.value !== null && streamingMap.has(currentConvId.value))
  // 排队中的待发消息（每会话先进先出）：当前会话流未结束时发送 → 先入队，本轮结束后自动发出
  // { convId, content }
  const pendingQueue = reactive([])
  const queuedForCurrent = computed(() => pendingQueue.find((q) => q.convId === currentConvId.value) || null)
  const cancelQueued = (convId = currentConvId.value) => {
    for (let i = pendingQueue.length - 1; i >= 0; i--) {
      if (pendingQueue[i].convId === convId) pendingQueue.splice(i, 1)
    }
  }
  // 授权卡在流结束前就被全部点完的会话 → 待发起的续跑参数（key = 会话 ID），流结束后发出。
  // 不进 pendingQueue：那是用户可见、可逐条取消的「待发消息」
  const deferredResume = new Map()
  // 每路流一组上下文（随流结束置空）
  const streamCtxMap = new Map() // convId → { abortController, streamRenderer }

  /* ---------- 滚动控制 ---------- */
  const msgListRef = ref(null)
  const isAutoFollow = ref(true)
  const showJumpBtn = ref(false)
  const loadingOlder = ref(false)

  // 程序滚动抑制窗口：代码赋值 scrollTop 触发的 scroll 事件回调执行时，
  // DOM 可能又增高（流式渲染），会被误判为「用户上翻中」而关闭自动跟随
  let programmaticScrollUntil = 0
  const suppressScrollUntil = () => {
    programmaticScrollUntil = performance.now() + 100
  }

  const isAtBottom = () => {
    const el = msgListRef.value
    if (!el) return true
    return el.scrollHeight - el.scrollTop - el.clientHeight < 40
  }

  const onScroll = () => {
    if (performance.now() < programmaticScrollUntil) return // 程序滚动，非用户操作
    const atBottom = isAtBottom()
    isAutoFollow.value = atBottom
    showJumpBtn.value = !atBottom && messages.value.length > 0
    // 向上滚动到接近顶部时，懒加载更早的历史消息
    const el = msgListRef.value
    if (el && el.scrollTop < 300 && hasMore.value && !loadingOlder.value && !isAutoFollow.value) {
      loadOlder()
    }
  }

  const scrollToBottom = async () => {
    if (!isAutoFollow.value) {
      showJumpBtn.value = true // 用户上翻中：显示「回到最新」，不打断阅读
      return
    }
    await nextTick()
    if (msgListRef.value) {
      suppressScrollUntil()
      msgListRef.value.scrollTop = msgListRef.value.scrollHeight
    }
    showJumpBtn.value = false
  }

  const scrollToBottomForce = async () => {
    isAutoFollow.value = true
    await nextTick()
    if (msgListRef.value) {
      suppressScrollUntil()
      msgListRef.value.scrollTop = msgListRef.value.scrollHeight
    }
    showJumpBtn.value = false
  }

  /** done 后定位：本轮有内联数据卡片时滚到第一张卡片，否则维持滚底 */
  const scrollToFirstGenCard = async (msg) => {
    await nextTick()
    const root = msgListRef.value
    if (!msg || !root) return false
    // 按消息 id 精确定位本轮的卡片——会话历史里可能有更早的卡片，不能全局查
    const first = root.querySelector(`[data-msg-id="${msg.id}"] .ac-gen`)
    if (first) {
      first.scrollIntoView({ behavior: 'smooth', block: 'start' })
      return true
    }
    return false
  }

  /* ---------- 对话锚点导轨 ---------- */
  // 一轮提问 = 一个锚点：序号 + 完整问题 + 时间
  const anchors = computed(() => {
    let seq = 0
    return messages.value
      .filter((m) => m.role === 'user')
      .map((m) => ({
        key: String(m.id),
        seq: ++seq,
        text: String(m.content || '').replace(/\s+/g, ' ').trim(),
        time: anchorTime(m.createTime),
      }))
  })

  // 跳转到历史轮次后主动脱离自动跟随，否则流式增量会把用户拽回底部
  const onJumpAnchor = () => {
    isAutoFollow.value = false
    showJumpBtn.value = true
  }

  // 与上一条消息不同日（或为第一条）时显示日期分隔
  const needDivider = (i) => {
    if (i === 0) return true
    return dayKey(messages.value[i].createTime) !== dayKey(messages.value[i - 1].createTime)
  }

  /* ---------- 消息分支 ---------- */
  /** 拉取一轮的兄弟分支并写入消息的 branchInfo。仅历史消息有真实 id */
  const loadBranchInfo = async (m) => {
    if (!m || m.role !== 'user' || !m._fromHistory) return
    const convId = m.conversationId || currentConvId.value
    if (convId === null) return
    try {
      const res = await aiApi.branchSiblings(convId, m.id)
      const list = res?.list || []
      if (!list.length) return
      const idx = list.findIndex((s) => s.id === m.id)
      m.branchInfo = {
        groupKey: res.groupKey,
        total: list.length,
        index: idx >= 0 ? idx : 0,
      }
    } catch {
      // 分支查询失败静默：导航不显示，不影响对话
    }
  }

  /** 切换分支：切到当前消息的相邻兄弟版本（delta = -1 上一版 / 1 下一版） */
  const switchBranch = async (m, delta) => {
    const convId = m.conversationId || currentConvId.value
    if (!m.branchInfo || convId === null) return
    try {
      const res = await aiApi.branchSiblings(convId, m.id)
      const list = res?.list || []
      const idx = list.findIndex((s) => s.id === m.id)
      const target = list[idx + delta]
      if (!target) return
      await aiApi.switchBranch(convId, target.id, m.branchInfo.groupKey)
      // 激活链已变：清掉该会话的缓存后重新加载
      const st = stateOf(convId)
      st.messages = []
      st.totalMessages = 0
      await activateConv(convId)
    } catch (e) {
      ElMessage.error(e?.message || '分支切换失败')
    }
  }

  /** 编辑重发：展开编辑框（不覆盖原消息，发送后产生新分支） */
  const startEditResend = (m) => {
    m.editing = true
    m.editText = m.content
  }

  /** 确认编辑重发：以原消息的分支组发起新分支轮 */
  const confirmEditResend = async (m) => {
    const content = m.editText?.trim()
    if (!content || currentConvId.value === null) return
    m.editing = false
    // 分支组可能尚未建立（历史首轮无 group_key）：先查一次触发服务端懒初始化
    let groupKey = m.branchInfo?.groupKey
    if (!groupKey) {
      try {
        groupKey = (await aiApi.branchSiblings(currentConvId.value, m.id))?.groupKey
      } catch { /* 拿不到组则按普通消息发送 */ }
    }
    m.branchInfo = null // 落库后重拉，先清掉避免过期的 index/total
    await sendInternal(content, { continuation: false, branchGroupKey: groupKey || undefined })
  }

  /** 沿某一轮提问重答（新分支）。分支组可能尚未建立，懒初始化后再发 */
  const resendAsBranch = async (userMsg) => {
    const convId = userMsg.conversationId || currentConvId.value
    let groupKey = userMsg.branchInfo?.groupKey
    if (!groupKey && convId !== null) {
      try {
        groupKey = (await aiApi.branchSiblings(convId, userMsg.id))?.groupKey
        if (userMsg.branchInfo) userMsg.branchInfo.groupKey = groupKey
      } catch { /* 拿不到组则按普通轮重发 */ }
    }
    await sendInternal(userMsg.content, { continuation: false, branchGroupKey: groupKey || undefined })
  }

  /** 重新生成：同一提问换一个回答（新分支）。仅对服务端已落库的消息开放 */
  const regenerate = async (m) => {
    if (currentConvId.value === null) return
    // 传入的是助手消息时，向前找最近的 user 消息；传入 user 消息时即它自己
    const idx = messages.value.indexOf(m)
    let userMsg = null
    for (let i = Math.max(idx, 0); i >= 0; i--) {
      if (messages.value[i].role === 'user') {
        userMsg = messages.value[i]
        break
      }
    }
    if (!userMsg || !userMsg._fromHistory) return
    await resendAsBranch(userMsg)
  }

  /**
   * 重试出错的最后一轮。以服务端为准重拉最新一页后再决定怎么重发：
   * 这一轮可能已经落库（部分内容或完整回答），盲目重发会在历史里留下重复的提问。
   */
  const retryTurn = async (m) => {
    if (!m) return
    const convId = m.conversationId || currentConvId.value
    if (convId === null || streamingMap.has(convId)) return
    const req = m._req
    await loadLatestPage(convId).catch(() => {})
    await restorePendingCards(convId)
    if (req?.resumeTurnId) {
      // 服务端续跑失败后的重试：那一轮的状态已经被取走，不能再续跑一次，
      // 退回固定文案的续跑——模型仍能从落库的系统回执里读到执行结果
      await sendInternal('授权处理已完成。请逐项核对历史回执：已成功的项不要重复办理；若全部完成，请逐项列出单号汇总。', { continuation: true, convId })
    } else if (req?.continuation) {
      await sendInternal(req.content, { continuation: true, convId })
    } else if (!req?.content) {
      return
    } else {
      const lastUser = [...stateOf(convId).messages].reverse().find((mm) => mm.role === 'user')
      if (lastUser && lastUser.content === req.content) {
        // 本轮提问已落库：沿原轮次重答
        await resendAsBranch(lastUser)
      } else {
        // 本轮没有落库：当作新提问重发
        await sendInternal(req.content, { continuation: false, convId })
      }
    }
    if (convId === currentConvId.value) await scrollToBottomForce()
  }

  /* ---------- 会话加载 ---------- */
  /** 拉取会话最新一页并写入其状态（后端 id 倒序，这里翻成正序）。失败时抛出，由调用方决定如何提示 */
  const loadLatestPage = async (convId) => {
    const data = await withRetry(() => aiApi.messageList(convId))
    const page = (data.list || []).map(enrichMsg).reverse()
    const st = stateOf(convId)
    st.messages = page
    st.loadedCount = page.length
    st.totalMessages = data.total || page.length
    st.oldestLoadedId = page.length ? page[0].id : null
    st.hasMore = st.loadedCount < st.totalMessages
    // 为可见的 user 消息拉取分支导航（有兄弟版本才显示）；逐条异步，不阻塞渲染
    page.filter((mm) => mm.role === 'user').forEach((mm) => loadBranchInfo(mm))
  }

  /** 从服务端拉取仍待确认的授权请求，重建为可操作的 pending 卡（挂到最后一条助手消息上） */
  const restorePendingCards = async (convId) => {
    try {
      const list = await aiApi.pendingInteractions(convId)
      if (!Array.isArray(list) || !list.length) return
      const stMessages = stateOf(convId).messages
      let target = null
      for (let i = stMessages.length - 1; i >= 0; i--) {
        if (stMessages[i].role === 'assistant') {
          target = stMessages[i]
          break
        }
      }
      if (!target) return
      if (!target.confirmCards) target.confirmCards = []
      for (const p of list) {
        // 已出终态的同工具卡说明决策已落库，服务端令牌只是尚未过期——跳过，避免已取消的卡刷新后变回可点击
        const settled = (target.confirmCards || []).some(
          (c) => c.tool === p.tool && c.state !== 'pending'
        )
        if (settled) continue
        const card = {
          token: p.token,
          kind: 'auth',
          tool: p.tool,
          title: p.title || '写操作授权',
          rows: Array.isArray(p.rows) ? p.rows : [],
          ttlSeconds: p.ttlSeconds || 60,
          conversationId: convId,
          // 签发这张卡的轮次：授权全部处理完后凭它发起服务端续跑
          turnId: p.turnId || null,
          // 「本轮其余同类授权一并确认」的勾选状态（只限本轮已弹出的卡）
          applyToTurn: false,
          state: 'pending',
          result: null,
          error: '',
        }
        target.confirmCards.push(card)
        // 聚合续跑认的是这条回复上的轮次标识（见 maybeContinueAfterAllResolved）
        if (!target.turnId && p.turnId) target.turnId = p.turnId
        startConfirmCountdown(card)
      }
      // 恢复出的卡片排在回答末尾：分段视图要重算才看得到（倒计时已启动，回调按 token 找回新引用）
      target.segments = renderMessageSegments(target, { final: true })
    } catch {
      // 恢复失败静默：令牌本身有有效期，过期自然失效
    }
  }

  /** 切到指定会话并保证其消息已加载 */
  const activateConv = async (id) => {
    currentConvId.value = id
    isAutoFollow.value = true
    showJumpBtn.value = false
    // 加载该会话的写操作档位（接口失败按默认逐笔确认显示）
    const convMeta = conversations.value.find((c) => c.id === id)
    permMode.value = convMeta?.permissionMode || 'confirm'
    // 内存态即时恢复：该会话此前打开过（含后台仍在流式的），直接用缓存渲染，不等接口
    if (!(stateOf(id).messages.length || stateOf(id).totalMessages > 0)) {
      try {
        await loadLatestPage(id)
      } catch (e) {
        const st = stateOf(id)
        st.messages = []
        st.hasMore = false
        const { kind, message } = classifyAiError(e)
        // 404（会话已被其他端删除）静默清空即可；其余类目给可操作的提示
        if (kind !== AiErrorKind.NOT_FOUND) {
          ElMessage.warning(describeWithAction({ kind, message }))
        }
      }
    }
    // 恢复该会话仍待确认的授权卡（令牌在服务端有有效期，过期则不再展示）
    await restorePendingCards(id)
    await scrollToBottomForce()
  }

  const switchConv = async (id) => {
    if (currentConvId.value === id) return
    await activateConv(id)
  }

  const loadConversations = async () => {
    try {
      // 带退避重试：网络抖动 / 服务瞬时不可用时自动再试
      const data = await withRetry(() => aiApi.conversationList())
      conversations.value = data.list || []
      if (conversations.value.length) {
        await switchConv(conversations.value[0].id)
      }
    } catch (e) {
      // 加载失败静默
    }
  }

  // 向上懒加载更早的历史消息：prepend 后按 DOM 高度差保持视口位置，避免跳动
  const loadOlder = async () => {
    if (loadingOlder.value || !hasMore.value || !currentConvId.value || !oldestLoadedId.value) return
    loadingOlder.value = true
    const el = msgListRef.value
    const prevHeight = el ? el.scrollHeight : 0
    const prevTop = el ? el.scrollTop : 0
    try {
      const data = await aiApi.messageList(currentConvId.value, { beforeId: oldestLoadedId.value })
      const older = (data.list || []).map(enrichMsg).reverse()
      const st = stateOf(currentConvId.value)
      if (!older.length) {
        st.hasMore = false
        return
      }
      st.messages = [...older, ...st.messages]
      st.loadedCount += older.length
      st.oldestLoadedId = older[0].id
      st.hasMore = st.loadedCount < (data.total || st.totalMessages)
      older.filter((mm) => mm.role === 'user').forEach((mm) => loadBranchInfo(mm))
    } catch (e) {
      // 加载失败静默
    } finally {
      await nextTick()
      if (el) {
        // 高度差法：内容前插后，把滚动条下移新增高度，视口锚定的内容不跳动
        suppressScrollUntil()
        el.scrollTop = el.scrollHeight - prevHeight + prevTop
      }
      loadingOlder.value = false
    }
  }

  const newConv = async () => {
    try {
      const conv = await aiApi.createConversation()
      conv.permissionMode = conv.permissionMode || 'confirm'
      conversations.value.unshift(conv)
      // 空状态预建：新会话无历史，直接展示空列表（切走再切回不重复拉取）
      stateOf(conv.id)
      currentConvId.value = conv.id
      permMode.value = conv.permissionMode
      isAutoFollow.value = true
      showJumpBtn.value = false
    } catch (e) {
      ElMessage.error('创建会话失败')
    }
  }

  /** 会话在前端的残留清理：断流、清缓存、清排队与待续跑（单删/批量删共用） */
  const disposeConversationLocal = (id) => {
    // 该会话仍有流在跑：先中断（删除后流已无意义，避免后台继续写已删会话的缓存）
    streamingMap.get(id)?.abort()
    streamingMap.delete(id)
    streamCtxMap.delete(id)
    convStates.delete(id)
    cancelQueued(id)
    deferredResume.delete(id)
  }

  /**
   * 删除前停流：清理本地会话状态，并通知服务端取消仍在生成的轮次。
   * 只断 SSE 时服务端会照常跑完并落库，会话删除后会撞 ai_messages 外键，
   * 因此生成中的会话要先调 /ai/chat/cancel（失败不阻塞删除，由服务端删除时兜底取消）。
   */
  const stopConversationStreams = async (ids) => {
    const active = ids.filter((id) => streamingMap.has(id))
    ids.forEach(disposeConversationLocal)
    if (!active.length) return
    await Promise.allSettled(active.map((id) => aiApi.cancelChat(id)))
  }

  const deleteConv = async (id) => {
    try {
      await ElMessageBox.confirm('删除这个对话？删除后无法恢复。', '删除对话', {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
      })
    } catch {
      return
    }
    try {
      await stopConversationStreams([id])
      await aiApi.deleteConversation(id)
      const idx = conversations.value.findIndex((c) => c.id === id)
      if (idx >= 0) conversations.value.splice(idx, 1)
      if (currentConvId.value === id) {
        currentConvId.value = null
        if (conversations.value.length) {
          await switchConv(conversations.value[0].id)
        }
      }
      ElMessage.success('已删除')
    } catch (e) {
      ElMessage.error('删除失败')
    }
  }

  /** 当前会话已被删掉时切到剩余第一条；没有剩余则回到空态 */
  const reconcileCurrentConv = async () => {
    if (currentConvId.value !== null && !conversations.value.some((c) => c.id === currentConvId.value)) {
      currentConvId.value = null
      if (conversations.value.length) {
        await switchConv(conversations.value[0].id)
      }
    }
  }

  /**
   * 批量删除会话（侧栏管理模式）：确认后按批分片提交（后端单次上限 100）。
   * 每片先停流再删除并同步移除本地会话；当前会话被删时切到剩余第一条。
   * 部分分片失败会如实提示已删除数量，未删除的会话与选择保留。
   * @returns {Promise<boolean>} 是否全部删除成功（取消确认或失败返回 false）
   */
  const deleteConvs = async (ids) => {
    const targets = [...new Set((ids || []).filter((id) => conversations.value.some((c) => c.id === id)))]
    if (!targets.length) return false
    const streamingCount = targets.filter((id) => streamingMap.has(id)).length
    const tip = streamingCount > 0
      ? `确定删除选中的 ${targets.length} 个对话？删除后无法恢复。其中 ${streamingCount} 个对话正在生成回复，删除会中断生成。`
      : `确定删除选中的 ${targets.length} 个对话？删除后无法恢复。`
    try {
      await ElMessageBox.confirm(tip, '批量删除对话', {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
      })
    } catch {
      return false
    }
    let deleted = 0
    try {
      // 全选可能超过后端单次上限：分片提交，避免整批被 400 拒绝
      for (let i = 0; i < targets.length; i += BATCH_DELETE_CHUNK) {
        const chunk = targets.slice(i, i + BATCH_DELETE_CHUNK)
        await stopConversationStreams(chunk)
        await aiApi.deleteConversations(chunk)
        const accepted = new Set(chunk)
        conversations.value = conversations.value.filter((c) => !accepted.has(c.id))
        deleted += chunk.length
      }
      await reconcileCurrentConv()
      ElMessage.success(`已删除 ${deleted} 个对话`)
      return true
    } catch (e) {
      await reconcileCurrentConv()
      const msg = deleted > 0
        ? `已删除 ${deleted} 个对话，其余 ${targets.length - deleted} 个删除失败`
        : (e?.message || '删除失败')
      ElMessage.error(msg)
      return false
    }
  }

  /* ---------- 写操作档位 ---------- */
  // confirm=逐笔确认 / batch=批量授权 / auto=自动执行（仅管理员可切）。会话级属性，随会话切换加载
  const permMode = ref('confirm')
  const permOptions = [
    { value: 'confirm', label: '逐笔确认', title: '每个写操作执行前都请你确认（默认）', adminOnly: false },
    { value: 'batch', label: '批量授权', title: '本轮的写操作合并成一张卡，一次确认整批', adminOnly: false },
    // 自动档全部写操作直接执行，不弹任何授权卡；操作留痕在 Agent 运行日志（轨迹）里可追责
    { value: 'auto', label: '自动执行', title: '所有写操作直接执行并展示回执，不弹授权卡（仅管理员）', adminOnly: true },
  ]

  const switchPermMode = async (mode) => {
    if (mode === permMode.value) return
    // 无会话时先创建：档位是会话级属性，切换必须落到具体会话上
    if (!currentConvId.value) {
      try {
        const conv = await aiApi.createConversation()
        conv.permissionMode = conv.permissionMode || 'confirm'
        conversations.value.unshift(conv)
        stateOf(conv.id)
        currentConvId.value = conv.id
      } catch (e) {
        ElMessage.error('创建会话失败')
        return
      }
    }
    try {
      await aiApi.setPermissionMode(currentConvId.value, mode)
      permMode.value = mode
      // 同步会话列表缓存：切走再切回时 activateConv 从列表恢复档位显示，
      // 不同步会出现「界面显示逐笔确认、后端实际仍按批量授权执行」，且再点逐笔确认会被同值判断忽略
      const convMeta = conversations.value.find((c) => c.id === currentConvId.value)
      if (convMeta) convMeta.permissionMode = mode
      ElMessage.success(mode === 'confirm' ? '已切换为逐笔确认' : mode === 'batch' ? '已切换为批量授权' : '已切换为自动执行')
    } catch (e) {
      ElMessage.error(e?.message || '权限档位切换失败')
    }
  }

  /* ---------- 发送 ---------- */
  /** 存在待确认授权卡时禁止发起新对话：全部卡片处理完才能继续说话，
   *  避免「用户中途插话 → 卡片作废 → 模型重发卡」的堆积循环 */
  const hasPendingConfirm = computed(() =>
    messages.value.some((m) =>
      (m.confirmCards || []).some((c) => c.state === 'pending') ||
      m.batchConfirmCard?.state === 'pending'
    )
  )

  const send = async () => {
    if (hasPendingConfirm.value) {
      ElMessage.warning('请先处理上面待确认的授权请求（确认或取消），再继续对话')
      return
    }
    if (!input.value.trim()) return
    const content = input.value.trim()
    // 排队模型：当前会话流未结束时发送不拒绝，先入队，本轮结束后自动发出；其他会话在流则直接并行发起
    const convId = currentConvId.value
    if (convId !== null && streamingMap.has(convId)) {
      pendingQueue.push({ convId, content })
      input.value = ''
      await nextTick()
      scrollToBottom()
      return
    }
    input.value = ''
    await sendInternal(content, { continuation: false })
  }

  /** 快捷提问 / 建议追问 / 图书卡「借阅」：把文本直接作为新消息发送（沿用排队机制） */
  const sendPrompt = (prompt) => {
    const content = String(prompt || '').trim()
    if (!content) return
    input.value = content
    send()
  }

  const sendFollowUp = async (text) => {
    const content = (text || '').trim()
    if (!content) return
    if (hasPendingConfirm.value) {
      ElMessage.warning('请先处理上面待确认的授权请求（确认或取消），再继续对话')
      return
    }
    const convId = currentConvId.value
    if (convId !== null && streamingMap.has(convId)) {
      pendingQueue.push({ convId, content })
      await nextTick()
      scrollToBottom()
      return
    }
    await sendInternal(content, { continuation: false })
  }

  /** 排队出口：某会话的流结束后按先进先出发出其排队消息（一次一条，发出后若流又占线则继续排队） */
  const flushQueue = async (convId) => {
    if (streamingMap.has(convId)) return
    const idx = pendingQueue.findIndex((q) => q.convId === convId)
    if (idx < 0) return
    const next = pendingQueue.splice(idx, 1)[0]
    await sendInternal(next.content, { continuation: !!next.continuation, convId, resumeTurnId: next.resumeTurnId })
  }

  /** 停止生成（只作用于当前会话，其他会话的后台流不受影响），并清掉它的排队消息 */
  const stopGenerate = () => {
    const convId = currentConvId.value
    if (convId === null) return
    // 先通知服务端取消本轮：只断开连接的话，模型流、工具调用与授权卡签发都会继续跑完
    aiApi.cancelChat(convId).catch(() => { /* 取消请求失败不影响本地收口：服务端那一轮会照常结束并落库 */ })
    streamCtxMap.get(convId)?.abortController?.abort()
    cancelQueued(convId)
    deferredResume.delete(convId)
    expirePendingCards(convId)
    // 流状态复位交给 sendInternal 的 finally 统一收口
  }

  /** 停止生成后，本轮已弹出的授权卡随服务端令牌一起作废：原地置为失效，不再要求逐张处理。
   *  这里不触发聚合续跑——用户刚停下，不该自动再起一轮 */
  const expirePendingCards = (convId) => {
    const stMessages = stateOf(convId).messages
    const last = stMessages[stMessages.length - 1]
    if (!last || last.role !== 'assistant') return
    for (const card of last.confirmCards || []) {
      if (card.state !== 'pending') continue
      stopConfirmCountdown(card)
      card.state = 'expired'
      card.error = '本轮已停止，授权已作废'
      reportCardDecision(card, 'expired', convId)
    }
  }

  /* ---------- 授权卡 ---------- */
  // 授权卡倒计时：本地每秒递减 remain，归零触发过期（服务端有效期的前端镜像）。
  // 卡片经 renderMessageSegments 重建分段时对象引用会换新，定时器回调里按 token
  // 在 confirmCards 数组里找回当前对象再递减，保证倒计时始终驱动模板渲染的那张卡
  const startConfirmCountdown = (card) => {
    stopConfirmCountdown(card)
    card.remain = card.ttlSeconds
    card._timer = setInterval(() => {
      const live = liveCard(card)
      if (!live) {
        stopConfirmCountdown(card)
        return
      }
      live.remain -= 1
      if (live.remain <= 0) onConfirmExpired(live)
    }, 1000)
  }
  /** 定时器回调时卡片对象可能已被分段重建替换：按 token 回模板里的当前引用 */
  const liveCard = (card) => {
    if (card.batchFlag) {
      for (const m of messages.value) {
        if (m.batchConfirmCard?.token === card.token) return m.batchConfirmCard
      }
      return null
    }
    for (const m of messages.value) {
      const hit = (m.confirmCards || []).find((c) => c.token === card.token)
      if (hit) return hit
    }
    return null
  }
  const stopConfirmCountdown = (card) => {
    if (card?._timer) {
      clearInterval(card._timer)
      card._timer = null
    }
  }

  /** 上报授权卡决策态（展示层记录，供历史消息重建只读卡；失败返回 false 不影响主流程）。
   *  anchor 是卡片在定稿正文里的位置：带着它，刷新后排回原处 */
  const reportCardDecision = (card, decision, convId, batch = false) => {
    const target = convId ?? currentConvId.value
    if (!card || !target) return Promise.resolve(false)
    return aiApi.recordCardDecision({
      conversationId: target,
      decision,
      token: card.token || '',
      tool: card.tool || '',
      title: card.title || '',
      rows: Array.isArray(card.rows) ? card.rows : [],
      batch,
      anchor: card._final && Number.isInteger(card.anchor) ? card.anchor : undefined,
    }).then(() => true).catch(() => false)
  }

  /**
   * 「本轮其余同类授权一并确认」的结果回填：服务端执行过的兄弟卡原地置为结果态并上报决策。
   * 预置为办理中、但服务端没执行的（请求期间被单独点掉或已过期）退回待确认；
   * 它们的倒计时没停过，按剩余时间继续走
   */
  const applyAlsoConfirmed = (siblings, extra) => {
    const items = Array.isArray(extra) ? extra : []
    for (const item of items) {
      const target = siblings.find((c) => c.token === item.token)
      if (!target) continue
      stopConfirmCountdown(target)
      target.state = item.success === false ? 'failed' : 'confirmed'
      target.result = { token: item.token, tool: target.tool, success: item.success !== false, message: item.message }
      if (item.success === false) target.error = item.message || '执行失败'
      if (target.tool === 'saveBookListDraft' && item.success !== false) {
        syncDraftFromSaveResult(target.tool, {
          success: true,
          draftId: item.draftId,
          listId: item.listId,
          bookListTitle: item.bookListTitle,
          completedCount: item.completedCount,
        })
      }
      reportCardDecision(target, target.state, target.conversationId)
    }
    const done = new Set(items.map((i) => i.token))
    siblings.filter((c) => !done.has(c.token)).forEach((c) => { c.state = 'pending' })
  }

  // 确认执行：只回传令牌与会话 ID，参数由服务端保存，客户端无法篡改。
  // 令牌一次性，失败后原卡无法重试：令牌类失效 → expired，业务错误（如库存不足）→ failed
  const onConfirmWrite = async (card) => {
    if (!card || card.state !== 'pending') return
    stopConfirmCountdown(card)
    card.state = 'submitting'
    const ownerMsg = messages.value.find((m) => (m.confirmCards || []).includes(card))
    // 勾了「一并确认」：同一条回复里同类待确认的卡先置为办理中，请求执行期间不能再被单独点一次
    const siblings = card.applyToTurn === true ? pendingSiblings(ownerMsg, card) : []
    siblings.forEach((c) => { c.state = 'submitting' })
    try {
      const res = await aiApi.confirmWrite(card.token, card.tool, card.conversationId, card.applyToTurn === true)
      card.state = 'confirmed'
      card.result = res
      // 对话内保存书单成功：同步对应草稿预览卡为已保存态
      syncDraftFromSaveResult(card.tool, res)
      reportCardDecision(card, 'confirmed', card.conversationId)
      applyAlsoConfirmed(siblings, res?.alsoConfirmed)
      // 结果直接内联在卡上；全部卡处理完才发起一次续跑
      maybeContinueAfterAllResolved(ownerMsg, card.tool, card.conversationId)
    } catch (e) {
      // 主操作没成功时服务端不会执行兄弟卡：退回待确认
      siblings.forEach((c) => { c.state = 'pending' })
      const message = e?.message || '授权已失效，请重新发起该操作'
      const tokenInvalid = /失效|过期|已被处理|重新发起/.test(message)
      card.state = tokenInvalid ? 'expired' : 'failed'
      card.error = message
      reportCardDecision(card, tokenInvalid ? 'expired' : 'failed', card.conversationId)
      maybeContinueAfterAllResolved(ownerMsg, card.tool, card.conversationId)
    }
  }

  // 用户取消：卡片原地转为静默状态；勾了「一并处理」时同一条回复里同类待确认的兄弟卡一起取消
  const onCancelWrite = async (card) => {
    if (!card || card.state !== 'pending') return
    stopConfirmCountdown(card)
    card.state = 'cancelled'
    const ownerMsg = messages.value.find((m) => (m.confirmCards || []).includes(card))
    const siblings = card.applyToTurn === true ? pendingSiblings(ownerMsg, card) : []
    siblings.forEach((c) => {
      stopConfirmCountdown(c)
      c.state = 'cancelled'
    })
    // 必须先等 /card-decision 在服务端完成「作废令牌 + 落取消回执」再发起续跑：
    // 否则 /chat/resume 会先查到历史里没有取消回执，模型误以为没收到回执而重发授权卡。
    // 兄弟卡也要逐张上报：每张令牌各自作废，模型也要看到每一项的取消回执
    const results = await Promise.all(
      [card, ...siblings].map((c) => reportCardDecision(c, 'cancelled', c.conversationId || card.conversationId))
    )
    maybeContinueAfterAllResolved(ownerMsg, card.tool || '', card.conversationId, {
      forceFallback: !results.every(Boolean),
    })
  }

  // 批量确认：只回传批次令牌，服务端按保存的批次顺序逐项执行
  const onConfirmBatch = async (card) => {
    if (!card || card.state !== 'pending') return
    stopConfirmCountdown(card)
    card.state = 'submitting'
    try {
      const res = await aiApi.confirmBatchWrite(card.token, card.conversationId)
      card.state = 'confirmed'
      card.result = res
      for (const item of res?.results || []) {
        syncDraftFromSaveResult(item?.tool, item)
      }
      reportCardDecision(card, 'confirmed', card.conversationId, true)
      // 批量办理完成后自动发起下一轮，模型汇总或继续剩余步骤
      continueAfterConfirm(`批量办理 ${res?.successCount ?? 0} 项成功`, {
        convId: card.conversationId, resumeTurnId: card.turnId,
      })
    } catch (e) {
      const message = e?.message || '批量授权已失效，请重新发起该操作'
      const tokenInvalid = /失效|过期|已被处理|重新发起/.test(message)
      card.state = tokenInvalid ? 'expired' : 'failed'
      card.error = message
      reportCardDecision(card, tokenInvalid ? 'expired' : 'failed', card.conversationId, true)
    }
  }

  // 取消本批：必须回执给模型，否则模型误认为操作悬而未决而重发授权卡
  const onCancelBatch = async (card) => {
    if (!card || card.state !== 'pending') return
    stopConfirmCountdown(card)
    card.state = 'cancelled'
    // 等取消回执落库后再续跑，避免 /chat/resume 查不到回执让模型重发批卡
    const recorded = await reportCardDecision(card, 'cancelled', card.conversationId, true)
    continueAfterConfirm(card.title || '本批写操作', {
      rejected: true,
      convId: card.conversationId,
      resumeTurnId: recorded ? card.turnId : null,
    })
  }

  // 授权过期：卡片保留并说明发生过什么，而非凭空消失
  const onConfirmExpired = (card) => {
    if (!card || card.state !== 'pending') return
    stopConfirmCountdown(card)
    card.state = 'expired'
    card.error = '授权已过期，请重新发起该操作'
    // 批量卡没有 tool 字段，以空串上报；批量属性由卡片自身携带
    reportCardDecision(card, 'expired', card.conversationId, !!card.batchFlag)
  }

  /** 把确认执行的写操作结果应用到对应授权卡（tool_result 事件路径）。
   *  优先按令牌精确匹配（同轮可能有多张同名工具的卡） */
  const applyToolResult = (info) => {
    if (!info?.tool) return
    const candidates = []
    // 卡片可能在任一会话的缓存里（后台会话流已结束时推送落空，确认接口的返回值已更新过卡片，此处兜底搜索）
    for (const [, st] of convStates) {
      for (const m of st.messages) {
        for (const c of m.confirmCards || []) {
          if (c.tool === info.tool) candidates.push(c)
        }
        if (m.batchConfirmCard && (info.tool === 'adminCounterProcessBatch' || m.batchConfirmCard.tool === info.tool)) {
          candidates.push(m.batchConfirmCard)
        }
      }
    }
    let card = info.token
      ? candidates.find((c) => c.token === info.token)
      : [...candidates].reverse().find((c) => c.state === 'submitting' || c.state === 'pending')
    if (!card && info.token) {
      // 令牌未命中（页面刷新后恢复的卡）退化为按状态匹配
      card = [...candidates].reverse().find((c) => c.state === 'submitting' || c.state === 'pending')
    }
    if (!card) return
    stopConfirmCountdown(card)
    card.state = info.success === false ? 'failed' : 'confirmed'
    card.result = info
    if (info.success === false) card.error = info.message || '执行失败'
    syncDraftFromSaveResult(info.tool, info)
  }

  /**
   * 确认续跑：授权处理完成后自动发起的下一轮对话。
   * 拿得到轮次标识（resumeTurnId）就走服务端续跑：记忆由服务端恢复（含工具调用过程），
   * 引导语也由服务端按回执生成。拿不到的——书单保存回执、升级前就有的旧消息——仍发固定文案，
   * 模型从回执里读到结果后继续任务链。
   * rejected：本轮授权被取消时必须明确回执，否则模型读到「尚无成功回执的剩余项」会反复重发授权卡
   */
  const continueAfterConfirm = async (toolSummary, { rejected = false, convId, resumeTurnId, resumeMsg } = {}) => {
    const target = convId ?? currentConvId.value
    // 授权卡在流结束前就被全部点完：服务端要等本轮收尾才保存轮次状态，轮次标识也随 done 才下发，
    // 现在发只会 404，同一会话两路流还会抢写历史。等流结束再续跑，发起时从所属回复上取轮次标识
    if (target !== null && streamingMap.has(target)) {
      deferredResume.set(target, { toolSummary, rejected, resumeTurnId, resumeMsg })
      return
    }
    if (resumeTurnId) {
      await sendInternal(null, { resumeTurnId, convId })
      return
    }
    const guide = rejected
      ? `本轮的授权请求（${toolSummary}）已被用户取消，所有操作均未执行。本轮不要再重复发起这些授权卡或写操作工具调用；请简短回应已按用户要求取消。如用户在后续消息中再次明确要求办理，再按新的请求重新调用写工具发起授权。`
      : `授权处理已完成（${toolSummary}）。请逐项核对历史回执：已成功的项不要重复办理；本轮已被用户取消的项不要重发授权（如用户后续再次明确要求办理，可按新请求重新发起）；仅当剩余项是因授权过期未执行时，才可为它们重新发起授权；若全部完成，请逐项列出单号汇总。`
    await sendInternal(guide, { continuation: true, convId })
  }

  /** 聚合续跑：本轮全部授权卡处理完毕（非 pending）才发起一次续跑，汇总语带各卡结果。
   *  forceFallback=true 时（取消回执落库失败）不走服务端续跑，改用固定拒绝引导语，避免模型没看到回执重发卡 */
  const maybeContinueAfterAllResolved = (msg, toolSummary, convId, { forceFallback = false } = {}) => {
    const cards = (msg?.confirmCards || []).filter((c) => c.tool)
    if (!cards.length || cards.some((c) => c.state === 'pending')) return
    const ok = cards.filter((c) => c.state === 'confirmed').length
    const skipped = cards.length - ok
    // 凭这条回复的轮次标识走服务端续跑；刷新后恢复的卡由 restorePendingCards 把轮次标识补到消息上
    const resumeTurnId = forceFallback ? null : msg?.turnId
    // 全部被取消：走拒绝回执，防止模型误以为操作未完成而重发授权卡
    if (ok === 0) {
      continueAfterConfirm(toolSummary, { rejected: true, convId, resumeTurnId, resumeMsg: msg })
      return
    }
    continueAfterConfirm(`${toolSummary}；本轮授权共 ${cards.length} 项：成功 ${ok} 项，跳过 ${skipped} 项`, {
      convId, resumeTurnId, resumeMsg: msg,
    })
  }

  /** 把视口带到待确认的授权卡上（输入区「去确认」入口） */
  const focusPendingCard = async () => {
    const pending = messages.value.find((m) =>
      (m.confirmCards || []).some((c) => c.state === 'pending') || m.batchConfirmCard?.state === 'pending'
    )
    const card = pending
      && ((pending.confirmCards || []).find((c) => c.state === 'pending') || pending.batchConfirmCard)
    if (card) card._flash = true
    await nextTick()
    msgListRef.value?.querySelector('.ac-auth.is-pending')?.scrollIntoView({ behavior: 'smooth', block: 'center' })
    setTimeout(() => { if (card) card._flash = false }, 1400)
  }

  /* ---------- 图书卡跳转 ---------- */
  /** 图书卡 → 详情页。登记来源「AI 助手」：详情页返回时回到本页（keep-alive 保留会话与滚动位置） */
  const openBookDetail = (b) => {
    if (b?.id == null) return
    entryStore.enter({ fromName: ENTRY_SOURCES.AI_ASSISTANT, fromPath: route.fullPath })
    router.push(`/book/detail/${b.id}`)
  }

  /** AI 书单卡 → 书单详情：登记 AI 助手来源，书单详情页的面包屑与返回按钮可原路返回本页 */
  const openBookList = (id) => {
    if (id == null) return
    entryStore.enter({ fromName: ENTRY_SOURCES.AI_ASSISTANT, fromPath: route.fullPath })
    router.push(`/booklist/${id}`)
  }

  /**
   * AI 书单卡片保存成功回执：以系统续跑身份把真实保存结果带回对话上下文，
   * 让模型向读者确认已保存并给出下一步建议；不伪造用户气泡（沿用授权续跑同一机制）。
   */
  const onBookListSaved = async (payload) => {
    const receipt = payload?.receipt
    const convId = currentConvId.value
    if (!receipt || convId === null) return
    // 卡片可能在模型收尾正文尚未结束时就被点击保存：与普通排队消息共用队列，
    // 但保留 continuation 标记，确保回执以隐藏续跑身份发出而不是伪造用户发言
    if (streamingMap.has(convId)) {
      pendingQueue.push({ convId, content: receipt, continuation: true })
      return
    }
    await sendInternal(receipt, { continuation: true, convId })
  }

  /** 图书卡「借阅」→ 以读者口吻把借阅请求发给 AI，走授权卡确认流程。
   *  携带 ISBN：直达书目定位，消除同名多本的歧义 */
  const borrowFromCard = (b) => {
    if (!b?.title) return
    sendFollowUp(b.isbn
      ? `请为我办理借阅《${b.title}》（ISBN: ${b.isbn}），直接发起借阅申请`
      : `请为我办理借阅《${b.title}》，直接发起借阅申请`)
  }

  /* ---------- 流式请求 ---------- */
  // 登录态失效统一处理（SSE 不走 axios 拦截器，这里复刻 request.js 的同一套约定）：
  // 清令牌 → 提示 → 跳登录页（携带 redirect 便于登录后回跳）
  let redirectingToLogin = false
  const handleUnauthorized = (message) => {
    localStorage.removeItem('library_token')
    if (redirectingToLogin || window.location.pathname === '/login') return
    redirectingToLogin = true
    ElMessage.error(message || '登录已过期，请重新登录')
    const redirect = encodeURIComponent(window.location.pathname + window.location.search)
    setTimeout(() => {
      window.location.href = `/login?redirect=${redirect}`
    }, 500)
  }

  const sendInternal = async (content, { continuation, convId: explicitConvId, branchGroupKey, resumeTurnId } = {}) => {
    // 目标会话由显式 convId 决定（排队发出 / 授权续跑各自的会话），未给出时用当前会话；
    // 目标会话与当前视图解耦，切换不影响已发起的流
    let convId = explicitConvId ?? currentConvId.value

    // 无会话时先创建（欢迎屏直接发送的场景）
    if (convId === null || convId === undefined) {
      try {
        const conv = await aiApi.createConversation()
        conv.permissionMode = conv.permissionMode || 'confirm'
        conversations.value.unshift(conv)
        stateOf(conv.id)
        convId = conv.id
        currentConvId.value = conv.id
        permMode.value = conv.permissionMode
        isAutoFollow.value = true
      } catch (e) {
        ElMessage.error('创建会话失败')
        return
      }
    }
    const st = stateOf(convId)
    // 建议追问「仅最新回答」：发新消息即清除全部旧追问
    for (const m of st.messages) {
      if (m.followUps) m.followUps = null
    }
    const conv = conversations.value.find((c) => c.id === convId)
    const isFirstMsg = !conv || conv.title === '新对话' || !conv.title

    // 续跑轮不显示用户气泡，避免伪造用户发言：固定文案的 continuation 与服务端恢复记忆的续跑（resumeTurnId）都算
    if (!continuation && !resumeTurnId) {
      st.messages.push({
        id: Date.now(),
        conversationId: convId,
        role: 'user',
        content,
        createTime: new Date().toISOString(),
      })
    }
    // 目标即当前会话：强制跟随到底部；后台会话不碰滚动状态
    if (convId === currentConvId.value) {
      isAutoFollow.value = true
      showJumpBtn.value = false
    }

    const abortController = new AbortController()
    // 本条流的自适应节流渲染器（正文越长刷新越稀，done 时补尾）
    const streamRenderer = createStreamRenderer()
    // 是否收到过服务端 done 事件（流提前断开时用于判定「传输中断」）
    let doneReceived = false
    streamCtxMap.set(convId, { abortController, streamRenderer })
    // 登记在流状态：停止按钮形态与排队判定都以此为准
    streamingMap.set(convId, abortController)
    /** 本流已收尾时释放登记：按实例比对，避免旧流 finally 误删同会话新续跑流的登记 */
    const releaseStreaming = () => {
      if (streamingMap.get(convId) === abortController) streamingMap.delete(convId)
      if (streamCtxMap.get(convId)?.abortController === abortController) streamCtxMap.delete(convId)
    }

    // 立即创建助手消息（pending=true 显示「正在思考」），不等首个事件——避免首事件前没有任何反馈
    const assistantMsg = reactive({
      id: Date.now() + 1,
      conversationId: convId,
      role: 'assistant',
      content: '',
      // 正文与内联卡片的分段视图（见 utils/messageSegments.js），生成中随增量重算
      segments: [],
      // 工具调用（start / end / error 三态卡片）
      toolEvents: [],
      // 思维链按「思考轮次」分段（工具调用会产生多段）；reasoningStreaming 控制计时，_reasonSegOpen 标记当前段是否敞开
      reasoningSegments: [],
      reasoningOpen: false,
      reasoningStreaming: false,
      reasoningSeconds: null,
      _reasonStartAt: 0,
      _reasonTimer: null,
      _reasonSegOpen: false,
      // true 期间显示「正在思考」占位；首个可见产出到达后置 false
      pending: true,
      // 知识库来源（rag 事件）；ragOpenIndex 为当前展开的片段序号，-1 表示全部收起
      ragSources: [],
      ragOpenIndex: -1,
      // 参考资料整块的读者选择：null = 跟随默认（生成中展开、结束后收回）
      ragOpenUser: null,
      // 降级标记（工具循环超限时的收尾提示）
      degraded: false,
      degradeMessage: '',
      // 写操作授权卡（confirm 事件；同轮多个写操作各一张）
      confirmCards: [],
      // 批量授权卡（batch_confirm 事件）
      batchConfirmCard: null,
      // 过程时间线：reason / thought / tool / confirm 节点按发生顺序排列
      timeline: [],
      // 运行态恒展开显示实时进度；结束后置 false → 折叠为汇总行
      _timelineRunning: true,
      _timelineOpen: false,
      // 错误 / 中断（独立于正文，供组件渲染成带「重试」的提示行）
      error: null,
      // 本轮请求参数（出错重试时按原样重发）
      _req: { content, continuation: !!continuation, branchGroupKey, resumeTurnId },
      createTime: new Date().toISOString(),
    })
    st.messages.push(assistantMsg)
    if (convId === currentConvId.value) {
      scrollToBottom()
    }

    // 思考耗时收尾：把最后一段耗时写入 reasoningSeconds 后停止计时。
    // 定义在 try 之外：catch / finally 的兜底路径也要调用，否则流中断时计时器泄漏
    const stopReasonTimer = (msg) => {
      if (!msg?._reasonTimer) return
      clearInterval(msg._reasonTimer)
      msg._reasonTimer = null
      if (msg._reasonStartAt) {
        msg.reasoningSeconds = ((Date.now() - msg._reasonStartAt) / 1000).toFixed(1)
      }
    }
    const closeReasoning = (msg) => {
      stopReasonTimer(msg)
      msg._reasonSegOpen = false
      msg.reasoningStreaming = false
      msg.reasoningOpen = false
    }
    /** 结束等待指示：首个实际事件到达时调用 */
    const ensureAssistantMsg = () => assistantMsg
    /** 工具结果到了：记下卡片序号（流结束时对上后端的版面）；是可视化卡片就打标。去留待定的先不打标 */
    const showCard = (card, info) => {
      // 序号先记下：去留待定的卡片之后靠它对上后端的 card 事件
      card.seq = info.seq
      card.cardId = info.cardId
      if (info.deferred) {
        // 分类查询可能是查书的前置步骤：出不出卡片等后端的 card 事件
        card._deferred = true
        return
      }
      markInlineGen(card)
    }
    /** 滚动收口：仅当本流所属会话是当前视图会话时才滚动 */
    const scrollToBottomIfCurrent = () => {
      if (convId === currentConvId.value) scrollToBottom()
    }

    const handleEvent = (block) => {
      const lines = block.split('\n')
      let event = 'message'
      const dataParts = []
      for (const line of lines) {
        if (line.startsWith('event:')) {
          event = line.slice(6).trim()
        } else if (line.startsWith('data:')) {
          let d = line.slice(5)
          if (d.startsWith(' ')) d = d.slice(1)
          dataParts.push(d)
        }
      }
      const data = dataParts.join('\n')

      if (event === 'thought') {
        // 模型的过渡旁白（工具调用前），作为过程节点插入
        const msg = ensureAssistantMsg()
        msg.pending = false
        if (data) {
          msg.timeline.push({ kind: 'thought', text: data })
          scrollToBottomIfCurrent()
        }
      } else if (event === 'thinking') {
        // 思维链增量：流式追加到当前思考段
        const msg = ensureAssistantMsg()
        msg.pending = false
        if (data) {
          if (!msg._reasonSegOpen) {
            // 上一段思维链已被工具调用 / 正文截断 → 新开一段。首段同理：首个增量才建段
            if (msg.reasoningSegments.length === 0 || String(msg.reasoningSegments[msg.reasoningSegments.length - 1]).trim() !== '') {
              msg.reasoningSegments.push('')
              // 过程块：新开一段思考时插入 reason 节点，与工具调用按真实顺序排列
              msg.timeline.push({ kind: 'reason', seg: msg.reasoningSegments.length - 1 })
            }
            msg._reasonSegOpen = true
          }
          if (!msg.reasoningStreaming) {
            // 本段思考开始：启动耗时计时（0.1s 粒度）
            msg.reasoningStreaming = true
            msg.reasoningOpen = true
            msg._reasonStartAt = Date.now()
            clearInterval(msg._reasonTimer)
            msg._reasonTimer = setInterval(() => {
              msg.reasoningSeconds = ((Date.now() - msg._reasonStartAt) / 1000).toFixed(1)
            }, 100)
          }
          const segs = msg.reasoningSegments
          segs[segs.length - 1] += data
          scrollToBottomIfCurrent()
        }
      } else if (event === 'rag') {
        // 知识库来源：模型调用知识库检索工具时推送，一轮里检索几次就推几次。sourceNo 与正文引用角标一一对应，去重按编号优先。
        // 不关等待指示：检索结果不是模型产出，占位文案会切换为「正在结合参考资料思考」
        const msg = ensureAssistantMsg()
        try {
          const list = JSON.parse(data)
          if (Array.isArray(list)) {
            for (const item of list) {
              const docTitle = item?.docTitle || '未命名文档'
              const snippet = item?.snippet || ''
              const sourceNo = Number(item?.sourceNo) || null
              // 多轮工具调用可能重复检索到同一片段：按编号去重
              const dup = msg.ragSources.some((s) =>
                sourceNo ? s.sourceNo === sourceNo : s.docTitle === docTitle && s.snippet === snippet
              )
              if (!dup) msg.ragSources.push({ sourceNo, docTitle, snippet })
            }
          }
        } catch {
          // 忽略解析失败的 rag 事件
        }
      } else if (event === 'delta') {
        const msg = ensureAssistantMsg()
        msg.pending = false
        // 正文开始：思维链阶段结束，停止计时
        stopReasonTimer(msg)
        msg._reasonSegOpen = false
        msg.reasoningStreaming = false
        msg.content += data
        // 高频增量走自适应节流；流式渲染前先补齐未闭合语法，终态用全文重渲染
        streamRenderer?.schedule(() => {
          msg.segments = renderMessageSegments(msg)
          scrollToBottomIfCurrent()
        })
      } else if (event === 'reset') {
        // 进入工具调用轮：清空工具调用前的过渡文本（兼容旧后端；当前后端已不再发送）
        const msg = ensureAssistantMsg()
        stopReasonTimer(msg)
        msg._reasonSegOpen = false
        msg.reasoningStreaming = false
        msg.content = ''
        msg.segments = []
      } else if (event === 'final') {
        // 最终文本（已剔除误输出的工具调用代码），整体替换流式拼接内容。
        // final 是权威全文：立即渲染，不走节流
        const msg = ensureAssistantMsg()
        msg.content = data
        msg.segments = renderMessageSegments(msg, { final: true })
        scrollToBottomIfCurrent()
      } else if (event === 'layout') {
        // 版面定稿：后端下发去掉引用标记后的正文里各卡片的最终偏移与展示顺序。
        // 模型整轮没写标记时，卡片在这一刻才按调用时机排进版面；没进版面的卡片不再显示。
        // 紧随其后的 final 带权威全文
        const msg = ensureAssistantMsg()
        try {
          applyLayout(msg, JSON.parse(data))
        } catch {
          // 解析失败的 layout 事件忽略，卡片留在流式时的位置
        }
      } else if (event === 'card') {
        // 去留待定的卡片定了：inline=true 照常出卡片，false 只留过程块里的工具节点
        //（如查书前先查的分类）
        const msg = ensureAssistantMsg()
        try {
          const info = JSON.parse(data)
          const card = info.inline && msg.toolEvents.find((e) => e.seq === info.seq)
          if (card && card.data) {
            card._deferred = false
            markInlineGen(card)
            msg.segments = renderMessageSegments(msg)
          }
        } catch {
          // 解析失败的 card 事件忽略
        }
      } else if (event === 'tool') {
        const msg = ensureAssistantMsg()
        msg.pending = false
        try {
          const info = JSON.parse(data)
          const events = msg.toolEvents
          if (info.phase === 'start') {
            const card = {
              name: info.name || '',
              phase: 'start',
              detail: info.detail || '',
              data: null,
              expanded: false,
            }
            events.push(card)
            msg.timeline.push({ kind: 'tool', card })
          } else {
            // end / error：更新对应的 start 卡片（同名且仍在 start 状态的最后一条），而非新增
            let target = null
            for (let i = events.length - 1; i >= 0; i--) {
              if (events[i].name === (info.name || '') && events[i].phase === 'start') {
                target = events[i]
                break
              }
            }
            const endDetail = info.detail || ''
            if (target) {
              target.phase = info.phase
              if (endDetail) {
                target.detail = target.detail ? `${target.detail} · ${endDetail}` : endDetail
              }
              // end 阶段携带数据快照，可展开查看
              if (info.phase === 'end' && info.data) {
                target.data = info.data
                showCard(target, info)
              }
            } else {
              const fbCard = {
                name: info.name || '',
                phase: info.phase,
                detail: endDetail,
                data: info.phase === 'end' ? (info.data || null) : null,
                expanded: false,
              }
              if (fbCard.data) showCard(fbCard, info)
              events.push(fbCard)
              msg.timeline.push({ kind: 'tool', card: fbCard })
            }
          }
          // 书单草稿版本/保存结果同步（调整出新版本时旧预览卡即时折叠）
          if (info.phase === 'end' && info.data) {
            syncDraftFromToolPayload(info.name, info.data)
          }
        } catch {
          // 忽略解析失败的 tool 事件
        }
        // 卡片不在这里上屏：它要等模型在正文里写下引用标记，或流结束后的版面（见 utils/messageSegments.js）
        scrollToBottomIfCurrent()
      } else if (event === 'done') {
        doneReceived = true
        // 本轮已结束：立即释放流状态，发送按钮回到「发送」、授权续跑不再被连接收尾阻塞；
        // 后续 finally 仍会做渲染器与待发队列收口
        releaseStreaming()
        // 流正常结束，把节流中未渲染的尾部内容立即上屏
        streamRenderer?.flush()
        if (assistantMsg) {
          assistantMsg.pending = false
          closeReasoning(assistantMsg)
          assistantMsg._timelineRunning = false
        }
        // 本轮有内联数据卡片时滚到第一张，否则维持滚底
        if (convId === currentConvId.value) {
          scrollToFirstGenCard(assistantMsg).then((hit) => {
            if (!hit) scrollToBottom()
          })
        }
        if (isFirstMsg && conv && content) {
          conv.title = content.length > 20 ? content.substring(0, 20) + '…' : content
        }
        // done 事件回传本轮 user 消息的真实落库 id（本地推送的是临时 id）；
        // 不回填的话分支查询与编辑重发会 404
        try {
          const doneInfo = JSON.parse(data)
          if (doneInfo?.userMessageId) {
            // 续跑轮没有本地用户气泡：回传的是被挂起那一轮的用户消息 id，不去改别的消息
            const localUserMsg = !continuation && !resumeTurnId ? st.messages[st.messages.length - 2] : null
            if (localUserMsg && localUserMsg.role === 'user') {
              localUserMsg.id = doneInfo.userMessageId
              localUserMsg._fromHistory = true
              loadBranchInfo(localUserMsg)
            }
          }
          // 轮次标识与挂起标记：本轮被授权卡挂起时，授权全部处理完凭它发起服务端续跑
          if (doneInfo?.turnId && assistantMsg) {
            assistantMsg.turnId = doneInfo.turnId
            assistantMsg.suspended = doneInfo.suspended === true
          }
        } catch { /* 兼容旧格式 [DONE]：没有分支导航，不影响对话 */ }
        // 建议追问改由单独接口按需拉取，不再让主 SSE 连接挂到追问生成结束
        loadFollowUps(convId, assistantMsg)
      } else if (event === 'followups') {
        // 建议追问（done 后生成，经同一连接推送）。仅最新回答显示：用户已发出新消息则丢弃
        if (assistantMsg && st.messages[st.messages.length - 1] === assistantMsg) {
          try {
            const list = JSON.parse(data)
            if (Array.isArray(list) && list.length) assistantMsg.followUps = list
          } catch { /* 解析失败忽略 */ }
        }
      } else if (event === 'confirm') {
        // 写操作授权请求：模型发起的写操作被门禁拦截，改为向用户请求授权
        const msg = ensureAssistantMsg()
        msg.pending = false
        try {
          const info = JSON.parse(data)
          if (!msg.confirmCards) msg.confirmCards = []
          const card = {
            token: info.token,
            kind: 'auth',
            // 与数据卡共用的编号：模型写 [卡片 cN] 指定它在回答里的位置，流结束时按序号对上版面
            seq: info.seq,
            cardId: info.cardId,
            tool: info.tool,
            title: info.title || '写操作授权',
            rows: Array.isArray(info.rows) ? info.rows : [],
            ttlSeconds: info.ttlSeconds || 60,
            // 确认请求回传，供服务端校验令牌与会话归属一致
            conversationId: convId,
            // 「本轮其余同类授权一并确认」的勾选状态（只限本轮已弹出的卡）
            applyToTurn: false,
            state: 'pending',
            result: null,
            error: '',
          }
          msg.confirmCards.push(card)
          msg.timeline.push({ kind: 'confirm', tool: info.tool || '' })
          msg.content = msg.content || '这项操作需要你确认后才会执行。'
          // 倒计时先启动再重建分段：分段重建会换掉卡片对象引用，回调按 token 找回
          startConfirmCountdown(card)
          msg.segments = renderMessageSegments(msg, { final: true })
          scrollToBottomIfCurrent()
        } catch {
          // 解析失败时不影响对话
        }
      } else if (event === 'batch_confirm') {
        // 批量授权卡：本轮多个写操作合并一张卡（done 前推送，追加在助手消息后）
        const msg = ensureAssistantMsg()
        msg.pending = false
        try {
          const info = JSON.parse(data)
          msg.batchConfirmCard = {
            token: info.token,
            kind: 'auth',
            title: info.title || '批量授权',
            count: info.count || 0,
            rows: Array.isArray(info.rows) ? info.rows : [],
            ttlSeconds: info.ttlSeconds || 120,
            conversationId: convId,
            // 签发这张卡的轮次：整批处理完后凭它发起服务端续跑
            turnId: info.turnId || null,
            batchFlag: true,
            state: 'pending',
            result: null,
            error: '',
          }
          msg.timeline.push({ kind: 'confirm', tool: 'batch:' + (info.count || 0) })
          msg.content = msg.content || `本轮有 ${info.count || 0} 项操作等你确认，请在卡片上一并处理。`
          startConfirmCountdown(msg.batchConfirmCard)
          msg.segments = renderMessageSegments(msg, { final: true })
          scrollToBottomIfCurrent()
        } catch {
          // 解析失败时不影响对话
        }
      } else if (event === 'tool_result') {
        // 确认执行的写操作结果：内联更新到授权卡上。推送来自确认接口的会话级通道
        try {
          applyToolResult(JSON.parse(data))
        } catch {
          // 忽略解析失败
        }
      } else if (event === 'degrade') {
        // 工具循环超限降级：非报错，说明已完成部分仍然有效
        const msg = ensureAssistantMsg()
        msg.pending = false
        closeReasoning(msg)
        try {
          msg.degradeMessage = JSON.parse(data).message || '任务较复杂，已为你简化处理。'
        } catch {
          msg.degradeMessage = '任务较复杂，已为你简化处理。'
        }
        msg.degraded = true
        scrollToBottomIfCurrent()
      } else if (event === 'notice') {
        // 渠道故障转移等系统级提示：轻提示，不打断回答流
        ElMessage({ type: 'info', message: data, duration: 4000 })
      } else if (event === 'error') {
        const msg = ensureAssistantMsg()
        msg.pending = false
        closeReasoning(msg)
        // 已流出的正文保留，错误说明单独成行
        msg.error = { text: data || 'AI 请求出错', retryable: true }
        // 报错即本轮结束：不置完成标志的话，随后的 done 没到就关流，
        // 这条文案会被「回复传输中断」覆盖
        doneReceived = true
        releaseStreaming()
        scrollToBottomIfCurrent()
      }
    }

    try {
      const token = localStorage.getItem('library_token') || ''
      // 授权续跑走独立端点：记忆与引导语都在服务端，这里只传要续跑的轮次标识
      const resp = await fetch(resumeTurnId ? '/api/ai/chat/resume' : '/api/ai/chat', {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${token}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify(resumeTurnId
          ? { conversationId: convId, turnId: resumeTurnId }
          : {
            conversationId: convId,
            content,
            continuation,
            // 分支轮携带原轮的分组标识（新消息落库到同组，前端分支导航据此聚合）
            branchGroupKey: branchGroupKey || undefined,
          }),
        signal: abortController.signal,
      })

      // 非流式响应 → 后端抛了业务异常，返回 JSON 错误
      const ct = resp.headers.get('content-type') || ''
      if (!ct.includes('text/event-stream')) {
        let msg = 'AI 请求失败'
        let code = null
        try {
          const errBody = await resp.json()
          msg = errBody.message || msg
          code = errBody.code
        } catch {
          // 忽略
        }
        // 与 request.js 同约定：未授权返回 body.code=401，这里复刻同一套登出跳转
        if (code === 401) handleUnauthorized(msg)
        throw new Error(msg)
      }

      const reader = resp.body.getReader()
      const decoder = new TextDecoder('utf-8')
      let buffer = ''

      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        buffer = buffer.replace(/\r\n/g, '\n')
        let idx
        while ((idx = buffer.indexOf('\n\n')) >= 0) {
          const block = buffer.slice(0, idx)
          buffer = buffer.slice(idx + 2)
          if (block.trim()) handleEvent(block)
        }
      }
      if (buffer.trim()) handleEvent(buffer)

      // 流提前结束（连接已关但没收到 done 事件）= 服务端中断 / 容器超时：
      // 同样补尾渲染并提示，区别于报错，保留已生成正文
      if (!doneReceived && assistantMsg) {
        streamRenderer?.flush()
        assistantMsg.error = { text: '回复传输中断，以上内容可能不完整', retryable: true }
      }
    } catch (e) {
      // 中断 / 异常时立即渲染已累积内容
      streamRenderer?.flush()
      if (e.name === 'AbortError') {
        // 用户主动停止：保留已生成内容
        return
      }
      // 错误分类 + 文案分离：气泡内给类目化提示，网络类不弹全局提示（气泡已可见）
      const { kind, message } = classifyAiError(e)
      const friendly = describeWithAction({ kind, message })
      if (kind !== AiErrorKind.NETWORK) {
        ElMessage.error(friendly)
      }
      if (assistantMsg) assistantMsg.error = { text: friendly, retryable: true, kind }
    } finally {
      streamRenderer?.dispose()
      // 多会话并行收口：只注销本流自己的登记，避免旧流收尾误删同会话新续跑流的登记
      releaseStreaming()
      if (assistantMsg) {
        // 仍在加载态的工具停止等待
        assistantMsg.toolEvents.forEach((t) => {
          if (t.phase === 'start') t.phase = 'end'
        })
        assistantMsg.pending = false
        closeReasoning(assistantMsg)
        assistantMsg._timelineRunning = false
      }
      // 流结束前授权卡就被全部点完：接着发起这一轮的续跑，它结束后由其 finally 清出排队消息
      const deferred = deferredResume.get(convId)
      if (deferred) {
        deferredResume.delete(convId)
        // 流结束前就处理完的授权不会留下待确认项，本轮也就没被挂起：没有可恢复的轮次时退回固定文案
        const resumeTurnId = deferred.resumeTurnId
          || (deferred.resumeMsg?.suspended === true ? deferred.resumeMsg.turnId : null)
        continueAfterConfirm(deferred.toolSummary, { rejected: deferred.rejected, convId, resumeTurnId })
      } else {
        // 本会话还有排队消息时自动发出下一条
        flushQueue(convId)
      }
    }
  }

  /* ---------- 生命周期 ---------- */
  onBeforeUnmount(() => {
    // 组件卸载（keep-alive 场景不会触发）：中断所有会话的在跑流并清理定时器
    for (const [, ctx] of streamCtxMap) {
      ctx.abortController?.abort()
      ctx.streamRenderer?.dispose()
    }
    streamCtxMap.clear()
    streamingMap.clear()
    deferredResume.clear()
    for (const [, st] of convStates) {
      st.messages.forEach((m) => {
        for (const c of m.confirmCards || []) stopConfirmCountdown(c)
        stopConfirmCountdown(m.batchConfirmCard)
      })
    }
    window.removeEventListener('ai-session-activity', onPanelActivity)
  })

  /* ---------- 与悬浮球面板的会话同步 ----------
   * 悬浮球每次新建会话 / 发送消息都会广播 ai-session-activity；本页被 keep-alive 缓存、切回时不走挂载，
   * onActivated 时据广播同步视图：同一会话 → 有新消息才静默重拉；不同会话 → 刷新列表后直接切过去 */
  let panelActiveConvId = null
  const onPanelActivity = (e) => {
    const id = e.detail?.conversationId
    if (id) panelActiveConvId = id
  }
  window.addEventListener('ai-session-activity', onPanelActivity)

  const syncFromPanel = async () => {
    if (!panelActiveConvId) return
    if (panelActiveConvId === currentConvId.value) {
      // 本会话正有流在跑时静默跳过——流增量已实时写入当前视图，重拉反而会闪断
      if (streamingMap.has(panelActiveConvId)) return
      try {
        const data = await aiApi.messageList(panelActiveConvId)
        // 悬浮球没有产生新消息时保持现状，不打断当前滚动位置
        if ((data.total || 0) === totalMessages.value) return
        await loadLatestPage(panelActiveConvId)
        await scrollToBottomForce()
      } catch {
        // 静默
      }
    } else {
      try {
        const data = await aiApi.conversationList()
        conversations.value = data.list || []
      } catch {
        // 列表刷新失败也继续切换，activateConv 自带容错
      }
      await switchConv(panelActiveConvId)
    }
  }

  onActivated(syncFromPanel)
  onMounted(loadConversations)

  return {
    // 身份
    isAdminUser,
    // 会话
    conversations,
    currentConvId,
    messages,
    newConv,
    switchConv,
    deleteConv,
    deleteConvs,
    // 发送
    input,
    send,
    sendPrompt,
    sendFollowUp,
    currentStreaming,
    stopGenerate,
    queuedForCurrent,
    cancelQueued,
    hasPendingConfirm,
    // 滚动与导轨
    msgListRef,
    isAutoFollow,
    showJumpBtn,
    onScroll,
    scrollToBottom,
    scrollToBottomForce,
    onJumpAnchor,
    anchors,
    needDivider,
    focusPendingCard,
    // 授权卡
    onConfirmWrite,
    onCancelWrite,
    onConfirmBatch,
    onCancelBatch,
    // 分支与重试
    switchBranch,
    startEditResend,
    confirmEditResend,
    regenerate,
    retryTurn,
    // 写操作档位
    permMode,
    permOptions,
    switchPermMode,
    // 各会话是否正在生成（会话栏的动态指示）
    streamingMap,
    // 图书卡与 AI 书单卡
    openBookDetail,
    openBookList,
    borrowFromCard,
    onBookListSaved,
    // 文案
    toolLabel,
  }
}
