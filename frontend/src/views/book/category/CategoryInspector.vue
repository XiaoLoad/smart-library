<template>
  <aside class="inspector" :class="{ 'is-open': inspectorOpen }" aria-label="分类档案">
    <template v-if="selected">
      <header class="ins-head">
        <div class="ins-head-row">
          <span class="ins-heading">分类详情</span>
          <button type="button" class="ins-close" aria-label="关闭详情" @click="inspectorOpen = false">
            <AppIcon name="close" :size="16" />
          </button>
        </div>
      </header>

      <div class="ins-body">
        <div :key="selected.id" class="ins-content">
          <nav class="ins-path" aria-label="分类路径">
            <template v-for="(node, i) in selectedPath" :key="node.id">
              <template v-if="i < selectedPath.length - 1">
                <button type="button" class="path-crumb" @click="revealNode(node.id)">{{ node.categoryName }}</button>
                <span class="path-sep" aria-hidden="true">/</span>
              </template>
              <span v-else class="path-current" aria-current="page">{{ node.categoryName }}</span>
            </template>
          </nav>

          <div class="ins-title-wrap">
            <h2 class="ins-name">{{ selected.categoryName }}</h2>
          </div>

          <div class="ins-tags">
            <StatusTag
              :type="selected.status === 1 ? 'success' : 'muted'"
              :label="selected.status === 1 ? '启用中' : '已停用'"
            />
            <span class="code-tag">{{ selected.categoryCode }}</span>
            <span class="meta-tag">层级 L{{ selected.level }}</span>
            <span class="meta-tag">排序 {{ selected.sortOrder ?? 1 }}</span>
          </div>

          <!-- 馆藏：总数取「自身 + 全部子孙」，再拆出直属与子类 -->
          <section class="ins-section holdings">
            <div class="sec-head">
              <span class="sec-cn">馆藏图书</span>
              <span class="sec-en">含子分类</span>
            </div>
            <div class="holdings-row">
              <span class="holdings-num">{{ displayBookCount }}</span>
              <span class="holdings-unit">册</span>
              <span v-if="stats.books" class="holdings-pct">占全馆 {{ selectedShareText }}</span>
            </div>
            <div class="holdings-bar" aria-hidden="true">
              <span :style="{ width: selectedSharePct + '%' }"></span>
            </div>
            <div class="holdings-split">
              <span>直属 <b>{{ selectedDirectCount }}</b> 册</span>
              <span v-if="selectedChildren.length">子类 <b>{{ selectedChildSum }}</b> 册</span>
              <span>子分类 <b>{{ selectedChildren.length }}</b> 个</span>
            </div>
          </section>

          <!-- 启用状态 -->
          <section class="status-box" :class="{ 'is-off': selected.status === 0 }">
            <div class="status-copy">
              <StatusTag
                :type="selected.status === 1 ? 'success' : 'muted'"
                :label="selected.status === 1 ? '启用中' : '已停用'"
              />
              <span class="status-hint">{{ selectedStatusHint }}</span>
            </div>
            <el-tooltip
              :content="selectedBlockedBy ? `请先启用上级分类「${selectedBlockedBy}」` : ''"
              :disabled="!selectedBlockedBy || selected.status === 1"
              placement="top"
              effect="dark"
              :show-after="200"
            >
              <span class="switch-wrap">
                <el-switch
                  :model-value="selected.status"
                  :active-value="1"
                  :inactive-value="0"
                  :loading="statusBusyId === selected.id"
                  :disabled="!!selectedBlockedBy && selected.status === 0"
                  :aria-label="`${selected.categoryName} 启用状态`"
                  @change="onStatusChange(selected, $event)"
                />
              </span>
            </el-tooltip>
          </section>

          <!-- 下级分类：点击直接定位到目次对应行 -->
          <section class="ins-section children-sec">
            <div class="sec-head">
              <span class="sec-cn">下级分类</span>
              <span class="sec-en">共 {{ selectedChildren.length }} 个</span>
            </div>
            <ul v-if="selectedChildren.length" class="child-list">
              <li v-for="c in selectedChildren" :key="c.id">
                <button
                  type="button"
                  class="child-row"
                  :class="{ 'is-off': c.status === 0 }"
                  @click="revealNode(c.id)"
                >
                  <span class="child-main">
                    <span class="child-name">{{ c.categoryName }}</span>
                    <span class="child-code">{{ c.categoryCode }}</span>
                  </span>
                  <span class="child-count">{{ c.bookCount ?? 0 }}<i>册</i></span>
                  <i class="child-dot" :class="{ on: c.status === 1 }" aria-hidden="true"></i>
                </button>
              </li>
            </ul>
            <p v-else class="child-empty">尚未细分下级分类。</p>
          </section>
        </div>
      </div>

      <footer class="ins-foot">
        <el-tooltip :content="addChildTip" :disabled="!addChildBlocked" placement="top" effect="dark" :show-after="200">
          <span class="foot-grow">
            <button
              type="button"
              class="ins-btn ins-btn--primary foot-add"
              :disabled="addChildBlocked"
              @click="openAddChild(selected)"
            >
              <AppIcon name="plus" :size="14" />
              <span>新增子级</span>
            </button>
          </span>
        </el-tooltip>
        <button type="button" class="ins-btn" @click="openEdit(selected)">
          <AppIcon name="pencil" :size="14" />
          <span>编辑</span>
        </button>
        <el-tooltip :content="deleteTip" :disabled="!deleteBlocked" placement="top" effect="dark" :show-after="200">
          <span class="foot-del-wrap">
            <button
              type="button"
              class="ins-btn ins-btn--danger"
              :disabled="deleteBlocked"
              @click="onDelete(selected)"
            >
              <AppIcon name="trash" :size="14" />
              <span>删除</span>
            </button>
          </span>
        </el-tooltip>
      </footer>
    </template>

    <div v-else class="ins-empty">
      <p class="ins-empty-title">选择左侧分类</p>
      <p class="ins-empty-desc">查看藏书分布与下级分类，并进行编辑、停用或删除。</p>
    </div>
  </aside>
