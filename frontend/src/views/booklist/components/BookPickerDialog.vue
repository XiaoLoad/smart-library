<template>
  <el-dialog
    :model-value="modelValue"
    title="添加馆藏图书"
    width="620px"
    top="6vh"
    append-to-body
    @update:model-value="emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div class="bpk-search">
      <el-input
        v-model="keyword"
        placeholder="搜索书名 / 作者 / ISBN"
        clearable
        @keyup.enter="search"
        @clear="search"
      />
      <el-button type="primary" plain @click="search">搜索</el-button>
    </div>

    <div v-loading="loading" class="bpk-body">
      <div v-if="!loading && !books.length" class="bpk-empty">没有找到可添加的在架图书</div>
      <el-checkbox-group v-model="selected" class="bpk-list">
        <div v-for="b in books" :key="b.id" class="bpk-row" :class="{ 'is-disabled': existingSet.has(b.id) }">
          <el-checkbox :value="b.id" :disabled="existingSet.has(b.id)" />
          <div class="bpk-cover">
            <img v-if="b.coverUrl" :src="b.coverUrl" :alt="b.title" loading="lazy" />
            <span v-else>{{ b.title?.charAt(0) || '书' }}</span>
          </div>
          <div class="bpk-info">
            <div class="bpk-title">{{ b.title }}</div>
            <div class="bpk-meta">{{ b.author || '佚名' }} · {{ b.availableCount > 0 ? `可借 ${b.availableCount}/${b.totalCount}` : '暂无可借' }}</div>
          </div>
          <span v-if="existingSet.has(b.id)" class="bpk-tag">已在书单</span>
        </div>
      </el-checkbox-group>
      <div v-if="books.length < total" class="bpk-more">
        <el-button text :loading="loadingMore" @click="loadMore">加载更多（剩 {{ total - books.length }} 本）</el-button>
      </div>
    </div>

    <template #footer>
      <div class="bpk-foot">
        <span class="bpk-selected">已选 {{ selected.length }} 本</span>
        <div>
          <el-button @click="emit('update:modelValue', false)">取消</el-button>
          <el-button type="primary" :loading="adding" :disabled="!selected.length" @click="confirm">
            加入书单
          </el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { bookApi, bookListApi } from '@/api'

const PAGE_SIZE = 20

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  bookListId: { type: [Number, String], default: null },
  stageId: { type: [Number, String], default: null },
  existingBookIds: { type: Array, default: () => [] },
})
const emit = defineEmits(['update:modelValue', 'added'])

const keyword = ref('')
const books = ref([])
const total = ref(0)
const page = ref(1)
const loading = ref(false)
const loadingMore = ref(false)
const adding = ref(false)
const selected = ref([])

const existingSet = computed(() => new Set((props.existingBookIds || []).map(Number)))

const fetchPage = async (targetPage, append) => {
  const data = await bookApi.list({ page: targetPage, size: PAGE_SIZE, keyword: keyword.value.trim() })
  const list = data?.list || []
  books.value = append ? [...books.value, ...list] : list
  total.value = data?.total || 0
  page.value = targetPage
}

const onOpen = async () => {
  keyword.value = ''
  selected.value = []
  loading.value = true
  try {
    await fetchPage(1, false)
  } catch {
    books.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

const search = async () => {
  loading.value = true
  try {
    await fetchPage(1, false)
  } catch {
    // 拦截器已提示
  } finally {
    loading.value = false
  }
}

const loadMore = async () => {
  if (loadingMore.value || books.value.length >= total.value) return
  loadingMore.value = true
  try {
    await fetchPage(page.value + 1, true)
  } catch {
    // 拦截器已提示
  } finally {
    loadingMore.value = false
  }
}

const confirm = async () => {
  if (!selected.value.length || adding.value || props.bookListId == null) return
  adding.value = true
  try {
    const res = await bookListApi.addItems(props.bookListId, {
      bookIds: selected.value,
      ...(props.stageId != null ? { stageId: props.stageId } : {}),
    })
    const added = res?.addedCount || 0
    const readCount = Array.isArray(res?.alreadyReadBookIds) ? res.alreadyReadBookIds.length : 0
    let msg = added > 0 ? `已加入 ${added} 本图书` : '所选图书均已在书单中'
    if (readCount > 0) msg += `，其中 ${readCount} 本你已读过，将直接计入完成`
    ElMessage.success(msg)
    emit('added', res)
    emit('update:modelValue', false)
  } catch {
    // 拦截器已提示
  } finally {
    adding.value = false
  }
}
</script>

<style scoped>
.bpk-search {
  display: flex;
  gap: var(--space-2);
  margin-bottom: var(--space-3);
}
.bpk-body {
  min-height: 180px;
  max-height: 420px;
  overflow-y: auto;
}
.bpk-empty {
  padding: var(--space-6) 0;
  text-align: center;
  font-size: var(--fs-small);
  color: var(--color-text-tertiary);
}
.bpk-list {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.bpk-row {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
  cursor: pointer;
}
.bpk-row.is-disabled {
  background: var(--color-bg-subtle);
  cursor: not-allowed;
}
.bpk-cover {
  flex-shrink: 0;
  width: 36px;
  height: 48px;
  display: grid;
  place-items: center;
  overflow: hidden;
  border-radius: var(--radius-sm);
  background: var(--color-bg-muted);
  color: var(--color-text-tertiary);
  font-family: var(--font-serif);
}
.bpk-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.bpk-info {
  flex: 1;
  min-width: 0;
}
.bpk-title {
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--color-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.bpk-meta {
  margin-top: 2px;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.bpk-tag {
  flex-shrink: 0;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  color: var(--color-text-tertiary);
  font-size: var(--fs-caption);
}
.bpk-more {
  display: flex;
  justify-content: center;
  padding: var(--space-3) 0 var(--space-1);
}
.bpk-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}
.bpk-selected {
  font-size: var(--fs-caption);
  color: var(--color-text-secondary);
}
</style>
