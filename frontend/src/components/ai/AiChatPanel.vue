<template>
  <div class="panel-root">
    <!-- 消息滚动区 -->
    <div class="panel-scroll" ref="msgListRef" @scroll="onScroll">
      <div class="panel-inner">
        <!-- 欢迎屏 -->
        <div v-if="!messages.length" class="panel-welcome">
          <div class="welcome-mark">智</div>
          <p class="welcome-title">您好，请问需要什么帮助？</p>
          <div class="quick-prompts">
            <button v-for="p in quickPrompts" :key="p" class="quick-prompt" @click="input = p; send()">
              {{ p }}
            </button>
          </div>
        </div>

        <template v-for="m in messages" :key="m.id">
          <div v-if="m.role === 'user'" class="msg-row user">
            <div class="user-bubble">{{ m.content }}</div>
          </div>
          <div v-else class="msg-row assistant" @click="handleCitationClick(m, $event)">
            <div class="msg-body">
              <!-- 深度思考面板 -->
              <div v-if="m.reasoningSegments && m.reasoningSegments.length" class="reason-panel">
                <button class="reason-head" @click="m.reasoningOpen = !m.reasoningOpen">
                  <span class="reason-mark">
                    <span v-if="m.reasoningStreaming" class="reason-dot"></span>
                    <AppIcon v-else name="sparkles" :size="12" />
                  </span>
                  <span class="reason-title">{{ m.reasoningStreaming ? '深度思考中' : '已深度思考' }}</span>
                  <span v-if="m.reasoningSeconds != null" class="reason-time">{{ m.reasoningSeconds }}s</span>
                </button>
                <div v-if="m.reasoningOpen" class="reason-body">
                  <div v-for="(seg, si) in m.reasoningSegments" :key="si" class="reason-seg">{{ seg }}</div>
                </div>
              </div>

              <!-- M4：Agent 决策时间线（浮动面板精简版：无序号轴，仅旁白 + 工具节点） -->
              <div v-if="m.timeline && m.timeline.length" class="timeline">
                <div v-for="(node, ni) in m.timeline" :key="ni" class="timeline-node" :class="node.kind">
                  <div v-if="node.kind === 'thought'" class="timeline-thought">{{ node.text }}</div>
                  <div v-else-if="node.kind === 'tool'" class="tool-card" :class="node.card.phase">
                    <el-icon class="tool-icon">
                      <Loading v-if="node.card.phase === 'start'" />
                      <Check v-else-if="node.card.phase === 'end'" />
                      <Close v-else-if="node.card.phase === 'error'" />
                    </el-icon>
                    <span class="tool-name">{{ toolLabel(node.card.name) }}</span>
                  </div>
                  <div v-else-if="node.kind === 'confirm'" class="timeline-confirm">
                    <el-icon><Lock /></el-icon>
                    <span>等待你的授权确认</span>
                  </div>
                </div>
              </div>

              <!-- 写操作授权卡不在这里：它是正文的一部分，随下面的分段视图排在回答中间（PanelConfirmCard） -->

              <!-- 参考资料：本轮注入的知识库来源（紧凑药丸条，点击展开片段摘要） -->
              <div v-if="m.ragSources && m.ragSources.length" class="rag-block">
                <div class="rag-row">
                  <span class="rag-label">参考资料</span>
                  <button
                    v-for="(s, si) in m.ragSources"
                    :key="si"
                    class="rag-chip"
                    :class="{ active: m.ragOpenIndex === si }"
                    :title="m.ragOpenIndex === si ? '收起片段' : '查看片段摘要'"
                    @click="m.ragOpenIndex = m.ragOpenIndex === si ? -1 : si"
                  >
                    <span class="rag-title">{{ s.docTitle }}</span>
                  </button>
                </div>
                <div v-if="m.ragOpenIndex >= 0 && m.ragSources[m.ragOpenIndex]" class="rag-snippet">
                  <span class="rag-snippet-title">{{ m.ragSources[m.ragOpenIndex].docTitle }} · 检索片段摘要</span>
                  <p>{{ m.ragSources[m.ragOpenIndex].snippet }}</p>
                </div>
              </div>

              <!-- 等待指示：有参考资料后文案随之切换（与 AI 助手页一致） -->
              <div
                v-if="m.pending && !m.reasoningSegments.length && !m.toolEvents.length && !(m.ragSources && m.ragSources.length)"
                class="thinking"
              >
                <span class="dot"></span><span class="dot"></span><span class="dot"></span>
                <span class="thinking-text">正在思考…</span>
              </div>
              <div
                v-else-if="m.pending && (m.ragSources && m.ragSources.length) && !m.reasoningSegments.length && !m.toolEvents.length && !m.content"
                class="thinking"
              >
                <span class="dot"></span><span class="dot"></span><span class="dot"></span>
                <span class="thinking-text">正在结合参考资料思考…</span>
              </div>

              <!-- 正文、数据卡与授权卡按出现顺序交替（与 /ai/chat 页一致）：
                   卡片排在模型写下引用标记的位置，通常紧跟它前面那段引导语 -->
              <template v-for="(seg, si) in m.segments || []" :key="'seg-' + si">
                <div v-if="seg.type === 'text'" class="msg-content markdown" v-html="seg.html"></div>
                <PanelConfirmCard
                  v-else-if="seg.card.kind === 'auth'"
                  :card="seg.card"
                  :batch="!!(seg.card.batchFlag || seg.card.batch)"
                  :history="!!seg.card._fromHistory"
                  :siblings="pendingSiblings(m, seg.card).length"
                  @confirm="onAuthConfirm(seg.card)"
                  @cancel="onAuthCancel(seg.card)"
                />
                <div v-else class="gen-ui-inline" :data-gen-turn="seg.card._turnMarker">
                  <div class="gen-ui-inline-label">
                    <el-icon><DataBoard /></el-icon>
                    <span>{{ genCardTitle(seg.card) }}</span>
                    <span v-if="genCardArgLabel(seg.card)" class="gen-ui-args" :title="'检索参数：' + genCardArgLabel(seg.card)">
                      {{ genCardArgLabel(seg.card) }}
                    </span>
                    <span v-if="seg.card._mergeCount > 1" class="gen-ui-merged">已合并 {{ seg.card._mergeCount }} 次检索</span>
                    <span v-if="seg.card._fromHistory" class="gen-ui-time">
                      {{ formatSnapTime(seg.card._snapshotTime) }} 查询
                    </span>
                  </div>
                  <AiGenUi
                    :snapshot="parseSnapshot(seg.card._mergedData || seg.card.data)"
                    @detail="openBookDetail"
                    @borrow="borrowFromCard"
                    @saved="onBookListSaved"
                    @open="openBookList"
                  />
                </div>
              </template>

              <!-- 建议追问：最新回答下方的 ghost 灰字，点击直接作为新消息发送 -->
              <div v-if="m.followUps?.length && !m.pending" class="followup-chips">
                <button
                  v-for="(s, i) in m.followUps"
                  :key="i"
                  class="followup-chip"
                  type="button"
                  @click="sendFollowUp(s)"
                >
                  {{ s }}
                </button>
              </div>
            </div>
          </div>
        </template>
      </div>
    </div>

    <!-- 输入区 -->
    <div class="panel-input">
      <el-input
        ref="inputRef"
        v-model="input"
        type="textarea"
        :rows="2"
        :placeholder="hasPendingConfirm ? '有待确认的授权请求，请先确认或取消' : '输入您的问题，Enter 发送'"
        resize="none"
        @keydown.enter.exact.prevent="send"
      />
      <div v-if="hasPendingConfirm" class="panel-blocked-tip">
        <el-icon><Lock /></el-icon>
        <span>授权请求等待处理中：全部确认或取消后才能继续对话</span>
      </div>
      <div v-else-if="asrRecording" class="panel-blocked-tip asr-tip">
        <el-icon><Microphone /></el-icon>
        <span>正在录音 {{ asrRecordingSec }}s，再次点击麦克风结束并转写，最长 120 秒</span>
      </div>
      <div class="input-actions">
        <!-- 语音输入：与 /ai/chat 页同款（WebAudio 录 WAV → 后端中转云端 ASR），未配置渠道时隐藏 -->
        <el-button
          v-if="asrAvailable"
          size="small"
          text
          class="mic-btn"
          :class="{ recording: asrRecording }"
          :disabled="asrTranscribing"
          :title="asrTranscribing ? '正在转写…' : asrRecording ? `停止并转写（${asrRecordingSec}s）` : '语音输入'"
          @click="toggleVoiceInput"
        >
          <el-icon><Loading v-if="asrTranscribing" class="is-loading" /><Microphone v-else /></el-icon>
          <span v-if="asrRecording" class="mic-sec">{{ asrRecordingSec }}s</span>
        </el-button>
        <span class="input-spacer" />
        <el-button v-if="generating" size="small" @click="stopGenerate">停止</el-button>
        <el-button v-else type="primary" size="small" @click="send">发送</el-button>
      </div>
    </div>
  </div>
