<template>
  <div class="page category-page" ref="pageRef">
    <!-- 页头：左侧标题，右侧搜索与操作并作一行，把高度让给目录 -->
    <header class="page-header cate-head">
      <div class="head-text">
        <span class="eyebrow">分类 · TAXONOMY</span>
        <h1>图书分类</h1>
        <p class="desc">馆藏分类的层级、编码与启用状态，在此统一维护。</p>
      </div>
      <div class="head-tools">
        <el-input
          v-model="filter"
          placeholder="搜索名称或编码，如 文学 / LIT"
          :prefix-icon="Search"
          clearable
          class="search-input"
        />
        <transition name="fade">
          <span v-if="isSearching" class="hit-count">{{ matchList.length }} 处命中</span>
        </transition>
        <span class="band-tools">
          <el-tooltip content="展开全部分类" placement="top" effect="dark" :show-after="300">
            <button type="button" class="act act--icon" aria-label="展开全部分类" @click="expandAll">
              <el-icon><Expand /></el-icon>
            </button>
          </el-tooltip>
          <el-tooltip content="收起全部分类" placement="top" effect="dark" :show-after="300">
            <button type="button" class="act act--icon" aria-label="收起全部分类" @click="collapseAll">
              <el-icon><Fold /></el-icon>
            </button>
          </el-tooltip>
        </span>
        <el-button type="primary" :icon="Plus" @click="openAddRoot">新增根分类</el-button>
      </div>
    </header>

    <div class="atlas">
      <!-- 索引栏：头部固定，列表内滚，上下边缘渐隐提示还有更多 -->
      <aside class="rail" aria-label="一级分类索引">
        <div class="rail-head">
          <div class="rail-title">
            <span class="eyebrow">索引 · INDEX</span>
            <span class="rail-count">{{ rootList.length }} 个一级分类</span>
          </div>
          <dl class="rail-stats">
            <div>
              <dt>分类总数</dt>
              <dd>{{ stats.total }}</dd>
            </div>
            <div>
              <dt>最深层级</dt>
              <dd>{{ stats.maxLevel }}</dd>
            </div>
            <div>
              <dt>停用</dt>
              <dd :class="{ 'is-off': stats.off > 0 }">{{ stats.off }}</dd>
            </div>
          </dl>
        </div>

        <div class="rail-scroll">
          <ol v-if="rootList.length" ref="railListRef" class="rail-list" @scroll.passive="updateRailFade">
            <li v-for="(root, i) in rootList" :key="root.id">
              <button
                type="button"
                class="rail-item"
                :class="{ active: root.id === activeRootId, off: root.status === 0 }"
                :data-id="root.id"
                @click="locateNode(root)"
              >
                <span class="rail-no" aria-hidden="true">{{ cnNumeral(i + 1) }}</span>
                <span class="rail-body">
                  <span class="rail-name" :title="root.categoryName">
                    <template v-for="(seg, k) in splitHighlight(root.categoryName)" :key="k">
                      <mark v-if="seg.hit" class="hl">{{ seg.text }}</mark>
                      <template v-else>{{ seg.text }}</template>
                    </template>
                  </span>
                  <span class="rail-meta">
                    <span>{{ root.categoryCode }}</span>
                    <span v-if="isSearching" class="rail-hit">{{ hitByRoot.get(root.id) || 0 }} 处命中</span>
                    <span v-else>{{ root.bookCount ?? 0 }} 册</span>
                  </span>
                </span>
              </button>
            </li>
          </ol>
          <p v-else class="rail-foot">{{ isSearching ? '没有命中的一级分类。' : '尚未建立任何分类。' }}</p>
          <span v-if="railFadeTop" class="rail-fade is-top" aria-hidden="true"></span>
          <span v-if="railFadeBottom" class="rail-fade" aria-hidden="true"></span>
        </div>
        <p v-if="rootList.length" class="rail-foot">点击索引可直接定位；藏书数含其下所有子分类。</p>
      </aside>

      <!-- 分类目录 -->
      <section class="catalogue" aria-label="分类目录">
        <!-- 命中路径：以「祖先链 / 命中节点」展示搜索结果 -->
        <transition name="drop">
          <div v-if="isSearching && matchList.length" class="hits">
            <div class="hits-head">
              <span class="hits-label">命中路径 · HITS</span>
              <span class="hits-tip">点击路径可在目录中定位</span>
            </div>
            <div class="hits-list">
              <button
                v-for="item in matchList"
                :key="item.id"
                type="button"
                class="path-chip"
                @click="locateNode(item)"
              >
                <template v-for="(seg, i) in item.path" :key="i">
                  <span v-if="i" class="sep" aria-hidden="true">/</span>
                  <span :class="['seg', { hit: i === item.path.length - 1 }]">{{ seg }}</span>
                </template>
                <span class="chip-level">L{{ item.level }}</span>
              </button>
            </div>
          </div>
        </transition>

        <!-- 搜索无结果 -->
        <div v-if="isSearching && !matchList.length" class="catalogue-empty">
          <span class="empty-mark" aria-hidden="true">∅</span>
          <p class="empty-title">未找到匹配「{{ filter.trim() }}」的分类</p>
          <span class="empty-tip">尝试更短的关键词，或按分类编码搜索（如 LIT）</span>
          <button type="button" class="act act--ink empty-act" @click="filter = ''">清除搜索</button>
        </div>

        <!-- 尚无分类 -->
        <div v-else-if="!categories.length" class="catalogue-empty">
          <span class="empty-mark" aria-hidden="true">∅</span>
          <p class="empty-title">尚未建立分类</p>
          <span class="empty-tip">先建立一个一级分类，之后可在其下逐级细分</span>
          <el-button type="primary" :icon="Plus" class="empty-btn" @click="openAddRoot">新增根分类</el-button>
        </div>

        <template v-else>
          <div class="headrow" aria-hidden="true">
            <span>分类名称</span>
            <span>编码</span>
            <span>层级</span>
            <span>排序</span>
            <span>藏书</span>
            <span>状态</span>
            <span class="col-ops">操作</span>
          </div>

          <div ref="bodyRef" class="catalogue-body" role="tree" aria-label="分类树" @keydown="onTreeKeydown">
            <div
              v-for="(row, i) in visibleRows"
              :key="row.id"
              class="row"
              role="treeitem"
              tabindex="-1"
              :aria-level="row.level"
              :aria-expanded="hasChildren(row) ? isExpanded(row) : undefined"
              :data-id="row.id"
              :data-state="row.status === 0 ? 'off' : 'on'"
              :class="{ 'is-pulse': row.id === pulseId }"
              :style="{ '--depth': row.level - 1, '--i': Math.min(i, 9), '--share': shareOf(row) }"
            >
              <div class="cell-name">
                <button
                  v-if="hasChildren(row)"
                  type="button"
                  class="toggle"
                  :class="{ open: isExpanded(row) }"
                  :aria-label="isExpanded(row) ? `收起 ${row.categoryName}` : `展开 ${row.categoryName}`"
                  @click="toggleNode(row)"
                >
                  <el-icon><CaretRight /></el-icon>
                </button>
                <span v-else class="leaf" aria-hidden="true"></span>
                <span :class="['name', { root: row.level === 1 }]" :title="row.categoryName">
                  <template v-for="(seg, k) in splitHighlight(row.categoryName)" :key="k">
                    <mark v-if="seg.hit" class="hl">{{ seg.text }}</mark>
                    <template v-else>{{ seg.text }}</template>
                  </template>
                </span>
              </div>

              <span class="cell-code">
                <span class="code">
                  <template v-for="(seg, k) in splitHighlight(row.categoryCode)" :key="k">
                    <mark v-if="seg.hit" class="hl">{{ seg.text }}</mark>
                    <template v-else>{{ seg.text }}</template>
                  </template>
                </span>
              </span>
              <span class="cell-level">L{{ row.level }}</span>
              <span class="cell-sort">{{ row.sortOrder }}</span>

              <span class="cell-books" :class="{ zero: !row.bookCount }">
                <span class="count">{{ row.bookCount ?? 0 }}<em>册</em></span>
                <span class="share" aria-hidden="true"><i></i></span>
              </span>

              <span class="cell-status">
                <el-switch
                  :model-value="row.status"
                  :active-value="1"
                  :inactive-value="0"
                  :loading="row._statusLoading"
                  size="small"
                  :aria-label="`${row.categoryName} 启用状态`"
                  @change="onStatusChange(row, $event)"
                />
              </span>

              <span class="cell-meta">
                {{ row.categoryCode }} · L{{ row.level }} · 排序 {{ row.sortOrder }} · {{ row.bookCount ?? 0 }} 册
              </span>

              <span class="cell-ops">
                <el-tooltip
                  v-if="row.status === 0"
                  content="上级分类已禁用，需先启用分类"
                  placement="top"
                  effect="dark"
                  :show-after="300"
                >
                  <span class="act-wrap">
                    <button type="button" class="act act--ink is-disabled" disabled>新增子级</button>
                  </span>
                </el-tooltip>
                <button v-else type="button" class="act act--ink" @click="openAddChild(row)">新增子级</button>
                <button type="button" class="act" @click="openEdit(row)">编辑</button>
                <button type="button" class="act act--danger" @click="onDelete(row)">删除</button>
              </span>
            </div>
          </div>
        </template>
      </section>
    </div>

    <!-- 新增/编辑分类弹窗 -->
    <el-dialog v-model="cateDialogVisible" :title="dialogTitle" width="480px" align-center>
      <el-form :model="cateForm" label-width="90px" ref="cateFormRef" :rules="cateRules">
        <el-form-item v-if="cateForm.parentName" label="上级分类">
          <el-input :model-value="cateForm.parentName" disabled />
        </el-form-item>
        <el-form-item label="分类名称" prop="categoryName">
          <el-input v-model="cateForm.categoryName" placeholder="如 文学" />
        </el-form-item>
        <el-form-item label="分类编码" prop="categoryCode">
          <el-input v-model="cateForm.categoryCode" placeholder="如 LIT" :disabled="cateForm.mode === 'edit'" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="cateForm.sortOrder" :min="1" :step="1" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cateDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="cateLoading" @click="submitCate">确认</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { Search, Plus, Expand, Fold, CaretRight } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { bookApi } from '@/api'