</template>

<script setup>
import { ref, watch, inject, onBeforeUnmount } from 'vue'
import gsap from 'gsap'
import AppIcon from '@/components/AppIcon.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { CategoryCatalogKey } from './useCategoryCatalog'

const {
  selected, selectedPath, selectedChildren,
  selectedSharePct, selectedShareText, selectedDirectCount, selectedChildSum,
  selectedBlockedBy, selectedStatusHint, stats, statusBusyId,
  inspectorOpen, revealNode, onStatusChange, onDelete, openAddChild, openEdit,
  addChildBlocked, addChildTip, deleteBlocked, deleteTip,
} = inject(CategoryCatalogKey)

const COUNT_DURATION = 0.55
const reduceMotion =
  typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
const displayBookCount = ref(0)
let countTween = null

watch(
  () => selected.value?.bookCount ?? 0,
  (value) => {
    const target = Number(value) || 0
    if (reduceMotion) {
      displayBookCount.value = target
      return
    }
    const proxy = { v: displayBookCount.value }
    countTween?.kill()
    countTween = gsap.to(proxy, {
      v: target,
      duration: COUNT_DURATION,
      ease: 'power2.out',
      onUpdate: () => {
        displayBookCount.value = Math.round(proxy.v)
      },
    })
  },
  { immediate: true },
)

onBeforeUnmount(() => countTween?.kill())
</script>

<style scoped>
.inspector {
  position: relative;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--color-bg-elevated);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  overflow: hidden;
}

/* ===== 卡片头 ===== */
.ins-head {
  flex-shrink: 0;
  padding: 14px 18px 12px;
  border-bottom: 1px solid var(--color-divider);
}

.ins-head-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ins-heading {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-secondary);
}

.ins-close {
  display: none;
  width: 28px;
  height: 28px;
  align-items: center;
  justify-content: center;
  margin-right: -4px;
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--color-text-secondary);
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft), background-color var(--duration-fast) var(--ease-soft);
}

