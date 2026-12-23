/* 各模块 API 封装 */
import { get, post, default as service } from './request.js'

// 认证
export const authApi = {
  login: (data) => post('/auth/login', data),
  getUserInfo: () => get('/user/info'),
  logout: () => Promise.resolve(),
}

// 用户
export const userApi = {
  list: (params) => get('/user/list', params),
  add: (data) => post('/user/add', data),
  update: (data) => post('/user/update', data),
  detail: (id) => get('/user/detail', { id }),
  // 本人档案（自助）：后端恒取 token 里的用户，不接收入参
  profile: () => get('/user/profile'),
  updateProfile: (data) => post('/user/profile/update', data),
}

// 图书
export const bookApi = {
  list: (params) => get('/book/list', params),
  detail: (id) => get(`/book/${id}`),
  categoryTree: () => get('/book/category/tree'),
  add: (data) => post('/book/add', data),
  update: (data) => post('/book/update', data),
  // 上下架（仅管理员）：status 1=上架 0=下架。下架不删数据，可随时重新上架
  changeStatus: (data) => post('/book/status', data),
  addCategory: (data) => post('/category/add', data),
  updateCategory: (data) => post('/category/update', data),
  updateCategoryStatus: (data) => post('/category/status', data),
  deleteCategory: (data) => post('/category/delete', data),
}

// 文件上传（multipart）
export const uploadApi = {
  image: (file) => {
    const fd = new FormData()
    fd.append('file', file)
    return service.request({ method: 'post', url: '/upload/image', data: fd })
  },
}

// 借阅
export const borrowApi = {
  list: (params) => get('/borrow/list', params),
  fineList: () => get('/fine/list'),
  apply: (data) => post('/borrow/apply', data),
  pickup: (data) => post('/borrow/pickup', data),
  // 取消待取书的借阅：读者只能取消本人的，管理员可代为取消并附原因
  cancel: (data) => post('/borrow/cancel', data),
  return: (data) => post('/borrow/return', data),
  confirmReturn: (data) => post('/borrow/return/confirm', data),
  rejectReturn: (data) => post('/borrow/return/reject', data),
  batchProcess: (data) => post('/borrow/batch-process', data),
  // 催还含邮件下发，单条/批量都可能较久，单独放宽超时避免 10s 悬崖
  urge: (data) => post('/borrow/urge', data, { timeout: 30000 }),
  renew: (data) => post('/borrow/renew', data),
  quota: () => get('/borrow/quota'),
  payFine: (data) => post('/fine/pay', data),
}

// 公告
export const announcementApi = {
  list: (params) => get('/announcement/list', params),
  detail: (id) => get('/announcement/detail', { id }),
  add: (data) => post('/announcement/add', data),
  delete: (data) => post('/announcement/delete', data),
  toggleTop: (data) => post('/announcement/toggle-top', data),
}

// 通知
export const notificationApi = {
  list: () => get('/notification/list'),
  unreadCount: () => get('/notification/unread-count'),
  read: (id) => post('/notification/read', { id }),
  readAll: () => post('/notification/read-all'),
}

// Dashboard
// 统计口径由后端按 token 身份决定，不接受外部 userType 参数（防止读者越权读全馆统计）
export const dashboardApi = {
  stats: () => get('/dashboard/stats'),
}

// 图书推荐
export const recommendApi = {
  personal: (limit = 8) => get('/recommend/personal', { limit }),
  similar: (bookId, limit = 6) => get(`/recommend/similar/${bookId}`, { limit }),
}

// 读者书单（仅教师/学生可用；AI 预览以草稿落库，带 draftId 时保存走草稿保存接口）
const BOOK_LIST_AI_TIMEOUT_MS = 60000
export const bookListApi = {
  // 传 bookId 时每个书单会带 containsBook，供「加入书单」弹窗判断
  list: (bookId) => get('/booklist/list', bookId != null ? { bookId } : {}),
  detail: (id) => get(`/booklist/${id}`),
  create: (data) => post('/booklist', data),
  // 保存服务端书单草稿（幂等）：body 可传 { title, description } 覆盖草稿标题/简介
  saveDraft: (draftId, data = {}) => post(`/booklist/drafts/${draftId}/save`, data),
  update: (id, data) => service.put(`/booklist/${id}`, data),
  remove: (id) => service.delete(`/booklist/${id}`),
  addItems: (id, data) => post(`/booklist/${id}/items`, data),
  removeItem: (id, itemId) => service.delete(`/booklist/${id}/items/${itemId}`),
  reorder: (id, data) => service.put(`/booklist/${id}/order`, data),
  // 模型生成导读可能较慢，单独放宽超时（axios 默认 10s 不够）
  generateAi: (data) => post('/ai/booklist/generate', data, { timeout: BOOK_LIST_AI_TIMEOUT_MS }),
}

