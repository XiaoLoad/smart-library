<template>
  <section class="bld-card" :class="{ 'is-cancelled': status === 'cancelled', 'is-saved': status === 'saved' }">
    <!-- 已取消：折叠成一行，保留重新生成入口 -->
    <div v-if="status === 'cancelled'" class="bld-cancelled">
      <div class="bld-cancelled-copy">
        <span class="bld-eyebrow">AI 推荐书单</span>
        <p class="bld-cancelled-text">已取消本次书单草稿，不会保存到我的书单。</p>
      </div>
      <button type="button" class="bld-btn" :disabled="regenerating" @click="regenerate">
        {{ regenerating ? '重新生成中…' : '重新生成' }}
      </button>
    </div>

    <template v-else>
      <header class="bld-head">
        <div class="bld-head-main">
          <span class="bld-eyebrow">AI 推荐书单</span>
          <h4 class="bld-title" :title="current.title">{{ current.title || '为你定制的阅读书单' }}</h4>
          <p v-if="current.description" class="bld-desc">{{ current.description }}</p>
        </div>
        <div class="bld-meta">
          <span v-if="meta.strategyLabel" class="bld-chip">{{ meta.strategyLabel }}</span>
          <span v-if="meta.historyCount != null" class="bld-chip">基于 {{ meta.historyCount }} 本历史借阅</span>
          <span v-if="meta.filteredCount > 0" class="bld-chip is-warn">已过滤 {{ meta.filteredCount }} 本未收录</span>
          <span v-if="meta.fallbackUsed" class="bld-chip is-warn">AI 暂不可用 · 基础书单</span>
          <span v-if="meta.insufficient" class="bld-chip is-warn">馆藏可推荐数量不足</span>
        </div>
      </header>

      <div v-if="current.guide" class="bld-guide-wrap">
        <div class="bld-guide" :class="{ 'is-collapsed': !guideOpen }">
          <template v-for="(line, i) in guideLines" :key="i">
            <h5 v-if="line.type === 'heading'" class="bld-guide-heading">{{ line.text }}</h5>
            <p v-else-if="line.type === 'text'" class="bld-guide-p">{{ line.text }}</p>
            <div v-else class="bld-guide-gap"></div>
          </template>
        </div>
        <button type="button" class="bld-link" @click="guideOpen = !guideOpen">
          {{ guideOpen ? '收起导读' : '展开完整导读' }}
        </button>
      </div>

      <div v-if="stages.length" class="bld-stages">
        <div v-for="(stage, si) in stages" :key="si" class="bld-stage">
          <div class="bld-stage-head">
            <span class="bld-stage-no">{{ String(si + 1).padStart(2, '0') }}</span>
            <span class="bld-stage-name">{{ stage.name || `第 ${si + 1} 阶段` }}</span>
            <span v-if="stage.goal" class="bld-stage-goal">{{ stage.goal }}</span>
          </div>
          <ul class="bld-items">
            <li
              v-for="(item, ii) in stage.items || []"
              :key="item.bookId || ii"
              class="bld-item"
              @click="openDetail(item)"
            >
              <span class="bld-order">{{ ii + 1 }}</span>
              <div class="bld-cover">
                <img
                  v-if="item.coverUrl && !brokenCovers.has(item.bookId)"
                  :src="item.coverUrl"
                  :alt="item.title"
                  loading="lazy"
                  @error="brokenCovers.add(item.bookId)"
                />
                <span v-else>{{ item.title?.charAt(0) || '书' }}</span>
              </div>
              <div class="bld-item-main">
                <div class="bld-item-title">{{ item.title }}</div>
                <div class="bld-item-author">{{ item.author || '佚名' }}</div>
                <div v-if="item.reason" class="bld-item-reason">{{ item.reason }}</div>
                <div class="bld-item-tags">
                  <span v-if="item.alreadyRead" class="bld-tag is-done">已读过 · 计入完成</span>
                  <span v-if="item.availableCount > 0" class="bld-tag is-ok">可借 {{ item.availableCount }}/{{ item.totalCount }}</span>
                  <span v-else class="bld-tag is-off">暂无可借</span>
                </div>
              </div>
            </li>
          </ul>
        </div>
      </div>
      <div v-else class="bld-empty">暂无可展示的书目</div>

      <footer class="bld-foot">
        <span class="bld-foot-note">AI 生成内容仅供参考，书目均来自馆藏并已校验</span>
        <div class="bld-foot-actions">
          <template v-if="status === 'saved'">
            <span class="bld-saved">已保存{{ savedTitle ? ` · 《${savedTitle}》` : '' }}</span>
            <button type="button" class="bld-btn pri" @click="goSaved">查看书单</button>
          </template>
          <template v-else>
            <button
              type="button"
              class="bld-btn ghost"
              :disabled="saving || regenerating"
              @click="cancel"
            >取消</button>
            <button
              type="button"
              class="bld-btn"
              :disabled="saving || regenerating"
              @click="regenerate"
            >{{ regenerating ? '重新生成中…' : '重新生成' }}</button>
            <button
              type="button"
              class="bld-btn pri"
              :disabled="saving || regenerating || !totalBooks"
              @click="save"
            >{{ saving ? '保存中…' : '保存为书单' }}</button>
          </template>
        </div>
      </footer>
    </template>
  </section>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { bookListApi } from '@/api'
