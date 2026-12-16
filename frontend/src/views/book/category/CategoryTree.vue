<template>
  <section class="catalog-panel" aria-label="分类目录">
    <header class="panel-head">
      <div class="panel-title-group">
        <h2 class="panel-title">分类目录</h2>
        <span class="panel-count" aria-live="polite">
          {{ isSearching ? `${matchList.length} 处命中` : `${rootList.length} 个一级分类` }}
        </span>
      </div>
      <div class="panel-tools">
        <label class="omni">
          <AppIcon name="search" :size="14" class="omni-icon" />
          <input
            ref="searchInputRef"
            v-model="filter"
            type="text"
            class="omni-input"
            placeholder="搜索名称或编码…"
            aria-label="搜索分类"
            autocomplete="off"
            spellcheck="false"
            @keydown.esc.stop="filter = ''"
          />
          <button v-if="filter" type="button" class="omni-clear" aria-label="清除搜索" @click="clearSearch">
            <AppIcon name="close" :size="11" />
          </button>
          <kbd v-else class="omni-kbd">/</kbd>
        </label>
        <span class="tool-group">
          <el-tooltip content="展开全部分类" placement="top" effect="dark" :show-after="300">
            <button type="button" class="tool-btn" aria-label="展开全部分类" @click="expandAll">
              <AppIcon name="expand" :size="15" />
            </button>
          </el-tooltip>
          <el-tooltip content="收起全部分类" placement="top" effect="dark" :show-after="300">
            <button type="button" class="tool-btn" aria-label="收起全部分类" @click="collapseAll">
              <AppIcon name="collapse" :size="15" />
            </button>
          </el-tooltip>
        </span>
      </div>
    </header>

    <!-- 搜索命中路径 -->
    <transition name="drop">
      <div v-if="isSearching && matchList.length" class="hits">
        <div class="hits-head">
          <span class="hits-title">命中路径 <b>{{ matchList.length }}</b></span>
          <span class="hits-tip">点击定位并查看详情</span>
          <button type="button" class="hits-clear" @click="clearSearch">清除搜索</button>
        </div>
        <div class="hits-list">
          <button
            v-for="item in matchList"
            :key="item.id"
            type="button"
            class="path-chip"
            :class="{ active: item.id === selectedId }"
            @click="revealNode(item.id)"
          >
            <template v-for="(seg, i) in item.path" :key="i">
              <span v-if="i" class="chip-sep" aria-hidden="true">/</span>
              <span class="chip-seg" :class="{ hit: i === item.path.length - 1 }">{{ seg }}</span>
            </template>
            <span class="chip-code">{{ item.code }}</span>
          </button>
        </div>
      </div>
    </transition>

    <!-- 目录主体：自绘树行，TransitionGroup 做展开 / 收起的进入、离场与位移动画 -->
    <div :ref="setTreeScrollRef" class="tree-scroll">
      <div v-if="!loaded && !loadFailed" class="tree-hold" aria-hidden="true"></div>

      <div v-else-if="loadFailed && !categories.length" class="tree-empty">
        <AppIcon name="refresh" :size="26" class="empty-icon" />
        <p class="empty-title">分类目录加载失败</p>
        <p class="empty-desc">可能是网络波动，请稍后重试</p>
        <button type="button" class="empty-act is-primary" @click="load()">重新加载</button>
      </div>

      <div v-else-if="!categories.length" class="tree-empty">
        <p class="empty-title">尚未建立分类</p>
        <p class="empty-desc">先建立一个一级分类，之后可在其下逐级细分</p>
        <button type="button" class="empty-act is-primary" @click="openAddRoot">
          <AppIcon name="plus" :size="14" />
          <span>新增根分类</span>
        </button>
      </div>

      <div v-else-if="isSearching && !matchList.length" class="tree-empty">
        <p class="empty-title">未找到匹配「{{ query }}」的分类</p>
        <p class="empty-desc">试试更短的关键词，或按分类编码搜索（如 LIT）</p>
        <button type="button" class="empty-act" @click="clearSearch">清除搜索</button>
      </div>

      <div v-else class="tree-list">
        <span
          class="ink-bar"
          :class="{ 'is-visible': ink.visible }"
          :style="inkStyle"
          aria-hidden="true"
        ></span>
        <TransitionGroup name="tree" tag="div" class="tree-rows" role="tree" aria-label="图书分类树">
          <div
            v-for="row in visibleRows"
            :key="row.id"
            class="tree-row"
            :class="{
              'is-root': row.level === 1,
              'is-selected': row.id === selectedId,
              'is-off': row.status === 0,
              'is-pulse': row.id === pulseId,
            }"
            :style="{ '--depth': row.level - 1 }"
            role="treeitem"
            :aria-level="row.level"
            :aria-selected="row.id === selectedId"
            :aria-expanded="hasChildren(row) ? isExpanded(row) : undefined"
            :tabindex="row.id === selectedId ? 0 : -1"
            :data-id="row.id"
            @click="onRowClick(row, $event)"
            @dblclick="onRowDblclick(row)"
            @keydown="onTreeKeydown"
            @focus="onRowFocus(row)"
          >
            <button
              v-if="hasChildren(row)"
              type="button"
              class="row-toggle"
              :class="{ open: isExpanded(row) }"
              tabindex="-1"
              :aria-label="isExpanded(row) ? `收起 ${row.categoryName}` : `展开 ${row.categoryName}`"
              @click.stop="toggleNode(row)"
              @dblclick.stop
            >
              <AppIcon name="chevron-right" :size="13" class="chev" />
            </button>
            <span v-else class="row-leaf" aria-hidden="true"></span>

            <span class="row-name">
              <template v-for="(seg, k) in splitHighlight(row.categoryName)" :key="k">
                <mark v-if="seg.hit" class="hl">{{ seg.text }}</mark>
                <template v-else>{{ seg.text }}</template>
              </template>
            </span>
            <span class="row-count" :class="{ 'is-zero': !row.bookCount }">
              <b>{{ row.bookCount ?? 0 }}</b><i>册</i>
            </span>
            <span class="row-status-slot">
              <span v-if="row.status === 0" class="row-off-flag">停用</span>
              <i
                class="row-status"
                :class="row.status === 0 ? 'is-off' : 'is-on'"
                role="img"
                :aria-label="row.status === 0 ? '已停用' : '启用中'"
              ></i>
            </span>
          </div>
        </TransitionGroup>
      </div>
    </div>

    <footer v-if="categories.length" class="panel-foot">
      <span class="foot-keys">
        <kbd>↑</kbd><kbd>↓</kbd> 移动
        <kbd>←</kbd><kbd>→</kbd> 展开 / 收起
        <kbd>/</kbd> 搜索
      </span>
      <span class="foot-note">藏书数含其下全部子分类</span>
    </footer>
  </section>