</template>

<script setup>
/**
 * 悬浮球内嵌 AI 会话面板：与 /ai/chat 页面共享同一套后端接口与会话列表，
 * 精简版 UI（无会话侧栏、无工具数据展开、无锚点导航）；知识库来源以紧凑
 * 药丸条呈现（点击展开片段摘要），写操作授权卡含参数明细与有效期倒计时。
 * 挂载后懒初始化（init），流式期间组件被 v-show 隐藏不销毁——后台继续输出。
 */
import { ref, reactive, computed, nextTick, onBeforeUnmount } from 'vue'
import { useRoute } from 'vue-router'
import { Loading, Check, Close, Lock, DataBoard, Microphone } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'
import { aiApi, asrApi } from '@/api'
import { useAiSearchStore } from '@/stores/aiSearch'
import { useBookEntryStore, ENTRY_SOURCES } from '@/stores/bookEntry'
import AppIcon from '@/components/AppIcon.vue'
import AiGenUi from '@/components/ai/AiGenUi.vue'
import PanelConfirmCard from '@/components/ai/PanelConfirmCard.vue'
import { createStreamRenderer } from '@/utils/streamRender'
import { renderMessageSegments, handleCodeCopyClick } from '@/utils/markdown'
import { applyLayout } from '@/utils/messageSegments'
import { syncDraftFromSaveResult, syncDraftFromToolPayload } from '@/utils/bookListDraftState'
import { genCardArgLabel } from '@/utils/genUiCards'
import { classifyAiError, describeWithAction, AiErrorKind } from '@/utils/aiErrors'
import { MicRecorder } from '@/utils/recorder'

const emit = defineEmits(['state-change'])

// 会话活动广播：悬浮球每次新建会话/发送消息都通知 AI 助手页。
// 助手页被 keep-alive 缓存、切回时不走挂载，靠 onActivated 读取该广播同步对话
const notifySessionActivity = () => {
  if (!currentConvId) return
  window.dispatchEvent(new CustomEvent('ai-session-activity', { detail: { conversationId: currentConvId } }))
}

const route = useRoute()
const entryStore = useBookEntryStore()

// AI 检索联动：queryBooks 等工具返回的图书列表写入该 store，图书检索页 watch 联动。
// 广播有页面条件收窄（见 done 回调）：仅当前在馆藏图书页时写入
const aiSearchStore = useAiSearchStore()

const TOOL_LABELS = {
  queryCategories: '查询图书分类',
  queryBooks: '检索馆藏图书',
  semanticSearchBooks: '按主题检索馆藏',
  queryHotBooks: '热门图书排行',
  queryAnnouncements: '查询公告',
  searchLibraryRules: '检索馆方知识库',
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
  requestReturn: '申请归还图书',
  cancelMyBorrow: '取消借阅',
  adminQueryBorrows: '查询全馆借阅',
  adminQueryFines: '查询全馆罚款',
  adminQueryUsers: '查询读者信息',
  adminQueryStats: '馆藏统计概览',
  adminQueryAnalytics: '馆内数据分析',
  adminCounterProcess: '柜台办理业务',
  adminCancelPickup: '取消待取书借阅',
}
const toolLabel = (name) => TOOL_LABELS[name] || name

/* —— 写操作授权卡 —— */

// 授权卡上的两个按钮：单张走逐笔确认，批量卡走整批确认
const onAuthConfirm = (card) => (card.batchFlag ? onConfirmBatch(card) : onConfirmWrite(card))
const onAuthCancel = (card) => (card.batchFlag ? onCancelBatch(card) : onCancelWrite(card))

// 同一条回复里与本卡同类（同工具）、仍待确认的其余卡：「本轮其余同类授权一并确认」的本地范围
const pendingSiblings = (msg, card) =>
  (msg?.confirmCards || []).filter((c) => c !== card && c.tool === card.tool && c.state === 'pending')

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
    reportCardDecision(target, target.state)
  }
  const done = new Set(items.map((i) => i.token))
  siblings.filter((c) => !done.has(c.token)).forEach((c) => { c.state = 'pending' })
}

// 确认执行：回传令牌与会话 ID，参数由服务端保存，客户端无法篡改
const onConfirmWrite = async (card) => {
  if (!card || card.state !== 'pending') return
  stopConfirmCountdown(card)
  card.state = 'submitting'
  // 记录卡片所属消息（M11 聚合续跑判断用）
  const ownerMsg = messages.value.find((m) => (m.confirmCards || []).includes(card))
  // 勾了「一并确认」：同一条回复里同类待确认的卡先置为办理中，请求执行期间不能再被单独点一次
  const siblings = card.applyToTurn === true ? pendingSiblings(ownerMsg, card) : []
  siblings.forEach((c) => { c.state = 'submitting' })
  try {
    const res = await aiApi.confirmWrite(card.token, card.tool, card.conversationId, card.applyToTurn === true)
    card.state = 'confirmed'
    card.result = res
    syncDraftFromSaveResult(card.tool, res)
    reportCardDecision(card, 'confirmed')
    applyAlsoConfirmed(siblings, res?.alsoConfirmed)
    // M10：结果内联在授权卡上（card.result），不再追加回执文字气泡
    // M11：全部卡处理完才发起一次续跑
    maybeContinueAfterAllResolved(ownerMsg, card.tool)
  } catch (e) {
    // 主操作没成功时服务端不会执行兄弟卡：退回待确认
    siblings.forEach((c) => { c.state = 'pending' })
    // 失败分类：令牌类失效（过期/已被处理/不匹配）→ expired；业务错误 → failed。
    // 令牌一次性，失败后原卡无法重试，两种状态都只说明结果，不一律谎称过期
    const message = e?.message || '授权已失效，请重新发起该操作'
    const tokenInvalid = /失效|过期|已被处理|重新发起/.test(message)
    card.state = tokenInvalid ? 'expired' : 'failed'
    card.error = message
    reportCardDecision(card, tokenInvalid ? 'expired' : 'failed')
    // M11：失效/失败也算已处理，同样走聚合判定
    maybeContinueAfterAllResolved(ownerMsg, card.tool)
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
  // 等 /card-decision 在服务端完成「作废令牌 + 落取消回执」后再续跑：
  // 否则 /chat/resume 先查历史看不到取消回执，模型会回复没收到回执并重发授权卡。
  // 兄弟卡也要逐张上报：每张令牌各自作废，模型也要看到每一项的取消回执
  const results = await Promise.all([card, ...siblings].map((c) => reportCardDecision(c, 'cancelled')))
  // M11：取消也是「已处理」，全部卡处理完触发聚合续跑
  maybeContinueAfterAllResolved(ownerMsg, card.tool || '', { forceFallback: !results.every(Boolean) })
}

/* —— M7 批量授权卡 —— */

// 全部确认：只回传批次令牌，服务端按保存的批次顺序逐项执行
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
    reportCardDecision(card, 'confirmed', true)
    // M10：批量结果内联在卡片上，不再追加回执文字气泡
    // M8 确认续跑：批量办理完成后自动发起下一轮，模型汇总或继续剩余步骤
    continueAfterConfirm(`批量办理 ${res?.successCount ?? 0} 项成功`, { resumeTurnId: card.turnId })
  } catch (e) {
    const message = e?.message || '批量授权已失效，请重新发起该操作'
    const tokenInvalid = /失效|过期|已被处理|重新发起/.test(message)
    card.state = tokenInvalid ? 'expired' : 'failed'
    card.error = message
    reportCardDecision(card, tokenInvalid ? 'expired' : 'failed', true)
  }
}

// 取消本批：必须等取消回执落库后再续跑，否则模型会误认为操作悬而未决而重发授权卡
const onCancelBatch = async (card) => {
  if (!card || card.state !== 'pending') return
  stopConfirmCountdown(card)
  card.state = 'cancelled'
  const recorded = await reportCardDecision(card, 'cancelled', true)
  continueAfterConfirm(card.title || '本批写操作', {
    rejected: true,
    resumeTurnId: recorded ? card.turnId : null,
  })
}

