<template>
  <section class="sbl-card" :class="{ 'is-detail': isDetail }">
    <!-- 已保存书单详情：进度 + 导读 + 阅读线书目 + 借阅入口 -->
    <template v-if="isDetail">
      <header class="sbl-head">
        <div class="sbl-head-main">
          <div class="sbl-eyebrow-row">
            <span class="sbl-eyebrow">我的书单</span>
            <span class="sbl-state-pill">已保存</span>
          </div>
          <h4 class="sbl-title" :title="snapshot.title">{{ snapshot.title || '我的书单' }}</h4>
          <p v-if="snapshot.description" class="sbl-desc">{{ snapshot.description }}</p>
        </div>
        <div class="sbl-progress">
          <div class="sbl-progress-nums">
            <strong>{{ snapshot.completedCount ?? 0 }}</strong>/{{ snapshot.totalCount ?? 0 }} 本已读
          </div>
          <div class="sbl-progress-track" :title="`已读 ${progressPercent}%`">
            <span :style="{ width: progressPercent + '%' }"></span>
          </div>
        </div>
      </header>

      <div class="sbl-chips">
        <span class="sbl-chip">在读 {{ snapshot.readingCount ?? 0 }}</span>
        <span class="sbl-chip">待取书 {{ snapshot.pendingPickupCount ?? 0 }}</span>
        <span class="sbl-chip">未开始 {{ snapshot.notStartedCount ?? 0 }}</span>
        <span v-if="snapshot.nextBookTitle" class="sbl-chip is-next">下一本：{{ snapshot.nextBookTitle }}</span>
      </div>

      <div v-if="snapshot.guide" class="sbl-guide-wrap">
        <div class="sbl-guide" :class="{ 'is-collapsed': !guideOpen }">
          <template v-for="(line, i) in guideLines">
            <h5 v-if="line.type === 'heading'" :key="'h' + i" class="sbl-guide-heading">{{ line.text }}</h5>
            <p v-else-if="line.type === 'text'" :key="'p' + i" class="sbl-guide-p">{{ line.text }}</p>
            <div v-else :key="'g' + i" class="sbl-guide-gap"></div>
          </template>
        </div>
        <button type="button" class="sbl-link" @click="guideOpen = !guideOpen">
          {{ guideOpen ? '收起导读' : '展开完整导读' }}
        </button>
      </div>

      <div v-if="stages.length" class="sbl-stages">
        <div v-for="(stage, si) in stages" :key="stage.stageId ?? si" class="sbl-stage">
          <div class="sbl-stage-head">
            <span class="sbl-stage-no">{{ String(si + 1).padStart(2, '0') }}</span>
            <span class="sbl-stage-name">{{ stage.name || `第 ${si + 1} 阶段` }}</span>
            <span v-if="stage.goal" class="sbl-stage-goal">{{ stage.goal }}</span>
            <span class="sbl-stage-count">{{ (stage.items || []).length }} 本</span>
          </div>
          <ul class="sbl-items">
            <li
              v-for="(item, ii) in stage.items || []"
              :key="item.itemId ?? item.bookId ?? ii"
              class="sbl-item"
              @click="openBook(item)"
            >
              <span class="sbl-order">{{ ii + 1 }}</span>
              <div class="sbl-cover">
                <img
                  v-if="item.coverUrl && !brokenCovers.has(item.bookId)"
                  :src="item.coverUrl"
                  :alt="item.title"
                  loading="lazy"
                  @error="brokenCovers.add(item.bookId)"
                />
                <span v-else>{{ item.title?.charAt(0) || '书' }}</span>
              </div>
              <div class="sbl-item-main">
                <div class="sbl-item-title">{{ item.title }}</div>
                <div class="sbl-item-author">
                  {{ item.author || '佚名' }}<template v-if="item.isbn"> · ISBN {{ item.isbn }}</template>
                </div>
                <div v-if="item.reason" class="sbl-item-reason">{{ item.reason }}</div>
                <div class="sbl-item-tags">
                  <span class="sbl-tag" :class="stateClass(item.readingStateCode)">
                    {{ item.readingState || '未开始' }}
                  </span>
                  <span v-if="item.availableCount > 0" class="sbl-tag is-ok">
                    可借 {{ item.availableCount }}/{{ item.totalCount ?? '?' }}
                  </span>
                  <span v-else class="sbl-tag is-off">暂无可借</span>
                  <span v-if="item.overdue" class="sbl-tag is-warn">已逾期</span>
                  <span v-if="item.borrowNo" class="sbl-tag">借阅码 {{ item.borrowNo }}</span>
                  <span v-if="item.dueTime" class="sbl-tag">应还 {{ item.dueTime }}</span>
                  <span v-else-if="item.pickupDeadline" class="sbl-tag">取书截止 {{ item.pickupDeadline }}</span>
                </div>
              </div>
              <div class="sbl-item-actions" @click.stop>
                <button
                  v-if="canBorrowItem(item)"
                  type="button"
                  class="sbl-btn pri"
                  @click="borrowItem(item)"
                >借阅</button>
                <button type="button" class="sbl-btn" @click="openBook(item)">详情</button>
              </div>
            </li>
          </ul>
        </div>
      </div>
      <div v-else class="sbl-empty">书单暂无书目</div>

      <div class="sbl-chat-tip">
        <span class="sbl-tip-label">对话管理</span>
        <span class="sbl-tip-text">
          可直接说「把书单改名成…」「删掉《…》」「把《…》调到第二阶段第一本」「借第一本」，我会先弹出授权卡再执行。
        </span>
      </div>

      <footer class="sbl-foot">
        <span class="sbl-foot-note">已保存到「我的书单」，书目均来自馆藏</span>
        <div class="sbl-foot-actions">
          <button v-if="snapshot.listId != null" type="button" class="sbl-btn pri" @click="openList">
            打开书单
          </button>
        </div>
      </footer>
    </template>

    <!-- 我的书单列表：多份书单摘要 -->
    <template v-else>
      <header class="sbl-head is-list">
        <div class="sbl-head-main">
          <div class="sbl-eyebrow-row">
            <span class="sbl-eyebrow">我的书单</span>
            <span class="sbl-state-pill">共 {{ items.length }} 份</span>
          </div>
          <h4 class="sbl-title">已保存的书单</h4>
        </div>
      </header>
      <ul v-if="items.length" class="sbl-list">
        <li
          v-for="item in items"
          :key="item.listId"
          class="sbl-list-row"
          @click="openListById(item.listId)"
        >
          <div class="sbl-list-main">
            <div class="sbl-list-title">{{ item.title }}</div>
            <p v-if="item.description" class="sbl-list-desc">{{ item.description }}</p>
            <div class="sbl-list-meta">
              <span>共 {{ item.bookCount ?? 0 }} 本</span>
              <span>已读 {{ item.completedCount ?? 0 }}</span>
              <span v-if="item.readingCount > 0">在读 {{ item.readingCount }}</span>
              <span v-if="item.pendingPickupCount > 0">待取 {{ item.pendingPickupCount }}</span>
              <span v-if="item.updateTime" class="sbl-list-time">{{ shortTime(item.updateTime) }}</span>
            </div>
          </div>
          <div class="sbl-list-progress" :title="`已读 ${item.progressPercent ?? 0}%`">
            <span>{{ item.progressPercent ?? 0 }}%</span>
            <div class="sbl-list-track">
              <i :style="{ width: clampPercent(item.progressPercent) + '%' }"></i>
            </div>
          </div>
        </li>
      </ul>
      <div v-else class="sbl-empty">你还没有保存的书单</div>
      <footer class="sbl-foot">
        <span class="sbl-foot-note">点击书单可打开详情；也可以直接说「看看第二份书单」「把第一份改名…」</span>
      </footer>
    </template>
  </section>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { parseGuideLines } from '@/utils/bookList'