.ins-close:hover {
  color: var(--color-text);
  background: var(--color-bg-subtle);
}

.ins-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 16px 18px;
  scrollbar-gutter: stable;
}

.ins-content {
  animation: ins-in 0.34s var(--ease-out) both;
}

@keyframes ins-in {
  from { opacity: 0; transform: translateY(8px); }
  to { opacity: 1; transform: translateY(0); }
}

/* ===== 路径与标题 ===== */
.ins-path {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  font-size: 11.5px;
  line-height: 1.5;
  color: var(--color-text-tertiary);
}

.path-crumb {
  padding: 0;
  border: none;
  background: none;
  font-family: inherit;
  font-size: inherit;
  color: var(--color-text-tertiary);
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft);
}

.path-crumb:hover {
  color: var(--color-primary);
}

.path-sep {
  opacity: 0.6;
}

.path-current {
  color: var(--color-text-secondary);
  font-weight: 500;
}

.ins-title-wrap {
  padding: 6px 0 4px;
}

.ins-name {
  margin: 0;
  font-family: var(--font-serif);
  font-size: clamp(1.35rem, 1.7vw, 1.6rem);
  font-weight: 600;
  line-height: 1.28;
  letter-spacing: -0.02em;
  color: var(--color-text);
  word-break: break-word;
}

.ins-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
  margin-top: 6px;
}

.code-tag {
  padding: 2px 7px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-bg);
  font-family: var(--font-mono);
  font-size: 10.5px;
  letter-spacing: 0.08em;
  color: var(--color-text-secondary);
}

.meta-tag {
  font-size: 11px;
  color: var(--color-text-tertiary);
  white-space: nowrap;
}

/* ===== 通用小节 ===== */
.ins-section {
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px solid var(--color-divider);
}

.sec-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 10px;
}

.sec-cn {
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--color-text-secondary);
}

.sec-en {
  font-size: 11px;
  color: var(--color-text-tertiary);
}