import { showPageLoading, hidePageLoading } from '@/utils/pageLoading.js'
import { useScrollRestore } from '@/composables/useScrollRestore'
import { useSnapshotRefresh } from '@/composables/useSnapshotRefresh'

// 缓存名与路由 name 一致，keep-alive 与滚动恢复都依赖它
defineOptions({ name: 'BookCategory' })

const pageRef = ref(null)
const bodyRef = ref(null)
const railListRef = ref(null)
useScrollRestore(pageRef)

const categories = ref([])
const filter = ref('')
const pulseId = ref(null)
const activeRootId = ref(null)
const railFadeTop = ref(false)
const railFadeBottom = ref(false)

const isSearching = computed(() => !!filter.value.trim())

/* ---------- 树的遍历工具 ---------- */
const walkAll = (nodes, fn) =>
  nodes.forEach((n) => {
    fn(n)
    if (n.children) walkAll(n.children, fn)
  })
const findNode = (nodes, id) => {
  for (const n of nodes) {
    if (n.id === id) return n
    if (n.children) {
      const hit = findNode(n.children, id)
      if (hit) return hit
    }
  }
  return null
}
const rootOf = (id) => categories.value.find((r) => findNode([r], id))

/* ---------- 分类搜索：过滤树 + 命中路径 + 高亮 ---------- */
const normalized = (s) => (s || '').toString().toLowerCase()
const isHit = (n, q) => normalized(n.categoryName).includes(q) || normalized(n.categoryCode).includes(q)

