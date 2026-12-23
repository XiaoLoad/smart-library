<template>
  <div class="page bl-detail-page">
    <div class="bl-topbar">
      <button type="button" class="bl-back" @click="goBack">
        <span aria-hidden="true">←</span> {{ backLabel }}
      </button>
      <div v-if="detail" class="bl-top-actions">
        <el-button size="small" @click="openEdit">编辑</el-button>
        <el-button size="small" @click="openPicker()">添加图书</el-button>
        <el-button size="small" :type="editing ? 'primary' : 'default'" @click="toggleEdit">
          {{ editing ? '完成管理' : '管理书目' }}
        </el-button>
        <el-button size="small" type="danger" plain @click="removeList">删除</el-button>
      </div>
    </div>

    <div v-if="loading" class="bl-state">
      <el-icon class="is-loading"><Loading /></el-icon>
      <span>正在整理书单…</span>
    </div>

    <div v-else-if="!detail" class="bl-state">
      <span class="bl-state-mark">∅</span>
      <p>书单不存在，或你无权查看</p>
      <el-button text type="primary" @click="goBack">{{ fallbackBackLabel }}</el-button>
    </div>

    <template v-else>
      <!-- 顶部主题 Hero：以书单封面做氛围底图 + 右侧封面扇面 -->
      <BookListHero :detail="detail" @next="scrollToNext" @select-book="openBookById" />

      <p v-if="editing" class="bl-edit-banner">
        管理模式：可上移 / 下移调整阅读顺序、向阶段添加图书或移出书目；完成后点击右上角「完成管理」。
      </p>

      <div class="bl-layout">
        <aside class="bl-aside">
          <BookListGuide :detail="detail" />
        </aside>

        <main class="bl-main">
          <div class="bl-line-head">
            <div>
              <span class="eyebrow">阅读线</span>
              <h2>按顺序读下去</h2>
            </div>
            <span class="bl-line-count">
              共 {{ detail.totalCount || 0 }} 本 · {{ (detail.stages || []).length }} 个阶段
            </span>
          </div>

          <nav v-if="(detail.stages || []).length > 1" class="bl-stage-nav" aria-label="阶段导航">
            <button
              v-for="(stage, si) in detail.stages"
              :key="stage.id || si"
              type="button"
              class="bl-stage-chip"
              @click="scrollToStage(stage, si)"
            >
              <span class="bl-stage-chip-no">{{ String(si + 1).padStart(2, '0') }}</span>
              <span class="bl-stage-chip-name">{{ stage.name || `第 ${si + 1} 阶段` }}</span>
              <span class="bl-stage-chip-count">{{ (stage.items || []).length }}</span>
            </button>
          </nav>

          <ReadingLine
            :stages="detail.stages || []"
            :editing="editing"
            :busy="busy"
            :next-item-id="detail.nextItemId"
            :can-borrow="canBorrow"
            :borrow-item-id="borrowItemId"
            @detail="openBook"
            @borrow="borrow"
            @borrow-list="router.push('/borrow/list')"
            @remove="removeItem"
            @move="moveItem"
            @add="openPicker"
          />
        </main>
      </div>
    </template>

    <BookListFormDialog v-model="editVisible" mode="edit" :list="detail" @saved="onEdited" />
    <BookPickerDialog
      v-model="pickerVisible"
      :book-list-id="detail?.id"
      :stage-id="pickerStageId"
      :existing-book-ids="existingBookIds"
      @added="loadDetail"
    />
    <BorrowCodeDialog
      v-model="codeVisible"
      :borrowNo="codeData.borrowNo"
      :pickupDeadline="codeData.pickupDeadline"
      :bookTitle="codeData.bookTitle"
      :qrPayload="codeData.qrPayload"
      mode="success"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Loading } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bookListApi, borrowApi } from '@/api'