</template>

<script setup>
import { ref, inject, nextTick, onMounted, onBeforeUnmount } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import { CategoryCatalogKey } from './useCategoryCatalog'

const {
  loaded, loadFailed, load, categories, filter, query, isSearching, matchList,
  rootList, visibleRows, selectedId,
  hasChildren, isExpanded, toggleNode, expandAll, collapseAll,
  selectNode, revealNode, onRowFocus, onTreeKeydown,
  splitHighlight, pulseId, treeScrollRef, ink, inkStyle,
  openAddRoot, dialog, inspectorOpen,
} = inject(CategoryCatalogKey)

const searchInputRef = ref(null)
// inject 解构出的 ref 不参与编译期 ref 标记，用函数 ref 显式回填滚动容器
const setTreeScrollRef = (el) => {
  treeScrollRef.value = el
}

const clearSearch = () => {
  filter.value = ''
  nextTick(() => searchInputRef.value?.focus())
}

const onRowClick = (row, event) => {
  selectNode(row)
  event?.currentTarget?.focus?.({ preventScroll: true })
}

const onRowDblclick = (row) => {
  if (hasChildren(row)) toggleNode(row)
}

const isEditable = (target) => {
  const tag = target?.tagName
  return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || !!target?.isContentEditable
}

const onWindowKeydown = (e) => {
  if (e.key === 'Escape') {
    if (dialog.visible) return
    if (isSearching.value && !isEditable(e.target)) {
      filter.value = ''
      return
    }
    if (inspectorOpen.value) inspectorOpen.value = false
    return
  }
  if (e.key !== '/' || e.metaKey || e.ctrlKey || e.altKey) return
  if (dialog.visible || isEditable(e.target)) return
  e.preventDefault()
  searchInputRef.value?.focus()
}

onMounted(() => window.addEventListener('keydown', onWindowKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onWindowKeydown))
</script>

<style scoped src="./CategoryTree.css"></style>
