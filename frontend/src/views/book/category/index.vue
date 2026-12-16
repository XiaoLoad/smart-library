<template>
  <div ref="pageRef" class="page category-page">
    <PageHeader title="图书分类" description="馆藏分类的层级、编码与启用状态，在此统一维护。">
      <template #meta>
        <div class="cate-stats" aria-label="分类统计">
          <span class="cate-stat"><b>{{ display.total }}</b>个分类</span>
          <span class="cate-stat"><b>{{ display.maxLevel }}</b>最深层级</span>
          <span class="cate-stat" :class="{ 'is-danger': stats.off > 0 }"><b>{{ display.off }}</b>停用</span>
          <span class="cate-stat"><b>{{ display.books }}</b>藏书（册）</span>
        </div>
      </template>
      <template #actions>
        <el-button type="primary" class="add-root" @click="openAddRoot">
          <span class="add-root-inner">
            <AppIcon name="plus" :size="15" />
            <span>新增根分类</span>
          </span>
        </el-button>
      </template>
    </PageHeader>

    <!-- 工作区：左侧分类目次，右侧编目档案（窄屏改为滑出抽屉） -->
    <div class="workspace">
      <CategoryTree />
      <CategoryInspector />
    </div>

    <div
      class="inspector-mask"
      :class="{ 'is-visible': inspectorOpen }"
      aria-hidden="true"
      @click="inspectorOpen = false"
    ></div>

    <CategoryFormDialog />
  </div>
</template>

<script setup>
import { ref, reactive, watch, nextTick, onMounted, onBeforeUnmount, provide } from 'vue'
import gsap from 'gsap'
import AppIcon from '@/components/AppIcon.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useScrollRestore } from '@/composables/useScrollRestore'
import { useCategoryCatalog, CategoryCatalogKey } from './useCategoryCatalog'
import CategoryTree from './CategoryTree.vue'
import CategoryInspector from './CategoryInspector.vue'
import CategoryFormDialog from './CategoryFormDialog.vue'

// 缓存名与路由 name 一致，keep-alive 与滚动恢复都依赖它
defineOptions({ name: 'BookCategory' })

const pageRef = ref(null)
useScrollRestore(pageRef)

const catalog = useCategoryCatalog()
provide(CategoryCatalogKey, catalog)
const { load, stats, openAddRoot, inspectorOpen } = catalog

const reduceMotion =
  typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

/* ---------- 统计数字滚动 ---------- */
const STAT_TWEEN_DURATION = 0.7
const STAT_KEYS = ['total', 'maxLevel', 'off', 'books']
const display = reactive({ total: 0, maxLevel: 0, off: 0, books: 0 })
let statTweens = []

watch(
  stats,
  (s) => {
    statTweens.forEach((t) => t.kill())
    statTweens = []
    if (reduceMotion) {
      STAT_KEYS.forEach((key) => {
        display[key] = s[key]
      })
      return
    }
    STAT_KEYS.forEach((key) => {
      const proxy = { v: display[key] }
      const tween = gsap.to(proxy, {
        v: s[key],
        duration: STAT_TWEEN_DURATION,
        ease: 'power2.out',
        onUpdate: () => {
          display[key] = Math.round(proxy.v)
        },
      })
      statTweens.push(tween)
    })
  },
  { immediate: true },
)

/* ---------- 首屏编排：等数据落位后播放入场，避免被加载遮罩吞掉 ---------- */
let introCtx = null
const playIntro = () => {
  if (reduceMotion || !pageRef.value) return
  introCtx = gsap.context(() => {
    const tl = gsap.timeline({ defaults: { ease: 'power3.out' } })
    tl.from('.c-page-header__title', {
      autoAlpha: 0, y: 18, duration: 0.6, clearProps: 'transform,opacity,visibility',
    })
      .from('.c-page-header__desc, .c-page-header__side', {
        autoAlpha: 0, y: 10, duration: 0.45, clearProps: 'transform,opacity,visibility',
      }, '-=0.35')
      .from('.catalog-panel', {
        autoAlpha: 0, y: 14, duration: 0.55, clearProps: 'transform,opacity,visibility',
      }, '-=0.3')
      .from('.inspector', {
        autoAlpha: 0, duration: 0.5, clearProps: 'opacity,visibility',
      }, '-=0.4')
  }, pageRef.value)
}

onMounted(async () => {
  await load()
  await nextTick()
  playIntro()
})

onBeforeUnmount(() => {
  introCtx?.revert()
  statTweens.forEach((t) => t.kill())
})
</script>

<style scoped>
.category-page {
  --cate-indent: 28px;
  display: flex;
  flex-direction: column;
  height: calc(100vh - var(--header-height));
  padding-bottom: var(--space-5);
}

/* ===== 页头统计（随数据滚动的中文统计条） ===== */
.cate-stats {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: var(--space-2) var(--space-4);
}

.cate-stat {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
  white-space: nowrap;
}

.cate-stat b {
  font-family: var(--font-serif);
  font-size: 1.35rem;
  font-weight: 600;
  line-height: 1;
  color: var(--color-text);
  font-variant-numeric: tabular-nums;
}

.cate-stat.is-danger b {
  color: var(--color-danger);
}

.add-root {
  height: 36px;
  padding: 0 14px;
  transition: transform var(--duration-fast) var(--ease-soft),
    box-shadow var(--duration-fast) var(--ease-soft),
    background-color var(--duration) var(--ease-soft), border-color var(--duration) var(--ease-soft);
}

.add-root:hover {
  transform: translateY(-1px);
  box-shadow: var(--shadow-sm);
}

.add-root:active {
  transform: translateY(0) scale(0.98);
}

.add-root-inner {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

/* ===== 工作区 ===== */
.workspace {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: var(--space-5);
}

/* ===== 窄屏遮罩 ===== */
.inspector-mask {
  display: none;
}

@media (max-width: 1400px) {
  .workspace {
    grid-template-columns: minmax(0, 1fr) 320px;
  }
}

@media (max-width: 1240px) {
  .workspace {
    grid-template-columns: minmax(0, 1fr);
  }

  .inspector-mask {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 40;
    background: var(--el-mask-color);
    backdrop-filter: blur(2px);
    opacity: 0;
    pointer-events: none;
    transition: opacity var(--duration) var(--ease-soft);
  }

  .inspector-mask.is-visible {
    opacity: 1;
    pointer-events: auto;
  }
}

@media (max-width: 960px) {
  .category-page {
    height: auto;
    min-height: calc(100vh - var(--header-height));
  }

  .workspace {
    flex: none;
  }
}

@media (max-width: 640px) {
  .category-page {
    --cate-indent: 22px;
  }

  .cate-stat b {
    font-size: 1.15rem;
  }
}
</style>