import { useBookEntryStore, ENTRY_SOURCES, AI_ENTRY_SOURCES } from '@/stores/bookEntry'
import BookListHero from './components/BookListHero.vue'
import BookListGuide from './components/BookListGuide.vue'
import ReadingLine from './components/ReadingLine.vue'
import BookListFormDialog from './components/BookListFormDialog.vue'
import BookPickerDialog from './components/BookPickerDialog.vue'
import BorrowCodeDialog from '@/components/BorrowCodeDialog.vue'

defineOptions({ name: 'BookListDetail' })

const route = useRoute()
const router = useRouter()
const entryStore = useBookEntryStore()

const detail = ref(null)
const loading = ref(true)
const editing = ref(false)
const busy = ref(false)
const editVisible = ref(false)
const pickerVisible = ref(false)
const pickerStageId = ref(null)
const quota = ref(null)
const borrowItemId = ref(null)
const codeVisible = ref(false)
const codeData = ref({ borrowNo: '', pickupDeadline: '', bookTitle: '', qrPayload: '' })

const canBorrow = computed(() => quota.value?.canBorrow !== false)
const existingBookIds = computed(() => {
  const ids = []
  for (const stage of detail.value?.stages || []) {
    for (const item of stage.items || []) ids.push(item.bookId)
  }
  return ids
})

const syncCrumbs = () => {
  const crumbs = route.meta.crumbs
  if (crumbs?.length) {
    crumbs[crumbs.length - 1].title = detail.value ? detail.value.title : '书单详情'
  }
  document.title = detail.value ? `${detail.value.title} · 智图` : '书单详情 · 智图'
}

const loadQuota = async () => {
  try {
    quota.value = await borrowApi.quota()
  } catch {
    // 额度获取失败不阻断书单展示，借阅时后端仍会校验
  }
}

const loadDetail = async () => {
  const id = route.params.id
  if (!id) return
  loading.value = true
  try {
    detail.value = await bookListApi.detail(id)
  } catch {
    detail.value = null
  } finally {
    loading.value = false
    syncCrumbs()
  }
}

// AI 来源（AI 助手页 / 悬浮球面板）打开本页时返回原路；从「我的书单」进入或直进仍回书单列表
const fromAi = computed(() => AI_ENTRY_SOURCES.has(entryStore.fromName))
const sourceTitle = computed(() => {
  if (!fromAi.value) return ''
  const from = entryStore.crumb
  if (from.title) return from.title
  if (entryStore.fromPath) {
    const target = router.resolve(entryStore.fromPath)
    const crumbs = target.meta?.crumbs
    const last = Array.isArray(crumbs) && crumbs.length ? crumbs[crumbs.length - 1] : null
    return last?.title || target.meta?.title || '原页面'
  }
  return 'AI 助手'
})
const backLabel = computed(() => (fromAi.value ? `返回${sourceTitle.value}` : '我的书单'))
const fallbackBackLabel = computed(() => (fromAi.value ? backLabel.value : '返回我的书单'))

const goBack = () => {
  if (fromAi.value) {
    // 有历史栈走 router.back() 原路返回（保留 AI 会话/页面状态）；无历史栈回退到登记的来源路径，
    // 由布局在离开详情页后按 AI_PANEL 来源自动展开悬浮球面板
    if (window.history.state?.back) {
      router.back()
      return
    }
    router.push(entryStore.fromPath || '/ai/chat')
    return
  }
  entryStore.leave()
  router.push('/booklist')
}

const openEdit = () => {
  editVisible.value = true
}

const onEdited = (saved) => {
  if (saved) detail.value = saved
  syncCrumbs()
}

const toggleEdit = () => {
  editing.value = !editing.value
}

const openPicker = (stageId) => {
  pickerStageId.value = stageId ?? detail.value?.stages?.[0]?.id ?? null
  pickerVisible.value = true
}

