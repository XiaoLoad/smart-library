import { ref, reactive, computed, watch, nextTick, onActivated, onDeactivated, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bookApi } from '@/api'
import { showPageLoading, hidePageLoading } from '@/utils/pageLoading.js'
import { useSnapshotRefresh } from '@/composables/useSnapshotRefresh'

// 注入键：分类页逻辑集中在 composable，目次树 / 编目卡 / 弹窗按需 inject
export const CategoryCatalogKey = Symbol('category-catalog')

const STATUS_ENABLED = 1
const STATUS_DISABLED = 0
const PULSE_MS = 1600
const SCROLL_MARGIN = 12
const MAX_ANCESTOR_STEPS = 64

const prefersReducedMotion = () =>
  typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

// 排序权重统一收敛为正整数；空值/非法值回落为 1
export const normalizeSortOrder = (value) => {
  const num = Number(value)
  if (!Number.isFinite(num) || num < 1) return 1
  return Math.trunc(num)
}

const walkAll = (nodes, fn) => {
  if (!Array.isArray(nodes)) return
  nodes.forEach((n) => {
    fn(n)
    if (n.children?.length) walkAll(n.children, fn)
  })
}

const findNode = (nodes, id) => {
  if (!Array.isArray(nodes)) return null
  for (const n of nodes) {
    if (n.id === id) return n
    if (n.children?.length) {
      const hit = findNode(n.children, id)
      if (hit) return hit
    }
  }
  return null
}

