<template>
  <aside class="ac-side" :class="{ 'is-collapsed': collapsed, 'is-open': drawerOpen }" aria-label="会话列表">
    <!-- 内层定宽：收起时整列被裁掉而不是被挤窄，文字不会在过渡中重排 -->
    <div class="ac-side-inner">
      <div class="ac-side-top">
        <h2 class="ac-side-title">{{ managing ? '管理对话' : '对话' }}</h2>
        <div class="ac-side-top-acts">
          <button v-if="conversations.length" type="button" class="ac-side-manage" @click="toggleManage">
            {{ managing ? '完成' : '管理' }}
          </button>
          <button type="button" class="ac-side-fold" title="收起会话栏" aria-label="收起会话栏" @click="$emit('collapse')">
            <AiIcon name="panel" :size="16" />
          </button>
        </div>
      </div>

      <button v-if="!managing" type="button" class="ac-side-new" @click="create">
        <AppIcon name="plus" :size="15" />
        <span>新对话</span>
      </button>

      <div class="ac-side-search">
        <AiIcon name="search" :size="15" />
        <input v-model="keyword" type="text" placeholder="搜索对话" aria-label="搜索对话" />
        <button v-if="keyword" type="button" class="ac-side-clear" aria-label="清空搜索" @click="keyword = ''">
          <AiIcon name="close" :size="11" />
        </button>
      </div>

      <div class="ac-side-list">
        <p v-if="!groups.length" class="ac-side-empty">
          {{ keyword ? '没有找到相关的对话' : '还没有对话记录' }}
        </p>

        <template v-for="g in groups" :key="g.label">
          <div class="ac-side-group">{{ g.label }}</div>
          <div
            v-for="c in g.items"
            :key="c.id"
            class="ac-conv"
            :class="{ 'is-active': c.id === currentConvId, 'is-selected': managing && isSelected(c) }"
          >
            <label v-if="managing" class="ac-conv-pick">
              <input
                type="checkbox"
                :checked="isSelected(c)"
                :aria-label="`选择对话 ${displayTitle(c)}`"
                @change="toggleSelect(c)"
              />
            </label>
            <button type="button" class="ac-conv-main" :title="c.title" @click="onRowClick(c)">
              <span class="ac-conv-title">{{ displayTitle(c) }}</span>
              <span class="ac-conv-time">{{ relativeTime(c.createTime) }}</span>
            </button>
            <span v-if="streamingMap.has(c.id)" class="ac-conv-busy" title="正在生成回复">
              <i aria-hidden="true"></i><i aria-hidden="true"></i><i aria-hidden="true"></i>
            </span>
            <button v-if="!managing" type="button" class="ac-conv-del" title="删除对话" aria-label="删除对话" @click.stop="deleteConv(c.id)">
              <AppIcon name="trash" :size="15" />
            </button>
          </div>
        </template>
      </div>

      <!-- 管理模式底部操作条：固定在列表下方，不随列表滚动 -->
      <div v-if="managing" class="ac-side-batch">
        <label class="ac-batch-all">
          <input
            type="checkbox"
            :checked="allSelected"
            :indeterminate.prop="someSelected"
            :disabled="!selectableIds.length"
            aria-label="全选当前筛选下的对话"
            @change="toggleAll"
          />
          <span>全选</span>
        </label>
        <span class="ac-batch-count">已选 {{ selectedIds.length }} 项</span>
        <button
          type="button"
          class="ac-batch-del"
          :disabled="!selectedIds.length || batchDeleting"
          @click="onBatchDelete"
        >{{ batchDeleting ? '删除中…' : '删除' }}</button>
      </div>
    </div>
  </aside>
</template>

<script setup>
import { ref, computed, inject, watch, onMounted, onBeforeUnmount } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import AiIcon from './AiIcon.vue'
import { AiChatKey } from '../useAiChat'
import { relativeTime, convGroup, CONV_GROUPS } from '../labels'

defineProps({
  /** 桌面端：在布局内收起（宽度过渡到 0） */
  collapsed: { type: Boolean, default: false },
  /** 窄屏：抽屉是否打开 */
  drawerOpen: { type: Boolean, default: false },
})
const emit = defineEmits(['collapse', 'close-drawer'])

const chat = inject(AiChatKey)
const { conversations, currentConvId, streamingMap, switchConv, newConv, deleteConv, deleteConvs } = chat

const keyword = ref('')

/* ---------- 管理模式（批量管理） ---------- */
const managing = ref(false)
const selectedIds = ref([])
const batchDeleting = ref(false)

const exitManage = () => {
  managing.value = false
  selectedIds.value = []
}
const toggleManage = () => {
  if (managing.value) exitManage()
  else managing.value = true
}

// 搜索命中的会话（全选与选择清理都以当前筛选结果为准）
const visibleConversations = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return conversations.value
  return conversations.value.filter((c) => String(c.title || '').toLowerCase().includes(kw))
})