import {
  buildBookListSavedReceipt,
  buildDraftSavePayload,
  buildRegenerateParams,
  parseGuideLines,
} from '@/utils/bookList'

const props = defineProps({
  snapshot: { type: Object, required: true },
})
const emit = defineEmits(['detail', 'saved', 'cancelled', 'regenerated'])

const router = useRouter()
const brokenCovers = reactive(new Set())
const guideOpen = ref(false)
const saving = ref(false)
const regenerating = ref(false)
const savedId = ref(null)
const savedTitle = ref('')
// 卡片状态：draft 草稿 / saved 已保存 / cancelled 已取消
const status = ref('draft')
const current = ref(props.snapshot)

watch(() => props.snapshot, (val) => {
  // 父级刷新快照时只在草稿态同步，避免把已保存/已取消的卡片打回原形
  if (val && status.value === 'draft' && !saving.value && !regenerating.value) {
    current.value = val
  }
})

const meta = computed(() => current.value?.meta || {})
const stages = computed(() => (Array.isArray(current.value?.stages) ? current.value.stages : []))
const guideLines = computed(() => parseGuideLines(current.value?.guide || ''))
const totalBooks = computed(() =>
  stages.value.reduce((sum, s) => sum + (Array.isArray(s.items) ? s.items.length : 0), 0)
)

const openDetail = (item) => {
  if (item?.bookId == null) return
  // 父级详情处理沿用 b.id 字段，这里做一次映射
  emit('detail', { id: item.bookId, ...item })
}

const cancel = () => {
  if (saving.value || regenerating.value) return
  status.value = 'cancelled'
  emit('cancelled')
}

const regenerate = async () => {
  if (regenerating.value || saving.value) return
  regenerating.value = true
  try {
    const data = await bookListApi.generateAi(buildRegenerateParams(current.value))
    current.value = data
    status.value = 'draft'
    savedId.value = null
    savedTitle.value = ''
    guideOpen.value = false
    emit('regenerated', data)
    ElMessage.success('已重新生成书单草稿')
  } catch {
    // 拦截器已提示；保留原草稿或已取消状态
  } finally {
    regenerating.value = false
  }
}

const save = async () => {
  if (saving.value || regenerating.value || status.value === 'saved') return
  saving.value = true
  try {
    const detail = await bookListApi.create(buildDraftSavePayload(current.value))
    savedId.value = detail?.id ?? null
    savedTitle.value = detail?.title || current.value?.title || ''
    status.value = 'saved'
    ElMessage.success('已保存到我的书单')
    if (detail?.completedCount > 0) {
      ElMessage.info(`其中 ${detail.completedCount} 本你已读过，已直接计入完成`)
    }
    const receipt = buildBookListSavedReceipt(detail, current.value)
    emit('saved', { detail, snapshot: current.value, receipt })
  } catch {
    // 拦截器已提示
  } finally {
    saving.value = false
  }
}

const goSaved = () => {
  if (savedId.value != null) router.push(`/booklist/${savedId.value}`)
}
</script>