export function useCategoryCatalog() {
  const categories = ref([])
  const loaded = ref(false)
  const loadFailed = ref(false)
  const filter = ref('')
  const selectedId = ref(null)
  const expandedKeys = ref(new Set())
  const pulseId = ref(null)
  const statusBusyId = ref(null)
  const inspectorOpen = ref(false)
  const treeScrollRef = ref(null)
  const ink = reactive({ top: 0, height: 0, visible: false })
  const reduceMotion = prefersReducedMotion()
  let pulseTimer = null
  let expandedBeforeSearch = null

  /* ---------- 取数：保留展开 / 选中状态，只替换树数据 ---------- */
  const fetchSnapshot = () => bookApi.categoryTree()
  const applySnapshot = (tree) => {
    categories.value = Array.isArray(tree) ? tree : []
    loaded.value = true
    loadFailed.value = false
  }
  const { reload } = useSnapshotRefresh({ fetch: fetchSnapshot, apply: applySnapshot })

  const load = async () => {
    showPageLoading()
    loadFailed.value = false
    try {
      await reload()
    } catch {
      // 首屏失败保留失败态，错误提示由请求拦截器统一给出
      loadFailed.value = true
    } finally {
      hidePageLoading()
    }
  }

  const syncFromServer = async () => {
    try {
      await reload()
    } catch {
      // 后台同步失败不打断当前操作，错误提示由拦截器统一给出
    }
  }

  /* ---------- 树结构派生数据 ---------- */
  const nodeMap = computed(() => {
    const map = new Map()
    walkAll(categories.value, (n) => map.set(n.id, n))
    return map
  })

  const pathOf = (id) => {
    const path = []
    let cur = id == null ? null : nodeMap.value.get(id)
    let steps = 0
    while (cur && steps < MAX_ANCESTOR_STEPS) {
      path.unshift(cur)
      if (!cur.parentId) break
      cur = nodeMap.value.get(cur.parentId)
      steps += 1
    }
    return path
  }

  const stats = computed(() => {
    let total = 0
    let maxLevel = 0
    let off = 0
    walkAll(categories.value, (n) => {
      total += 1
      const level = n.level || 1
      if (level > maxLevel) maxLevel = level
      if (n.status === STATUS_DISABLED) off += 1
    })
    const books = categories.value.reduce((sum, root) => sum + (root.bookCount || 0), 0)
    return { total, maxLevel, off, books }
  })

  /* ---------- 搜索与高亮 ---------- */
  const query = computed(() => filter.value.trim())
  const isSearching = computed(() => !!query.value)
  const isHit = (n, q) => {
    return (n.categoryName || '').toLowerCase().includes(q) || (n.categoryCode || '').toLowerCase().includes(q)
  }

  // 递归过滤：保留命中节点及其完整祖先链，命中的节点才展开可见子级
  const filterTree = (nodes, q) =>
    nodes
      .map((n) => {
        const children = n.children?.length ? filterTree(n.children, q) : []
        if (isHit(n, q) || children.length) return { ...n, children }
        return null
      })
      .filter(Boolean)

  const filteredCategories = computed(() => {
    const q = query.value.toLowerCase()
    return q ? filterTree(categories.value, q) : categories.value
  })

  const rootList = computed(() => filteredCategories.value)

  const matchList = computed(() => {
    if (!isSearching.value) return []
    const q = query.value.toLowerCase()
    const acc = []
    const walk = (nodes, names) => {
      nodes.forEach((n) => {
        const nextNames = [...names, n.categoryName]
        if (isHit(n, q)) acc.push({ id: n.id, level: n.level, code: n.categoryCode, path: nextNames })
        if (n.children?.length) walk(n.children, nextNames)
      })
    }
    walk(filteredCategories.value, [])
    return acc
  })

  // 命中子串高亮：大小写不敏感，支持一处文本内多次出现
  const splitHighlight = (text) => {
    const q = filter.value.trim()
    const str = (text ?? '').toString()
    if (!q) return [{ text: str, hit: false }]
    const lower = str.toLowerCase()
    const target = q.toLowerCase()
    const out = []
    let from = 0
    while (from <= str.length) {
      const idx = lower.indexOf(target, from)
      if (idx === -1) break
      if (idx > from) out.push({ text: str.slice(from, idx), hit: false })
      out.push({ text: str.slice(idx, idx + target.length), hit: true })
      from = idx + target.length
    }
    if (from < str.length) out.push({ text: str.slice(from), hit: false })
    return out.length ? out : [{ text: str, hit: false }]
  }

  /* ---------- 展开状态 ---------- */
  const hasChildren = (n) => Array.isArray(n.children) && n.children.length > 0
  const isExpanded = (n) => expandedKeys.value.has(n.id)
  const collectIds = (nodes, acc = []) => {
    walkAll(nodes, (n) => {
      if (hasChildren(n)) acc.push(n.id)
    })
    return acc
  }
  const expandAncestors = (id) => {
    const ancestors = pathOf(id).slice(0, -1).filter(hasChildren)
    if (!ancestors.length) return
    const next = new Set(expandedKeys.value)
    ancestors.forEach((anc) => next.add(anc.id))
    expandedKeys.value = next
  }
  const expandAll = () => {
    expandedKeys.value = new Set(collectIds(filteredCategories.value))
  }
  const collapseAll = () => {
    expandedKeys.value = new Set()
    // 全部收起后若选中节点被藏起，切回它所在的一级分类，保证选中行始终可见
    const path = selectedPath.value
    if (path.length > 1) selectedId.value = path[0].id
  }
  const isDescendantOf = (node, id) => {
    let found = false
    walkAll(node.children, (child) => {
      if (child.id === id) found = true
    })
    return found
  }
  const toggleNode = (row) => {
    if (!hasChildren(row)) return
    const next = new Set(expandedKeys.value)
    if (next.has(row.id)) {
      next.delete(row.id)
      // 收起分支时选中项落在被隐藏的子树里，选中态退回到分支自身
      if (selectedId.value != null && isDescendantOf(row, selectedId.value)) selectedId.value = row.id
    } else {
      next.add(row.id)
    }
    expandedKeys.value = next
  }

  const visibleRows = computed(() => {
    const out = []
    const walk = (nodes) => {
      nodes.forEach((n) => {
        out.push(n)
        if (hasChildren(n) && isExpanded(n)) walk(n.children)
      })
    }
    walk(filteredCategories.value)
    return out
  })

  /* ---------- 选中与定位 ---------- */
  const selected = computed(() => (selectedId.value == null ? null : nodeMap.value.get(selectedId.value) || null))
  const selectedPath = computed(() => (selected.value ? pathOf(selected.value.id) : []))
  const selectedChildren = computed(() => selected.value?.children || [])

  const ensureSelection = () => {
    if (selectedId.value != null && findNode(filteredCategories.value, selectedId.value)) return
    if (isSearching.value) {
      selectedId.value = matchList.value[0]?.id ?? null
    } else {
      selectedId.value = rootList.value[0]?.id ?? null
    }
    if (selectedId.value == null) inspectorOpen.value = false
  }

  const selectNode = (row) => {
    selectedId.value = row.id
    inspectorOpen.value = true
  }

  const scrollRowIntoView = (id) => {
    const wrap = treeScrollRef.value
    if (!wrap) return
    const rowEl = wrap.querySelector(`.tree-row[data-id="${id}"]`)
    if (!rowEl) return
    const box = wrap.getBoundingClientRect()
    const rect = rowEl.getBoundingClientRect()
    const behavior = reduceMotion ? 'auto' : 'smooth'
    if (rect.top < box.top + SCROLL_MARGIN) {
      wrap.scrollBy({ top: rect.top - box.top - SCROLL_MARGIN, behavior })
    } else if (rect.bottom > box.bottom - SCROLL_MARGIN) {
      wrap.scrollBy({ top: rect.bottom - box.bottom + SCROLL_MARGIN, behavior })
    }
  }

  const pulseAt = (id) => {
    pulseId.value = id
    clearTimeout(pulseTimer)
    pulseTimer = setTimeout(() => {
      if (pulseId.value === id) pulseId.value = null
    }, PULSE_MS)
  }

  const revealNode = (id) => {
    if (!nodeMap.value.has(id)) return
    // 搜索态下目标不在过滤结果里：清空搜索，由监听恢复展开并补开祖先链
    if (isSearching.value && !findNode(filteredCategories.value, id)) {
      filter.value = ''
    }
    expandAncestors(id)
    selectedId.value = id
    inspectorOpen.value = true
    pulseId.value = null
    nextTick(() => {
      scrollRowIntoView(id)
      pulseAt(id)
    })
  }

  const focusRow = (id) => {
    const wrap = treeScrollRef.value
    if (!wrap) return
    const rowEl = wrap.querySelector(`.tree-row[data-id="${id}"]`)
    if (!rowEl) return
    rowEl.focus({ preventScroll: true })
    scrollRowIntoView(id)
  }

  const moveSelectionBy = (delta) => {
    const rows = visibleRows.value
    if (!rows.length) return
    const idx = rows.findIndex((r) => r.id === selectedId.value)
    const nextIdx = idx === -1 ? (delta > 0 ? 0 : rows.length - 1) : idx + delta
    if (nextIdx < 0 || nextIdx >= rows.length) return
    const nextRow = rows[nextIdx]
    selectedId.value = nextRow.id
    focusRow(nextRow.id)
  }

  // 键盘沿用 ARIA tree 约定：上下移动选中行，左右收起 / 展开，Enter / 空格切换分支
  const onTreeKeydown = (e) => {
    const rows = visibleRows.value
    const row = rows.find((r) => r.id === selectedId.value)
    if (!row) return
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      moveSelectionBy(1)
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      moveSelectionBy(-1)
    } else if (e.key === 'Home') {
      e.preventDefault()
      selectedId.value = rows[0].id
      focusRow(rows[0].id)
    } else if (e.key === 'End') {
      e.preventDefault()
      const last = rows[rows.length - 1]
      selectedId.value = last.id
      focusRow(last.id)
    } else if (e.key === 'ArrowRight') {
      e.preventDefault()
      if (!hasChildren(row)) return
      if (!isExpanded(row)) {
        toggleNode(row)
      } else {
        const first = row.children[0]
        selectedId.value = first.id
        focusRow(first.id)
      }
    } else if (e.key === 'ArrowLeft') {
      e.preventDefault()
      if (hasChildren(row) && isExpanded(row)) {
        toggleNode(row)
        return
      }
      const parent = nodeMap.value.get(row.parentId)
      if (parent && findNode(filteredCategories.value, parent.id)) {
        selectedId.value = parent.id
        focusRow(parent.id)
      }
    } else if (e.key === 'Enter' || e.key === ' ') {
      if (hasChildren(row)) {
        e.preventDefault()
        toggleNode(row)
      }
    }
  }

  const onRowFocus = (row) => {
    if (selectedId.value !== row.id) selectedId.value = row.id
  }

  /* ---------- 监听：搜索态展开快照 / 数据刷新后保持状态 ---------- */
  watch(filter, () => {
    if (isSearching.value) {
      if (!expandedBeforeSearch) expandedBeforeSearch = new Set(expandedKeys.value)
      expandedKeys.value = new Set(collectIds(filteredCategories.value))
      ensureSelection()
      return
    }
    if (expandedBeforeSearch) {
      expandedKeys.value = new Set([...expandedBeforeSearch].filter((id) => nodeMap.value.has(id)))
      expandedBeforeSearch = null
    }
    if (selectedId.value != null) expandAncestors(selectedId.value)
    ensureSelection()
  })

  let initialized = false
  watch(categories, () => {
    if (!initialized && categories.value.length) {
      initialized = true
      expandedKeys.value = new Set(collectIds(categories.value))
    }
    if (expandedKeys.value.size) {
      const next = new Set()
      expandedKeys.value.forEach((id) => {
        if (nodeMap.value.has(id)) next.add(id)
      })
      if (next.size !== expandedKeys.value.size) expandedKeys.value = next
    }
    if (selectedId.value != null && !nodeMap.value.has(selectedId.value)) selectedId.value = null
    ensureSelection()
  })

  /* ---------- 馆藏占比与档案派生信息 ---------- */
  const sharePctOf = (node) => {
    const total = stats.value.books
    if (!node || !total) return 0
    return Math.round(((node.bookCount || 0) / total) * 100)
  }
  const shareLabelOf = (node) => {
    const pct = sharePctOf(node)
    return node && node.bookCount > 0 && pct === 0 ? '<1%' : `${pct}%`
  }

  const selectedChildSum = computed(() =>
    selectedChildren.value.reduce((sum, c) => sum + (c.bookCount || 0), 0),
  )
  const selectedDirectCount = computed(() => {
    if (!selected.value) return 0
    return Math.max(0, (selected.value.bookCount || 0) - selectedChildSum.value)
  })
  const selectedSharePct = computed(() => sharePctOf(selected.value))
  const selectedShareText = computed(() => shareLabelOf(selected.value))

  const disabledAncestorOf = (node) => {
    if (!node) return ''
    const ancestors = pathOf(node.parentId)
    for (let i = ancestors.length - 1; i >= 0; i -= 1) {
      if (ancestors[i].status === STATUS_DISABLED) return ancestors[i].categoryName
    }
    return ''
  }
  const selectedBlockedBy = computed(() => disabledAncestorOf(selected.value))
  const selectedStatusHint = computed(() => {
    const node = selected.value
    if (!node) return ''
    if (node.status === STATUS_ENABLED) {
      return '启用中，图书归类与检索均可选用此分类'
    }
    if (selectedBlockedBy.value) {
      return `上级分类「${selectedBlockedBy.value}」已停用，请先启用上级`
    }
    return '已停用，不可用于图书归类，也不能新增子分类'
  })

  const addChildBlocked = computed(() => !!selected.value && selected.value.status === STATUS_DISABLED)
  const addChildTip = computed(() => {
    if (!addChildBlocked.value) return ''
    if (selectedBlockedBy.value) return `请先启用上级分类「${selectedBlockedBy.value}」`
    return '请先启用该分类，再新增子分类'
  })
  const deleteBlocked = computed(() => !!selected.value && (selected.value.bookCount || 0) > 0)
  const deleteTip = computed(() => {
    if (!deleteBlocked.value || !selected.value) return ''
    return `该分类（含子分类）下仍有 ${selected.value.bookCount || 0} 册图书，请先迁移或删除图书`
  })

  /* ---------- 状态切换 / 删除 ---------- */
  const countDescendants = (id) => {
    let count = 0
    const visit = (n) => {
      count += 1
      ;(n.children || []).forEach(visit)
    }
    const target = nodeMap.value.get(id)
    if (target) visit(target)
    return count
  }

  const onStatusChange = async (row, next) => {
    if (statusBusyId.value != null) return
    if (next === STATUS_DISABLED) {
      const count = countDescendants(row.id)
      const tip = count > 1 ? `其下 ${count - 1} 个子分类将一并停用` : '该分类暂无子分类'
      try {
        await ElMessageBox.confirm(
          `确定停用「${row.categoryName}」？${tip}。停用后不可用于图书归类。`,
          '停用分类',
          { type: 'warning', confirmButtonText: '停用', cancelButtonText: '取消' },
        )
      } catch {
        return // 取消操作
      }
    }
    const target = nodeMap.value.get(row.id)
    if (!target) return
    // 乐观更新：先改本地树，请求失败由 reload 回滚为服务端状态
    if (next === STATUS_DISABLED) {
      walkAll([target], (n) => {
        n.status = STATUS_DISABLED
      })
    } else {
      target.status = STATUS_ENABLED
    }
    statusBusyId.value = row.id
    try {
      const res = await bookApi.updateCategoryStatus({ id: row.id, status: next })
      ElMessage.success(res.message || (next === STATUS_ENABLED ? '已启用' : '已停用'))
    } catch {
      // 后端校验失败（如父分类未启用）或网络异常，由下方 reload 回滚
    } finally {
      await syncFromServer()
      statusBusyId.value = null
    }
  }

  const onDelete = async (row) => {
    const descendantCount = countDescendants(row.id) - 1
    const tip = descendantCount > 0 ? `其下 ${descendantCount} 个子分类将一并删除` : '删除后不可恢复'
    try {
      await ElMessageBox.confirm(
        `确定删除分类「${row.categoryName}」？${tip}。若分类下仍有图书将无法删除。`,
        '删除分类',
        {
          type: 'warning',
          confirmButtonText: '删除',
          cancelButtonText: '取消',
          confirmButtonClass: 'el-button--danger',
        },
      )
    } catch {
      return // 取消操作
    }
    const path = pathOf(row.id)
    const parent = path.length > 1 ? path[path.length - 2] : null
    try {
      const res = await bookApi.deleteCategory({ id: row.id })
      ElMessage.success(res.message || '已删除')
      // 选中态先落到原位：有上级回上级，删的是一级分类则接位到相邻根分类
      const nextRoot = rootList.value.find((r) => r.id !== row.id)
      selectedId.value = parent ? parent.id : nextRoot?.id ?? null
      await reload()
    } catch {
      // 后端校验失败（如分类下有图书）或网络异常，错误提示由拦截器统一给出
    }
  }

  /* ---------- 新增 / 编辑弹窗 ---------- */
  const dialog = reactive({
    visible: false,
    mode: 'add',
    id: null,
    parentId: 0,
    categoryName: '',
    categoryCode: '',
    sortOrder: 1,
    loading: false,
  })
  const dialogTitle = computed(() => {
    if (dialog.mode === 'edit') return '编辑分类'
    return dialog.parentId ? '新增子分类' : '新增根分类'
  })
  const dialogParentPath = computed(() => {
    if (!dialog.parentId) return ''
    return pathOf(dialog.parentId)
      .map((n) => n.categoryName)
      .join(' / ')
  })

  const openDialog = (patch) => {
    Object.assign(
      dialog,
      {
        visible: true,
        mode: 'add',
        id: null,
        parentId: 0,
        categoryName: '',
        categoryCode: '',
        sortOrder: 1,
        loading: false,
      },
      patch,
    )
  }
  const openAddRoot = () => openDialog({})
  const openAddChild = (row) => openDialog({ parentId: row.id })
  const openEdit = (row) => {
    openDialog({
      mode: 'edit',
      id: row.id,
      parentId: row.parentId ?? 0,
      categoryName: row.categoryName,
      categoryCode: row.categoryCode,
      sortOrder: row.sortOrder ?? 1,
    })
  }

  const submitDialog = async () => {
    if (dialog.loading) return
    dialog.loading = true
    const isEdit = dialog.mode === 'edit'
    const targetId = dialog.id
    const parentId = dialog.parentId || 0
    const name = (dialog.categoryName || '').trim()
    const code = (dialog.categoryCode || '').trim()
    const sortOrder = normalizeSortOrder(dialog.sortOrder)
    try {
      if (isEdit) {
        await bookApi.updateCategory({ id: targetId, categoryName: name, sortOrder })
        ElMessage.success('已保存修改')
      } else {
        const res = await bookApi.addCategory({ categoryName: name, categoryCode: code, parentId, sortOrder })
        ElMessage.success('已新增分类')
        dialog.id = res?.id ?? null
      }
      const focusId = isEdit ? targetId : dialog.id
      dialog.visible = false
      if (!isEdit && isSearching.value) filter.value = ''
      await reload()
      if (focusId != null) revealNode(focusId)
    } catch {
      // 错误提示由请求拦截器统一给出；弹窗保持打开，便于修改后重试
    } finally {
      dialog.loading = false
    }
  }

  /* ---------- 选中态光标条：跟随选中行移动 ---------- */
  const inkStyle = computed(() => ({
    transform: `translateY(${ink.top}px)`,
    height: `${ink.height}px`,
  }))
  const updateInk = () => {
    const wrap = treeScrollRef.value
    if (!wrap) {
      ink.visible = false
      return
    }
    const rowEl = wrap.querySelector('.tree-row.is-selected')
    if (!rowEl) {
      ink.visible = false
      return
    }
    ink.top = rowEl.offsetTop
    ink.height = rowEl.offsetHeight
    ink.visible = true
  }
  watch([selectedId, visibleRows, loaded, filter], () => nextTick(updateInk), { flush: 'post' })

  // keep-alive 缓存期间 DOM 被移出文档，resize 量不到真实偏移；
  // 激活时补量一次，且失活期间忽略窗口缩放，避免把墨条算成 0
  let pageActive = true
  const onWindowResize = () => {
    if (pageActive) updateInk()
  }
  onActivated(() => {
    pageActive = true
    nextTick(() => {
      updateInk()
      requestAnimationFrame(updateInk)
    })
  })
  onDeactivated(() => {
    pageActive = false
  })
  window.addEventListener('resize', onWindowResize, { passive: true })

  onBeforeUnmount(() => {
    clearTimeout(pulseTimer)
    window.removeEventListener('resize', onWindowResize)
  })

  return {
    categories, loaded, loadFailed, load,
    filter, query, isSearching, matchList, splitHighlight,
    stats, rootList, visibleRows, selectedId, selected, selectedPath, selectedChildren,
    selectedChildSum, selectedDirectCount,
    selectedSharePct, selectedShareText, selectedBlockedBy, selectedStatusHint,
    expandedKeys, hasChildren, isExpanded, toggleNode, expandAll, collapseAll,
    expandAncestors, selectNode, revealNode, onRowFocus, onTreeKeydown, shareLabelOf,
    statusBusyId, onStatusChange, onDelete,
    addChildBlocked, addChildTip, deleteBlocked, deleteTip,
    inspectorOpen, pulseId, treeScrollRef, ink, inkStyle,
    dialog, dialogTitle, dialogParentPath,
    openAddRoot, openAddChild, openEdit, submitDialog,
  }
}
