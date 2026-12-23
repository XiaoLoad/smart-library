<template>
  <div class="page demo-page">
    <header class="page-header">
      <span class="eyebrow">演示数据 · DEMO</span>
      <h1>演示数据</h1>
      <p class="desc">
        为演示环境快速制造平时难以自然产生的数据（逾期、罚款等）。生成的记录均带演示标记，
        可逐条或整体清理；清理时自动恢复图书库存并删除关联罚款。
      </p>
    </header>

    <!-- 造数区 -->
    <div class="demo-card seed-card">
      <h2 class="card-title">生成演示借阅</h2>
      <el-form :model="seedForm" label-width="90px" class="seed-form">
        <div class="seed-row">
          <el-form-item label="目标读者">
            <el-select
              v-model="seedForm.userId"
              filterable
              placeholder="搜索姓名或账号"
              class="reader-select"
              :loading="readerLoading"
            >
              <el-option
                v-for="u in readers"
                :key="u.id"
                :label="`${u.realName}（${u.username}）`"
                :value="u.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="图书">
            <el-select
              v-model="seedForm.bookIds"
              multiple
              filterable
              placeholder="搜索书名（可多选）"
              class="book-select"
              :loading="bookLoading"
            >
              <el-option
                v-for="b in books"
                :key="b.id"
                :label="`${b.title}（剩 ${b.availableCount} 本）`"
                :value="b.id"
                :disabled="b.availableCount <= 0"
              />
            </el-select>
          </el-form-item>
        </div>
        <div class="seed-row">
          <el-form-item label="生成场景">
            <el-checkbox-group v-model="seedForm.scenarios" class="scenario-group">
              <el-checkbox value="BORROWING">借阅中</el-checkbox>
              <el-checkbox value="OVERDUE">已逾期</el-checkbox>
              <el-checkbox value="RETURNED_OVERDUE">逾期已归还（含罚款）</el-checkbox>
            </el-checkbox-group>
          </el-form-item>
        </div>
        <div class="seed-row">
          <el-form-item label="逾期天数">
            <el-input-number
              v-model="seedForm.overdueDays"
              :min="1"
              :max="365"
              controls-position="right"
              class="days-input"
            />
            <span class="field-hint">已逾期 / 逾期已归还场景的应还时间往回推的天数</span>
          </el-form-item>
          <el-form-item label="借出天数">
            <el-input-number
              v-model="seedForm.borrowedDays"
              :min="1"
              :max="365"
              controls-position="right"
              class="days-input"
            />
            <span class="field-hint">借阅时间往回推的天数，让记录看起来是之前借的</span>
          </el-form-item>
        </div>
        <div class="seed-actions">
          <el-button type="primary" :loading="seeding" :disabled="!canSeed" @click="onSeed">
            生成
          </el-button>
          <span class="seed-note">
            每个场景 × 每本图书生成一条记录；「已逾期」由系统定时任务在 1 分钟内自动标记，
            与真实逾期完全一致。
          </span>
        </div>
      </el-form>
      <el-alert
        v-if="seedResult"
        :title="seedResultTitle"
        :type="seedResult.failures.length ? 'warning' : 'success'"
        show-icon
        :closable="false"
        class="seed-result"
      >
        <div v-if="seedResult.failures.length">
          <div v-for="(f, i) in seedResult.failures" :key="i" class="fail-line">{{ f }}</div>
        </div>
      </el-alert>
    </div>

    <!-- 演示记录列表 -->
    <div class="data-table demo-list">
      <div class="table-toolbar">
        <div class="left">
          <span class="list-title">演示借阅记录（{{ demoList.length }} 条）</span>
        </div>
        <div class="right">
          <el-button @click="loadList" :loading="listLoading">
            <span class="ico-btn"><AppIcon name="refresh" :size="15" />刷新</span>
          </el-button>
          <el-button type="danger" :loading="clearing" :disabled="!demoList.length" @click="onClear">
            一键清空
          </el-button>
        </div>
      </div>

      <el-table v-loading="listLoading" :data="demoList" style="width: 100%">
        <el-table-column label="借阅单号" width="160">
          <template #default="{ row }">
            <span class="cell-sub">{{ row.borrowNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="读者" width="120">
          <template #default="{ row }">{{ row.userName }}</template>
        </el-table-column>
        <el-table-column label="图书" min-width="200">
          <template #default="{ row }">
            <EllipsisText :content="row.bookTitle" />
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" effect="light" :type="statusTagType(row.status)">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="应还时间" width="170">
          <template #default="{ row }">
            <span class="cell-time">{{ row.dueTime ? formatDateTime(row.dueTime) : '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="备注" min-width="180">
          <template #default="{ row }">
            <span class="cell-sub">{{ row.remark || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right" class-name="ops-col">
          <template #default="{ row }">
            <el-button text type="danger" size="small" :loading="row._removing" @click="onRemove(row)">
              删除
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="list-empty">暂无演示数据。使用上方表单生成，演示后记得清空。</div>
        </template>
      </el-table>
    </div>
    <!-- 数据维护（真删业务数据，高危） -->
    <div class="data-table demo-list">
      <div class="table-toolbar">
        <div class="left">
          <span class="list-title">数据维护 · 借阅记录（显示最近 {{ maintainList.length }} 条，最多 100 条）</span>
          <span class="maintain-warn">真删业务数据：删除时同步删罚款、在借态回增库存</span>
        </div>
        <div class="right">
          <el-input
            v-model="maintainKeyword"
            placeholder="搜索单号/书名/读者"
            clearable
            class="maintain-search"
            @keyup.enter="loadMaintain"
            @clear="loadMaintain"
          />
          <el-button type="danger" plain :loading="clearingAll" :disabled="!maintainList.length" @click="onClearAll">
            清空全部借阅记录
          </el-button>
        </div>
      </div>

      <el-table v-loading="maintainLoading" :data="maintainFiltered" style="width: 100%" max-height="420">
        <el-table-column label="借阅单号" width="160">
          <template #default="{ row }">
            <span class="cell-sub">{{ row.borrowNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="读者" width="110">
          <template #default="{ row }">{{ row.userName }}</template>
        </el-table-column>
        <el-table-column label="图书" min-width="180">
          <template #default="{ row }">
            <EllipsisText :content="row.bookTitle" />
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" effect="light" :type="statusTagType(row.status)">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="申请时间" width="160">
          <template #default="{ row }">
            <span class="cell-time">{{ formatDateTime(row.applyTime) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="演示" width="70">
          <template #default="{ row }">
            <el-tag v-if="row.isDemo === 1" size="small" effect="plain" type="warning">是</el-tag>
            <span v-else class="cell-sub">—</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right" class-name="ops-col">
          <template #default="{ row }">
            <el-button text type="danger" size="small" :loading="row._removing" @click="onRemoveBorrow(row)">
              删除
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="list-empty">暂无借阅记录</div>
        </template>
      </el-table>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppIcon from '@/components/AppIcon.vue'
import EllipsisText from '@/components/EllipsisText.vue'
import { demoApi, userApi, bookApi } from '@/api'
import { formatDateTime } from '@/utils/datetime.js'

// 路由 meta.keepAlive 依赖组件名匹配（见 App.vue cachedViews）
defineOptions({ name: 'DemoData' })

/* 造数表单 */
const readers = ref([])
const readerLoading = ref(false)
const books = ref([])
const bookLoading = ref(false)
const seeding = ref(false)
const seedResult = ref(null)

const seedForm = reactive({
  userId: null,
  bookIds: [],
  scenarios: [],
  overdueDays: 5,
  borrowedDays: 10,
})

const canSeed = computed(() =>
  seedForm.userId != null && seedForm.bookIds.length > 0 && seedForm.scenarios.length > 0
)

const seedResultTitle = computed(() => {
  const r = seedResult.value
  if (!r) return ''
  const fail = r.failures.length ? `，${r.failures.length} 条失败` : ''
  return `已生成 ${r.created} 条演示借阅记录${fail}`
})

const loadReaders = async () => {
  readerLoading.value = true
  try {
    const data = await userApi.list({ page: 1, size: 100 })
    // 读者名录只返回教师/学生，正好是可造数的身份
    readers.value = data?.list || []
  } catch {
    // 错误已由拦截器提示
    readers.value = []
  } finally {
    readerLoading.value = false
  }
}

const loadBooks = async () => {
  bookLoading.value = true
  try {
    const data = await bookApi.list({ page: 1, size: 100 })
    books.value = data?.list || []
  } catch {
    // 错误已由拦截器提示
    books.value = []
  } finally {
    bookLoading.value = false
  }
}

const onSeed = async () => {
  seeding.value = true
  seedResult.value = null
  try {
    const data = await demoApi.seed({
      userId: seedForm.userId,
      bookIds: seedForm.bookIds,
      scenarios: seedForm.scenarios,
      overdueDays: seedForm.overdueDays,
      borrowedDays: seedForm.borrowedDays,
    })
    seedResult.value = data
    ElMessage.success(data.failures.length ? '部分记录生成失败，详见提示' : '生成完成')
    await loadList()
    // 生成扣了库存，刷新图书下拉的可借数
    await loadBooks()
  } catch {
    // 错误已由拦截器提示
  } finally {
    seeding.value = false
  }
}

/* 演示记录列表 */
const demoList = ref([])
const listLoading = ref(false)
const clearing = ref(false)

const loadList = async () => {
  listLoading.value = true
  try {
    demoList.value = (await demoApi.list()) || []
  } catch {
    // 错误已由拦截器提示
    demoList.value = []
  } finally {
    listLoading.value = false
  }
}

const onRemove = async (row) => {
  try {
    await ElMessageBox.confirm(
      `将删除演示借阅「${row.bookTitle}」并恢复库存、删除关联罚款，是否继续？`,
      '删除演示记录',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  row._removing = true
  try {
    await demoApi.remove(row.id)
    ElMessage.success('已删除')
    await Promise.all([loadList(), loadBooks()])
  } catch {
    // 错误已由拦截器提示
  } finally {
    row._removing = false
  }
}

const onClear = async () => {
  try {
    await ElMessageBox.confirm(
      '将清空全部演示借阅记录：在借的恢复库存、关联罚款一并删除，业务数据不受影响。是否继续？',
      '一键清空演示数据',
      { type: 'warning', confirmButtonText: '清空', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  clearing.value = true
  try {
    const r = await demoApi.clear()
    ElMessage.success(
      `清理完成：删除 ${r.removedBorrows} 条记录、${r.removedFines} 条罚款，恢复 ${r.restoredStock} 本库存`
    )
    seedResult.value = null
    await Promise.all([loadList(), loadBooks()])
  } catch {
    // 错误已由拦截器提示
  } finally {
    clearing.value = false
  }
}

/* 状态展示（口径与借阅记录页一致） */
const statusLabel = (s) =>
  ({ 0: '待取书', 1: '借阅中', 2: '已归还', 3: '已逾期', 4: '已取消', 5: '待确认归还' }[s] || '未知')
const statusTagType = (s) =>
  ({ 0: 'info', 1: 'primary', 2: 'success', 3: 'danger', 4: 'info', 5: 'warning' }[s] || 'info')

/* 数据维护：全部借阅记录的查看与真删（超管专属，危险操作） */
const maintainList = ref([])
const maintainLoading = ref(false)
const maintainKeyword = ref('')
const clearingAll = ref(false)

// 前端关键词过滤：记录量在演示库规模下可控，无需分页请求
const maintainFiltered = computed(() => {
  const kw = maintainKeyword.value.trim().toLowerCase()
  if (!kw) return maintainList.value
  return maintainList.value.filter((r) =>
    [r.borrowNo, r.bookTitle, r.userName].some((v) => v && String(v).toLowerCase().includes(kw))
  )
})

const loadMaintain = async () => {
  maintainLoading.value = true
  try {
    // 后端 PageClamp 单页上限 100：展示最近 100 条，清空接口仍是全量清理
    const data = await demoApi.borrowList({ page: 1, size: 100 })
    maintainList.value = data?.list || []
  } catch {
    // 错误已由拦截器提示
    maintainList.value = []
  } finally {
    maintainLoading.value = false
  }
}

// 在借态删除时同步恢复库存，与后端 DemoDataService.isOnHand 的口径一致。
// 借阅状态常量（borrows.status：0 待取书 / 1 借阅中 / 2 已归还 / 3 已逾期 / 4 已取消 / 5 待确认归还）
const STATUS_PENDING_PICKUP = 0
const STATUS_BORROWING = 1
const STATUS_OVERDUE = 3
const STATUS_PENDING_RETURN = 5
// 在借态集合：书仍在借阅人手上，删除记录前需恢复图书库存
const ON_HAND_STATUSES = [
  STATUS_PENDING_PICKUP,
  STATUS_BORROWING,
  STATUS_OVERDUE,
  STATUS_PENDING_RETURN,
]

const onRemoveBorrow = async (row) => {
  const onHand = row.status != null && ON_HAND_STATUSES.includes(row.status)
  try {
    await ElMessageBox.confirm(
      `将真删借阅记录「${row.bookTitle}」（${row.borrowNo}）：关联罚款一并删除，` +
        (onHand ? '在借状态会同步恢复图书库存。' : '已完结记录不影响库存。') +
        '该操作不可恢复，是否继续？',
      '删除借阅记录',
      { type: 'error', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  row._removing = true
  try {
    await demoApi.removeBorrow(row.id)
    ElMessage.success('已删除')
    await Promise.all([loadMaintain(), loadList(), loadBooks()])
  } catch {
    // 错误已由拦截器提示
  } finally {
    row._removing = false
  }
}

const onClearAll = async () => {
  try {
    await ElMessageBox.prompt(
      '将真删全部借阅记录（含在借）：罚款同步删除、逐条恢复图书库存，统计与历史记录一并消失，不可恢复。',
      '高危操作 · 清空全部借阅记录',
      {
        type: 'error',
        confirmButtonText: '确认清空',
        cancelButtonText: '取消',
        inputPattern: /^确认清空$/,
        inputErrorMessage: '请输入「确认清空」以确认操作',
        inputPlaceholder: '输入：确认清空',
      }
    )
  } catch {
    return
  }
  clearingAll.value = true
  try {
    const r = await demoApi.clearBorrows('确认清空')
    ElMessage.success(
      `清空完成：删除 ${r.removedBorrows} 条借阅记录、${r.removedFines} 条罚款，恢复 ${r.restoredStock} 本库存`
    )
    await Promise.all([loadMaintain(), loadList(), loadBooks()])
  } catch {
    // 错误已由拦截器提示
  } finally {
    clearingAll.value = false
  }
}

onMounted(() => {
  loadReaders()
  loadBooks()
  loadList()
  loadMaintain()
})
</script>

<style scoped>
.demo-page {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

/* 造数卡片 */
.demo-card {
  background: var(--color-bg-elevated);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  padding: 20px 24px;
}

.card-title {
  margin: 0 0 16px;
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}

.seed-row {
  display: flex;
  gap: 24px;
  flex-wrap: wrap;
}

.seed-row .el-form-item {
  margin-bottom: 14px;
}

.reader-select {
  width: 280px;
}

.book-select {
  width: 320px;
}

.scenario-group {
  display: flex;
  gap: 8px;
}

.days-input {
  width: 130px;
}

.field-hint {
  margin-left: 10px;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}

.seed-actions {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 2px;
}

.seed-note {
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
  line-height: var(--lh-normal);
}

.seed-result {
  margin-top: 14px;
}

.fail-line {
  font-size: var(--fs-caption);
  line-height: var(--lh-normal);
}

/* 列表 */
.demo-list {
  background: var(--color-bg-elevated);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  padding: 16px 20px 20px;
}

.list-title {
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--color-text);
}

.cell-sub {
  font-size: var(--fs-caption);
  color: var(--color-text-secondary);
}

.cell-time {
  font-size: var(--fs-caption);
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.list-empty {
  padding: 24px 0;
  font-size: var(--fs-small);
  color: var(--color-text-tertiary);
}

/* 数据维护 */
.maintain-warn {
  margin-left: 12px;
  font-size: var(--fs-caption);
  color: var(--color-danger);
}

.maintain-search {
  width: 220px;
}
</style>