<style scoped>
.bld-card {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
  overflow: hidden;
}
.bld-cancelled {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-3) var(--space-4);
  background: var(--color-bg-subtle);
}
.bld-cancelled-copy { min-width: 0; }
.bld-cancelled-text { margin: 2px 0 0; font-size: var(--fs-small); color: var(--color-text-tertiary); }
.bld-head {
  padding: var(--space-4) var(--space-4) var(--space-3);
  border-bottom: 1px solid var(--color-divider);
  background: var(--color-bg-subtle);
}
.bld-eyebrow {
  display: block;
  margin-bottom: var(--space-1);
  font-size: var(--fs-caption);
  letter-spacing: var(--ls-wide);
  color: var(--color-primary);
}
.bld-title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-h3);
  font-weight: 600;
  line-height: 1.35;
  color: var(--color-text);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.bld-desc {
  margin: var(--space-2) 0 0;
  font-size: var(--fs-small);
  line-height: 1.6;
  color: var(--color-text-secondary);
}
.bld-meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin-top: var(--space-3);
}
.bld-chip {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--color-primary-light);
  color: var(--color-primary);
  font-size: var(--fs-caption);
  line-height: 1.6;
}
.bld-chip.is-warn {
  background: color-mix(in srgb, var(--color-warning) 14%, transparent);
  color: var(--color-warning);
}
.bld-guide-wrap {
  padding: var(--space-3) var(--space-4) 0;
}
.bld-guide {
  position: relative;
  font-size: var(--fs-small);
  line-height: 1.75;
  color: var(--color-text-secondary);
}
.bld-guide-heading {
  margin: var(--space-2) 0 var(--space-1);
  font-family: var(--font-serif);
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}
.bld-guide-heading:first-child {
  margin-top: 0;
}
.bld-guide-p {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}
.bld-guide-gap {
  height: var(--space-1);
}
.bld-guide.is-collapsed { max-height: 6.4em; overflow: hidden; }
.bld-guide.is-collapsed::after {
  content: '';
  position: absolute;
  inset: auto 0 0 0;
  height: 2.4em;
  background: linear-gradient(transparent, var(--color-bg-elevated));
  pointer-events: none;
}
.bld-link { margin-top: var(--space-2); padding: 0; border: none; background: none; color: var(--color-primary); font: inherit; font-size: var(--fs-caption); cursor: pointer; }
.bld-stages {
  padding: var(--space-3) var(--space-4) var(--space-1);
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.bld-stage-head {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  flex-wrap: wrap;
  margin-bottom: var(--space-2);
}
.bld-stage-no {
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--color-primary);
}
.bld-stage-name {
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}
.bld-stage-goal {
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.bld-items {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.bld-item {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  padding: var(--space-2);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background-color var(--duration-fast) var(--ease-soft);
}
.bld-item:hover { background: var(--color-bg-subtle); }
.bld-order {
  flex-shrink: 0;
  width: 20px;
  height: 20px;
  margin-top: 2px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--color-bg-muted);
  color: var(--color-text-secondary);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}
.bld-cover {
  flex-shrink: 0;
  width: 42px;
  height: 56px;
  display: grid;
  place-items: center;
  overflow: hidden;
  border-radius: var(--radius-sm);
  background: var(--color-bg-muted);
  color: var(--color-text-tertiary);
  font-family: var(--font-serif);
}
.bld-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.bld-item-main {
  min-width: 0;
  flex: 1;
}
.bld-item-title {
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--color-text);
}
.bld-item-author {
  margin-top: 2px;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.bld-item-reason {
  margin-top: var(--space-1);
  font-size: var(--fs-caption);
  line-height: 1.6;
  color: var(--color-text-secondary);
}
.bld-item-tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1);
  margin-top: var(--space-2);
}
.bld-tag {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  line-height: 1.6;
}
.bld-tag.is-done { background: var(--color-secondary-light); color: var(--color-secondary); }
.bld-tag.is-ok { background: color-mix(in srgb, var(--color-success) 12%, transparent); color: var(--color-success); }
.bld-tag.is-off { background: var(--color-bg-muted); color: var(--color-text-tertiary); }
.bld-empty { padding: var(--space-5); text-align: center; font-size: var(--fs-small); color: var(--color-text-tertiary); }
.bld-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  flex-wrap: wrap;
  margin-top: var(--space-3);
  padding: var(--space-3) var(--space-4);
  border-top: 1px solid var(--color-divider);
  background: var(--color-bg-subtle);
}
.bld-foot-note {
  font-size: var(--fs-caption);
  line-height: 1.5;
  color: var(--color-text-tertiary);
}
.bld-foot-actions {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2);
}
.bld-saved {
  font-size: var(--fs-caption);
  color: var(--color-secondary);
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.bld-btn {
  height: 30px;
  padding: 0 12px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--color-border-strong);
  background: var(--color-bg-elevated);
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: all var(--duration-fast) var(--ease-soft);
}
.bld-btn:hover:not(:disabled) { border-color: var(--color-primary); color: var(--color-primary); }
.bld-btn.ghost { border-color: transparent; background: transparent; }
.bld-btn.ghost:hover:not(:disabled) { background: var(--color-bg-muted); color: var(--color-text); }
.bld-btn.pri { border-color: var(--color-primary); background: var(--color-primary); color: var(--color-text-inverse); }
.bld-btn.pri:hover:not(:disabled) { background: var(--color-primary-hover); color: var(--color-text-inverse); }
.bld-btn:disabled { opacity: 0.55; cursor: not-allowed; }
</style>