/* ===== 馆藏数字 ===== */
.holdings-row {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.holdings-num {
  font-family: var(--font-serif);
  font-size: 2.6rem;
  font-weight: 600;
  line-height: 1;
  letter-spacing: -0.03em;
  color: var(--color-text);
  font-variant-numeric: tabular-nums;
}

.holdings-unit {
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}

.holdings-pct {
  margin-left: auto;
  padding: 3px 8px;
  border-radius: var(--radius-pill);
  background: var(--color-primary-light);
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.04em;
  color: var(--color-primary);
  white-space: nowrap;
}

.holdings-bar {
  height: 4px;
  margin-top: 10px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  overflow: hidden;
}

.holdings-bar span {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: linear-gradient(
    90deg,
    var(--color-primary),
    color-mix(in srgb, var(--color-primary) 55%, var(--color-secondary))
  );
  transform-origin: left center;
  animation: bar-grow 0.7s var(--ease-out) both;
}

@keyframes bar-grow {
  from { transform: scaleX(0); }
  to { transform: scaleX(1); }
}

.holdings-split {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  margin-top: 9px;
  font-size: 11px;
  color: var(--color-text-tertiary);
}

.holdings-split b {
  font-family: var(--font-serif);
  font-size: 12.5px;
  font-weight: 600;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

/* ===== 状态盒 ===== */
.status-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 16px;
  padding: 10px 12px;
  border-left: 2px solid var(--color-secondary);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
  transition: border-color var(--duration) var(--ease-soft);
}

.status-box.is-off {
  border-left-color: var(--color-border-strong);
}

.status-copy {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.status-hint {
  font-size: 11px;
  line-height: 1.5;
  color: var(--color-text-tertiary);
}

.switch-wrap {
  flex-shrink: 0;
  display: inline-flex;
}

/* ===== 下级分类 ===== */
.children-sec {
  padding-bottom: 4px;
}

.child-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.child-row {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  background: var(--color-bg);
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition: background-color var(--duration-fast) var(--ease-soft),
    border-color var(--duration-fast) var(--ease-soft), transform var(--duration-fast) var(--ease-out);
}

.child-row:hover {
  background: var(--color-bg-subtle);
  border-color: var(--color-border);
  transform: translateX(2px);
}

.child-row:focus-visible,
.path-crumb:focus-visible,
.ins-close:focus-visible,
.ins-btn:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.child-main {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.child-name {
  min-width: 0;
  font-size: 13px;
  font-weight: 500;
  color: var(--color-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.child-code {
  flex-shrink: 0;
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.06em;
  color: var(--color-text-tertiary);
}

.child-count {
  flex-shrink: 0;
  font-family: var(--font-serif);
  font-size: 13px;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.child-count i {
  margin-left: 2px;
  font-family: var(--font-sans);
  font-style: normal;
  font-size: 10px;
  color: var(--color-text-tertiary);
}

.child-dot {
  flex-shrink: 0;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  border: 1px solid var(--color-border-strong);
  background: transparent;
}

.child-dot.on {
  border-color: var(--color-secondary);
  background: var(--color-secondary);
}

.child-row.is-off .child-name,
.child-row.is-off .child-count {
  color: var(--color-text-tertiary);
}

.child-empty {
  margin: 0;
  padding: 4px 0 6px;
  font-size: 12px;
  color: var(--color-text-tertiary);
}

/* ===== 底部操作 ===== */
.ins-foot {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 16px;
  border-top: 1px solid var(--color-divider);
  background: var(--color-bg-elevated);
}

.foot-grow {
  flex: 1;
  display: flex;
}

.foot-del-wrap {
  display: inline-flex;
}

.ins-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  height: 36px;
  padding: 0 12px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-md);
  background: transparent;
  font-family: inherit;
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--color-text-secondary);
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft),
    border-color var(--duration-fast) var(--ease-soft),
    background-color var(--duration-fast) var(--ease-soft), transform var(--duration-fast) var(--ease-soft);
}

.ins-btn:hover:not(:disabled) {
  color: var(--color-primary);
  border-color: var(--color-primary);
  background: var(--color-primary-light);
}

.ins-btn:active:not(:disabled) {
  transform: scale(0.97);
}

.ins-btn:disabled {
  opacity: 0.42;
  cursor: not-allowed;
}

.ins-btn--primary {
  border-color: var(--color-primary);
  background: var(--color-primary);
  color: var(--color-text-inverse);
}

.ins-btn--primary:hover:not(:disabled) {
  border-color: var(--color-primary-hover);
  background: var(--color-primary-hover);
  color: var(--color-text-inverse);
}

.ins-btn--primary:disabled {
  border-color: transparent;
  background: var(--color-bg-muted);
  color: var(--color-text-tertiary);
  opacity: 1;
}

.ins-btn--danger {
  padding: 0 10px;
  border-color: transparent;
  color: var(--color-danger);
}

.ins-btn--danger:hover:not(:disabled) {
  color: var(--color-danger);
  border-color: transparent;
  background: color-mix(in srgb, var(--color-danger) 10%, transparent);
}

/* ===== 空档案 ===== */
.ins-empty {
  flex: 1;
  min-height: 260px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 32px 24px;
  text-align: center;
}

.ins-empty-title {
  margin: 0 0 6px;
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}

.ins-empty-desc {
  margin: 0;
  max-width: 230px;
  font-size: var(--fs-small);
  line-height: 1.7;
  color: var(--color-text-tertiary);
}

/* ===== 窄屏：档案改为右侧滑出抽屉 ===== */
@media (max-width: 1240px) {
  .inspector {
    position: fixed;
    top: 0;
    right: 0;
    bottom: 0;
    z-index: 45;
    width: min(400px, 92vw);
    border-top: none;
    border-right: none;
    border-bottom: none;
    border-radius: 0;
    box-shadow: var(--shadow-lg);
    transform: translateX(105%);
    visibility: hidden;
    transition: transform 0.36s var(--ease-out), visibility 0s linear 0.36s;
  }

  .inspector.is-open {
    transform: translateX(0);
    visibility: visible;
    transition: transform 0.36s var(--ease-out);
  }

  .ins-close {
    display: inline-flex;
  }
}
</style>
