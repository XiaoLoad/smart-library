<template>
  <div ref="pageRef" class="page booklist-page">
    <!-- 与其他页面统一的刊头：沿用全局 .page-header 字号与间距 -->
    <header class="page-header bl-head">
      <div class="bl-head-copy">
        <span class="eyebrow">书单 · READING LISTS</span>
        <h1>我的书单</h1>
        <p class="desc">把想读的书排成一条线，按自己的节奏读完。</p>
      </div>
      <div class="bl-head-actions">
        <button type="button" class="bl-btn" @click="formVisible = true">
          <AppIcon name="plus" :size="15" />新建书单
        </button>
        <button type="button" class="bl-btn pri" @click="aiVisible = true">
          <AppIcon name="sparkles" :size="15" />AI 生成书单
        </button>
      </div>
    </header>

    <section v-if="lists.length" class="bl-overview">
      <div class="bl-stat">
        <span class="bl-stat-num">{{ lists.length }}</span>
        <span class="bl-stat-label">全部书单<em>ALL LISTS</em></span>
      </div>
      <div class="bl-stat">
        <span class="bl-stat-num">{{ readingLists }}</span>
        <span class="bl-stat-label">在读书单<em>READING</em></span>
      </div>
      <div class="bl-stat">
        <span class="bl-stat-num">{{ doneLists }}</span>
        <span class="bl-stat-label">已读完书单<em>FINISHED</em></span>
      </div>
      <div class="bl-overview-note">
        <AppIcon name="bookmark" :size="16" />
        <span>阅读进度按借阅历史自动统计：已归还的图书计为已读完，无需手动打卡。</span>
      </div>
    </section>

    <div v-if="lists.length" class="bl-toolbar">
      <div class="bl-tabs" role="tablist" aria-label="筛选书单">
        <button
          v-for="t in tabs"
          :key="t.value"
          type="button"
          class="bl-tab"
          :class="{ active: tab === t.value }"
          role="tab"
          :aria-selected="tab === t.value"
          @click="tab = t.value"
        >
          <span>{{ t.label }}</span>
          <span class="bl-tab-count">{{ t.count }}</span>
        </button>
      </div>
      <span class="bl-result-count">共 {{ filtered.length }} 份书单</span>
    </div>

    <div v-if="loading && !lists.length" class="bl-skeleton-grid">
      <div v-for="i in 3" :key="i" class="bl-skeleton">
        <span class="bl-skeleton-cover"></span>
        <span class="bl-skeleton-line w60"></span>
        <span class="bl-skeleton-line w80"></span>
        <span class="bl-skeleton-line w40"></span>
      </div>
    </div>

    <div v-else-if="filtered.length" class="bl-grid">
      <BookListCard v-for="item in filtered" :key="item.id" :item="item" @open="openList" />
    </div>

    <div v-else-if="!lists.length" class="bl-empty">
      <div class="bl-empty-visual" aria-hidden="true">
        <span class="bl-empty-book b1">阅</span>
        <span class="bl-empty-book b2">读</span>
        <span class="bl-empty-book b3">书</span>
      </div>
      <span class="eyebrow">START YOUR FIRST LIST</span>
      <h2>从一份书单开始</h2>
      <p>新建自己的书单，或者让 AI 根据你的借阅记录生成一份带导读和阅读线的推荐书单。</p>
      <div class="bl-empty-actions">
        <button type="button" class="bl-btn" @click="formVisible = true">新建书单</button>
        <button type="button" class="bl-btn pri" @click="aiVisible = true">AI 生成书单</button>
      </div>
    </div>

    <div v-else class="bl-empty is-filter">
      <span class="eyebrow">NO LISTS HERE</span>
      <p>当前筛选下暂无书单，换个分类看看。</p>
      <button type="button" class="bl-btn" @click="tab = 'all'">查看全部书单</button>
    </div>

    <BookListFormDialog v-model="formVisible" mode="create" @saved="onCreated" />
    <AiBookListDialog v-model="aiVisible" />
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import BookListCard from './components/BookListCard.vue'
import BookListFormDialog from './components/BookListFormDialog.vue'
import AiBookListDialog from './components/AiBookListDialog.vue'
import { bookListApi } from '@/api'
import { useScrollRestore } from '@/composables/useScrollRestore'
import { useSnapshotRefresh } from '@/composables/useSnapshotRefresh'
import { prefetchThreeStage } from '@/three/core/useStage'
import { BOOK_LIST_SOURCE_AI } from '@/utils/bookList'

// 缓存名与路由 name 一致，keep-alive 与滚动恢复都依赖它
defineOptions({ name: 'MyBookLists' })