const props = defineProps({
  snapshot: { type: Object, required: true },
})
const emit = defineEmits(['detail', 'borrow', 'open'])

const guideOpen = ref(false)
const brokenCovers = reactive(new Set())

const PERCENT_BASE = 100
const SHORT_DATE_LEN = 10

const isDetail = computed(() => Array.isArray(props.snapshot?.stages))
const stages = computed(() => (Array.isArray(props.snapshot?.stages) ? props.snapshot.stages : []))
const items = computed(() => (Array.isArray(props.snapshot?.items) ? props.snapshot.items : []))
const guideLines = computed(() => parseGuideLines(props.snapshot?.guide || ''))
const progressPercent = computed(() => clampPercent(props.snapshot?.progressPercent))

const clampPercent = (value) => {
  const n = Number(value)
  if (!Number.isFinite(n)) return 0
  return Math.max(0, Math.min(PERCENT_BASE, Math.round(n)))
}

const stateClass = (code) => (code ? `is-${String(code).toLowerCase().replace(/_/g, '-')}` : '')

/** 在读/待取书的条目正在借阅周期内不可重复借阅；已读完可再次借阅 */
const canBorrowItem = (item) => item
  && item.availableCount > 0
  && item.readingStateCode !== 'READING'
  && item.readingStateCode !== 'PENDING_PICKUP'

const openBook = (item) => {
  if (item?.bookId == null) return
  emit('detail', { id: item.bookId, title: item.title, isbn: item.isbn, availableCount: item.availableCount })
}