// 递归过滤：保留命中节点及其完整祖先链
const filterTree = (nodes, q) =>
  nodes
    .map((n) => {
      const children = n.children ? filterTree(n.children, q) : []
      return isHit(n, q) || children.length ? { ...n, children } : null
    })
    .filter(Boolean)

const filteredCategories = computed(() => {
  const q = normalized(filter.value.trim())
  return q ? filterTree(categories.value, q) : categories.value
})

// 收集命中节点及其祖先路径，如 ['文学', '小说', '科幻']
const flattenHits = (nodes, path, acc) =>
  nodes.forEach((n) => {
    const p = [...path, n.categoryName]
    const q = normalized(filter.value.trim())
    if (q && isHit(n, q)) acc.push({ id: n.id, level: n.level, path: p })
    if (n.children) flattenHits(n.children, p, acc)
  })

const matchList = computed(() => {
  if (!isSearching.value) return []
  const acc = []
  flattenHits(filteredCategories.value, [], acc)
  return acc
})

// 每个一级分类下的命中数，索引栏用
const hitByRoot = computed(() => {
  const map = new Map()
  if (!isSearching.value) return map
  rootList.value.forEach((root) => {
    let count = 0
    walkAll([root], (n) => {
      if (isHit(n, normalized(filter.value.trim()))) count++
    })
    map.set(root.id, count)
  })
  return map
})

// 命中子串高亮分段（大小写不敏感）
const splitHighlight = (text) => {
  const q = filter.value.trim()
  const str = (text || '').toString()
  if (!q) return [{ text: str, hit: false }]
  const idx = str.toLowerCase().indexOf(q.toLowerCase())
  if (idx === -1) return [{ text: str, hit: false }]
  return [
    { text: str.slice(0, idx), hit: false },
    { text: str.slice(idx, idx + q.length), hit: true },
    { text: str.slice(idx + q.length), hit: false },
  ].filter((s) => s.text)
}

/* ---------- 展开状态 ---------- */
const hasChildren = (n) => Array.isArray(n.children) && n.children.length > 0
const expandedKeys = ref(new Set())
const isExpanded = (n) => expandedKeys.value.has(String(n.id))

// 默认全展开；搜索时自动展开命中分支；支持一键展开 / 收起
const collectIds = (nodes, acc = []) => {
  walkAll(nodes, (n) => acc.push(String(n.id)))
  return acc
}
const expandAll = () => {
  expandedKeys.value = new Set(collectIds(filteredCategories.value))
}
const collapseAll = () => {
  expandedKeys.value = new Set()
}
watch(categories, () => nextTick(expandAll))
watch(filter, () => nextTick(expandAll))

const toggleNode = (n) => {
  if (!hasChildren(n)) return
  const next = new Set(expandedKeys.value)
  const key = String(n.id)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  expandedKeys.value = next
  const root = rootOf(n.id)
  if (root) activeRootId.value = root.id
}

// 按展开状态把树拍平成可见行：收起的节点只保留自身，不下钻子级
const visibleRows = computed(() => {
  const out = []
  const walk = (nodes) =>
    nodes.forEach((n) => {
      out.push(n)
      if (hasChildren(n) && isExpanded(n)) walk(n.children)
    })
  walk(filteredCategories.value)
  return out
})

/* ---------- 索引栏 ---------- */
// 跟随搜索：只列出有命中的一级分类
const rootList = computed(() => filteredCategories.value)
const stats = computed(() => {
  let total = 0
  let maxLevel = 0
  let off = 0
  walkAll(categories.value, (n) => {
    total++
    if (n.level > maxLevel) maxLevel = n.level
    if (n.status === 0) off++
  })
  return { total, maxLevel, off }
})
const maxRootCount = computed(() => Math.max(1, ...rootList.value.map((r) => r.bookCount || 0)))
const shareOf = (row) => (row.bookCount || 0) / maxRootCount.value