// 与 BookShelf3D 的 3D 启用宽度保持一致，窄屏不预取 three 分包
const SHELF_MIN_WIDTH = 1180
const PREFETCH_IDLE_TIMEOUT = 1500

const route = useRoute()
const router = useRouter()
const pageRef = ref(null)
useScrollRestore(pageRef)

const lists = ref([])
const loading = ref(false)
const tab = ref('all')
const formVisible = ref(false)
const aiVisible = ref(false)

const TAB_DEFS = [
  { label: '全部', value: 'all' },
  { label: '自建', value: 'manual' },
  { label: 'AI 推荐', value: 'ai' },
  { label: '已完成', value: 'done' },
]

const isDone = (l) => l.bookCount > 0 && l.progressPercent >= 100

const filterByTab = (value) => {
  if (value === 'manual') return lists.value.filter((l) => l.source !== BOOK_LIST_SOURCE_AI)
  if (value === 'ai') return lists.value.filter((l) => l.source === BOOK_LIST_SOURCE_AI)
  if (value === 'done') return lists.value.filter(isDone)
  return lists.value
}

const tabs = computed(() =>
  TAB_DEFS.map((t) => ({ ...t, count: filterByTab(t.value).length }))
)
const filtered = computed(() => filterByTab(tab.value))
const readingLists = computed(() => lists.value.filter((l) => l.readingCount > 0).length)
const doneLists = computed(() => lists.value.filter(isDone).length)

const fetchSnapshot = async () => {
  loading.value = true
  try {
    return { lists: (await bookListApi.list()) || [] }
  } finally {
    loading.value = false
  }
}

const applySnapshot = (snap) => {
  lists.value = snap.lists
}

const { reload } = useSnapshotRefresh({ fetch: fetchSnapshot, apply: applySnapshot })

// 列表页空闲时预热详情页 3D 书架的分包，点击卡片时再兜底触发一次
const prefetchShelf = () => {
  prefetchThreeStage({
    load: () => import('@/three/scenes/booklistShelf/index.js'),
    minWidth: SHELF_MIN_WIDTH,
  })
}

const schedulePrefetchShelf = () => {
  if (typeof window.requestIdleCallback === 'function') {
    window.requestIdleCallback(prefetchShelf, { timeout: PREFETCH_IDLE_TIMEOUT })
  } else {
    window.setTimeout(prefetchShelf, 0)
  }
}

const openList = (item) => {
  if (item?.id == null) return
  prefetchShelf()
  router.push(`/booklist/${item.id}`)
}

const onCreated = (detail) => {
  reload()
  if (detail?.id != null) router.push(`/booklist/${detail.id}`)
}

onMounted(async () => {
  try {
    await reload()
  } catch {
    // 拦截器已提示
  }
  schedulePrefetchShelf()
  if (route.query.ai === '1') {
    aiVisible.value = true
    router.replace({ path: '/booklist' })
  }
})
</script>

<style scoped>
.booklist-page {
  max-width: var(--content-max-width);
  margin: 0 auto;
  padding: var(--space-6) var(--space-6) var(--space-8);
}
.bl-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-5);
}
.bl-head-copy {
  min-width: 0;
}
.bl-head-actions {
  flex-shrink: 0;
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding-bottom: var(--space-1);
}
.bl-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 38px;
  padding: 0 var(--space-4);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-pill);
  background: var(--color-bg-elevated);
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-small);
  cursor: pointer;
  transition: border-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft), background-color var(--duration-fast) var(--ease-soft),
    transform var(--duration-fast) var(--ease-soft);
}
.bl-btn:hover {
  border-color: var(--color-primary);
  color: var(--color-primary);
  transform: translateY(-1px);
}
.bl-btn.pri {
  border-color: var(--color-primary);
  background: var(--color-primary);
  color: var(--color-text-inverse);
}
.bl-btn.pri:hover {
  background: var(--color-primary-hover);
  border-color: var(--color-primary-hover);
  color: var(--color-text-inverse);
}

/* 书架概览：细线分栏，延续账本式排版 */
.bl-overview {
  display: flex;
  align-items: stretch;
  gap: var(--space-5);
  padding: var(--space-4) var(--space-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-elevated);
  box-shadow: var(--shadow-sm);
}
.bl-stat {
  display: flex;
  align-items: baseline;
  gap: var(--space-3);
  padding-right: var(--space-5);
  border-right: 1px solid var(--color-divider);
}
.bl-stat-num {
  font-family: var(--font-serif);
  font-size: var(--fs-h1);
  line-height: 1;
  color: var(--color-primary);
  font-variant-numeric: tabular-nums;
}
.bl-stat-label {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: var(--fs-small);
  color: var(--color-text-secondary);
  white-space: nowrap;
}
.bl-stat-label em {
  font-style: normal;
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.12em;
  color: var(--color-text-tertiary);
}
.bl-overview-note {
  flex: 1;
  min-width: 180px;
  display: flex;
  align-items: center;
  gap: var(--space-2);
  color: var(--color-text-tertiary);
  font-size: var(--fs-caption);
  line-height: 1.6;
}