// AI
// 注：流式对话 SSE 不走 axios（不支持流式解析），在 chat.vue 内用 fetch+ReadableStream 实现
export const aiApi = {
  conversationList: () => get('/ai/conversation/list'),
  messageList: (conversationId, params) => get('/ai/message/list', { conversationId, ...(params || {}) }),
  createConversation: () => post('/ai/conversation/create'),
  deleteConversation: (id) => service.delete(`/ai/conversation/${id}`),
  // 批量删除会话（侧栏管理模式多选）：整批删除，含他人会话时服务端整批拒绝
  deleteConversations: (ids) => post('/ai/conversation/batch-delete', { ids }),
  // 停止生成：取消会话当前轮（未执行的工具调用不再执行、已弹出的授权卡作废、已生成部分落库并标记）。
  // 只断开 SSE 的话服务端会照常跑完，所以停止时必须调它
  cancelChat: (conversationId) => post('/ai/chat/cancel', { conversationId }),
  // 确认执行写操作：回传令牌与工具名，参数由服务端保存，客户端无法篡改；
  // conversationId 供服务端二次校验会话归属（不传时服务端跳过该校验）；
  // applyToTurn=true 同时勾选「本轮其余同类授权一并确认」：同一轮里同工具、仍待确认的卡一并执行，
  // 范围由服务端按签发时记下的轮次判定，只限本轮
  confirmWrite: (token, tool, conversationId, applyToTurn) =>
    post('/ai/confirm', { token, tool, conversationId, applyToTurn }),
  // 批量授权确认（batch 档位）：只回传批次令牌，服务端按保存的批次顺序逐项执行
  confirmBatchWrite: (token, conversationId) => post('/ai/confirm/batch', { token, conversationId }),
  // M9 授权卡决策回执：把已成事实的决策态（confirmed/cancelled/expired/failed）
  // 存入消息快照通道，历史消息据此重建只读授权卡。展示层记录，不执行写操作
  recordCardDecision: (payload) => post('/ai/card-decision', payload),
  // 设置会话写操作权限档位（confirm=逐笔确认 / batch=批量授权 / auto=自动执行，auto 仅管理员）
  setPermissionMode: (id, mode) => post(`/ai/conversation/${id}/permission-mode?mode=${encodeURIComponent(mode)}`),
  // M10 会话待确认授权请求（对齐 ZCode pendingInteractions）：刷新/切页回来恢复等待确认的卡
  pendingInteractions: (id) => get(`/ai/conversation/${id}/pending`),
  // 建议追问：done 后按需单独拉取，不占用主对话 SSE 连接
  followUps: (id) => get(`/ai/conversation/${id}/followups`),
  // A2 消息分支：查询一轮对话的兄弟分支（编辑重发/重新生成的历史版本）；切换激活分支
  branchSiblings: (conversationId, messageId) => get(`/ai/message/${messageId}/branches`, { conversationId }),
  switchBranch: (conversationId, messageId, groupKey) =>
    post(`/ai/message/${messageId}/switch-branch?conversationId=${conversationId}&groupKey=${encodeURIComponent(groupKey)}`),
}

// AI 语音输入（ASR）：录音上传转写，服务端中转云端渠道，Key 不下发前端
export const asrApi = {
  // 是否存在启用中的转写渠道（控制麦克风按钮显示）
  status: () => get('/ai/asr/status'),
  // 上传 WAV 录音转文字；放宽超时覆盖 120s 长音频 + 上游转写耗时
  transcribe: (file, language) => {
    const fd = new FormData()
    fd.append('file', file)
    if (language) fd.append('language', language)
    return service.request({ method: 'post', url: '/ai/asr/transcribe', data: fd, timeout: 45000 })
  },
}

// M6a：Agent 运行轨迹（管理员）
export const traceApi = {
  list: (params) => get('/ai/trace/list', params),
  detail: (id) => get(`/ai/trace/${id}`),
  summary: () => get('/ai/trace/summary'),
}