const CN_DIGITS = ['壹', '贰', '叁', '肆', '伍', '陆', '柒', '捌', '玖']
const cnNumeral = (n) => {
  if (n < 10) return CN_DIGITS[n - 1] || String(n)
  const tens = Math.floor(n / 10)
  const ones = n % 10
  return (tens > 1 ? CN_DIGITS[tens - 1] : '') + '拾' + (ones ? CN_DIGITS[ones - 1] : '')
}

/* ---------- 定位：滚动到行并闪烁 ---------- */
// 只滚目录体，不动页面本身
const scrollRowIntoView = (el) => {
  const body = bodyRef.value
  if (!body || !el) return
  const top = el.offsetTop - body.clientHeight / 2 + el.offsetHeight / 2
  body.scrollTo({ top: Math.max(0, top), behavior: 'smooth' })
}

const locateNode = (item) => {
  const id = item.id
  const root = rootOf(id)
  if (root) activeRootId.value = root.id
  pulseId.value = null
  nextTick(() => {
    const el = pageRef.value?.querySelector(`.row[data-id="${id}"]`)
    scrollRowIntoView(el)
    pulseId.value = id
    setTimeout(() => {
      if (pulseId.value === id) pulseId.value = null
    }, 1600)
  })
}

// 目录侧切换分支时，索引栏里对应项跟着滚到可见范围（只滚索引列表）
watch(activeRootId, (id) => {
  if (id == null) return
  nextTick(() => {
    const list = railListRef.value
    const item = list?.querySelector(`.rail-item[data-id="${id}"]`)
    if (!list || !item) return
    const box = list.getBoundingClientRect()
    const rect = item.getBoundingClientRect()
    if (rect.top < box.top) list.scrollTop += rect.top - box.top
    else if (rect.bottom > box.bottom) list.scrollTop += rect.bottom - box.bottom
  })
})

/* ---------- 索引栏边缘渐隐：列表可滚且未滚到头时提示还有更多 ---------- */
const updateRailFade = () => {
  const el = railListRef.value
  if (!el) {
    railFadeTop.value = false
    railFadeBottom.value = false
    return
  }
  const scrollable = el.scrollHeight > el.clientHeight + 1
  railFadeTop.value = scrollable && el.scrollTop > 1
  railFadeBottom.value = scrollable && el.scrollTop + el.clientHeight < el.scrollHeight - 1
}

// 列表尺寸或内容变化（窗口缩放、搜索过滤、数据刷新）后重新判定
let railObserver = null
const observeRail = () => {
  railObserver?.disconnect()
  railObserver = null
  const el = railListRef.value
  if (!el) return
  railObserver = new ResizeObserver(() => updateRailFade())
  railObserver.observe(el)
  updateRailFade()
}

watch([railListRef, rootList], () => nextTick(observeRail))
onBeforeUnmount(() => railObserver?.disconnect())

/* ---------- 键盘操作：上下移动焦点，左右收展 ---------- */
const onTreeKeydown = (e) => {
  if (!['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(e.key)) return
  const rowEl = e.target.closest('.row')
  if (!rowEl) return
  e.preventDefault()
  const rows = Array.from(e.currentTarget.querySelectorAll('.row'))
  const idx = rows.indexOf(rowEl)
  const row = visibleRows.value[idx]
  if (e.key === 'ArrowDown') rows[idx + 1]?.focus()
  else if (e.key === 'ArrowUp') rows[idx - 1]?.focus()
  else if (e.key === 'ArrowRight') {
    if (hasChildren(row) && !isExpanded(row)) toggleNode(row)
  } else if (hasChildren(row) && isExpanded(row)) {
    toggleNode(row)
  }
}

/* ---------- 启用状态切换 ---------- */
// 统计子孙分类数量（含自身），用于禁用前的级联提示
const countDescendants = (targetId) => {
  let count = 0
  const walk = (nodes) =>
    nodes.forEach((n) => {
      if (n.id === targetId) {
        count++
        const collect = (children) =>
          children.forEach((c) => {
            count++
            if (c.children) collect(c.children)
          })
        if (n.children) collect(n.children)
        return
      }
      if (n.children) walk(n.children)
    })
  walk(categories.value)
  return count
}

const onStatusChange = async (row, next) => {
  if (next === 0) {
    const count = countDescendants(row.id)
    const tip = count > 1 ? `其下 ${count - 1} 个子分类将一并停用` : '该分类暂无子分类'
    try {
      await ElMessageBox.confirm(`确定禁用「${row.categoryName}」？${tip}。`, '禁用分类', {
        type: 'warning',
        confirmButtonText: '禁用',
        cancelButtonText: '取消',
      })
    } catch {
      return // 取消操作
    }
  }
  // 搜索态下行对象是过滤副本，回源树取同一节点，保证 loading 态能触发渲染
  const target = findNode(categories.value, row.id) || row
  target._statusLoading = true
  try {
    const res = await bookApi.updateCategoryStatus({ id: row.id, status: next })
    ElMessage.success(res.message || (next === 1 ? '已启用' : '已禁用'))
  } catch {
    // 后端校验失败（如父分类未启用），刷新回弹状态
  } finally {
    target._statusLoading = false
    await load()
  }
}

/* ---------- 删除 ---------- */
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
    return // 取消
  }
  try {
    const res = await bookApi.deleteCategory({ id: row.id })
    ElMessage.success(res.message || '已删除')
    await load()
  } catch {
    // 后端校验失败（如分类下有图书），错误已由拦截器提示
  }
}