/* 筛选工具条 */
.bl-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  margin: var(--space-5) 0 var(--space-4);
  border-bottom: 1px solid var(--color-divider);
}
.bl-tabs {
  display: flex;
  gap: var(--space-1);
  margin-bottom: -1px;
}
.bl-tab {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  padding: var(--space-2) var(--space-3);
  border: none;
  border-bottom: 2px solid transparent;
  background: none;
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-small);
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft),
    border-color var(--duration-fast) var(--ease-soft);
}
.bl-tab:hover {
  color: var(--color-primary);
}
.bl-tab.active {
  border-bottom-color: var(--color-primary);
  color: var(--color-primary);
  font-weight: 500;
}
.bl-tab-count {
  min-width: 18px;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-subtle);
  color: var(--color-text-tertiary);
  font-family: var(--font-mono);
  font-size: 11px;
  line-height: 18px;
  text-align: center;
}
.bl-tab.active .bl-tab-count {
  background: var(--color-primary-light);
  color: var(--color-primary);
}
.bl-result-count {
  padding-bottom: var(--space-2);
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
  white-space: nowrap;
}

.bl-grid,
.bl-skeleton-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: var(--space-5) var(--space-4);
}
.bl-skeleton {
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-elevated);
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
.bl-skeleton-cover {
  height: 150px;
  border-radius: var(--radius-md);
  background: var(--color-bg-muted);
}
.bl-skeleton-line {
  height: 12px;
  border-radius: var(--radius-sm);
  background: var(--color-bg-subtle);
}
.bl-skeleton-line.w60 { width: 60%; }
.bl-skeleton-line.w80 { width: 80%; }
.bl-skeleton-line.w40 { width: 40%; }

/* 空态：三本叠放的小书 */
.bl-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: var(--space-8) var(--space-4) var(--space-7);
  text-align: center;
  color: var(--color-text-secondary);
}
.bl-empty-visual {
  position: relative;
  width: 128px;
  height: 104px;
  margin-bottom: var(--space-5);
}
.bl-empty-book {
  position: absolute;
  bottom: 0;
  left: 50%;
  width: 54px;
  height: 76px;
  margin-left: -27px;
  display: grid;
  place-items: center;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-bg-elevated);
  box-shadow: var(--shadow-md);
  font-family: var(--font-serif);
  font-size: 22px;
  color: var(--color-primary);
}
.bl-empty-book.b1 { transform: translateX(-40px) rotate(-10deg); background: var(--color-bg-subtle); }
.bl-empty-book.b2 { transform: translateY(-8px); z-index: 2; }
.bl-empty-book.b3 { transform: translateX(40px) rotate(10deg); background: var(--color-secondary-light); color: var(--color-secondary); }
.bl-empty h2 {
  margin: var(--space-2) 0 var(--space-2);
  font-size: var(--fs-h2);
  color: var(--color-text);
}
.bl-empty p {
  max-width: 32em;
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.8;
}
.bl-empty-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: var(--space-2);
  margin-top: var(--space-5);
}
.bl-empty.is-filter {
  padding: var(--space-6) 0;
}
.bl-empty.is-filter p {
  margin-top: var(--space-2);
}
.bl-empty.is-filter .bl-btn {
  margin-top: var(--space-4);
}
@media (max-width: 900px) {
  .bl-overview {
    flex-wrap: wrap;
    gap: var(--space-3) var(--space-4);
  }
  .bl-stat {
    padding-right: var(--space-4);
  }
  .bl-overview-note {
    flex-basis: 100%;
  }
}
@media (max-width: 768px) {
  .booklist-page {
    padding: var(--space-4) var(--space-3) var(--space-6);
  }
  .bl-head {
    flex-direction: column;
    align-items: flex-start;
    gap: var(--space-3);
  }
  .bl-head-actions {
    padding-bottom: 0;
  }
  .bl-toolbar {
    flex-direction: column;
    align-items: flex-start;
    gap: 0;
  }
  .bl-tabs {
    width: 100%;
    overflow-x: auto;
  }
  .bl-result-count {
    display: none;
  }
}
</style>