// M9 上报授权卡决策态（展示层记录，失败返回 false 不影响主流程）。
// anchor 是卡片在定稿正文里的位置：带着它，刷新后排回原处
const reportCardDecision = (card, decision, batch = false) => {
  if (!card || !currentConvId) return Promise.resolve(false)
  return aiApi.recordCardDecision({
    conversationId: currentConvId,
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
 * M10：把确认执行的写操作结果应用到对应授权卡（对齐 ZCode 的行内状态机）。
 * 找不到 submitting/pending 卡片时静默忽略——确认接口返回值已在本地更新过卡片。
 */
const applyToolResult = (info) => {
  if (!info?.tool) return
  const candidates = []
  for (const m of messages.value) {
    for (const c of m.confirmCards || []) {
      if (c.tool === info.tool) candidates.push(c)
    }
    if (m.batchConfirmCard && (info.tool === 'adminCounterProcessBatch' || m.batchConfirmCard.tool === info.tool)) {
      candidates.push(m.batchConfirmCard)
    }
  }
  let card = info.token
    ? candidates.find((c) => c.token === info.token)
    : candidates.reverse().find((c) => c.state === 'submitting' || c.state === 'pending')
  if (!card && info.token) {
    // token 未命中（页面刷新后恢复的卡）退化为按状态匹配
    card = candidates.reverse().find((c) => c.state === 'submitting' || c.state === 'pending')
  }
  if (!card) return
  stopConfirmCountdown(card)
  card.state = info.success === false ? 'failed' : 'confirmed'
  card.result = info
  if (info.success === false) card.error = info.message || '执行失败'
  syncDraftFromSaveResult(info.tool, info)
}

// 授权过期：卡片灰态保留，说明发生过什么而非凭空消失
const onConfirmExpired = (card) => {
  if (!card || card.state !== 'pending') return
  stopConfirmCountdown(card)
  card.state = 'expired'
  card.error = '授权已过期，请重新发起该操作'
  reportCardDecision(card, 'expired', !!card.batchFlag)
}

// 授权卡倒计时：本地每秒递减 remain，归零触发 onConfirmExpired（服务端 TTL 的前端镜像）。
// 卡片对象在分段重建后可能被替换，回调里按 token 找回当前对象再递减，保证驱动的是模板渲染的那张卡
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
// 定时器回调时按 token 回找模板里的当前卡片引用（批量卡在 batchConfirmCard 上）
const liveCard = (card) => {
  if (card.batchFlag) {
    return messages.value.find((m) => m.batchConfirmCard?.token === card.token)?.batchConfirmCard || null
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

const quickPrompts = ['我当前借了哪些书？', '查找哲学类图书', '本月借阅最多的书是什么？', '我有未缴罚款吗？']

const messages = ref([])
const input = ref('')
const inputRef = ref(null)
const msgListRef = ref(null)
const generating = ref(false)
let currentConvId = null
let inited = false
// 当前活动流上下文：旧连接收尾时按实例比对，避免覆盖新续跑流的 abortController/渲染器/生成态
let activeStream = null

// 登录态失效统一处理（与 /ai/chat 页 handleUnauthorized 一致，SSE fetch 路径专用）：
// 清 token → 提示 → 跳登录页（携带 redirect 便于登录后回跳），防重复跳转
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

/** 角标 / 代码块复制按钮点击（事件委托，v-html 内容无法直接绑事件）：
 *  先处理复制按钮（命中则结束），再处理引用角标——展开/收起对应编号的片段摘要 */
const handleCitationClick = (m, e) => {
  if (handleCodeCopyClick(e)) return
  const badge = e.target.closest('.cite-badge')
  if (!badge) return
  const n = Number(badge.dataset.src)
  if (!m.ragSources?.some((s) => s.sourceNo === n)) return
  m.ragOpenIndex = m.ragOpenIndex === n - 1 ? -1 : n - 1
}

/** 工具快照 JSON → 对象（供 AiGenUi 渲染），解析失败返回 null */
const parseSnapshot = (dataJson) => {
  if (!dataJson || typeof dataJson !== 'string') return null
  try {
    return JSON.parse(dataJson.replace(/…$/, ''))
  } catch {
    return null
  }
}

const scrollToBottom = async () => {
  await nextTick()
  if (msgListRef.value) msgListRef.value.scrollTop = msgListRef.value.scrollHeight
}

// ===== 生成式 UI 一级内联卡片（与 /ai/chat 页逻辑一致） =====
const GEN_CARD_TITLES = {
  book_grid: '图书卡片',
  rank_list: '排行榜',
  quota_bar: '借阅额度',
  category_grid: '分类分布',
  announce_list: '公告列表',
  borrow_table: '借阅记录',
  fine_table: '罚款记录',
  user_table: '用户列表',
  stats_dashboard: '统计看板',
  booklist_preview: 'AI 推荐书单',
}
const GEN_UI_TYPES = new Set(Object.keys(GEN_CARD_TITLES))
const genCardTitle = (card) => GEN_CARD_TITLES[card._genType] || '数据卡片'

/** 快照时点展示（历史卡片角标）：今天显示时分，更早显示 月-日 时:分 */
const formatSnapTime = (t) => {
  if (!t) return '历史'
  const d = new Date(t)
  if (isNaN(d.getTime())) return '历史'
  const pad = (n) => String(n).padStart(2, '0')
  const now = new Date()
  const sameDay = d.getFullYear() === now.getFullYear() && d.getMonth() === now.getMonth() && d.getDate() === now.getDate()
  return sameDay
    ? `${pad(d.getHours())}:${pad(d.getMinutes())}`
    : `${d.getMonth() + 1}-${d.getDate()} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

/**
 * 解析落库的工具快照数组为 toolEvents 形态（历史消息重建内联卡片）。
 * 历史卡片标记 _fromHistory（时点角标判定）；anchor 是卡片在最终正文里的偏移，
 * 决定卡片排在哪段文字后面，旧记录没有该字段时排在正文开头。
 */
const parseStoredSnapshots = (snapshotsJson) => {
  if (!snapshotsJson || typeof snapshotsJson !== 'string') return []
  try {
    const arr = JSON.parse(snapshotsJson)
    if (!Array.isArray(arr)) return []
    // M9：card_decision 记录走 historyCards 通道，不混入查询快照
    return arr
      .filter((rec) => rec && rec.kind !== 'card_decision')
      .map((rec, i) => ({
        name: rec.tool || '',
        phase: 'end',
        data: rec.data ? JSON.stringify(rec.data) : null,
        _inlineGen: true,
        _genType: rec.type || '',
        anchor: Number.isInteger(rec.anchor) && rec.anchor >= 0 ? rec.anchor : 0,
        // 落库的偏移已是最终版面；快照按展示顺序存，数组下标即同一位置上的先后
        _final: true,
        _order: i,
        _fromHistory: true,
        _snapshotTime: rec.createTime || '',
      }))
  } catch {
    return []
  }
}

/** 历史消息的正文按落库时的版面分段渲染：文本段与内联卡片交替（卡片位置取自快照的 anchor） */
const withSegments = (msg) => {
  msg.segments = renderMessageSegments(msg, { final: true })
  return msg
}

/** M9：从快照通道解析授权卡决策记录为只读历史卡片（与助手页一致）。
 *  anchor 是卡片在定稿正文里的位置（决策回执时回传）：有它的排回原处，旧记录没有，排在回答末尾 */
const parseStoredCardDecisions = (snapshotsJson) => {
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

/** 落库的知识库引用来源（[{sourceNo, docTitle, snippet}]）→ 消息上的 ragSources（与助手页一致）。
 *  知识库检索是工具调用，来源在对话过程中才产生，随助手消息一起落库；旧消息没有这一列，按没有引用处理 */
const parseStoredRagSources = (ragSourcesJson) => {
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

/** 判定工具快照是否带可视化 type，是则打 _inlineGen 标志提升为一级内联卡片 */
const markInlineGen = (card) => {
  try {
    const snap = JSON.parse((card.data || '').replace(/…$/, ''))
    if (snap && GEN_UI_TYPES.has(snap.type)) {
      card._inlineGen = true
      card._genType = snap.type
    }
  } catch { /* 截断/异常快照回落原折叠行为 */ }
}

/** 工具结果到了：记下卡片序号（流结束时对上后端的版面）；是可视化卡片就打标。去留待定的先不打标（与助手页一致） */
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

/** done 后滚动定位：本轮有内联卡片时滚到本轮第一张卡片。
 *  通过 data-gen-turn 标记精确定位——面板消息列表同样可能含历史卡片，
 *  全局 querySelector 会命中更早的卡片导致滚错位置 */
const scrollToFirstGenCard = async (msg) => {
  await nextTick()
  if (!msg) return
  const marker = `gen-turn-${msg.id}`
  msg.toolEvents?.forEach((e) => { if (e._inlineGen) e._turnMarker = marker })
  await nextTick()
  const el = msgListRef.value
  if (!el) return
  const first = el.querySelector(`[data-gen-turn="${marker}"]`)
  if (first) el.scrollTo({ top: first.offsetTop - el.offsetTop - 8, behavior: 'smooth' })
}

const onScroll = () => {
  const el = msgListRef.value
  if (!el) return
  const atBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 40
  if (atBottom) showJump()
}
// 悬浮球面板精简版：不做智能跟随，总是滚底
const showJump = () => {}

/** 挂载后首次展开时调用：加载最近会话 */
/* ==================== 语音输入（ASR）====================
 * 与 /ai/chat 页同款：WebAudio 录 16kHz 单声道 WAV → 后端中转云端转写。
 * 文本回填输入框可编辑后再发送；状态检查挂在懒初始化 init() 里，
 * 悬浮球未展开时不产生多余请求。
 */
const ASR_MAX_MS = 120000
const asrAvailable = ref(false)
const asrRecording = ref(false)
const asrTranscribing = ref(false)
const asrRecordingSec = ref(0)
let micRecorder = null
let asrTickTimer = null

const checkAsrStatus = async () => {
  try {
    const data = await asrApi.status()
    asrAvailable.value = !!data.available
  } catch {
    asrAvailable.value = false
  }
}

const stopAsrTick = () => {
  clearInterval(asrTickTimer)
  asrTickTimer = null
}

/** 录音收尾：上传转写并把文本回填输入框（已有草稿时追加，不覆盖） */
const finishAsr = async (result) => {
  stopAsrTick()
  asrRecording.value = false
  micRecorder = null
  if (!result) return
  const { blob, durationMs } = result
  if (durationMs < 600) {
    ElMessage.warning('录音时间太短，请点击后正常说话')
    return
  }
  asrTranscribing.value = true
  try {
    // 不传 language：DeepSeek 自动识别语种，多余表单字段有被上游 400 拒绝的风险
    const data = await asrApi.transcribe(new File([blob], 'speech.wav', { type: 'audio/wav' }))
    const text = (data.text || '').trim()
    if (!text) {
      ElMessage.info('未识别到语音内容，请再试一次')
      return
    }
    input.value = input.value ? `${input.value} ${text}` : text
  } catch {
    // 错误已由拦截器提示（渠道未配置/超时/超限等）
  } finally {
    asrTranscribing.value = false
  }
}

const toggleVoiceInput = async () => {
  if (asrTranscribing.value) return
  if (asrRecording.value) {
    const result = await micRecorder?.stop()
    await finishAsr(result)
    return
  }
  micRecorder = new MicRecorder({
    maxDurationMs: ASR_MAX_MS,
    onMaxDuration: (result) => {
      ElMessage.info('已达 120 秒录音上限，自动开始转写')
      finishAsr(result)
    },
  })
  try {
    await micRecorder.start()
    asrRecording.value = true
    asrRecordingSec.value = 0
    asrTickTimer = setInterval(() => { asrRecordingSec.value++ }, 1000)
  } catch (e) {
    micRecorder = null
    ElMessage.error(e?.message || '麦克风启动失败')
  }
}

onBeforeUnmount(() => {
  stopAsrTick()
  micRecorder?.cancel()
})

const init = async () => {
  if (inited) return
  inited = true
  await checkAsrStatus()
  try {
    const data = await aiApi.conversationList()
    const list = data.list || []
    if (list.length) {
      currentConvId = list[0].id
      const md2 = await aiApi.messageList(currentConvId)
      messages.value = (md2.list || []).map((m) => withSegments({
        ...m,
        // 工具快照落库后历史消息可重建内联生成式卡片（时点数据，卡片带时间角标）
        toolEvents: parseStoredSnapshots(m.toolSnapshots),
        // M9：历史授权卡（决策态）重建为只读卡片
        historyCards: parseStoredCardDecisions(m.toolSnapshots),
        // 参考资料随助手消息落库：历史消息据此重建可点击的引用角标
        ragSources: parseStoredRagSources(m.ragSources),
        reasoningSegments: [],
        reasoningOpen: false,
        reasoningStreaming: false,
        reasoningSeconds: null,
        pending: false,
        // M4：thought 旁白不落库，历史消息无时间线
        timeline: [],
      })).reverse()
    }
    await scrollToBottom()
  } catch { /* 静默 */ }
}

const stopGenerate = () => {
  // 先通知服务端取消本轮：只断开连接的话，模型流、工具调用与授权卡签发都会继续跑完
  if (currentConvId) {
    aiApi.cancelChat(currentConvId).catch(() => { /* 取消请求失败不影响本地收口：服务端那一轮会照常结束并落库 */ })
    expirePendingCards()
  }
  // 用户刚停下，不该自动再起一轮：流结束前点完授权攒下的续跑一并作废
  pendingConfirmContinue = null
  const stream = activeStream
  activeStream = null
  stream?.abortController?.abort()
  generating.value = false
  emitState(false, false)
}

/** 停止生成后，本轮已弹出的授权卡随服务端令牌一起作废：原地置为失效，不再要求逐张处理。
 *  这里不触发续跑——用户刚停下，不该自动再起一轮 */
const expirePendingCards = () => {
  const last = messages.value[messages.value.length - 1]
  if (!last || last.role !== 'assistant') return
  for (const card of last.confirmCards || []) {
    if (card.state !== 'pending') continue
    stopConfirmCountdown(card)
    card.state = 'expired'
    card.error = '本轮已停止，授权已作废'
    reportCardDecision(card, 'expired')
  }
}

const emitState = (gen, justFinished) => {
  emit('state-change', { generating: gen, justFinished })
}

/** 最近一次发送的用户原话（queryBooks 结果联动图书页时展示用） */
const lastUserText = ref('')
// 检索联动候补：本轮工具返回的图书快照先暂存，流结束（done）且本轮无写操作时才广播——
// 借书等写流程中模型也会先调 queryBooks 拿书名，那是流程中间步骤，不应联动图书页筛选
let pendingAiSearch = null
// 本轮是否出现写操作授权（confirm 事件，仅写操作会触发门禁）——出现则本轮不广播检索联动
let turnHasWrite = false
// 写意图关键词：用户原话带借/还/续借等写意图时同样不广播——模型在借书前常先查库存、
// 确认版本（不调写工具、无 confirm 事件），如「请先选定一版，我再提交借阅申请」
const WRITE_INTENT_RE = /(借阅|帮我借|想借|要借|借下|借一下|借一本|借这本|借了|续借|归还|还书|罚款)/
let turnWriteIntent = false

/**
 * M11（对齐 ZCode 输入区阻塞语义）：存在待确认授权卡时禁止发起新对话。
 */
const hasPendingConfirm = computed(() =>
  messages.value.some((m) =>
    (m.confirmCards || []).some((c) => c.state === 'pending') ||
    m.batchConfirmCard?.state === 'pending'
  )
)

const send = async () => {
  if (generating.value) return
  if (hasPendingConfirm.value) {
    ElMessage.warning('请先处理上方待确认的授权请求（确认或取消）后再继续对话')
    return
  }
  if (!input.value.trim()) return
  const content = input.value.trim()
  input.value = ''
  await sendInternal(content, { continuation: false })
}

const router = useRouter()

/** GenUI 图书卡点击 → 进入图书详情页（悬浮球跳转主窗口路由）。
 * 登记来源「悬浮球」+ 当前会话 id：详情页返回后悬浮球自动展开并恢复该会话 */
const openBookDetail = (b) => {
  if (b?.id == null) return
  entryStore.enter({
    fromName: ENTRY_SOURCES.AI_PANEL,
    fromPath: route.fullPath,
    aiPanelConvId: currentConvId,
  })
  router.push(`/book/detail/${b.id}`)
}

/** AI 书单卡 → 书单详情：登记悬浮球来源（含跳转前所在页面与会话 id），返回时回原页面并展开面板 */
const openBookList = (id) => {
  if (id == null) return
  entryStore.enter({
    fromName: ENTRY_SOURCES.AI_PANEL,
    fromPath: route.fullPath,
    aiPanelConvId: currentConvId,
  })
  router.push(`/booklist/${id}`)
}

// 面板流式串行：若卡片在模型收尾正文结束前被保存，先把回执暂存，流结束后自动续跑
let pendingBookListReceipt = null
// 同理，授权卡在流结束前就被全部点完时，续跑先暂存，流结束后自动发起
let pendingConfirmContinue = null
/** AI 书单卡片保存成功回执：以系统续跑身份把真实保存结果带回对话上下文（与助手页同款） */
const onBookListSaved = async (payload) => {
  const receipt = payload?.receipt
  if (!receipt) return
  if (generating.value) {
    pendingBookListReceipt = receipt
    return
  }
  await sendInternal(receipt, { continuation: true })
}

/** GenUI 图书卡「借阅」→ 发送借阅消息给 AI，走 applyBorrow 授权卡确认流程
 * 祈使句 + 携带 ISBN：明确「办理指令」语义避免模型停在复述书目（与对话页同款） */
const borrowFromCard = (b) => {
  if (!b?.title) return
  sendFollowUp(b.isbn
    ? `请为我办理借阅《${b.title}》（ISBN: ${b.isbn}），直接发起借阅申请`
    : `请为我办理借阅《${b.title}》，直接发起借阅申请`)
}

/** 建议追问 chips 点击：把追问文本直接作为新消息发送（面板流式串行，generating 时忽略） */
const sendFollowUp = async (text) => {
  const content = (text || '').trim()
  if (!content || generating.value) return
  if (hasPendingConfirm.value) {
    ElMessage.warning('请先处理上方待确认的授权请求（确认或取消）后再继续对话')
    return
  }
  await sendInternal(content, { continuation: false })
}

/**
 * M8 确认续跑：授权确认成功后自动发起的下一轮对话（面板内与助手页行为一致）。
 * 拿得到轮次标识（resumeTurnId）就走服务端续跑：记忆由服务端恢复（含工具调用过程），
 * 引导语也由服务端按回执生成。拿不到的——书单保存回执、升级前就有的旧消息——仍发固定文案，
 * 模型从回执里读到结果后继续任务链。
 * M11 聚合续跑：本轮全部授权卡处理完毕才调用。
 */
const continueAfterConfirm = async (toolSummary, { rejected = false, resumeTurnId } = {}) => {
  if (!currentConvId) return
  // 授权卡在流结束前就被全部点完：服务端要等本轮收尾才保存轮次状态，轮次标识也随 done 才下发，
  // 现在发只会 404。面板一次只有一路流：先暂存，流结束后再续跑
  if (generating.value) {
    pendingConfirmContinue = { toolSummary, rejected, resumeTurnId }
    return
  }
  if (resumeTurnId) {
    await sendInternal(null, { resumeTurnId })
    return
  }
  // rejected：本轮授权被用户取消。必须把「已拒绝」明确回执给模型——
  // 否则模型读到「尚无成功回执的剩余项」会反复重发授权卡
  const guide = rejected
    ? `本轮的授权请求（${toolSummary}）已被用户取消，所有操作均未执行。本轮不要再重复发起这些授权卡或写操作工具调用；请简短回应已按用户要求取消。如用户在后续消息中再次明确要求办理，再按新的请求重新调用写工具发起授权。`
    : `授权处理已完成（${toolSummary}）。请逐项核对历史回执：已成功的项不要重复办理；本轮已被用户取消的项不要重发授权（如用户后续再次明确要求办理，可按新请求重新发起）；仅当剩余项是因授权过期未执行时，才可为它们重新发起授权；若全部完成，请逐项列出单号汇总。`
  await sendInternal(guide, { continuation: true })
}

/**
 * M11 聚合续跑：检查所属消息的授权卡是否已全部处理（非 pending），
 * 全部处理完才发起一次续跑，汇总语带各卡结果（成功/跳过）。
 * forceFallback=true（取消回执落库失败）时不走服务端续跑，改用固定拒绝引导语。
 */
const maybeContinueAfterAllResolved = (msg, toolSummary, { forceFallback = false } = {}) => {
  const cards = (msg?.confirmCards || []).filter((c) => c.tool)
  if (!cards.length || cards.some((c) => c.state === 'pending')) return
  const ok = cards.filter((c) => c.state === 'confirmed').length
  const skipped = cards.length - ok
  // 凭这条回复的轮次标识走服务端续跑
  const resumeTurnId = forceFallback ? null : msg?.turnId
  // 全部被取消：走拒绝回执，防止模型误以为操作未完成而重发授权卡
  if (ok === 0) {
    continueAfterConfirm(toolSummary, { rejected: true, resumeTurnId })
    return
  }
  continueAfterConfirm(`${toolSummary}；本轮授权共 ${cards.length} 项：成功 ${ok} 项，跳过 ${skipped} 项`, { resumeTurnId })
}

/** done 后单独拉取建议追问：只挂到最新一条助手消息，失败静默（追问是增强能力） */
const loadFollowUps = async (convId, msg) => {
  if (!convId || !msg) return
  try {
    const list = await aiApi.followUps(convId)
    if (!Array.isArray(list) || !list.length) return
    if (messages.value[messages.value.length - 1] === msg && !msg.error) msg.followUps = list
  } catch { /* 追问失败不影响主对话 */ }
}

const sendInternal = async (content, { continuation, resumeTurnId } = {}) => {
  if (generating.value) return
  // 续跑轮没有用户原话：检索联动的用户文本沿用上一轮
  lastUserText.value = continuation || resumeTurnId ? lastUserText.value : content
  // 建议追问「仅最新回答」：发新消息即清除全部旧 chips
  for (const m of messages.value) {
    if (m.followUps) m.followUps = null
  }
  // 新一轮：重置检索联动候补与写操作标记
  pendingAiSearch = null
  turnHasWrite = false
  turnWriteIntent = WRITE_INTENT_RE.test(content || '')

  if (!currentConvId) {
    try {
      const conv = await aiApi.createConversation()
      currentConvId = conv.id
      notifySessionActivity()
    } catch {
      ElMessage.error('创建会话失败')
      return
    }
  }
  const convId = currentConvId

  // 推送用户消息（续跑轮不显示用户气泡，避免伪造用户发言：固定文案的续跑与服务端恢复记忆的续跑都算）
  if (!continuation && !resumeTurnId) {
    messages.value.push({
      id: Date.now(),
      role: 'user',
      content,
      createTime: new Date().toISOString(),
    })
  }
  generating.value = true
  emitState(true, false)
  scrollToBottom()

  // 每条流的上下文都用局部变量：旧流收尾不会覆盖新续跑流的渲染器/消息/生成态
  const abortController = new AbortController()
  const streamRenderer = createStreamRenderer()
  let doneReceived = false
  // reactive 包装：流式增量直接写入本引用，模板实时更新（打字机效果）
  const assistantMsg = reactive({
    id: Date.now() + 1,
    role: 'assistant',
    content: '',
    // 正文与内联卡片的分段视图（见 utils/messageSegments.js），生成中随增量重算
    segments: [],
    toolEvents: [],
    reasoningSegments: [],
    reasoningOpen: true,
    reasoningStreaming: false,
    reasoningSeconds: null,
    _reasonStartAt: 0,
    _reasonTimer: null,
    _reasonSegOpen: false,
    pending: true,
    // 知识库来源（SSE rag 事件），ragOpenIndex 为当前展开的片段序号，-1 表示全部收起
    ragSources: [],
    ragOpenIndex: -1,
    // 写操作授权卡（SSE confirm 事件；M10 数组——同轮多个写操作各一张卡）
    confirmCards: [],
    // M7 批量授权卡（SSE batch_confirm 事件，batch 档位）
    batchConfirmCard: null,
    // M4：Agent 决策时间线
    timeline: [],
    createTime: new Date().toISOString(),
  })
  messages.value.push(assistantMsg)
  const streamCtx = { abortController, streamRenderer, assistantMsg }
  activeStream = streamCtx
  scrollToBottom()
  notifySessionActivity()

  const stopReasonTimer = (msg) => {
    if (!msg?._reasonTimer) return
    clearInterval(msg._reasonTimer)
    msg._reasonTimer = null
    if (msg._reasonStartAt) {
      msg.reasoningSeconds = ((Date.now() - msg._reasonStartAt) / 1000).toFixed(1)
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
        ? { conversationId: currentConvId, turnId: resumeTurnId }
        : { conversationId: currentConvId, content, continuation }),
      signal: abortController.signal,
    })
    const ct = resp.headers.get('content-type') || ''
    if (!ct.includes('text/event-stream')) {
      let msg = 'AI 请求失败'
      let code = null
      try {
        const errBody = await resp.json()
        msg = errBody.message || msg
        code = errBody.code
      } catch { /* 忽略 */ }
      // 与 /ai/chat 页同约定：未授权返回 body.code=401，SSE fetch 不走 axios 拦截器，这里复刻登出跳转
      if (code === 401) {
        handleUnauthorized(msg)
      }
      const err = new Error(msg)
      err.code = code
      throw err
    }
    // A1：本条流的自适应节流渲染器；A6：done 事件判定复位（均已随流局部化）
    const reader = resp.body.getReader()
    const decoder = new TextDecoder('utf-8')
    let buffer = ''
    // 本轮收尾是否已执行：服务端报错后会补发 done，两个事件共用下面的收尾分支
    let turnEnded = false
    const handleEvent = (block) => {
      const lines = block.split('\n')
      let event = 'message'
      const dataParts = []
      for (const line of lines) {
        if (line.startsWith('event:')) event = line.slice(6).trim()
        else if (line.startsWith('data:')) {
          let d = line.slice(5)
          if (d.startsWith(' ')) d = d.slice(1)
          dataParts.push(d)
        }
      }
      const data = dataParts.join('\n')
      const msg = assistantMsg
      if (event === 'thought') {
        // M4：Agent 决策旁白，作为时间线节点插入
        msg.pending = false
        if (data) {
          msg.timeline.push({ kind: 'thought', text: data })
          scrollToBottom()
        }
      } else if (event === 'thinking') {
        msg.pending = false
        if (data) {
          if (!msg._reasonSegOpen) {
            msg.reasoningSegments.push('')
            msg._reasonSegOpen = true
          }
          if (!msg.reasoningStreaming) {
            msg.reasoningStreaming = true
            msg._reasonStartAt = Date.now()
            msg._reasonTimer = setInterval(() => {
              msg.reasoningSeconds = ((Date.now() - msg._reasonStartAt) / 1000).toFixed(1)
            }, 100)
          }
          const segs = msg.reasoningSegments
          segs[segs.length - 1] += data
          scrollToBottom()
        }
      } else if (event === 'delta') {
        msg.pending = false
        stopReasonTimer(msg)
        msg._reasonSegOpen = false
        msg.reasoningStreaming = false
        // 正文开始不折叠思维链：模型边想边说/多轮工具场景保持展开，done 后统一收起（与助手页一致）
        msg.content += data
        // A1：delta 高频到达，渲染走自适应节流，done/final 时 flush 补尾。
        // 流式渲染前先补齐未闭合语法（裸 ** / 裸 ` / 未闭合围栏），终态用原始全文重渲染
        streamRenderer?.schedule(() => {
          msg.segments = renderMessageSegments(msg)
          scrollToBottom()
        })
      } else if (event === 'reset') {
        stopReasonTimer(msg)
        msg._reasonSegOpen = false
        msg.reasoningStreaming = false
        // 工具调用轮保持当前开合状态：新一轮 thinking 会续写展开，避免面板反复开合跳变
        msg.content = ''
        msg.segments = []
      } else if (event === 'final') {
        // 权威全文：立即渲染替换（不走节流，避免与 flush 时序竞争）
        msg.content = data
        msg.segments = renderMessageSegments(msg, { final: true })
        scrollToBottom()
      } else if (event === 'layout') {
        // 版面定稿：后端下发去掉引用标记后的正文里各卡片的最终偏移与展示顺序。
        // 模型整轮没写标记时，卡片在这一刻才按调用时机排进版面；没进版面的卡片不再显示。
        // 只更新偏移，渲染交给紧随其后的 final
        try {
          applyLayout(msg, JSON.parse(data))
        } catch { /* 解析失败：卡片留在流式时的位置 */ }
      } else if (event === 'card') {
        // 去留待定的卡片定了：inline=true 照常出卡片，false 只留时间线里的工具节点
        //（如查书前先查的分类）
        try {
          const info = JSON.parse(data)
          const card = info.inline && msg.toolEvents.find((e) => e.seq === info.seq)
          if (card && card.data) {
            card._deferred = false
            markInlineGen(card)
            msg.segments = renderMessageSegments(msg)
          }
        } catch { /* 解析失败：卡片保持待定 */ }
      } else if (event === 'tool') {
        msg.pending = false
        try {
          const info = JSON.parse(data)
          const events = msg.toolEvents
          if (info.phase === 'start') {
            const card = { name: info.name || '', phase: 'start' }
            events.push(card)
            // M4：工具调用记入时间线
            msg.timeline.push({ kind: 'tool', name: card.name, detail: '', card })
          } else {
            let target = null
            for (let i = events.length - 1; i >= 0; i--) {
              if (events[i].name === (info.name || '') && events[i].phase === 'start') { target = events[i]; break }
            }
            if (target) {
              target.phase = info.phase
              if (info.phase === 'end' && info.data) {
                target.data = info.data
                showCard(target, info)
              }
            } else {
              const fbCard = { name: info.name || '', phase: info.phase }
              if (info.phase === 'end' && info.data) {
                fbCard.data = info.data
                showCard(fbCard, info)
              }
              events.push(fbCard)
            }
          }
          // AI 检索联动：工具返回的图书快照先暂存候补，done 时统一判定。
          // 不限定工具名：只要快照含图书条目（items 数组且元素带 title）即成为候补；
          // 本轮若带写操作（如借书前的 queryBooks），候补不广播
          if (info.phase === 'end' && info.data) {
            syncDraftFromToolPayload(info.name, info.data)
            try {
              const snap = JSON.parse(info.data)
              const items = snap.items
              if (Array.isArray(items) && items.length && items[0]?.title) {
                pendingAiSearch = { query: lastUserText.value || '', items, total: snap.total }
              }
            } catch (e) { console.warn('[AI联动] 快照解析失败', info.name, e) }
          }
        } catch { /* 忽略 */ }
        // 卡片不在这里上屏：它要等模型在正文里写下引用标记，或流结束后的版面（见 utils/messageSegments.js）
        scrollToBottom()
      } else if (event === 'rag') {
        // 知识库来源：在调用 LLM 之前推送（早于 delta），按「编号或标题+摘要」去重后累计。
        // sourceNo（A4）与正文 [资料 N] 角标对应；不关 pending：占位文案切换为
        // 「正在结合参考资料思考…」，覆盖到模型首个输出之间的空窗
        try {
          const list = JSON.parse(data)
          if (Array.isArray(list)) {
            for (const item of list) {
              const docTitle = item?.docTitle || '未命名文档'
              const snippet = item?.snippet || ''
              const sourceNo = Number(item?.sourceNo) || null
              const dup = msg.ragSources.some((s) =>
                sourceNo ? s.sourceNo === sourceNo : s.docTitle === docTitle && s.snippet === snippet
              )
              if (!dup) msg.ragSources.push({ sourceNo, docTitle, snippet })
            }
          }
        } catch { /* 解析失败不影响对话 */ }
      } else if (event === 'confirm') {
        // 写操作授权请求：模型发起写操作被门禁拦截，改为向用户请求授权。
        // 本轮出现写操作：检索候补不再广播（借书前的 queryBooks 只是流程中间步骤）
        turnHasWrite = true
        msg.pending = false
        try {
          const info = JSON.parse(data)
          // M10：同轮可能有多个写操作，卡进数组互不覆盖
          if (!msg.confirmCards) msg.confirmCards = []
          msg.confirmCards.push({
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
            conversationId: currentConvId,
            // 「本轮其余同类授权一并确认」的勾选状态（只限本轮已弹出的卡）
            applyToTurn: false,
            // pending: 等待确认 / confirmed: 已确认 / cancelled: 用户取消 / expired: 已过期 / failed: 办理失败
            state: 'pending',
            result: null,
            error: '',
          })
          // M4：授权请求记入时间线
          msg.timeline.push({ kind: 'confirm', tool: info.tool || '' })
          msg.content = msg.content || '请确认授权请求后继续。'
          // 倒计时先启动再重建分段：分段重建会换掉卡片对象引用，回调按 token 找回
          startConfirmCountdown(msg.confirmCards[msg.confirmCards.length - 1])
          msg.segments = renderMessageSegments(msg, { final: true })
          scrollToBottom()
        } catch { /* 解析失败不影响对话 */ }
      } else if (event === 'batch_confirm') {
        // M7 批量授权卡（batch 档位）：本轮多个写操作合并一张卡，一次确认整批。
        // 后端在 done 前推送；处理逻辑与 /ai/chat 页一致
        turnHasWrite = true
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
            conversationId: currentConvId,
            // 签发这张卡的轮次：整批处理完后凭它发起服务端续跑
            turnId: info.turnId || null,
            batchFlag: true,
            // pending: 等待确认 / submitting / confirmed / cancelled / expired / failed
            state: 'pending',
            result: null,
            error: '',
          }
          msg.timeline.push({ kind: 'confirm', tool: 'batch:' + (info.count || 0) })
          msg.content = msg.content || `本轮共 ${info.count || 0} 项写操作待授权，请在下方批量卡上一并确认。`
          startConfirmCountdown(msg.batchConfirmCard)
          msg.segments = renderMessageSegments(msg, { final: true })
          scrollToBottom()
        } catch { /* 解析失败不影响对话 */ }
      } else if (event === 'tool_result') {
        // M10：确认执行的写操作结果，授权卡原地更新（结果内联），不再出现回执气泡
        try {
          const info = JSON.parse(data)
          applyToolResult(info)
        } catch { /* 解析失败忽略 */ }
      } else if (event === 'degrade') {
        // 工具循环超限降级：非报错样式，提示已完成部分 + 建议继续追问
        msg.pending = false
        stopReasonTimer(msg)
        msg._reasonSegOpen = false
        msg.reasoningStreaming = false
        msg.reasoningOpen = false
        let tip = '任务较复杂，已为你简化处理。'
        try {
          const info = JSON.parse(data)
          if (info?.message) tip = info.message
        } catch { /* 解析失败用默认文案 */ }
        msg.content = msg.content ? `${msg.content}\n\n${tip}` : tip
        msg.segments = renderMessageSegments(msg, { final: true })
        scrollToBottom()
      } else if (event === 'done' || event === 'error') {
        // 正常 done 与 error 都是本轮结束：都要置完成标志，否则关流后会误追加「回复传输中断」
        doneReceived = true
        // 收尾只做一次：报错后服务端会补发 done，再进这里会把错误文案之上的状态重复广播一遍
        if (turnEnded) return
        turnEnded = true
        // 只有当前活动流才允许复位生成态，旧流收尾不能干扰已经启动的新续跑流
        if (activeStream === streamCtx) {
          generating.value = false
          emitState(false, true)
        }
        msg.pending = false
        stopReasonTimer(msg)
        msg._reasonSegOpen = false
        msg.reasoningStreaming = false
        // 本轮流结束：思维链自动收起（正文已完整展示），用户需要时点头部自行展开
        msg.reasoningOpen = false
        // A1：流结束，把节流中未渲染的尾部内容立即上屏
        streamRenderer?.flush()
        // 流结束：检索联动广播（双重条件收窄，防止跨页污染馆藏图书页筛选）：
        // ① 页面条件——当前必须在馆藏图书页（/book），其他页面聊查书结果只留在对话内；
        // ② 内容条件——本轮既无写操作（confirm 事件）也无写意图（用户原话），借书前的
        //    queryBooks 只是流程中间步骤，不广播
        if (pendingAiSearch) {
          if (route.path.startsWith('/book') && !turnHasWrite && !turnWriteIntent) {
            aiSearchStore.setResult(pendingAiSearch.query, pendingAiSearch.items, pendingAiSearch.total)
          }
          pendingAiSearch = null
        }
        turnHasWrite = false
        turnWriteIntent = false
        if (event === 'error') {
          // 已有正文时保留原内容，错误说明追加其后（避免中途出错抹掉已流出的回答）
          const errTip = `⚠️ ${data || 'AI 请求出错'}`
          msg.content = msg.content ? `${msg.content}\n\n${errTip}` : errTip
          msg.segments = renderMessageSegments(msg, { final: true })
        }
        if (event === 'done') {
          try {
            const doneInfo = JSON.parse(data)
            // 轮次标识与挂起标记：本轮被授权卡挂起时，授权全部处理完凭它发起服务端续跑
            if (doneInfo?.turnId) {
              msg.turnId = doneInfo.turnId
              msg.suspended = doneInfo.suspended === true
            }
          } catch { /* 兼容旧格式 [DONE]：没有轮次标识，续跑退回固定文案 */ }
          // 建议追问改为单独接口按需拉取，不再让主 SSE 连接挂到追问生成结束
          loadFollowUps(convId, msg)
        }
        // 流结束滚动定位：本轮有内联生成式卡片时滚到本轮第一张卡片，否则维持滚底
        if (event === 'done' && (msg.toolEvents || []).some((e) => e._inlineGen)) {
          scrollToFirstGenCard(msg)
        }
      } else if (event === 'followups') {
        // 建议追问（方案 A）：后端 done 后后台生成，经同一 SSE 推送（JSON 字符串数组）。
        // 挂到本轮助手消息上渲染 chips；仅最新回答显示——若用户已发出新消息则丢弃
        if (msg && messages.value[messages.value.length - 1] === msg) {
          try {
            const list = JSON.parse(data)
            if (Array.isArray(list) && list.length) msg.followUps = list
          } catch { /* 解析失败忽略 */ }
        }
      }
    }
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
    // A6：流提前结束（read done 但没收到 done 事件）= 服务端中断/容器超时
    if (!doneReceived && assistantMsg) {
      streamRenderer?.flush()
      const tip = '⚠️ 回复传输中断，以上内容可能不完整'
      assistantMsg.content = assistantMsg.content ? `${assistantMsg.content}\n\n${tip}` : tip
      assistantMsg.segments = renderMessageSegments(assistantMsg, { final: true })
    }
  } catch (e) {
    if (activeStream === streamCtx) {
      generating.value = false
      emitState(false, true)
    }
    // A1：中断/异常时立即渲染已累积内容
    streamRenderer?.flush()
    if (e.name !== 'AbortError') {
      // A5：错误分类 + 文案分离；网络类不弹全局 toast（气泡已可见）
      const { kind, message } = classifyAiError(e)
      const friendly = describeWithAction({ kind, message })
      if (kind !== AiErrorKind.NETWORK) {
        ElMessage.error(friendly)
      }
      if (assistantMsg) {
        // 已有正文时保留原内容，错误说明追加其后
        const errTip = `⚠️ ${friendly}`
        assistantMsg.content = assistantMsg.content ? `${assistantMsg.content}\n\n${errTip}` : errTip
        assistantMsg.segments = renderMessageSegments(assistantMsg, { final: true })
      }
    }
  } finally {
    streamRenderer.dispose()
    const isCurrent = activeStream === streamCtx
    if (isCurrent) {
      activeStream = null
      // 兜底复位：服务端超时/断网导致流关闭但 done/error 未到达时，
      // generating 不复位会永久锁死输入框（send 守卫再也过不去）
      if (generating.value) {
        generating.value = false
        emitState(false, true)
      }
    }
    // 仅当前流收尾才处理暂存的续跑/书单回执，避免旧流 finally 干扰新流
    if (isCurrent && !generating.value) {
      if (pendingConfirmContinue) {
        const next = pendingConfirmContinue
        pendingConfirmContinue = null
        // 流结束前就处理完的授权不会留下待确认项，本轮也就没被挂起：没有可恢复的轮次时退回固定文案
        const resumeTurnId = next.resumeTurnId || (assistantMsg?.suspended === true ? assistantMsg.turnId : null)
        // 续跑流结束时它的 finally 会接着处理暂存的书单回执
        continueAfterConfirm(next.toolSummary, { rejected: next.rejected, resumeTurnId })
      } else if (pendingBookListReceipt) {
        const receipt = pendingBookListReceipt
        pendingBookListReceipt = null
        sendInternal(receipt, { continuation: true })
      }
    }
    if (assistantMsg) {
      assistantMsg.pending = false
      stopReasonTimer(assistantMsg)
      assistantMsg._reasonSegOpen = false
      assistantMsg.reasoningStreaming = false
      // 中断/停止兜底：思维链同样自动收起
      assistantMsg.reasoningOpen = false
      assistantMsg.toolEvents?.forEach((t) => {
        if (t.phase === 'start') t.phase = 'end'
      })
    }
  }
}