const groups = computed(() => {
  const buckets = new Map(CONV_GROUPS.map((label) => [label, []]))
  for (const c of visibleConversations.value) {
    buckets.get(convGroup(c.createTime))?.push(c)
  }
  return CONV_GROUPS.map((label) => ({ label, items: buckets.get(label) })).filter((g) => g.items.length)
})

const isSelected = (c) => selectedIds.value.includes(c.id)
const selectableIds = computed(() => visibleConversations.value.map((c) => c.id))
const allSelected = computed(() =>
  selectableIds.value.length > 0 && selectableIds.value.every((id) => selectedIds.value.includes(id))
)
const someSelected = computed(() => {
  const chosen = selectableIds.value.filter((id) => selectedIds.value.includes(id)).length
  return chosen > 0 && chosen < selectableIds.value.length
})

// 搜索过滤变化时剔除当前不可见的已选项，避免删掉看不到的会话
watch(selectableIds, (ids) => {
  const visible = new Set(ids)
  const kept = selectedIds.value.filter((id) => visible.has(id))
  if (kept.length !== selectedIds.value.length) selectedIds.value = kept
})
// 会话删空（例如全部删完）时自动退出管理模式
watch(
  () => conversations.value.length,
  (n) => {
    if (!n && managing.value) exitManage()
  }
)

const toggleSelect = (c) => {
  selectedIds.value = isSelected(c)
    ? selectedIds.value.filter((id) => id !== c.id)
    : [...selectedIds.value, c.id]
}
const toggleAll = () => {
  selectedIds.value = allSelected.value ? [] : [...selectableIds.value]
}
const onBatchDelete = async () => {
  if (batchDeleting.value || !selectedIds.value.length) return
  batchDeleting.value = true
  try {
    if (await deleteConvs(selectedIds.value)) exitManage()
  } finally {
    batchDeleting.value = false
  }
}

// 尚未开口的会话在服务端的标题是「新对话」
const displayTitle = (c) => (!c.title || c.title === '新对话' ? '新的对话' : c.title)

const pick = (c) => {
  switchConv(c.id)
  emit('close-drawer')
}
// 管理模式下整行点击切换勾选，不切换会话
const onRowClick = (c) => {
  if (managing.value) {
    toggleSelect(c)
    return
  }
  pick(c)
}
const create = () => {
  newConv()
  emit('close-drawer')
}

const onKeydown = (e) => {
  if (e.key === 'Escape' && managing.value) exitManage()
}
onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))
</script>

<style scoped>
.ac-side {
  flex-shrink: 0;
  width: var(--ai-side);
  overflow: hidden;
  background: var(--ai-paper);
  border-right: 1px solid var(--ai-line);
  transition:
    width var(--duration-slow) var(--ease-out),
    border-color var(--duration-slow) var(--ease-out);
}
.ac-side.is-collapsed {
  width: 0;
  border-right-color: transparent;
}

.ac-side-inner {
  width: var(--ai-side);
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 10px 12px 12px;
  transition: opacity var(--duration-fast) var(--ease-soft);
}
.ac-side.is-collapsed .ac-side-inner {
  opacity: 0;
}

