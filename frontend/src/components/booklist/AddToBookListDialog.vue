<template>
  <el-dialog
    :model-value="modelValue"
    title="加入书单"
    width="480px"
    append-to-body
    @update:model-value="emit('update:modelValue', $event)"
    @open="loadLists"
  >
    <div class="atl-head">
      <span class="atl-book">《{{ bookTitle || '这本书' }}》</span>
      <span class="atl-tip">选择要加入的书单，或新建一个</span>
    </div>

    <div v-loading="loading" class="atl-body">
      <div v-if="!loading && !lists.length" class="atl-empty">
        还没有书单，先在下方新建一个吧。
      </div>
      <ul v-else class="atl-list">
        <li v-for="item in lists" :key="item.id" class="atl-row">
          <div class="atl-row-main">
            <div class="atl-row-title">{{ item.title }}</div>
            <div class="atl-row-meta">
              <span>{{ sourceLabel(item.source) }}</span>
              <span>{{ item.bookCount || 0 }} 本</span>
              <span v-if="item.strategyLabel">{{ item.strategyLabel }}</span>
            </div>
          </div>
          <el-button
            v-if="item.containsBook"
            size="small"
            text
            disabled
          >已在书单</el-button>
          <el-button
            v-else
            size="small"
            type="primary"
            plain
            :loading="addingId === item.id"
            @click="addTo(item)"
          >加入</el-button>
        </li>
      </ul>
    </div>

    <div class="atl-create">
      <el-input
        v-model="newTitle"
        :maxlength="BOOK_LIST_TITLE_MAX_LEN"
        show-word-limit
        placeholder="新建书单名称"
        @keyup.enter="createAndAdd"
      />
      <el-button type="primary" :loading="creating" :disabled="!newTitle.trim()" @click="createAndAdd">
        新建并加入
      </el-button>
    </div>
  </el-dialog>
</template>

<script setup>
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { bookListApi } from '@/api'
import { BOOK_LIST_SOURCE_MANUAL, BOOK_LIST_TITLE_MAX_LEN, sourceLabel } from '@/utils/bookList'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  bookId: { type: [Number, String], default: null },
  bookTitle: { type: String, default: '' },
})
const emit = defineEmits(['update:modelValue', 'added'])

const loading = ref(false)
const lists = ref([])
const addingId = ref(null)
const creating = ref(false)
const newTitle = ref('')

const loadLists = async () => {
  newTitle.value = ''
  if (props.bookId == null) {
    lists.value = []
    return
  }
  loading.value = true
  try {
    lists.value = (await bookListApi.list(props.bookId)) || []
  } catch {
    // 拦截器已提示
    lists.value = []
  } finally {
    loading.value = false
  }
}

const addTo = async (item) => {
  if (addingId.value != null) return
  addingId.value = item.id
  try {
    const res = await bookListApi.addItems(item.id, { bookIds: [Number(props.bookId)] })
    item.containsBook = true
    item.bookCount = (item.bookCount || 0) + 1
    const readCount = Array.isArray(res?.alreadyReadBookIds) ? res.alreadyReadBookIds.length : 0
    ElMessage.success(readCount > 0
      ? `已加入《${item.title}》，这本书你已读过，将直接计入完成`
      : `已加入《${item.title}》`)
    emit('added', item.id)
  } catch {
    // 拦截器已提示
  } finally {
    addingId.value = null
  }
}

const createAndAdd = async () => {
  const title = newTitle.value.trim()
  if (!title || title.length > BOOK_LIST_TITLE_MAX_LEN || props.bookId == null || creating.value) return
  creating.value = true
  try {
    const detail = await bookListApi.create({
      title,
      description: '',
      source: BOOK_LIST_SOURCE_MANUAL,
      stages: [{ name: '', goal: '', items: [{ bookId: Number(props.bookId), reason: '' }] }],
    })
    const readHint = detail?.completedCount > 0
      ? `；这本书你已读过，将直接计入完成` : ''
    ElMessage.success(`已新建《${title}》并加入图书${readHint}`)
    emit('added', null)
    emit('update:modelValue', false)
  } catch {
    // 拦截器已提示
  } finally {
    creating.value = false
  }
}
</script>

<style scoped>
.atl-head {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  margin-bottom: var(--space-3);
  font-size: var(--fs-small);
  color: var(--color-text-secondary);
}
.atl-book {
  font-weight: 600;
  color: var(--color-text);
}
.atl-body {
  min-height: 120px;
  max-height: 320px;
  overflow-y: auto;
}
.atl-empty {
  padding: var(--space-5) 0;
  text-align: center;
  font-size: var(--fs-small);
  color: var(--color-text-tertiary);
}
.atl-list {
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  margin: 0;
  padding: 0;
}
.atl-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
}
.atl-row-main {
  min-width: 0;
}
.atl-row-title {
  font-size: var(--fs-body);
  font-weight: 500;
  color: var(--color-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.atl-row-meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin-top: var(--space-1);
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.atl-create {
  display: flex;
  gap: var(--space-2);
  margin-top: var(--space-4);
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-divider);
}
</style>