const destroy = () => {
  const stream = activeStream
  activeStream = null
  stream?.abortController?.abort()
  stream?.streamRenderer?.dispose()
}

onBeforeUnmount(() => {
  destroy()
  messages.value.forEach((m) => {
    for (const c of m.confirmCards || []) stopConfirmCountdown(c)
    stopConfirmCountdown(m.batchConfirmCard)
  })
})

/** 预填输入框（不自动发送），供页面唤起 AI 时带入话术 */
const prefill = (text) => {
  input.value = text || ''
  nextTick(() => inputRef.value?.focus())
}

/**
 * 恢复指定会话（详情页返回后的悬浮球闭环）。
 * 面板组件在 v-show 下从未销毁，messages/currentConvId 天然保留——
 * 目标会话即当前会话时为空操作（最常见路径，零开销）；
 * 仅在面板从未 init（首开即恢复）或目标会话不同（面板被销毁重建过）时才拉取消息。
 */
const prefillConversation = async (convId) => {
  if (!convId) return
  if (inited && currentConvId === convId) return
  if (!inited) await init()
  if (!inited || currentConvId === convId) return
  try {
    const md = await aiApi.messageList(convId)
    currentConvId = convId
    messages.value = (md.list || []).map((m) => withSegments({
      ...m,
      toolEvents: parseStoredSnapshots(m.toolSnapshots),
      historyCards: parseStoredCardDecisions(m.toolSnapshots),
      // 参考资料随助手消息落库：历史消息据此重建可点击的引用角标
      ragSources: parseStoredRagSources(m.ragSources),
      reasoningSegments: [],
      reasoningOpen: false,
      reasoningStreaming: false,
      reasoningSeconds: null,
      pending: false,
      timeline: [],
    })).reverse()
    await scrollToBottom()
  } catch { /* 静默 */ }
}
/**
 * 每次面板展开时的就绪检查（悬浮球 expand 调用）：
 * init 只在组件生命周期跑一次，而面板 v-show 隐藏不销毁——若 ASR 可用态
 * 也只查一次，管理员后配渠道/首开未完成就 collapse 时麦克风会永久缺失。
 * init 已跑过则只刷新 ASR 状态（一次 GET，可忽略）；未跑过走完整 init。
 */