/* ---------- 新增 / 编辑 ---------- */
const cateDialogVisible = ref(false)
const cateLoading = ref(false)
const cateFormRef = ref(null)
const cateForm = reactive({
  mode: 'add', // add | edit
  id: null,
  parentId: 0,
  parentName: '',
  categoryName: '',
  categoryCode: '',
  sortOrder: 1,
})
const cateRules = {
  categoryName: [{ required: true, message: '请输入分类名称', trigger: 'blur' }],
  categoryCode: [{ required: true, message: '请输入分类编码', trigger: 'blur' }],
}

const dialogTitle = computed(() => {
  if (cateForm.mode === 'edit') return '编辑分类'
  return cateForm.parentId ? '新增子分类' : '新增根分类'
})

const resetCateForm = (patch) => {
  Object.assign(
    cateForm,
    { mode: 'add', id: null, parentId: 0, parentName: '', categoryName: '', categoryCode: '', sortOrder: 1 },
    patch,
  )
}

const openAddRoot = () => {
  resetCateForm({})
  cateDialogVisible.value = true
}

const openAddChild = (row) => {
  resetCateForm({ parentId: row.id, parentName: row.categoryName })
  cateDialogVisible.value = true
}

const openEdit = (row) => {
  resetCateForm({
    mode: 'edit',
    id: row.id,
    parentId: row.parentId,
    categoryName: row.categoryName,
    categoryCode: row.categoryCode,
    sortOrder: row.sortOrder,
  })
  cateDialogVisible.value = true
}

const submitCate = async () => {
  if (!cateFormRef.value) return
  await cateFormRef.value.validate(async (valid) => {
    if (!valid) return
    cateLoading.value = true
    try {
      if (cateForm.mode === 'edit') {
        const res = await bookApi.updateCategory({
          id: cateForm.id,
          categoryName: cateForm.categoryName,
          sortOrder: cateForm.sortOrder,
        })
        ElMessage.success(res.message || '编辑成功')
      } else {
        const res = await bookApi.addCategory({
          categoryName: cateForm.categoryName,
          categoryCode: cateForm.categoryCode,
          parentId: cateForm.parentId,
          sortOrder: cateForm.sortOrder,
        })
        ElMessage.success(res.message || '新增成功')
      }
      cateDialogVisible.value = false
      await load()
    } finally {
      cateLoading.value = false
    }
  })
}

/* ---------- 取数 ---------- */
// 快照 = 分类树本身；激活时取数比对，有差异就地替换
const fetchSnapshot = () => bookApi.categoryTree()
const applySnapshot = (tree) => {
  categories.value = tree
}
const { reload } = useSnapshotRefresh({
  fetch: fetchSnapshot,
  apply: applySnapshot,
})

// 页面自身的加载带遮罩；激活比对走静默路径，不闪遮罩
const load = async () => {
  showPageLoading()
  try {
    await reload()
  } finally {
    hidePageLoading()
  }
}

onMounted(load)
</script>

<style scoped>
/* ===== 布局骨架 =====
   整页固定为「视口高 − 顶栏」的纵向 flex：页头与工具占多少，目录体就吃掉剩余全部，
   不用魔法数字估限高。索引栏与目录各自内滚，页面本身不滚。
   视口过矮（≤640px）或窄屏时解除固定高，退回页面滚动 + 62vh 限高。 */
.category-page {
  --grid: minmax(0, 1fr) 96px 48px 48px 150px 60px 168px;
  --row-py: 9px;
  --indent: 28px;
  display: flex;
  flex-direction: column;
  height: calc(100vh - var(--header-height));
  padding-bottom: var(--space-5);
}

.cate-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-6);
  margin-bottom: var(--space-5);
  flex-shrink: 0;
}

.head-text {
  min-width: 0;
}

.head-text .desc {
  margin: 0;
}

.head-tools {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding-bottom: 4px;
}

.band-tools {
  display: inline-flex;
  gap: 2px;
  margin: 0 var(--space-1) 0 var(--space-2);
}

.hit-count {
  font-family: var(--font-mono);
  font-size: 11px;
  letter-spacing: 0.08em;
  color: var(--color-text-tertiary);
  white-space: nowrap;
  margin: 0 var(--space-1);
}

/* 文字按钮：与罚款页账册同款 */
.act {
  background: none;
  border: none;
  padding: 2px 0;
  font-family: inherit;
  font-size: var(--fs-caption);
  letter-spacing: 0.02em;
  color: var(--color-text-secondary);
  cursor: pointer;
  border-bottom: 1px solid transparent;
  transition: color var(--duration-fast) var(--ease-soft),
    border-color var(--duration-fast) var(--ease-soft);
}

