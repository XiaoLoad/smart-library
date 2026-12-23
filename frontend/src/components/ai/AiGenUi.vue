<!--
  M5 · 生成式 UI 渲染器
  把 AI 工具返回的 JSON 快照渲染成可读组件（图书卡、排行榜、额度条、表格、图表…），
  而非让用户去读原始 JSON。

  设计要点：
  · 按快照里的 type 字段分发；无 type 或未映射的类型回落到默认 JSON 视图（向后兼容）
  · 组件按需引入，统计图表交给 AiStatsCharts（echarts 仅在图表出现时异步加载，不进主包）
  · 视觉沿用项目设计语言（暖纸调 / 靛蓝主色 / 克制圆角）
-->
<template>
  <div class="gen-ui">
    <!-- 图书卡：≤6 本网格平铺；>6 本横向轮播轨道（拖拽/滚轮横滚，高度恒定不挤压对话流） -->
    <div v-if="type === 'book_grid'" class="gi-book-area">
      <!-- 网格平铺 -->
      <div v-if="items.length <= 6" class="gi-book-grid">
        <div v-for="(b, i) in items" :key="i" class="gi-bcard" @click="openDetail(b)">
          <div class="gi-bcover">
            <img v-if="b.coverUrl && !brokenCovers.has(i)" :src="b.coverUrl" :alt="b.title" loading="lazy" draggable="false" @error="brokenCovers.add(i)" />
            <span v-else class="gi-bcover-fb">{{ b.title?.charAt(0) || '书' }}</span>
            <span class="gi-btag" :class="{ off: !(b.availableCount > 0) }">{{ b.availableCount > 0 ? '可借' : '借完' }}</span>
          </div>
          <div class="gi-binfo">
            <div class="gi-btitle" :title="b.title">{{ b.title }}</div>
            <div class="gi-bauthor">{{ b.author || '佚名' }}</div>
            <div class="gi-bmeta">
              <span v-if="b.availableCount != null" class="gi-bstock" :class="{ empty: b.availableCount <= 0 }">
                {{ b.availableCount > 0 ? `可借 ${b.availableCount}/${b.totalCount ?? '?'}` : '暂无可借' }}
              </span>
              <span v-if="b.category" class="gi-bcat">{{ b.category }}</span>
            </div>
          </div>
          <div class="gi-bbar" @click.stop>
            <button v-if="canBorrow" class="gi-bbtn pri" type="button" :disabled="!(b.availableCount > 0)" @click="emitBorrow(b)">
              {{ b.availableCount > 0 ? '借阅' : '暂无可借' }}
            </button>
            <button class="gi-bbtn" type="button" @click.stop="openDetail(b)">详情</button>
          </div>
        </div>
      </div>
      <!-- 横向轮播：鼠标拖拽 / 滚轮横滚，两端渐隐 + 进度线 -->
      <div v-else class="gi-rail" @wheel.prevent="onRailWheel">
        <div
          ref="railRef"
          class="gi-rail-track"
          :class="{ dragging: railDragging }"
          @pointerdown="onRailDown"
          @click.capture="onRailClickCapture"
          @scroll="onRailScroll"
        >
          <div v-for="(b, i) in items" :key="i" class="gi-bcard" @click="openDetail(b)">
            <div class="gi-bcover">
              <img v-if="b.coverUrl && !brokenCovers.has(i)" :src="b.coverUrl" :alt="b.title" loading="lazy" draggable="false" @error="brokenCovers.add(i)" />
              <span v-else class="gi-bcover-fb">{{ b.title?.charAt(0) || '书' }}</span>
              <span class="gi-btag" :class="{ off: !(b.availableCount > 0) }">{{ b.availableCount > 0 ? '可借' : '借完' }}</span>
            </div>
            <div class="gi-binfo">
              <div class="gi-btitle" :title="b.title">{{ b.title }}</div>
              <div class="gi-bauthor">{{ b.author || '佚名' }}</div>
              <div class="gi-bmeta">
                <span v-if="b.availableCount != null" class="gi-bstock" :class="{ empty: b.availableCount <= 0 }">
                  {{ b.availableCount > 0 ? `可借 ${b.availableCount}/${b.totalCount ?? '?'}` : '暂无可借' }}
                </span>
                <span v-if="b.category" class="gi-bcat">{{ b.category }}</span>
              </div>
            </div>
            <div class="gi-bbar" @click.stop>
              <button v-if="canBorrow" class="gi-bbtn pri" type="button" :disabled="!(b.availableCount > 0)" @click="emitBorrow(b)">
                {{ b.availableCount > 0 ? '借阅' : '暂无可借' }}
              </button>
              <button class="gi-bbtn" type="button" @click.stop="openDetail(b)">详情</button>
            </div>
          </div>
        </div>
        <div class="gi-rail-progress" aria-hidden="true">
          <span class="fill" :style="{ width: railPercent + '%' }"></span>
        </div>
      </div>
      <div v-if="!items.length" class="gi-empty">未查到相关图书</div>
    </div>

    <!-- 排行榜 -->
    <div v-else-if="type === 'rank_list'" class="gi-rank">
      <div v-for="(b, i) in items" :key="i" class="gi-rank-row">
        <span class="gi-rank-no" :class="'no' + (i + 1)">{{ i + 1 }}</span>
        <div class="gi-rank-main">
          <div class="gi-rank-title">{{ b.title }}</div>
          <div class="gi-rank-sub">{{ b.author || '佚名' }}</div>
        </div>
        <span v-if="b.borrowCount !== undefined" class="gi-rank-count">{{ b.borrowCount }} 次</span>
      </div>
      <div v-if="!items.length" class="gi-empty">暂无排行数据</div>
    </div>

    <!-- 借阅额度进度条 -->
    <div v-else-if="type === 'quota_bar'" class="gi-quota">
      <div class="gi-quota-nums">
        <span class="gi-quota-label">已用</span>
        <span class="gi-quota-used">{{ used }}</span>
        <span class="gi-quota-sep">/</span>
        <span class="gi-quota-max">{{ max }}</span>
        <span class="gi-quota-label">本</span>
      </div>
      <div class="gi-quota-track">
        <div class="gi-quota-fill" :class="{ warn: remaining <= 0 }" :style="{ width: percent + '%' }"></div>
      </div>
      <div class="gi-quota-foot">
        <span>剩余 <b>{{ remaining }}</b> 本</span>
        <span v-if="overdueCount > 0" class="gi-quota-overdue">
          逾期 {{ overdueCount }} 本<template v-if="pendingReturnOverdue > 0">（含归还待确认 {{ pendingReturnOverdue }} 本）</template>
        </span>
        <span v-else class="gi-quota-ok">状态正常</span>
      </div>
    </div>

    <!-- 分类网格 -->
    <div v-else-if="type === 'category_grid'" class="gi-cat-grid">
      <div v-for="(c, i) in items" :key="i" class="gi-cat-item">
        <span class="gi-cat-name">{{ c.categoryName || c.name }}</span>
        <span v-if="c.bookCount !== undefined" class="gi-cat-count">{{ c.bookCount }} 种</span>
      </div>
      <div v-if="!items.length" class="gi-empty">暂无分类数据</div>
    </div>

    <!-- 公告列表 -->
    <div v-else-if="type === 'announce_list'" class="gi-announce">
      <div v-for="(a, i) in items" :key="i" class="gi-announce-item">
        <div class="gi-announce-title">{{ a.title }}</div>
        <div class="gi-announce-time">{{ (a.createTime || a.publishTime || '').slice(0, 10) }}</div>
      </div>
      <div v-if="!items.length" class="gi-empty">暂无公告</div>
    </div>

    <!-- 借阅记录表：专属渲染（状态徽章 / 读者列 / 逾期与待取书时间分色） -->
    <div v-else-if="type === 'borrow_table'" class="gi-table-wrap">
      <table class="gi-table">
        <thead>
          <tr>
            <th>借阅码</th>
            <th v-if="hasUserName">读者</th>
            <th>书名</th>
            <th>状态</th>
            <th>{{ hasPickupDeadline ? '取书截止' : '应还时间' }}</th>
            <th v-if="hasRenewInfo">续借</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(row, ri) in rows" :key="ri">
            <td class="mono">{{ row.borrowNo ?? '—' }}</td>
            <td v-if="hasUserName">{{ row.userName ?? '—' }}</td>
            <td class="gi-bt-title" :title="row.bookTitle">{{ row.bookTitle ?? '—' }}</td>
            <td>
              <span class="gi-status" :class="statusClass(row.status, row.dueTime)">
                {{ row.status ?? '—' }}
              </span>
            </td>
            <td :class="dueCellClass(row)">
              {{ (hasPickupDeadline ? row.pickupDeadline : row.dueTime) ? fmtDate(hasPickupDeadline ? row.pickupDeadline : row.dueTime) : '—' }}
            </td>
            <td v-if="hasRenewInfo" class="mono">
              {{ row.renewCount != null ? `${row.renewCount}/${row.renewMaxCount ?? 2}` : '—' }}
            </td>
          </tr>
        </tbody>
      </table>
      <div v-if="!rows.length" class="gi-empty">暂无借阅记录</div>
    </div>

    <!-- 罚款表：管理员结果含读者/身份/学号/班级等列，读者本人记录只有本人数据 -->
    <div v-else-if="type === 'fine_table'" class="gi-table-wrap">
      <table class="gi-table">
        <thead>
          <tr>
            <th v-for="(h, ci) in fineHeaders" :key="ci">{{ h.label }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(row, ri) in rows" :key="ri">
            <td v-for="(h, ci) in fineHeaders" :key="ci" :class="{ mono: h.mono }">{{ h.value(row) }}</td>
          </tr>
        </tbody>
      </table>
      <div v-if="!rows.length" class="gi-empty">暂无罚款记录</div>
    </div>

    <!-- 读者表（管理员查询读者名录） -->
    <div v-else-if="type === 'user_table'" class="gi-table-wrap">
      <table class="gi-table">
        <thead>
          <tr>
            <th v-for="(h, ci) in headers" :key="ci">{{ h.label }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(row, ri) in rows" :key="ri">
            <td v-for="(h, ci) in headers" :key="ci" :class="{ mono: h.mono }">{{ h.value(row) }}</td>
          </tr>
        </tbody>
      </table>
      <div v-if="!rows.length" class="gi-empty">暂无读者</div>
    </div>

    <!-- 写操作结果：柜台办理 / 催还等逐项执行结果 -->
    <div v-else-if="type === 'operation_result'" class="gi-op-result">
      <div v-for="(r, ri) in items" :key="ri" class="gi-op-item" :class="{ fail: r.success === false }">
        <span class="gi-op-dot" :class="{ fail: r.success === false }"></span>
        <span class="gi-op-title">{{ r.borrowNo || r.title || r.tool }}</span>
        <span class="gi-op-msg">{{ r.message || (r.success === false ? '失败' : '成功') }}</span>
      </div>
      <div v-if="!items.length" class="gi-empty">暂无操作结果</div>
    </div>

    <!-- 统计看板：指标卡 + 图表（分类藏书分布、借还趋势） -->
    <div v-else-if="type === 'stats_dashboard'" class="gi-stats">
      <div class="gi-stats-kpis">
        <div v-for="(k, ki) in kpis" :key="ki" class="gi-kpi">
          <div class="gi-kpi-value">{{ k.value }}</div>
          <div class="gi-kpi-label">{{ k.label }}</div>
        </div>
      </div>
      <AiStatsCharts v-if="chartSpecs.length" :specs="chartSpecs" />
      <div v-if="!kpis.length && !chartSpecs.length" class="gi-empty">暂无统计数据</div>
    </div>

    <!-- 通用数据分析结果：任意列/行 + 自动图表（表格与图表共同展示） -->
    <div v-else-if="type === 'analytics_result'" class="gi-analytics">
      <div v-if="analyticsTitle || analyticsNote" class="gi-analytics-head">
        <span class="gi-analytics-title">{{ analyticsTitle }}</span>
        <span v-if="analyticsNote" class="gi-analytics-note">{{ analyticsNote }}</span>
      </div>
      <AiStatsCharts v-if="analyticsChartSpecs.length" :specs="analyticsChartSpecs" />
      <div v-if="analyticsColumns.length && analyticsRows.length" class="gi-table-wrap">
        <table class="gi-table">
          <thead>
            <tr>
              <th v-for="col in analyticsColumns" :key="col.key">{{ col.label }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, ri) in analyticsRows" :key="ri">
              <td v-for="col in analyticsColumns" :key="col.key" :class="{ mono: col.type === 'number' }">
                {{ fmtAnalyticsCell(row[col.key], col) }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="!analyticsRows.length" class="gi-empty">{{ analyticsMessage || '暂无数据' }}</div>
      <div v-if="snapshot?.truncated && analyticsRows.length" class="gi-analytics-trunc">
        仅展示前 {{ analyticsRows.length }} 行
      </div>
    </div>

    <!-- AI 书单预览卡：导读 + 阅读线 + 保存为书单 -->
    <BookListDraftCard
      v-else-if="type === 'booklist_preview'"
      :snapshot="snapshot"
      @detail="openDetail"
      @saved="emit('saved', $event)"
      @cancelled="emit('cancelled')"
      @regenerated="emit('regenerated', $event)"
      @open="emit('open', $event)"
    />

    <!-- 已保存书单（我的书单）：列表摘要 / 详情 + 进度 + 借阅入口 -->
    <SavedBookListCard
      v-else-if="type === 'booklist_summary' || type === 'booklist_saved'"
      :snapshot="snapshot"
      @detail="openDetail"
      @borrow="emitBorrow"
      @open="emit('open', $event)"
    />

    <!-- 兜底：JSON 展开视图（与原有行为一致） -->
    <div v-else class="gi-fallback">
      <pre>{{ pretty }}</pre>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, reactive, onBeforeUnmount } from 'vue'
import { useUserStore } from '@/stores/user'
import AiStatsCharts from './AiStatsCharts.vue'
import BookListDraftCard from './BookListDraftCard.vue'
import SavedBookListCard from './SavedBookListCard.vue'

const props = defineProps({
  // 快照对象（后端 tool 事件 data 解析后的结果）
  snapshot: { type: Object, default: null },
})

const emit = defineEmits(['detail', 'borrow', 'saved', 'cancelled', 'regenerated', 'open'])

/** 借阅入口仅读者可见：管理侧（管理员/超级管理）不展示借阅按钮 */
const userStore = useUserStore()
const canBorrow = computed(() => userStore.userType !== 3 && userStore.userType !== 4)

/** 封面加载失败集合（key 为条目下标），失败后降级为书名首字封面 */
const brokenCovers = reactive(new Set())

/** 卡片点击 → 进入图书详情（旧快照可能缺 id，缺省时不跳转） */
const openDetail = (b) => {
  if (b?.id != null) emit('detail', b)
}
/** 借阅按钮 → 交由父组件发送借阅消息给 AI（走 applyBorrow 授权卡流程） */
const emitBorrow = (b) => {
  if (b?.availableCount > 0) emit('borrow', b)
}

/* —— 横向轮播轨道：鼠标拖拽 + 滚轮横滚（复用概览页推荐卡轨道的交互隐喻）—— */
const railRef = ref(null)
const railDragging = ref(false)
const railScrollX = ref(0)
const RAIL_DRAG_THRESHOLD_PX = 6
let railStartX = 0
let railStartLeft = 0
let railMoved = false
let railSuppressUntil = 0

/** 拖拽进度：scrollLeft 占可滚动区比例 */
const railPercent = computed(() => {
  const rail = railRef.value
  if (!rail) return 0
  const range = rail.scrollWidth - rail.clientWidth
  if (range <= 0) return 100
  return Math.min(100, Math.round((railScrollX.value / range) * 100))
})

function onRailScroll() {
  if (railRef.value) railScrollX.value = railRef.value.scrollLeft
}

function onRailDown(e) {
  // 仅鼠标左键拖拽；触屏走原生横滑
  if (e.pointerType !== 'mouse' || e.button !== 0) return
  railMoved = false
  railStartX = e.clientX
  railStartLeft = railRef.value?.scrollLeft ?? 0
  window.addEventListener('pointermove', onRailMove)
  window.addEventListener('pointerup', onRailUp, { once: true })
  window.addEventListener('pointercancel', onRailUp, { once: true })
}

function onRailMove(e) {
  const dx = e.clientX - railStartX
  if (!railMoved) {
    if (Math.abs(dx) < RAIL_DRAG_THRESHOLD_PX) return
    railMoved = true
    railDragging.value = true // 过阈值才进拖拽态：普通点击不受影响
  }
  if (railRef.value) railRef.value.scrollLeft = railStartLeft - dx
}

function onRailUp() {
  window.removeEventListener('pointermove', onRailMove)
  railDragging.value = false
  if (railMoved) railSuppressUntil = Date.now() + 260 // 拖拽后的点击窗口期吞掉，防误触导航
}

function onRailClickCapture(e) {
  if (Date.now() < railSuppressUntil) {
    e.preventDefault()
    e.stopPropagation()
  }
}

/** 纵向滚轮转横向滚动（触控板原生 deltaX 已天然支持） */
function onRailWheel(e) {
  const rail = railRef.value
  if (!rail) return
  rail.scrollLeft += Math.abs(e.deltaY) > Math.abs(e.deltaX) ? e.deltaY : e.deltaX
}

onBeforeUnmount(() => {
  window.removeEventListener('pointermove', onRailMove)
})

/** 快照类型（后端在 data 里声明 type） */
const type = computed(() => props.snapshot?.type || '')
/** 条目数组 */
const items = computed(() => (Array.isArray(props.snapshot?.items) ? props.snapshot.items : []))

/** 额度相关数值 */
const max = computed(() => props.snapshot?.maxBooks ?? 0)
const used = computed(() => props.snapshot?.used ?? 0)
const remaining = computed(() => props.snapshot?.remaining ?? 0)
const overdueCount = computed(() => props.snapshot?.overdueCount ?? 0)
const pendingReturnOverdue = computed(() => props.snapshot?.pendingReturnOverdue ?? 0)
const percent = computed(() => {
  const m = Number(max.value) || 0
  if (m <= 0) return 0
  return Math.min(100, Math.round(((Number(used.value) || 0) / m) * 100))
})

/** 取值非空判定与占位符 */
const hasValue = (v) => v !== undefined && v !== null && v !== ''
const orDash = (v) => (hasValue(v) ? v : '—')

/** 表格列定义：按类型给出表头与取值函数（值来自后端快照字段名） */
const TABLE_HEADERS = {
  user_table: [
    { label: '姓名', value: (r) => orDash(r.realName) },
    { label: '身份', value: (r) => orDash(r.role) },
    { label: '学号/工号', value: (r) => orDash(r.studentNo || r.teacherNo), mono: true },
    { label: '班级/院系', value: (r) => orDash(r.className || r.department) },
    { label: '状态', value: (r) => orDash(r.status) },
  ],
}
const headers = computed(() => TABLE_HEADERS[type.value] || [])

/** 表格行数据（borrow_table / fine_table / user_table 共用 items 数组） */
const rows = computed(() => (Array.isArray(props.snapshot?.items) ? props.snapshot.items : []))

/* —— 通用数据分析结果（analytics_result）：columns + rows + 自动图表 —— */
const ANALYTICS_MAX_BAR_ROWS = 12
const ANALYTICS_MAX_LINE_ROWS = 24
const ANALYTICS_MAX_LINE_SERIES = 2
const analyticsColumns = computed(() =>
  (Array.isArray(props.snapshot?.columns) ? props.snapshot.columns : []).filter((c) => c && c.key)
)
const analyticsRows = computed(() => (Array.isArray(props.snapshot?.rows) ? props.snapshot.rows : []))
const analyticsTitle = computed(() => props.snapshot?.title || '')
const analyticsNote = computed(() => props.snapshot?.note || '')
const analyticsMessage = computed(() => props.snapshot?.message || '')
const fmtAnalyticsNumber = (v) => {
  const n = Number(v)
  if (!Number.isFinite(n)) return String(v ?? '')
  return n.toLocaleString('zh-CN', { maximumFractionDigits: 2 })
}
const fmtAnalyticsCell = (v, col) => {
  if (v === undefined || v === null || v === '') return '—'
  if (col?.type === 'number' && Number.isFinite(Number(v))) return fmtAnalyticsNumber(v)
  return String(v)
}
const analyticsChartSpecs = computed(() => {
  const cols = analyticsColumns.value
  const dataRows = analyticsRows.value
  if (!cols.length || !dataRows.length) return []
  const hint = String(props.snapshot?.chartHint || 'auto').toLowerCase()
  if (hint === 'table') return []
  const numericCols = cols.filter((c) => c.type === 'number')
  if (!numericCols.length) return []
  const labelCol = cols.find((c) => c.type !== 'number') || cols[0]
  const title = analyticsTitle.value || '数据分布'
  const labelOf = (row) => String(row?.[labelCol.key] ?? '—')
  if (hint === 'line') {
    const series = numericCols.slice(0, ANALYTICS_MAX_LINE_SERIES)
    const list = dataRows.slice(0, ANALYTICS_MAX_LINE_ROWS)
    return [{
      kind: 'line',
      title,
      x: list.map(labelOf),
      series: series.map((c) => ({ name: c.label, data: list.map((r) => Number(r?.[c.key]) || 0) })),
    }]
  }
  // bar / auto：取第一数值列；行数过多只画前 12 行（完整数据看下方表格）
  const col = numericCols[0]
  const list = dataRows.slice(0, ANALYTICS_MAX_BAR_ROWS)
  return [{
    kind: 'bar',
    title,
    data: list.map((r) => ({
      name: labelOf(r),
      value: Number(r?.[col.key]) || 0,
      tip: `${labelCol.label}: <b>${labelOf(r)}</b><br/>${col.label}: <b>${fmtAnalyticsNumber(r?.[col.key])}</b>`,
    })),
  }]
})

/** 罚款表列：管理员结果带读者字段（出现 userName 即判定），读者本人记录没有这些列 */
const hasFineReader = computed(() => rows.value.some((r) => hasValue(r.userName)))
const hasFineReason = computed(() => rows.value.some((r) => hasValue(r.reason)))
const fineHeaders = computed(() => {
  const list = []
  if (hasFineReader.value) {
    list.push(
      { label: '读者', value: (r) => orDash(r.userName) },
      { label: '身份', value: (r) => orDash(r.role) },
      { label: '学号/工号', value: (r) => orDash(r.studentNo || r.teacherNo), mono: true },
      { label: '班级/院系', value: (r) => orDash(r.className || r.department) },
    )
  }
  list.push(
    { label: '书名', value: (r) => orDash(r.bookTitle) },
    { label: '借阅码', value: (r) => orDash(r.borrowNo), mono: true },
    { label: '金额', value: (r) => (hasValue(r.amount) ? `${r.amount} 元` : '—'), mono: true },
    { label: '逾期天数', value: (r) => (hasValue(r.daysOverdue) ? `${r.daysOverdue} 天` : '—') },
    { label: '状态', value: (r) => orDash(r.status) },
  )
  if (hasFineReason.value) {
    list.push({ label: '原因', value: (r) => orDash(r.reason) })
  }
  return list
})

/* —— 借阅表专属逻辑 —— */
// 快照条目是否含读者列（adminQueryBorrows 有 userName，queryMyBorrows 没有）
const hasUserName = computed(() => rows.value.some((r) => r.userName))
// 待取书记录带 pickupDeadline（取书截止）；已有应还时间的按应还时间列展示
const hasPickupDeadline = computed(() =>
  rows.value.some((r) => r.pickupDeadline) && !rows.value.some((r) => r.dueTime && r.status === '借阅中'))
const hasRenewInfo = computed(() => rows.value.some((r) => r.renewCount != null))

/** 状态 → 徽章样式类（逾期红 / 待取书蓝 / 借阅中绿 / 已归还灰 / 取消浅灰） */
const statusClass = (status, dueTime) => {
  const s = String(status || '')
  if (s.includes('逾期')) return 'st-overdue'
  if (s.includes('待取书')) return 'st-pickup'
  if (s.includes('借阅中')) {
    // 借阅中但应还时间已过：按逾期提示
    if (dueTime && new Date(dueTime) < new Date()) return 'st-overdue'
    return 'st-active'
  }
  if (s.includes('待确认')) return 'st-pending'
  if (s.includes('已归还')) return 'st-done'
  return 'st-default'
}

/** 时间单元格分色：逾期红 / 临期（3 天内）琥珀 */
const dueCellClass = (row) => {
  const t = hasPickupDeadline.value ? row.pickupDeadline : row.dueTime
  if (!t) return ''
  const diff = new Date(t) - new Date()
  if (diff < 0 && String(row.status || '').includes('借阅中')) return 'due-overdue'
  if (diff > 0 && diff < 3 * 86400_000 && String(row.status || '').includes('借阅中')) return 'due-soon'
  return ''
}

const fmtDate = (t) => {
  const d = new Date(t)
  if (isNaN(d)) return t
  return `${d.getMonth() + 1}-${String(d.getDate()).padStart(2, '0')} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

/** 统计看板的 KPI 列表 */
const kpis = computed(() => {
  const s = props.snapshot || {}
  const list = []
  const push = (label, value) => {
    if (value !== undefined && value !== null && value !== '') list.push({ label, value })
  }
  // 指标卡片：后端已把统计卡整理成 { label, value, unit, note } 字典，优先使用
  const metrics = s.metrics || {}
  const metricEntries = Object.entries(metrics).filter(([, v]) => v && typeof v === 'object')
  metricEntries.forEach(([k, v]) => {
    push(v.label || k, v.unit ? `${v.value} ${v.unit}` : v.value)
  })
  if (!metricEntries.length) {
    // 无 metrics 时退回馆藏与运营字段
    const collection = s.collection || {}
    push('馆藏种数', collection.titles)
    push('总册数', collection.copies)
    push('当前可借', collection.availableCopies)
    const ops = s.operations || {}
    push('待取书', ops.pendingPickup)
    push('逾期未还', ops.overdue)
    push('今日借出', ops.todayBorrow)
    push('馆外流通', ops.outsideCount)
    push('未缴罚款', ops.unpaidFineAmount != null ? `${ops.unpaidFineAmount} 元` : null)
  }
  // 扁平字段兜底
  push('读者总数', s.totalUsers ?? s.userCount)
  push('借阅中', s.activeBorrows ?? s.borrowing)
  return list
})

/** 图表清单：由快照里的分类藏书分布 / 借还趋势整理，交给 AiStatsCharts 绘制 */
const fmtNum = (n) => Number(n || 0).toLocaleString('zh-CN')
// 分类可能有二十来个：条形图只画前几名，其余并成一条
const MAX_DIST_BARS = 8

const chartSpecs = computed(() => {
  const s = props.snapshot || {}
  const list = []
  // 分类藏书分布：categoryBookDist = [{ name, titles, copies, availableCopies }]
  const dist = s.categoryBookDist
  if (Array.isArray(dist) && dist.length) {
    const rows = dist
      .map((d) => ({
        name: String(d?.name || d?.categoryName || '未命名'),
        titles: Number(d?.titles) || 0,
        copies: Number(d?.copies ?? d?.titles) || 0,
        available: Number(d?.availableCopies) || 0,
      }))
      .sort((a, b) => b.copies - a.copies)
    const head = rows.slice(0, MAX_DIST_BARS)
    const rest = rows.slice(MAX_DIST_BARS)
    if (rest.length) {
      const sum = (key) => rest.reduce((n, d) => n + d[key], 0)
      head.push({ name: `其余 ${rest.length} 类`, titles: sum('titles'), copies: sum('copies'), available: sum('available') })
    }
    list.push({
      kind: 'bar',
      title: '分类藏书分布（册）',
      data: head.map((d) => ({
        name: d.name,
        value: d.copies,
        tip: `总册 <b>${fmtNum(d.copies)}</b> · 可借 <b>${fmtNum(d.available)}</b> · 共 ${fmtNum(d.titles)} 种`,
      })),
    })
  }
  // 借还趋势：borrowTrend = { months: [], borrow: [], return: [] }（近 6 个月）；
  // 兼容按月成数组的旧形态 [{ name/month, borrow/return }]
  const trend = s.borrowTrend || s.trend || s.monthlyTrend
  const rows = Array.isArray(trend)
    ? trend.map((d) => ({ name: d?.name || d?.month, borrow: d?.borrow ?? d?.count ?? d?.value, returned: d?.returned ?? d?.return }))
    : (Array.isArray(trend?.months) ? trend.months : []).map((mo, i) => ({ name: mo, borrow: trend.borrow?.[i], returned: trend.return?.[i] }))
  if (rows.length) {
    list.push({
      kind: 'line',
      title: `近 ${rows.length} 个月借还趋势`,
      x: rows.map((r) => r.name),
      series: [
        { name: '借出', data: rows.map((r) => Number(r.borrow) || 0) },
        { name: '归还', data: rows.map((r) => Number(r.returned) || 0), dashed: true, alt: true },
      ],
    })
  }
  return list
})

/** 兜底 JSON 展示 */
const pretty = computed(() => {
  try {
    return JSON.stringify(props.snapshot, null, 2)
  } catch {
    return String(props.snapshot)
  }
})
</script>

<style scoped>
.gen-ui {
  margin-top: 6px;
  font-size: 12px;
}

/* —— 图书卡（封面主视觉 · 竖版）—— */
.gi-book-area { min-width: 0; }
.gi-book-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(118px, 1fr));
  gap: 8px;
}
.gi-bcard {
  position: relative;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--color-border, #e8e3dc);
  border-radius: var(--radius, 4px);
  background: var(--color-bg-elevated, #fff);
  overflow: hidden;
  cursor: pointer;
  user-select: none;
  transition: border-color 150ms cubic-bezier(0.25, 0.1, 0.25, 1),
              transform 150ms cubic-bezier(0.25, 0.1, 0.25, 1),
              box-shadow 200ms cubic-bezier(0.25, 0.1, 0.25, 1);
}
.gi-bcard:hover {
  border-color: var(--color-primary, #3a5a6b);
  transform: translateY(-2px);
  box-shadow: 0 6px 16px rgba(44, 40, 37, 0.1);
}
.gi-bcover {
  position: relative;
  aspect-ratio: 3 / 4;
  background: var(--color-bg-muted, #ece6dd);
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
}
.gi-bcover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 300ms cubic-bezier(0.16, 1, 0.3, 1);
}
.gi-bcard:hover .gi-bcover img { transform: scale(1.04); }
.gi-bcover-fb {
  font-family: var(--font-serif, serif);
  font-size: 26px;
  color: var(--color-text-tertiary, #9c958d);
}
/* 可借角标：封面底部通栏 */
.gi-btag {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  font-size: 10px;
  line-height: 1;
  padding: 3px 0;
  text-align: center;
  letter-spacing: 0.08em;
  color: var(--color-text-inverse, #fff);
  background: color-mix(in srgb, var(--color-success, #5d8a6b) 86%, transparent);
}
.gi-btag.off { background: color-mix(in srgb, var(--color-text-tertiary, #9c958d) 82%, transparent); }
.gi-binfo {
  padding: 7px 8px 8px;
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.gi-btitle {
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  color: var(--color-text, #2c2825);
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
}
.gi-bauthor {
  font-size: 11px;
  color: var(--color-text-tertiary, #9c958d);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.gi-bmeta { display: flex; gap: 4px; align-items: center; flex-wrap: wrap; }
.gi-bstock {
  font-size: 10.5px;
  color: var(--color-success, #5d8a6b);
  background: rgba(93, 138, 107, 0.12);
  padding: 0 6px;
  border-radius: 999px;
  white-space: nowrap;
}
.gi-bstock.empty { color: var(--color-danger, #a85a4a); background: rgba(168, 90, 74, 0.12); }
.gi-bcat {
  font-size: 10.5px;
  color: var(--color-text-tertiary, #9c958d);
  border: 1px solid var(--color-border, #e8e3dc);
  padding: 0 6px;
  border-radius: 999px;
  white-space: nowrap;
}
/* 动作栏：hover 自底部渐变浮出；触屏/无 hover 设备常显 */
.gi-bbar {
  position: absolute;
  inset: auto 0 0 0;
  display: flex;
  gap: 6px;
  justify-content: flex-end;
  padding: 14px 8px 7px;
  background: linear-gradient(transparent, rgba(20, 18, 16, 0.72));
  opacity: 0;
  transition: opacity 120ms ease;
}
@media (hover: none) {
  .gi-bbar { opacity: 1; }
}
.gi-bcard:hover .gi-bbar { opacity: 1; }
.gi-bbtn {
  font-size: 11px;
  line-height: 1;
  padding: 4px 10px;
  border-radius: 999px;
  border: none;
  background: rgba(255, 255, 255, 0.92);
  color: #2c2825;
  cursor: pointer;
  font-family: inherit;
  transition: background 120ms ease, color 120ms ease;
}
.gi-bbtn:hover { background: #fff; color: var(--color-primary, #3a5a6b); }
.gi-bbtn.pri { background: var(--color-primary, #3a5a6b); color: #fff; }
.gi-bbtn.pri:hover { filter: brightness(1.1); color: #fff; }
.gi-bbtn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
  filter: none;
}

/* —— 横向轮播轨道（>6 本）—— */
.gi-rail {
  cursor: grab;
  --gi-fade: 16px;
  mask-image: linear-gradient(90deg, transparent 0, #000 var(--gi-fade), #000 calc(100% - var(--gi-fade)), transparent 100%);
  -webkit-mask-image: linear-gradient(90deg, transparent 0, #000 var(--gi-fade), #000 calc(100% - var(--gi-fade)), transparent 100%);
}
.gi-rail:active { cursor: grabbing; }
.gi-rail-track {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  scrollbar-width: none;
  will-change: scroll-position;
  padding-bottom: 2px;
}
.gi-rail-track::-webkit-scrollbar { display: none; }
.gi-rail-track.dragging { cursor: grabbing; }
.gi-rail-track.dragging .gi-bcard { pointer-events: none; }
.gi-rail-track .gi-bcard {
  flex: 0 0 118px;
  width: 118px;
}
.gi-rail-progress {
  margin-top: 6px;
  height: 1px;
  border-radius: 999px;
  background: var(--color-divider, #ece6dd);
  overflow: hidden;
}
.gi-rail-progress .fill {
  display: block;
  height: 100%;
  background: linear-gradient(90deg, var(--color-primary, #3a5a6b), var(--color-secondary, #7a9270));
  transition: width 200ms linear;
}

/* —— 排行榜 —— */
.gi-rank { display: flex; flex-direction: column; gap: 4px; }
.gi-rank-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 5px 8px;
  border-radius: var(--radius, 4px);
  background: var(--color-bg-subtle, #f3efe9);
}
.gi-rank-no {
  flex-shrink: 0;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  font-family: var(--font-mono, monospace);
  background: var(--color-bg-muted, #ece6dd);
  color: var(--color-text-tertiary, #9c958d);
}
.gi-rank-no.no1 { background: var(--color-primary, #3a5a6b); color: #fff; }
.gi-rank-no.no2 { background: var(--color-secondary, #7a9270); color: #fff; }
.gi-rank-no.no3 { background: var(--color-warning, #c4904a); color: #fff; }
.gi-rank-main { flex: 1; min-width: 0; }
.gi-rank-title {
  font-size: 12px;
  color: var(--color-text, #2c2825);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.gi-rank-sub { font-size: 11px; color: var(--color-text-tertiary, #9c958d); }
.gi-rank-count {
  flex-shrink: 0;
  font-size: 11px;
  color: var(--color-primary, #3a5a6b);
  font-family: var(--font-mono, monospace);
}

/* —— 额度条 —— */
.gi-quota {
  padding: 10px 12px;
  border: 1px solid var(--color-border, #e8e3dc);
  border-radius: var(--radius, 4px);
  background: var(--color-bg-elevated, #fff);
}
.gi-quota-nums { display: flex; align-items: baseline; gap: 4px; }
.gi-quota-used { font-size: 18px; font-weight: 600; color: var(--color-primary, #3a5a6b); font-family: var(--font-mono, monospace); }
.gi-quota-sep { color: var(--color-text-tertiary, #9c958d); }
.gi-quota-max { font-size: 14px; color: var(--color-text-secondary, #6b6560); font-family: var(--font-mono, monospace); }
.gi-quota-label { font-size: 11px; color: var(--color-text-tertiary, #9c958d); margin-left: 4px; }
.gi-quota-track {
  margin-top: 8px;
  height: 5px;
  border-radius: 999px;
  background: var(--color-bg-muted, #ece6dd);
  overflow: hidden;
}
.gi-quota-fill {
  height: 100%;
  border-radius: 999px;
  background: var(--color-primary, #3a5a6b);
  transition: width 450ms cubic-bezier(0.16, 1, 0.3, 1);
}
.gi-quota-fill.warn { background: var(--color-danger, #a85a4a); }
.gi-quota-foot {
  margin-top: 6px;
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--color-text-tertiary, #9c958d);
}
.gi-quota-overdue { color: var(--color-danger, #a85a4a); }
.gi-quota-ok { color: var(--color-success, #5d8a6b); }

/* —— 分类网格 —— */
.gi-cat-grid { display: flex; flex-wrap: wrap; gap: 6px; }
.gi-cat-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 10px;
  border-radius: 999px;
  border: 1px solid var(--color-border, #e8e3dc);
  background: var(--color-bg-elevated, #fff);
}
.gi-cat-name { font-size: 12px; color: var(--color-text, #2c2825); }
.gi-cat-count { font-size: 11px; color: var(--color-text-tertiary, #9c958d); font-family: var(--font-mono, monospace); }

/* —— 公告 —— */
.gi-announce { display: flex; flex-direction: column; gap: 4px; }
.gi-announce-item {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  padding: 5px 8px;
  border-left: 2px solid var(--color-border-strong, #d4cdc2);
  background: var(--color-bg-subtle, #f3efe9);
  border-radius: 0 var(--radius, 4px) var(--radius, 4px) 0;
}
.gi-announce-title {
  font-size: 12px;
  color: var(--color-text, #2c2825);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.gi-announce-time { flex-shrink: 0; font-size: 11px; color: var(--color-text-tertiary, #9c958d); font-family: var(--font-mono, monospace); }

/* —— 表格 —— */
.gi-table-wrap { overflow-x: auto; border: 1px solid var(--color-border, #e8e3dc); border-radius: var(--radius, 4px); }
.gi-table { width: 100%; border-collapse: collapse; font-size: 11px; }
.gi-table th {
  text-align: left;
  padding: 6px 8px;
  background: var(--color-bg-subtle, #f3efe9);
  color: var(--color-text-tertiary, #9c958d);
  font-weight: 500;
  white-space: nowrap;
  border-bottom: 1px solid var(--color-border, #e8e3dc);
}
.gi-table td {
  padding: 5px 8px;
  color: var(--color-text-secondary, #6b6560);
  border-bottom: 1px solid var(--color-divider, #ece6dd);
  white-space: nowrap;
}
.gi-table tr:last-child td { border-bottom: none; }
.gi-table td.mono { font-family: var(--font-mono, monospace); font-size: 10.5px; }
.gi-bt-title {
  max-width: 180px;
  overflow: hidden;
  text-overflow: ellipsis;
  color: var(--color-text, #2c2825);
}

/* 借阅表：状态徽章 */
.gi-status {
  display: inline-block;
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 10.5px;
  line-height: 1.6;
}
.gi-status.st-overdue { color: #a85a4a; background: rgba(168, 90, 74, 0.13); font-weight: 600; }
.gi-status.st-pickup { color: #3a5a6b; background: rgba(58, 90, 107, 0.12); }
.gi-status.st-active { color: #5d8a6b; background: rgba(93, 138, 107, 0.13); }
.gi-status.st-pending { color: #a8843c; background: rgba(196, 144, 74, 0.14); }
.gi-status.st-done { color: var(--color-text-tertiary, #9c958d); background: var(--color-bg-muted, #ece6dd); }
.gi-status.st-default { color: var(--color-text-secondary, #6b6560); background: var(--color-bg-subtle, #f3efe9); }
/* 借阅表：时间分色 */
.gi-table td.due-overdue { color: #a85a4a; font-weight: 600; }
.gi-table td.due-soon { color: #a8843c; }

/* 写操作结果：逐项列表 */
.gi-op-result { display: flex; flex-direction: column; gap: 3px; }
.gi-op-item {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 4px 8px;
  border-radius: var(--radius, 4px);
  background: var(--color-bg-subtle, #f3efe9);
  font-size: 11.5px;
}
.gi-op-dot {
  flex-shrink: 0;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--color-success, #5d8a6b);
  align-self: center;
}
.gi-op-dot.fail { background: var(--color-danger, #a85a4a); }
.gi-op-title {
  font-family: var(--font-mono, monospace);
  color: var(--color-text, #2c2825);
  flex-shrink: 0;
}
.gi-op-item.fail .gi-op-title { color: var(--color-danger, #a85a4a); }
.gi-op-msg {
  color: var(--color-text-secondary, #6b6560);
  text-align: right;
  flex: 1;
  word-break: break-all;
}
.gi-op-item.fail .gi-op-msg { color: var(--color-danger, #a85a4a); }

/* —— 统计看板 —— */
.gi-stats { display: flex; flex-direction: column; gap: 10px; }
/* —— 通用数据分析结果 —— */
.gi-analytics { display: flex; flex-direction: column; gap: 8px; }
.gi-analytics-head { display: flex; align-items: baseline; flex-wrap: wrap; gap: 6px 10px; }
.gi-analytics-title { font-size: 12px; font-weight: 600; color: var(--color-text, #2c2825); }
.gi-analytics-note { font-size: 11px; line-height: 1.5; color: var(--color-text-tertiary, #9c958d); }
.gi-analytics-trunc { font-size: 11px; color: var(--color-text-tertiary, #9c958d); text-align: right; }
.gi-stats-kpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(84px, 1fr)); gap: 8px; }
.gi-kpi {
  padding: 8px 10px;
  border: 1px solid var(--color-border, #e8e3dc);
  border-radius: var(--radius, 4px);
  background: var(--color-bg-elevated, #fff);
}
.gi-kpi-value {
  font-size: 16px;
  font-weight: 600;
  color: var(--color-primary, #3a5a6b);
  font-family: var(--font-mono, monospace);
  line-height: 1.3;
}
.gi-kpi-label { font-size: 11px; color: var(--color-text-tertiary, #9c958d); margin-top: 2px; }

/* —— 兜底 & 空态 —— */
.gi-fallback pre {
  margin: 0;
  padding: 8px;
  border-radius: var(--radius, 4px);
  background: var(--color-bg-subtle, #f3efe9);
  font-size: 11px;
  color: var(--color-text-secondary, #6b6560);
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 260px;
  overflow: auto;
}
.gi-empty {
  padding: 10px;
  text-align: center;
  font-size: 11px;
  color: var(--color-text-tertiary, #9c958d);
}
</style>