const openBook = (item) => {
  if (!item?.bookId || !detail.value?.id) return
  // 暂存当前入口来源（可能是 AI 助手/悬浮球），从图书详情返回本书单详情时恢复
  entryStore.stashBooklistEntry()
  entryStore.enter({
    fromName: ENTRY_SOURCES.BOOKLIST,
    fromPath: `/booklist/${detail.value.id}`,
  })
  router.push(`/book/detail/${item.bookId}`)
}

// 3D 书架点击回调：按 bookId 找到对应条目并复用图书详情跳转
const openBookById = (bookId) => {
  if (bookId == null || !detail.value) return
  for (const stage of detail.value.stages || []) {
    const item = (stage.items || []).find((i) => i.bookId === bookId)
    if (item) {
      openBook(item)
      return
    }
  }
}

const scrollToNext = () => {
  if (detail.value?.nextItemId == null) return
  const el = document.getElementById(`bl-item-${detail.value.nextItemId}`)
  el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

const scrollToStage = (stage, index) => {
  const key = stage?.id ?? index
  const el = document.getElementById(`bl-stage-${key}`)
  el?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

const orderPayload = (stages) => ({
  stages: stages.map((s) => ({
    stageId: s.id,
    name: s.name || '',
    goal: s.goal || '',
    itemIds: (s.items || []).map((i) => i.itemId),
  })),
})

const moveItem = async ({ stageIndex, itemIndex, dir }) => {
  if (busy.value || !detail.value) return
  const stage = detail.value.stages?.[stageIndex]
  const items = stage?.items || []
  const target = itemIndex + dir
  if (!stage || target < 0 || target >= items.length) return
  const swapped = [...items]
  const tmp = swapped[itemIndex]
  swapped[itemIndex] = swapped[target]
  swapped[target] = tmp
  const nextStages = detail.value.stages.map((s, idx) => (idx === stageIndex ? { ...s, items: swapped } : s))
  detail.value = { ...detail.value, stages: nextStages }
  busy.value = true
  try {
    detail.value = await bookListApi.reorder(detail.value.id, orderPayload(nextStages))
  } catch {
    await loadDetail()
  } finally {
    busy.value = false
  }
}

const removeItem = async (item) => {
  if (!detail.value || busy.value) return
  try {
    await ElMessageBox.confirm(`确定将《${item.title}》移出书单吗？`, '移出书单', {
      type: 'warning',
      confirmButtonText: '移出',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  busy.value = true
  try {
    await bookListApi.removeItem(detail.value.id, item.itemId)
    ElMessage.success('已移出书单')
    await loadDetail()
  } catch {
    // 拦截器已提示
  } finally {
    busy.value = false
  }
}

const removeList = async () => {
  if (!detail.value) return
  try {
    await ElMessageBox.confirm(`确定删除书单《${detail.value.title}》吗？删除后不可恢复。`, '删除书单', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await bookListApi.remove(detail.value.id)
    ElMessage.success('书单已删除')
    // 删除后主动去书单列表，不是原路返回：清掉本次入口来源，避免 AI_PANEL 来源被误判为返回而弹出悬浮球
    entryStore.leave()
    router.push('/booklist')
  } catch {
    // 拦截器已提示
  }
}

const borrow = async (item) => {
  if (!item || borrowItemId.value != null) return
  if (!(item.availableCount > 0)) {
    ElMessage.warning('这本书当前暂无可借册数')
    return
  }
  try {
    await ElMessageBox.confirm(`确认借阅《${item.title}》？借阅成功后请及时到馆取书。`, '借阅确认', {
      type: 'warning',
      confirmButtonText: '确认借阅',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  borrowItemId.value = item.itemId
  try {
    const res = await borrowApi.apply({ bookId: item.bookId })
    codeData.value = {
      borrowNo: res.borrowNo,
      pickupDeadline: res.pickupDeadline,
      bookTitle: item.title,
      qrPayload: res.qrPayload,
    }
    codeVisible.value = true
    ElMessage.success('借阅申请成功，请到馆取书')
    await Promise.all([loadDetail(), loadQuota()])
  } catch {
    // 拦截器已提示（额度已满/有逾期/库存不足等）
  } finally {
    borrowItemId.value = null
  }
}

watch(() => route.params.id, (id) => {
  if (id && route.name === 'BookListDetail') {
    editing.value = false
    loadDetail()
  }
})

onMounted(() => {
  loadDetail()
  loadQuota()
})
</script>

<style scoped>
/* 宽度与内边距交给全局 .page（与馆藏、借阅等页面保持一致），这里不再单独收窄 */
.bl-topbar {
  position: sticky;
  top: var(--header-height);
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  flex-wrap: wrap;
  margin: 0 calc(var(--space-2) * -1) var(--space-3);
  padding: var(--space-2) var(--space-2);
  border-bottom: 1px solid var(--color-divider);
  border-radius: var(--radius-md);
  background: color-mix(in srgb, var(--color-bg) 90%, transparent);
  backdrop-filter: blur(10px);
}
.bl-back {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: none;
  background: none;
  padding: var(--space-1) var(--space-2);
  border-radius: var(--radius-pill);
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-small);
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft), background-color var(--duration-fast) var(--ease-soft);
}
.bl-back:hover { color: var(--color-primary); background: var(--color-bg-subtle); }
.bl-top-actions { display: flex; flex-wrap: wrap; gap: var(--space-1); }
.bl-edit-banner {
  margin: var(--space-4) 0 0;
  padding: var(--space-2) var(--space-4);
  border: 1px solid color-mix(in srgb, var(--color-primary) 28%, var(--color-border));
  border-radius: var(--radius-md);
  background: var(--color-primary-light);
  color: var(--color-primary);
  font-size: var(--fs-caption);
  line-height: 1.65;
}
.bl-layout {
  display: grid;
  grid-template-columns: 310px minmax(0, 1fr);
  gap: var(--space-5);
  align-items: start;
  margin-top: var(--space-5);
}
.bl-aside {
  position: sticky;
  top: calc(var(--header-height) + 62px);
  max-height: calc(100vh - var(--header-height) - 84px);
  overflow-y: auto;
  padding-right: 2px;
}
.bl-main {
  min-width: 0;
}
.bl-line-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-3);
  margin-bottom: var(--space-3);
  padding-bottom: var(--space-3);
  border-bottom: 1px solid var(--color-border);
}
.bl-line-head h2 {
  margin: var(--space-1) 0 0;
  font-family: var(--font-serif);
  font-size: var(--fs-h2);
  font-weight: 600;
  color: var(--color-text);
}
.bl-line-count {
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
  white-space: nowrap;
}
.bl-stage-nav {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin-bottom: var(--space-4);
}
.bl-stage-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  padding: 4px 10px 4px 8px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-bg-elevated);
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: all var(--duration-fast) var(--ease-soft);
}
.bl-stage-chip:hover { border-color: var(--color-primary); background: var(--color-primary-light); color: var(--color-primary); }
.bl-stage-chip-no { font-family: var(--font-mono); font-size: 10px; color: var(--color-primary); }
.bl-stage-chip-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.bl-stage-chip-count {
  min-width: 16px;
  padding: 0 4px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-subtle);
  color: var(--color-text-tertiary);
  font-family: var(--font-mono);
  font-size: 10px;
  text-align: center;
}
.bl-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-3);
  padding: 96px 0;
  color: var(--color-text-tertiary);
  font-size: var(--fs-small);
}
.bl-state-mark {
  font-family: var(--font-serif);
  font-size: 56px;
  color: var(--color-border-strong);
  line-height: 1;
}
@media (max-width: 960px) {
  .bl-layout {
    grid-template-columns: 1fr;
  }
  .bl-aside {
    position: static;
    max-height: none;
    overflow: visible;
    padding-right: 0;
  }
}
@media (max-width: 768px) {
  .bl-topbar {
    position: static;
  }
}
</style>