.act:hover {
  color: var(--color-text);
  border-bottom-color: currentColor;
}

.act--ink {
  color: var(--color-primary);
}

.act--ink:hover {
  color: var(--color-primary-hover);
}

.act--danger:hover {
  color: var(--color-danger);
}

.act.is-disabled {
  color: var(--color-text-tertiary);
  cursor: not-allowed;
  border-bottom-color: transparent;
  opacity: 0.7;
}

.act--icon {
  width: 30px;
  height: 30px;
  padding: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  color: var(--color-text-secondary);
}

.act--icon:hover {
  color: var(--color-text);
  border-color: var(--color-border);
  background: var(--color-bg-subtle);
}

/* ===== 索引栏 + 目录 ===== */
.atlas {
  display: grid;
  grid-template-columns: 208px minmax(0, 1fr);
  gap: var(--space-5);
  flex: 1;
  min-height: 0;
}

/* 索引栏：头部 / 列表 / 脚注三段，只有列表段内滚 */
.rail {
  display: flex;
  flex-direction: column;
  min-height: 0;
  padding-right: var(--space-5);
  border-right: 1px solid var(--color-border);
}

.rail-head {
  flex-shrink: 0;
}

.rail-title {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-2);
}

.rail-count {
  font-family: var(--font-mono);
  font-size: 10.5px;
  letter-spacing: 0.04em;
  color: var(--color-text-tertiary);
  white-space: nowrap;
}

.rail-scroll {
  position: relative;
  display: flex;
  flex: 1;
  min-height: 0;
}

/* 上下边缘渐隐：列表可滚且未到头时出现，暗示还有更多 */
.rail-fade {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 32px;
  pointer-events: none;
  background: linear-gradient(to bottom, transparent, var(--color-bg));
}

.rail-fade.is-top {
  top: 0;
  bottom: auto;
  background: linear-gradient(to top, transparent, var(--color-bg));
}

.rail-stats {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  margin: var(--space-3) 0 var(--space-3);
  padding: var(--space-3) 0;
  border-top: 1px solid var(--color-border);
  border-bottom: 1px solid var(--color-border);
}

.rail-stats div {
  display: grid;
  gap: 2px;
  padding: 0 10px;
  border-left: 1px solid var(--color-divider);
}

.rail-stats div:first-child {
  padding-left: 0;
  border-left: none;
}

.rail-stats dt {
  font-size: 10px;
  letter-spacing: 0.08em;
  color: var(--color-text-tertiary);
  white-space: nowrap;
}

.rail-stats dd {
  margin: 0;
  font-family: var(--font-serif);
  font-size: 1.25rem;
  font-weight: 600;
  line-height: 1.2;
  color: var(--color-text);
  font-variant-numeric: tabular-nums;
}

.rail-stats dd.is-off {
  color: var(--color-danger);
}

.rail-list {
  flex: 1;
  min-height: 0;
  list-style: none;
  margin: 0;
  padding: 0 4px 0 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
}

.rail-list li:last-child .rail-item {
  border-bottom: none;
}

.rail-item {
  position: relative;
  display: grid;
  grid-template-columns: 24px minmax(0, 1fr);
  gap: var(--space-3);
  align-items: start;
  width: 100%;
  padding: 10px 0 10px 10px;
  background: none;
  border: none;
  border-bottom: 1px solid var(--color-divider);
  text-align: left;
  cursor: pointer;
  font-family: inherit;
  color: var(--color-text-secondary);
  transition: color var(--duration-fast) var(--ease-soft);
}

.rail-item::before {
  content: '';
  position: absolute;
  left: 0;
  top: 10px;
  bottom: 10px;
  width: 2px;
  background: var(--color-primary);
  opacity: 0;
  transition: opacity var(--duration) var(--ease-soft);
}

.rail-item:hover::before,
.rail-item.active::before {
  opacity: 1;
}

.rail-no {
  font-family: var(--font-serif);
  font-size: 1rem;
  font-weight: 600;
  line-height: 1.4;
  color: var(--color-primary);
  opacity: 0.45;
}

.rail-item.active .rail-no {
  opacity: 1;
}

.rail-body {
  min-width: 0;
}