.ac-side-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 28px;
  padding: 0 4px;
}
.ac-side-title {
  margin: 0;
  font-family: var(--font-sans);
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  letter-spacing: 0.08em;
  color: var(--ai-ink-3);
}
.ac-side-fold {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: 6px;
  background: none;
  color: var(--ai-ink-3);
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-side-fold:hover {
  background: var(--ai-paper-2);
  color: var(--ai-ink);
}
.ac-side-top-acts {
  display: flex;
  align-items: center;
  gap: 2px;
}
.ac-side-manage {
  height: 26px;
  padding: 0 6px;
  border: none;
  border-radius: 6px;
  background: none;
  color: var(--ai-ink-3);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-side-manage:hover {
  background: var(--ai-paper-2);
  color: var(--ai-indigo);
}

.ac-side-new {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 36px;
  border: 1px solid var(--ai-line-strong);
  border-radius: var(--ai-r-m);
  background: var(--ai-paper);
  color: var(--ai-ink);
  font: inherit;
  font-size: 13.5px;
  font-weight: 500;
  cursor: pointer;
  transition:
    border-color var(--duration-fast) var(--ease-soft),
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-side-new:hover {
  border-color: var(--ai-indigo);
  background: var(--ai-tint);
  color: var(--ai-indigo);
}

.ac-side-search {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 10px;
  border: 1px solid var(--ai-line);
  border-radius: var(--ai-r-m);
  background: var(--color-bg);
  color: var(--ai-ink-3);
  transition:
    border-color var(--duration-fast) var(--ease-soft),
    box-shadow var(--duration-fast) var(--ease-soft);
}
.ac-side-search:focus-within {
  border-color: var(--ai-indigo);
  box-shadow: 0 0 0 3px var(--ai-tint);
}
.ac-side-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: none;
  color: var(--ai-ink);
  font: inherit;
  font-size: 13px;
}
.ac-side-search input::placeholder {
  color: var(--ai-ink-3);
}
.ac-side-clear {
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: 50%;
  background: var(--ai-ink-3);
  color: var(--ai-paper);
  cursor: pointer;
}

.ac-side-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  margin: 0 -6px;
  padding: 0 6px;
}
.ac-side-group {
  padding: 10px 10px 4px;
  font-size: 12px;
  color: var(--ai-ink-3);
}
.ac-side-empty {
  margin: 0;
  padding: 28px 10px;
  font-size: 13px;
  line-height: 1.7;
  text-align: center;
  color: var(--ai-ink-3);
}

/* 会话行：选中项左侧滑出书签刻条（与全站导航的激活态同一语汇） */
.ac-conv {
  position: relative;
  display: flex;
  align-items: center;
  border-radius: 10px;
  transition: background-color var(--duration-fast) var(--ease-soft);
}
.ac-conv:hover {
  background: var(--ai-paper-2);
}
.ac-conv.is-active {
  background: var(--ai-tint);
}
.ac-conv.is-selected {
  background: var(--ai-tint);
}
/* 管理模式：行首复选框 */
.ac-conv-pick {
  flex-shrink: 0;
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  margin-left: 2px;
  cursor: pointer;
}
.ac-conv-pick input,
.ac-batch-all input {
  width: 15px;
  height: 15px;
  margin: 0;
  accent-color: var(--ai-indigo);
  cursor: pointer;
}
.ac-conv-pick input:disabled,
.ac-batch-all input:disabled {
  cursor: not-allowed;
  opacity: 0.45;
}
.ac-conv::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  width: 2.5px;
  height: 0;
  border-radius: 0 2px 2px 0;
  background: var(--ai-indigo);
  transform: translateY(-50%);
  transition: height var(--duration) var(--ease-out);
}
.ac-conv.is-active::before {
  height: 20px;
}
.ac-conv-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 8px 6px 8px 10px;
  border: none;
  background: none;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.ac-conv-title {
  font-size: 13.5px;
  line-height: 1.45;
  color: var(--ai-ink);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ac-conv.is-active .ac-conv-title {
  color: var(--ai-indigo);
  font-weight: 500;
}
.ac-conv-time {
  font-size: 12px;
  line-height: 1.4;
  color: var(--ai-ink-3);
  font-variant-numeric: tabular-nums;
}
.ac-conv-del {
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  margin-right: 4px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: 8px;
  background: none;
  color: var(--ai-ink-3);
  opacity: 0.6;
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft),
    opacity var(--duration-fast) var(--ease-soft);
}
.ac-conv:hover .ac-conv-del,
.ac-conv-del:focus-visible {
  opacity: 1;
}
.ac-conv-del:hover {
  background: var(--ai-vermilion-tint);
  color: var(--ai-vermilion);
}

/* 后台会话正在生成：三根起伏的细条 */
.ac-conv-busy {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 14px;
  margin: 0 9px 0 4px;
  color: var(--ai-indigo);
}
.ac-conv-busy i {
  width: 2px;
  height: 6px;
  border-radius: 1px;
  background: currentColor;
  animation: ac-eq 1s ease-in-out infinite;
}
.ac-conv-busy i:nth-child(2) {
  animation-delay: 0.15s;
}
.ac-conv-busy i:nth-child(3) {
  animation-delay: 0.3s;
}
@keyframes ac-eq {
  0%, 100% { transform: scaleY(0.5); }
  50% { transform: scaleY(1.6); }
}

/* 管理模式底部批量操作条：固定在列表下方，不随列表滚动 */
.ac-side-batch {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--ai-line);
  font-size: 12px;
  color: var(--ai-ink-2);
}
.ac-batch-all {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  cursor: pointer;
  user-select: none;
  color: var(--ai-ink-2);
}
.ac-batch-count {
  color: var(--ai-ink-3);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.ac-batch-del {
  margin-left: auto;
  height: 28px;
  padding: 0 12px;
  border: 1px solid var(--ai-vermilion);
  border-radius: 7px;
  background: none;
  color: var(--ai-vermilion);
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    opacity var(--duration-fast) var(--ease-soft);
}
.ac-batch-del:hover:not(:disabled) {
  background: var(--ai-vermilion-tint);
}
.ac-batch-del:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

/* 窄屏：会话栏脱离布局，成为从左侧滑入的抽屉 */
@media (max-width: 959px) {
  .ac-side,
  .ac-side.is-collapsed {
    position: fixed;
    top: var(--header-height);
    bottom: 0;
    left: 0;
    z-index: 30;
    width: var(--ai-side);
    max-width: 86vw;
    border-right: 1px solid var(--ai-line);
    box-shadow: var(--shadow-lg);
    transform: translateX(-100%);
    transition: transform var(--duration-slow) var(--ease-out);
  }
  .ac-side.is-open {
    transform: translateX(0);
  }
  .ac-side-inner,
  .ac-side.is-collapsed .ac-side-inner {
    width: 100%;
    opacity: 1;
  }
  .ac-side-fold {
    visibility: hidden;
  }
}
</style>