// 知识库（RAG，仅管理员）
export const ragApi = {
  documents: (params) => get('/rag/documents', params),
  // 上传 txt/md：只解析文本入库，不保留原文件；大文件解析较久，放宽超时
  upload: (file, { title, scope } = {}) => {
    const fd = new FormData()
    fd.append('file', file)
    if (title) fd.append('title', title)
    if (scope) fd.append('scope', scope)
    return service.request({ method: 'post', url: '/rag/documents/upload', data: fd, timeout: 60000 })
  },
  createByText: (data) => post('/rag/documents/text', data),
  updateStatus: (id, status) => service.put(`/rag/documents/${id}/status`, null, { params: { status } }),
  deleteDocument: (id) => service.delete(`/rag/documents/${id}`),
  // 重建含逐片向量化，单篇也可能上百片，放宽超时
  reindex: (id) => post(`/rag/documents/${id}/reindex`, {}, { timeout: 120000 }),
  rebuildAll: () => post('/rag/rebuild', {}, { timeout: 300000 }),
  segments: (id) => get(`/rag/documents/${id}/segments`),
  searchTest: (params) => post('/rag/search-test', null, { params }),
  getConfig: () => get('/rag/config'),
  saveConfig: (data) => post('/rag/config', data),
}

// 系统设置
export const systemApi = {
  changePassword: (data) => post('/system/change-password', data),
  // AI 渠道（多渠道管理）
  getChannels: () => get('/system/ai-channels'),
  addChannel: (data) => post('/system/ai-channels', data),
  updateChannel: (data) => service.put('/system/ai-channels', data),
  toggleChannel: (data) => post('/system/ai-channels/toggle', data),
  moveChannel: (data) => post('/system/ai-channels/move', data),
  deleteChannel: (data) => post('/system/ai-channels/delete', data),
  // 测试连通性并拉取模型列表（传 id 测已保存渠道，或传 provider/apiKey/endpoint 测表单）
  testChannel: (data) => post('/system/ai-channels/test', data),
  // ASR 语音识别渠道（多渠道管理，与 AI 渠道同构）
  getAsrChannels: () => get('/system/asr-channels'),
  addAsrChannel: (data) => post('/system/asr-channels', data),
  updateAsrChannel: (data) => service.put('/system/asr-channels', data),
  toggleAsrChannel: (data) => post('/system/asr-channels/toggle', data),
  moveAsrChannel: (data) => post('/system/asr-channels/move', data),
  deleteAsrChannel: (data) => post('/system/asr-channels/delete', data),
  // 测试 ASR 转写链路（传 id 测已保存渠道，或传 endpoint/apiKey/model 测表单）
  testAsrChannel: (data) => post('/system/asr-channels/test', data),
  // 借阅规则
  getBorrowLimits: () => get('/system/borrow-limits'),
  saveBorrowLimit: (data) => post('/system/borrow-limits', data),
  getLibraryRules: () => get('/system/library-rules'),
  saveLibraryRules: (data) => post('/system/library-rules', data),
  // AI 人设（可调整 Prompt 段）
  getAiPrompt: () => get('/system/ai-prompt'),
  saveAiPrompt: (data) => service.put('/system/ai-prompt', data),
  // 催还通知
  getNotificationRules: () => get('/system/notification-rules'),
  saveNotificationRules: (rules) => post('/system/notification-rules', rules),
  getMailConfig: () => get('/system/mail-config'),
  saveMailConfig: (data) => post('/system/mail-config', data),
  getNotificationLogs: (params) => get('/system/notifications', params),
  // 重发含邮件下发，单独放宽超时避免 10s 悬崖
  resendNotification: (id) => post('/system/notifications/resend', { id }, { timeout: 30000 }),
  // 手动触发扫描可能批量发多封邮件，给更长超时
  triggerNotification: () => post('/system/notifications/trigger', {}, { timeout: 60000 }),
}

// 演示数据（仅超级管理）：造数与清理，后端同样只认 user_type=4
export const demoApi = {
  list: () => get('/ops/demo/list'),
  seed: (data) => post('/ops/demo/seed', data),
  remove: (id) => post('/ops/demo/remove', { id }),
  clear: () => post('/ops/demo/clear'),
  // 数据维护（真删业务数据，不限演示标记；危险操作，后端二次校验确认文案）
  removeBorrow: (id) => post('/ops/demo/data/remove-borrow', { id }),
  clearBorrows: (confirmText) => post('/ops/demo/data/clear-borrows', { confirmText }),
  // 全部借阅记录（超管在数据维护区块用；超管走 isAdminLevel 也是全量口径）
  borrowList: (params) => get('/borrow/list', params),
}