.rail-name {
  display: block;
  font-family: var(--font-serif);
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.4;
  color: var(--color-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.rail-item.active .rail-name {
  color: var(--color-primary);
}

.rail-item.off .rail-name {
  color: var(--color-text-tertiary);
}

.rail-meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  margin-top: 3px;
  font-family: var(--font-mono);
  font-size: 10.5px;
  letter-spacing: 0.06em;
  color: var(--color-text-tertiary);
}

.rail-hit {
  color: var(--color-primary);
}

.rail-scroll .rail-foot {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  text-align: center;
  margin: 0;
}

.rail > .rail-foot {
  flex-shrink: 0;
  margin: var(--space-3) 0 0;
  font-size: 11px;
  line-height: 1.7;
  color: var(--color-text-tertiary);
}

/* ===== 目录卡片 ===== */
.catalogue {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: var(--color-bg-elevated);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  overflow: hidden;
}

.headrow,
.row {
  display: grid;
  grid-template-columns: var(--grid);
  align-items: center;
  gap: var(--space-3);
}

.headrow {
  flex-shrink: 0;
  padding: var(--space-3) var(--space-5);
  /* 与目录体同样预留滚动条槽，否则经典滚动条下右侧列错开一个滚动条宽 */
  overflow: hidden;
  scrollbar-gutter: stable;
  background: var(--color-bg-subtle);
  border-bottom: 1px solid var(--color-border);
  color: var(--color-text-tertiary);
  font-size: 10px;
  letter-spacing: var(--ls-wide);
  text-transform: uppercase;
}

.col-ops {
  text-align: right;
}

/* 目录体吃掉卡片剩余高度；定位为 relative 供 offsetTop 计算 */
.catalogue-body {
  position: relative;
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}

/* ---- 行 ---- */
.row {
  position: relative;
  padding: var(--row-py) var(--space-5);
  border-bottom: 1px solid var(--color-divider);
  animation: entry-in 0.4s var(--ease-out) both;
  animation-delay: calc(var(--i, 0) * 30ms);
  transition: background-color var(--duration-fast) var(--ease-soft);
}

.row:last-child {
  border-bottom: none;
}

.row:hover {
  background: var(--color-bg-subtle);
}

.row:focus-visible {
  outline: 1px solid var(--color-primary);
  outline-offset: -1px;
}

/* 停用行：左侧淡色竖条 */
.row::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 2px;
  background: var(--color-text-tertiary);
  opacity: 0;
  transition: opacity var(--duration-fast) var(--ease-soft);
}

.row[data-state='off']::before {
  opacity: 0.5;
}

/* 定位闪烁走独立叠层，不与入场动画争 .row 的 animation */
.row.is-pulse::after {
  content: '';
  position: absolute;
  inset: 0;
  background: color-mix(in srgb, var(--color-primary) 12%, transparent);
  pointer-events: none;
  animation: rowPulse 1.6s var(--ease-soft);
}

@keyframes entry-in {
  from { opacity: 0; transform: translateY(5px); }
  to { opacity: 1; transform: translateY(0); }
}

@keyframes rowPulse {
  0%,
  55% {
    opacity: 1;
  }
  100% {
    opacity: 0;
  }
}

/* 名称列：缩进 + 层级导轨 */
.cell-name {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding-left: calc(var(--depth, 0) * var(--indent));
}

/* 导轨对齐各级展开钮中心，行间连续 */
.cell-name::before {
  content: '';
  position: absolute;
  left: 8px;
  top: calc(var(--row-py) * -1);
  bottom: calc(var(--row-py) * -1);
  width: calc(var(--depth, 0) * var(--indent));
  background: repeating-linear-gradient(
    to right,
    var(--color-border-strong) 0 1px,
    transparent 1px var(--indent)
  );
  opacity: 0.55;
  pointer-events: none;
}

.toggle,
.leaf,
.name {
  position: relative;
  z-index: 1;
}

.toggle {
  flex-shrink: 0;
  width: 16px;
  height: 16px;
  padding: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--color-bg-elevated);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  color: var(--color-text-tertiary);
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft),
    border-color var(--duration-fast) var(--ease-soft),
    transform var(--duration-fast) var(--ease-soft);
}

.toggle:hover {
  color: var(--color-primary);
  border-color: var(--color-primary);
}

.toggle .el-icon {
  font-size: 10px;
  transition: transform var(--duration) var(--ease-out);
}

.toggle.open .el-icon {
  transform: rotate(90deg);
}

.leaf {
  flex-shrink: 0;
  width: 16px;
  height: 16px;
}

.leaf::before {
  content: '';
  position: absolute;
  left: 50%;
  top: 50%;
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: var(--color-text-tertiary);
  transform: translate(-50%, -50%);
  opacity: 0.6;
}

.name {
  font-size: var(--fs-body);
  font-weight: 500;
  line-height: var(--lh-snug);
  color: var(--color-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.name.root {
  font-family: var(--font-serif);
  font-weight: 600;
}

.row[data-state='off'] .name,
.row[data-state='off'] .code {
  color: var(--color-text-tertiary);
}

/* 命中高亮 */
.hl {
  background: color-mix(in srgb, var(--color-primary) 12%, transparent);
  color: var(--color-primary);
  font-weight: 600;
  padding: 0 2px;
  border-radius: var(--radius-sm);
}

/* 编码 */
.code {
  display: inline-block;
  padding: 2px 8px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-bg-elevated);
  font-family: var(--font-mono);
  font-size: 11px;
  letter-spacing: 0.08em;
  color: var(--color-text-secondary);
  white-space: nowrap;
}

.cell-level,
.cell-sort {
  font-family: var(--font-mono);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--color-text-tertiary);
}

.cell-sort {
  color: var(--color-text-secondary);
}