const ensureReady = async () => {
  if (inited) {
    await checkAsrStatus()
    return
  }
  await init()
}
defineExpose({ init, destroy, send, prefill, prefillConversation, ensureReady })
</script>

<style scoped>
.panel-root {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.panel-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 14px 16px;
}
.panel-welcome {
  text-align: center;
  padding: 36px 0 20px;
}
.welcome-mark {
  width: 44px;
  height: 44px;
  margin: 0 auto 10px;
  border-radius: 12px;
  background: var(--color-primary, #2f6f4f);
  color: var(--color-text-inverse, #fff);
  font-family: var(--font-serif, serif);
  font-size: 22px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
}
.welcome-title {
  font-size: 14px;
  color: var(--color-text-secondary, #666);
  margin: 0 0 14px;
}
.quick-prompts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: center;
}
.quick-prompt {
  border: 1px solid var(--color-border, #ddd);
  background: var(--color-bg, #fafafa);
  color: var(--color-text-secondary, #555);
  border-radius: 999px;
  font-size: 12px;
  padding: 5px 12px;
  cursor: pointer;
  transition: all 0.15s ease;
}
.quick-prompt:hover {
  color: var(--color-primary, #2f6f4f);
  border-color: var(--color-primary, #2f6f4f);
  background: var(--color-primary-light, #eaf5ef);
}

.msg-row { margin-bottom: 12px; }
.msg-row.user { display: flex; justify-content: flex-end; }
.user-bubble {
  max-width: 82%;
  background: var(--color-primary-light, #eaf5ef);
  color: var(--color-text, #333);
  padding: 8px 12px;
  border-radius: 12px 4px 12px 12px;
  font-size: 14px;
  line-height: 1.5;
  word-break: break-word;
}
.msg-body { min-width: 0; }
/* Markdown 排版已抽至 styles/ai-markdown.css（utils/markdown.js 导入生效，与 /ai/chat 页共用） */

/* 深度思考面板（精简版） */
.reason-panel { margin-bottom: 8px; }
.reason-head {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: none;
  background: var(--color-bg-subtle, #f4f4f5);
  border-radius: 999px;
  padding: 3px 10px;
  font-size: 12px;
  color: var(--color-text-tertiary, #888);
  cursor: pointer;
}
.reason-title { color: var(--color-primary, #2f6f4f); }
.reason-time { font-family: var(--font-mono, monospace); }
.reason-dot {
  width: 7px; height: 7px;
  border-radius: 50%;
  background: var(--color-primary, #2f6f4f);
  animation: reason-pulse 1.2s ease-in-out infinite;
}
@keyframes reason-pulse {
  0%, 100% { opacity: 0.4; }
  50% { opacity: 1; }
}
.reason-body {
  margin-top: 6px;
  padding: 8px 10px;
  border-left: 2px solid var(--color-divider, #e5e5e5);
  font-size: 12px;
  color: var(--color-text-tertiary, #888);
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 140px;
  overflow-y: auto;
}
.reason-seg { margin-bottom: 4px; }

/* M4：Agent 决策时间线（浮动面板精简版：无序号轴） */
.timeline {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 8px;
}
.timeline-node { display: flex; flex-direction: column; align-items: flex-start; }
.timeline-thought {
  padding-left: 8px;
  border-left: 2px solid var(--color-divider, #ece6dd);
  font-size: 12px;
  font-style: italic;
  line-height: 1.7;
  color: var(--color-text-tertiary, #9c958d);
}
.timeline-confirm {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  border-radius: 999px;
  border: 1px dashed var(--color-warning, #c4904a);
  color: var(--color-warning, #c4904a);
  background: var(--color-bg-elevated, #fff);
  font-size: 12px;
}

/* 工具卡片（精简版） */
.tool-events { margin-bottom: 8px; display: flex; flex-wrap: wrap; gap: 6px; }
.tool-card {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  padding: 3px 9px;
  border-radius: 999px;
  background: var(--color-bg-subtle, #f4f4f5);
  color: var(--color-text-secondary, #666);
}
.tool-card.end .tool-icon { color: var(--color-success, #2f9e63); }
.tool-card.error .tool-icon { color: var(--color-danger, #c0564a); }
.tool-card.start .tool-icon { animation: spin 1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }

/* ===== 生成式 UI 一级内联卡片（与 /ai/chat 页一致） ===== */
.gen-ui-inline {
  margin: 8px 0;
  padding: 10px 12px 12px;
  border-radius: 6px;
  background: var(--color-bg-subtle, #f5f2ec);
  border: 1px solid var(--color-border, #e8e3dc);
}
.gen-ui-inline-label {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--color-text-secondary, #6b6560);
}
.gen-ui-inline-label .el-icon { color: var(--color-primary, #3a5a6b); }
.gen-ui-time {
  margin-left: 4px;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11px;
  color: var(--color-text-tertiary, #9c958d);
  background: var(--color-bg-elevated, #fff);
  border: 1px solid var(--color-border, #e8e3dc);
}
/* 检索参数摘要：区分多面检索的多张卡（与助手页一致） */
.gen-ui-args {
  font-size: 11px;
  color: var(--color-text-tertiary, #9c958d);
  max-width: 180px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
/* 合并标注：同轮重复检索被 B3 门控合并时提示数据来源 */
.gen-ui-merged {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11px;
  color: var(--color-primary, #3a5a6b);
  background: var(--color-primary-light, rgba(58, 90, 107, 0.1));
}

/* 知识库来源（紧凑药丸条，点击展开片段摘要） */
.rag-block {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  margin-bottom: 8px;
}
.rag-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.rag-label {
  font-size: var(--fs-caption, 12px);
  color: var(--color-text-tertiary, #9c958d);
}
.rag-chip {
  display: inline-flex;
  align-items: center;
  max-width: 200px;
  padding: 3px 10px;
  border-radius: 999px;
  border: 1px dashed var(--color-border, #d4cdc2);
  background: var(--color-bg-elevated, #fff);
  font-size: var(--fs-caption, 12px);
  color: var(--color-text-secondary, #5c564f);
  cursor: pointer;
}
.rag-chip:hover { border-color: var(--color-primary, #2f6f4f); color: var(--color-primary, #2f6f4f); }
.rag-chip.active {
  border-style: solid;
  border-color: var(--color-primary, #2f6f4f);
  color: var(--color-primary, #2f6f4f);
}
.rag-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rag-snippet {
  max-width: 100%;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid var(--color-border, #d4cdc2);
  background: var(--color-bg-subtle, #f4f4f5);
  font-size: var(--fs-caption, 12px);
  color: var(--color-text-secondary, #5c564f);
}
.rag-snippet-title { display: block; }
.rag-snippet p {
  margin: 4px 0 0;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}

/* 等待指示 */
.thinking {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 8px 12px;
  background: var(--color-bg-subtle, #f4f4f5);
  border-radius: 12px;
  margin-bottom: 8px;
}
.dot {
  width: 5px; height: 5px;
  border-radius: 50%;
  background: var(--color-primary, #2f6f4f);
  animation: dot-bounce 1.2s ease-in-out infinite;
}
.dot:nth-child(2) { animation-delay: 0.15s; }
.dot:nth-child(3) { animation-delay: 0.3s; }
@keyframes dot-bounce {
  0%, 60%, 100% { transform: translateY(0); opacity: 0.5; }
  30% { transform: translateY(-4px); opacity: 1; }
}
.thinking-text { font-size: 12px; color: var(--color-text-tertiary, #888); margin-left: 4px; }

/* 输入区 */
.panel-input {
  border-top: 1px solid var(--color-divider, #eee);
  padding: 10px 14px;
  flex-shrink: 0;
}
/* M11：授权等待中的阻塞提示 */
.panel-blocked-tip {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 6px;
  font-size: 12px;
  color: var(--color-warning, #a8843c);
}
.input-actions {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  margin-top: 8px;
}
/* 语音输入麦克风：靠左占位，与右侧发送/停止分离；录音中红色呼吸提示 */
.input-spacer { flex: 1; }
.mic-btn { color: var(--color-text-secondary, #8a8580); }
.mic-btn:hover { color: var(--color-primary, #4a7c59); }
.mic-btn.recording {
  color: var(--color-danger, #a85a4a);
  animation: asr-pulse 1.2s ease-in-out infinite;
}
.mic-btn .mic-sec { margin-left: 3px; font-variant-numeric: tabular-nums; }
.asr-tip { color: var(--color-danger, #a85a4a); }
@keyframes asr-pulse { 50% { opacity: 0.6; } }
</style>