const borrowItem = (item) => {
  if (item?.bookId == null || !canBorrowItem(item)) return
  emit('borrow', { id: item.bookId, title: item.title, isbn: item.isbn, availableCount: item.availableCount })
}

// 跳转交给对话宿主处理：由它登记「从 AI 助手/悬浮球进入书单详情」的来源，返回时才能原路返回
const openList = () => {
  if (props.snapshot?.listId != null) emit('open', props.snapshot.listId)
}
const openListById = (id) => {
  if (id != null) emit('open', id)
}
const shortTime = (value) => {
  const text = String(value || '')
  return text.length > SHORT_DATE_LEN ? text.slice(0, SHORT_DATE_LEN) : text
}
</script>

<style scoped>
.sbl-card {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
  overflow: hidden;
  transition: border-color var(--duration-fast) var(--ease-soft);
}
.sbl-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) var(--space-4) var(--space-3);
  border-bottom: 1px solid var(--color-divider);
  background: var(--color-bg-subtle);
}
.sbl-head-main { min-width: 0; }
.sbl-eyebrow-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin-bottom: var(--space-1);
}
.sbl-eyebrow {
  display: block;
  font-size: var(--fs-caption);
  letter-spacing: var(--ls-wide);
  color: var(--color-primary);
}
.sbl-state-pill {
  padding: 0 7px;
  border-radius: var(--radius-pill);
  background: var(--color-secondary-light);
  color: var(--color-secondary);
  font-size: var(--fs-caption);
  line-height: 1.7;
  white-space: nowrap;
}
.sbl-title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-h3);
  font-weight: 600;
  line-height: 1.35;
  color: var(--color-text);
  overflow-wrap: anywhere;
  word-break: break-word;
}
.sbl-desc {
  margin: var(--space-2) 0 0;
  font-size: var(--fs-small);
  line-height: 1.6;
  color: var(--color-text-secondary);
  overflow-wrap: anywhere;
}
.sbl-progress {
  flex-shrink: 0;
  width: 132px;
  padding-top: 4px;
}
.sbl-progress-nums {
  font-size: var(--fs-caption);
  color: var(--color-text-secondary);
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.sbl-progress-nums strong { color: var(--color-primary); font-size: var(--fs-body); }
.sbl-progress-track {
  height: 5px;
  margin-top: var(--space-2);
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  overflow: hidden;
}
.sbl-progress-track span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--color-secondary);
}
.sbl-chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4) 0;
}
.sbl-chip {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  color: var(--color-text-secondary);
  font-size: var(--fs-caption);
  line-height: 1.6;
}
.sbl-chip.is-next { background: var(--color-primary-light); color: var(--color-primary); }
.sbl-guide-wrap { padding: var(--space-3) var(--space-4) 0; }
.sbl-guide {
  position: relative;
  font-size: var(--fs-small);
  line-height: 1.75;
  color: var(--color-text-secondary);
}
.sbl-guide-heading {
  margin: var(--space-2) 0 var(--space-1);
  font-family: var(--font-serif);
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}
.sbl-guide-heading:first-child { margin-top: 0; }
.sbl-guide-p { margin: 0; white-space: pre-wrap; word-break: break-word; }
.sbl-guide-gap { height: var(--space-1); }
.sbl-guide.is-collapsed { max-height: 6.4em; overflow: hidden; }
.sbl-guide.is-collapsed::after {
  content: '';
  position: absolute;
  inset: auto 0 0 0;
  height: 2.4em;
  background: linear-gradient(transparent, var(--color-bg-elevated));
  pointer-events: none;
}
.sbl-link {
  margin-top: var(--space-2);
  padding: 0;
  border: none;
  background: none;
  color: var(--color-primary);
  font: inherit;
  font-size: var(--fs-caption);
  cursor: pointer;
}
.sbl-stages {
  padding: var(--space-3) var(--space-4) var(--space-1);
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.sbl-stage-head {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  flex-wrap: wrap;
  margin-bottom: var(--space-2);
}
.sbl-stage-no { font-family: var(--font-mono); font-size: var(--fs-caption); color: var(--color-primary); }
.sbl-stage-name { font-size: var(--fs-body); font-weight: 600; color: var(--color-text); }
.sbl-stage-goal { font-size: var(--fs-caption); color: var(--color-text-tertiary); }
.sbl-stage-count {
  margin-left: auto;
  flex-shrink: 0;
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.sbl-items {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.sbl-item {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  padding: var(--space-2);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background-color var(--duration-fast) var(--ease-soft);
}
.sbl-item:hover { background: var(--color-bg-subtle); }
.sbl-order {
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
.sbl-cover {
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
.sbl-cover img { width: 100%; height: 100%; object-fit: cover; }
.sbl-item-main { min-width: 0; flex: 1; }
.sbl-item-title { font-size: var(--fs-small); font-weight: 600; color: var(--color-text); }
.sbl-item-author {
  margin-top: 2px;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
  overflow-wrap: anywhere;
}
.sbl-item-reason {
  margin-top: var(--space-1);
  font-size: var(--fs-caption);
  line-height: 1.6;
  color: var(--color-text-secondary);
}
.sbl-item-tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1);
  margin-top: var(--space-2);
}
.sbl-tag {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  color: var(--color-text-secondary);
  font-size: var(--fs-caption);
  line-height: 1.6;
}
.sbl-tag.is-ok { background: color-mix(in srgb, var(--color-success) 12%, transparent); color: var(--color-success); }
.sbl-tag.is-off { background: var(--color-bg-muted); color: var(--color-text-tertiary); }
.sbl-tag.is-warn { background: color-mix(in srgb, var(--color-warning) 14%, transparent); color: var(--color-warning); }
.sbl-tag.is-reading { background: var(--color-primary-light); color: var(--color-primary); }
.sbl-tag.is-pending-pickup { background: var(--color-primary-light); color: var(--color-primary); }
.sbl-tag.is-completed { background: var(--color-secondary-light); color: var(--color-secondary); }
.sbl-item-actions {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: var(--space-1);
  padding-top: 2px;
}
.sbl-chat-tip {
  display: flex;
  align-items: flex-start;
  gap: var(--space-2);
  margin: var(--space-2) var(--space-4) 0;
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--color-primary-light) 56%, transparent);
  font-size: var(--fs-caption);
  line-height: 1.65;
  color: var(--color-text-secondary);
}
.sbl-tip-label {
  flex-shrink: 0;
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: var(--color-primary);
  color: var(--color-text-inverse);
  font-size: var(--fs-caption);
  line-height: 1.75;
}
.sbl-tip-text { min-width: 0; overflow-wrap: anywhere; }
.sbl-foot {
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
.sbl-foot-note { font-size: var(--fs-caption); line-height: 1.5; color: var(--color-text-tertiary); }
.sbl-foot-actions { flex-shrink: 0; display: flex; align-items: center; gap: var(--space-2); }
.sbl-btn {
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
.sbl-btn:hover:not(:disabled) { border-color: var(--color-primary); color: var(--color-primary); }
.sbl-btn.pri { border-color: var(--color-primary); background: var(--color-primary); color: var(--color-text-inverse); }
.sbl-btn.pri:hover:not(:disabled) { background: var(--color-primary-hover); color: var(--color-text-inverse); }
.sbl-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.sbl-list { list-style: none; margin: 0; padding: var(--space-2) var(--space-3); }
.sbl-list-row {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-3) var(--space-2);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background-color var(--duration-fast) var(--ease-soft);
}
.sbl-list-row:hover { background: var(--color-bg-subtle); }
.sbl-list-row + .sbl-list-row { border-top: 1px solid var(--color-divider); }
.sbl-list-main { min-width: 0; flex: 1; }
.sbl-list-title { font-size: var(--fs-body); font-weight: 600; color: var(--color-text); }
.sbl-list-desc {
  margin: var(--space-1) 0 0;
  font-size: var(--fs-caption);
  line-height: 1.6;
  color: var(--color-text-secondary);
  overflow-wrap: anywhere;
}
.sbl-list-meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1) var(--space-3);
  margin-top: var(--space-2);
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.sbl-list-time { margin-left: auto; font-variant-numeric: tabular-nums; }
.sbl-list-progress {
  flex-shrink: 0;
  width: 58px;
  text-align: right;
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--color-primary);
}
.sbl-list-track {
  height: 4px;
  margin-top: var(--space-1);
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  overflow: hidden;
}
.sbl-list-track i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--color-secondary);
}
.sbl-empty { padding: var(--space-5); text-align: center; font-size: var(--fs-small); color: var(--color-text-tertiary); }
@media (max-width: 480px) {
  .sbl-head { flex-direction: column; padding-left: var(--space-3); padding-right: var(--space-3); }
  .sbl-progress { width: 100%; }
  .sbl-progress-nums { text-align: left; }
  .sbl-stages { padding-left: var(--space-3); padding-right: var(--space-3); }
  .sbl-guide-wrap { padding-left: var(--space-3); padding-right: var(--space-3); }
  .sbl-chat-tip { margin-left: var(--space-3); margin-right: var(--space-3); }
  .sbl-foot { padding: var(--space-3); align-items: flex-start; }
  .sbl-item { gap: var(--space-2); }
  .sbl-cover { width: 36px; height: 48px; }
  .sbl-item-actions { flex-direction: column; }
}
</style>