/* 藏书：数字 + 占比条同行，行高保持在 42px 左右 */
.cell-books {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.count {
  font-family: var(--font-serif);
  font-size: 1rem;
  font-weight: 600;
  line-height: 1.2;
  color: var(--color-text);
  font-variant-numeric: tabular-nums;
}

.count em {
  margin-left: 3px;
  font-family: var(--font-sans);
  font-style: normal;
  font-size: 11px;
  font-weight: 400;
  color: var(--color-text-tertiary);
}

.cell-books.zero .count {
  color: var(--color-text-tertiary);
  font-weight: 400;
}

.share {
  display: block;
  flex: 0 0 56px;
  width: 56px;
  height: 3px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  overflow: hidden;
}

.share i {
  display: block;
  height: 100%;
  width: calc(var(--share, 0) * 100%);
  border-radius: var(--radius-pill);
  background: var(--color-primary);
  opacity: 0.55;
  transition: width var(--duration-slow) var(--ease-out);
}

.cell-books.zero .share i {
  background: var(--color-text-tertiary);
}

.cell-status {
  display: inline-flex;
}

.cell-meta {
  display: none;
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--color-text-tertiary);
}

.cell-ops {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-3);
  white-space: nowrap;
}

.act-wrap {
  display: inline-flex;
}

/* ===== 命中路径 ===== */
/* 命中很多时限高内滚，不把目录体挤没 */
.hits {
  flex-shrink: 0;
  padding: var(--space-3) var(--space-5);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-bg-subtle);
  max-height: 168px;
  overflow-y: auto;
}

.hits-head {
  display: flex;
  align-items: baseline;
  gap: var(--space-3);
  margin-bottom: var(--space-2);
}

.hits-label {
  font-size: 10px;
  letter-spacing: var(--ls-wide);
  color: var(--color-text-tertiary);
}

.hits-tip {
  font-size: 11px;
  color: var(--color-text-tertiary);
  opacity: 0.8;
}

.hits-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.path-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-bg-elevated);
  font-family: inherit;
  font-size: 12px;
  color: var(--color-text-secondary);
  cursor: pointer;
  transition: border-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}

.path-chip:hover {
  border-color: var(--color-primary);
  color: var(--color-text);
}

.path-chip .seg.hit {
  color: var(--color-primary);
  font-weight: 600;
}

.path-chip .sep {
  color: var(--color-text-tertiary);
  font-size: 11px;
}

.chip-level {
  padding-left: 8px;
  border-left: 1px solid var(--color-border);
  font-family: var(--font-mono);
  font-size: 10px;
  color: var(--color-text-tertiary);
}

/* ===== 空态 ===== */
.catalogue-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: var(--space-8) var(--space-5);
  text-align: center;
}

.empty-mark {
  font-size: 38px;
  line-height: 1;
  color: var(--color-text-tertiary);
  margin-bottom: var(--space-3);
}

.empty-title {
  margin: 0 0 var(--space-2);
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}

.empty-tip {
  font-size: var(--fs-small);
  color: var(--color-text-tertiary);
}

.empty-act,
.empty-btn {
  margin-top: var(--space-4);
}

/* ===== 过渡 ===== */
.fade-enter-active,
.fade-leave-active {
  transition: opacity var(--duration-fast) var(--ease-soft);
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

.drop-enter-active {
  transition: opacity var(--duration) var(--ease-out);
}

.drop-leave-active {
  transition: opacity var(--duration-fast) var(--ease-soft);
}

.drop-enter-from,
.drop-leave-to {
  opacity: 0;
}

/* ===== 响应式 ===== */
@media (max-width: 1280px) {
  .atlas {
    grid-template-columns: minmax(0, 1fr);
  }

  .rail {
    display: none;
  }
}

@media (max-width: 1024px) {
  .category-page {
    --grid: minmax(0, 1fr) 96px 150px 60px 168px;
  }

  .cell-level,
  .cell-sort {
    display: none;
  }
}

/* 视口过矮：解除整页固定高，退回页面滚动，目录与索引各自 62vh 限高 */
@media (max-height: 640px) {
  .category-page {
    height: auto;
    min-height: calc(100vh - var(--header-height));
  }

  .atlas {
    flex: none;
  }

  .catalogue-body,
  .rail-list {
    flex: none;
    max-height: 62vh;
  }
}

/* 窄屏：页头上下堆叠，行改多行布局，页面自然滚动 */
@media (max-width: 960px) {
  .category-page {
    height: auto;
    min-height: calc(100vh - var(--header-height));
  }

  .atlas {
    flex: none;
  }

  .cate-head {
    flex-direction: column;
    align-items: stretch;
    gap: var(--space-4);
  }

  .head-tools {
    justify-content: flex-start;
  }

  .catalogue-body {
    flex: none;
    max-height: none;
    overflow: visible;
  }

  .headrow {
    display: none;
  }

  .row {
    grid-template-columns: minmax(0, 1fr) auto;
    grid-template-areas:
      'name status'
      'meta meta'
      'ops ops';
    align-items: start;
    row-gap: 6px;
  }

  .cell-name { grid-area: name; }
  .cell-status { grid-area: status; }
  .cell-meta { grid-area: meta; display: block; padding-left: calc(var(--depth, 0) * var(--indent) + 24px); }
  .cell-ops { grid-area: ops; justify-content: flex-start; padding-left: calc(var(--depth, 0) * var(--indent) + 24px); }

  /* 多行布局下行高不再统一，导轨对不齐，改为纯缩进 */
  .cell-name::before {
    display: none;
  }

  .cell-code,
  .cell-books {
    display: none;
  }
}
</style>
