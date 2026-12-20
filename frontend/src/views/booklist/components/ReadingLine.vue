<template>
  <div class="blrl">
    <section
      v-for="(stage, si) in stages"
      :id="'bl-stage-' + (stage.id ?? si)"
      :key="stage.id || si"
      class="blrl-stage"
    >
      <header class="blrl-stage-head">
        <span class="blrl-stage-index">{{ String(si + 1).padStart(2, '0') }}</span>
        <div class="blrl-stage-copy">
          <h3 class="blrl-stage-name">{{ stage.name || (stages.length > 1 ? `第 ${si + 1} 阶段` : '阅读线') }}</h3>
          <p v-if="stage.goal" class="blrl-stage-goal">{{ stage.goal }}</p>
        </div>
        <span class="blrl-stage-count">{{ (stage.items || []).length }} 本</span>
      </header>

      <ol class="blrl-items">
        <li
          v-for="(item, ii) in stage.items || []"
          :key="item.itemId"
          :id="'bl-item-' + item.itemId"
          class="blrl-item"
          :class="{
            'is-done': item.readingState === READING_STATE.COMPLETED,
            'is-reading': item.readingState === READING_STATE.READING,
            'is-pending': item.readingState === READING_STATE.PENDING_PICKUP,
            'is-next': item.itemId === nextItemId,
          }"
        >
          <div class="blrl-rail">
            <span class="blrl-order">{{ ii + 1 }}</span>
            <span class="blrl-line" aria-hidden="true"></span>
          </div>

          <div class="blrl-card">
            <div class="blrl-main" @click="emit('detail', item)">
              <div class="blrl-cover" :class="{ 'no-img': !item.coverUrl || brokenCovers.has(item.itemId) }">
                <img
                  v-if="item.coverUrl && !brokenCovers.has(item.itemId)"
                  :src="item.coverUrl"
                  :alt="item.title"
                  loading="lazy"
                  @error="brokenCovers.add(item.itemId)"
                />
                <span v-else>{{ item.title?.charAt(0) || '书' }}</span>
              </div>
              <div class="blrl-info">
                <div class="blrl-title-row">
                  <span v-if="item.itemId === nextItemId" class="blrl-next-tag">下一本</span>
                  <h4 class="blrl-title">{{ item.title }}</h4>
                  <span v-if="item.bookStatus === 0" class="blrl-tag is-off">已下架</span>
                  <span v-else class="blrl-tag" :class="readingStateClass(item.readingState)">
                    {{ readingStateLabel(item.readingState) }}
                  </span>
                  <span v-if="item.overdue" class="blrl-tag is-overdue">已逾期</span>
                </div>
                <p class="blrl-author">
                  {{ item.author || '佚名' }}
                  <template v-if="item.location"> · {{ item.location }}</template>
                </p>
                <p v-if="item.reason" class="blrl-reason">{{ item.reason }}</p>
                <div class="blrl-sub">
                  <span v-if="item.completed && item.readingState !== READING_STATE.COMPLETED" class="blrl-sub-done">
                    曾读完 · 计入完成
                  </span>
                  <span v-if="item.readingState === READING_STATE.READING && item.dueTime">
                    应还 {{ formatDateTime(item.dueTime) }}
                  </span>
                  <span v-else-if="item.readingState === READING_STATE.PENDING_PICKUP && item.pickupDeadline">
                    请于 {{ formatDateTime(item.pickupDeadline) }} 前取书
                  </span>
                  <span v-else-if="item.bookStatus !== 0 && item.availableCount > 0">
                    可借 {{ item.availableCount }}/{{ item.totalCount }}
                  </span>
                  <span v-else-if="item.bookStatus !== 0">暂无可借</span>
                </div>
              </div>
            </div>

            <div class="blrl-actions">
              <template v-if="editing">
                <el-tooltip content="上移" placement="top">
                  <button
                    type="button"
                    class="blrl-icon-btn"
                    :disabled="ii === 0 || busy"
                    aria-label="上移"
                    @click="emit('move', { stageIndex: si, itemIndex: ii, dir: -1 })"
                  ><AppIcon name="arrow-up" :size="14" /></button>
                </el-tooltip>
                <el-tooltip content="下移" placement="top">
                  <button
                    type="button"
                    class="blrl-icon-btn"
                    :disabled="ii === (stage.items || []).length - 1 || busy"
                    aria-label="下移"
                    @click="emit('move', { stageIndex: si, itemIndex: ii, dir: 1 })"
                  ><AppIcon name="arrow-down" :size="14" /></button>
                </el-tooltip>
                <el-tooltip content="移出书单" placement="top">
                  <button
                    type="button"
                    class="blrl-icon-btn is-danger"
                    :disabled="busy"
                    aria-label="移出书单"
                    @click="emit('remove', item)"
                  ><AppIcon name="trash" :size="14" /></button>
                </el-tooltip>
              </template>
              <template v-else>
                <el-button text size="small" @click="emit('detail', item)">详情</el-button>
                <el-button
                  v-if="item.bookStatus !== 0 && item.readingState === READING_STATE.NOT_STARTED"
                  size="small"
                  type="primary"
                  :disabled="!canBorrow || !(item.availableCount > 0)"
                  :title="borrowTip(item)"
                  :loading="borrowItemId === item.itemId"
                  @click="emit('borrow', item)"
                >{{ item.availableCount > 0 ? '借阅' : '暂无可借' }}</el-button>
                <el-button
                  v-else-if="item.readingState === READING_STATE.PENDING_PICKUP || item.readingState === READING_STATE.READING"
                  size="small"
                  text
                  @click="emit('borrowList')"
                >查看借阅</el-button>
              </template>
            </div>
          </div>
        </li>
      </ol>

      <button v-if="editing" type="button" class="blrl-add" :disabled="busy" @click="emit('add', stage.id)">
        <AppIcon name="plus" :size="14" />向本阶段添加图书
      </button>
    </section>

    <div v-if="!stages.length" class="blrl-empty">
      阅读线还是空的，点击「添加图书」挑几本馆藏，或者用 AI 生成一份书单。
    </div>
  </div>
</template>

<script setup>
import { reactive } from 'vue'
import { formatDateTime } from '@/utils/datetime.js'
import AppIcon from '@/components/AppIcon.vue'
import { READING_STATE, readingStateClass, readingStateLabel } from '@/utils/bookList'

const props = defineProps({
  stages: { type: Array, default: () => [] },
  editing: { type: Boolean, default: false },
  busy: { type: Boolean, default: false },
  nextItemId: { type: [Number, String], default: null },
  canBorrow: { type: Boolean, default: true },
  borrowItemId: { type: [Number, String], default: null },
})
const emit = defineEmits(['detail', 'borrow', 'borrowList', 'remove', 'move', 'add'])

const brokenCovers = reactive(new Set())

const borrowTip = (item) => {
  if (!(item.availableCount > 0)) return '当前馆藏无可借册数，可等图书回库后再借'
  if (!props.canBorrow) return '当前有逾期未还或借阅额度已满，暂时无法借阅'
  return '发起借阅申请'
}
</script>

<style scoped>
.blrl {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.blrl-stage {
  scroll-margin-top: calc(var(--header-height) + 76px);
}
.blrl-stage-head {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  margin-bottom: var(--space-3);
  padding: var(--space-2) var(--space-3);
  border-left: 2px solid var(--color-primary);
  border-radius: 0 var(--radius-md) var(--radius-md) 0;
  background: color-mix(in srgb, var(--color-bg-subtle) 72%, transparent);
}
.blrl-stage-index {
  flex-shrink: 0;
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--color-primary);
  padding-top: 4px;
}
.blrl-stage-copy {
  flex: 1;
  min-width: 0;
}
.blrl-stage-name {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-h3);
  font-weight: 600;
  line-height: 1.35;
  color: var(--color-text);
}
.blrl-stage-goal {
  margin: var(--space-1) 0 0;
  font-size: var(--fs-small);
  line-height: 1.6;
  color: var(--color-text-secondary);
}
.blrl-stage-count {
  flex-shrink: 0;
  padding-top: 4px;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.blrl-items {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}
.blrl-item {
  display: flex;
  gap: var(--space-3);
  scroll-margin-top: calc(var(--header-height) + 88px);
}
.blrl-rail {
  flex-shrink: 0;
  width: 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
}
.blrl-order {
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--color-bg-elevated);
  border: 1px solid var(--color-border-strong);
  color: var(--color-text-secondary);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
}
.blrl-item.is-reading .blrl-order,
.blrl-item.is-next .blrl-order {
  border-color: var(--color-primary);
  background: var(--color-primary);
  color: var(--color-text-inverse);
}
.blrl-item.is-done .blrl-order {
  border-color: var(--color-secondary);
  background: var(--color-secondary);
  color: var(--color-text-inverse);
}
.blrl-line {
  flex: 1;
  width: 1px;
  margin: 4px 0;
  background: var(--color-divider);
}
.blrl-item:last-child .blrl-line {
  background: transparent;
}
.blrl-card {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
  margin-bottom: var(--space-3);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
  transition: border-color var(--duration-fast) var(--ease-soft),
    box-shadow var(--duration-fast) var(--ease-soft);
}
.blrl-card:hover {
  border-color: var(--color-border-strong);
  box-shadow: var(--shadow-sm);
}
.blrl-item.is-next .blrl-card {
  border-color: var(--color-primary);
  box-shadow: 0 0 0 1px var(--color-primary-light);
}
.blrl-main {
  flex: 1;
  min-width: 0;
  display: flex;
  gap: var(--space-3);
  cursor: pointer;
}
.blrl-cover {
  flex-shrink: 0;
  width: 52px;
  height: 70px;
  display: grid;
  place-items: center;
  overflow: hidden;
  border-radius: var(--radius-sm);
  background: var(--color-bg-muted);
  color: var(--color-text-tertiary);
  font-family: var(--font-serif);
  font-size: 20px;
}
.blrl-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.blrl-info {
  min-width: 0;
  flex: 1;
}
.blrl-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2);
}
.blrl-next-tag {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--color-primary);
  color: var(--color-text-inverse);
  font-size: var(--fs-caption);
  line-height: 1.6;
  white-space: nowrap;
}
.blrl-title {
  margin: 0;
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.4;
  color: var(--color-text);
}
.blrl-author {
  margin: var(--space-1) 0 0;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.blrl-reason {
  margin: var(--space-2) 0 0;
  padding-left: var(--space-3);
  border-left: 2px solid var(--color-divider);
  font-size: var(--fs-small);
  line-height: 1.7;
  color: var(--color-text-secondary);
}
.blrl-sub {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin-top: var(--space-2);
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.blrl-sub-done {
  color: var(--color-secondary);
}
.blrl-tag {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  line-height: 1.6;
  white-space: nowrap;
}
.blrl-tag.is-idle {
  background: var(--color-bg-subtle);
  color: var(--color-text-secondary);
}
.blrl-tag.is-reading {
  background: var(--color-primary-light);
  color: var(--color-primary);
}
.blrl-tag.is-pending {
  background: color-mix(in srgb, var(--color-warning) 14%, transparent);
  color: var(--color-warning);
}
.blrl-tag.is-done {
  background: var(--color-secondary-light);
  color: var(--color-secondary);
}
.blrl-tag.is-off,
.blrl-tag.is-overdue {
  background: color-mix(in srgb, var(--color-danger) 12%, transparent);
  color: var(--color-danger);
}
.blrl-actions {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: var(--space-1);
  flex-wrap: wrap;
  justify-content: flex-end;
}
.blrl-icon-btn {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-bg-elevated);
  color: var(--color-text-secondary);
  cursor: pointer;
}
.blrl-icon-btn:hover:not(:disabled) {
  border-color: var(--color-primary);
  color: var(--color-primary);
}
.blrl-icon-btn.is-danger:hover:not(:disabled) {
  border-color: var(--color-danger);
  color: var(--color-danger);
}
.blrl-icon-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.blrl-add {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-left: 36px;
  padding: var(--space-2) var(--space-3);
  border: 1px dashed var(--color-border-strong);
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--color-text-secondary);
  font: inherit;
  font-size: var(--fs-caption);
  cursor: pointer;
}
.blrl-add:hover:not(:disabled) {
  border-color: var(--color-primary);
  color: var(--color-primary);
}
.blrl-empty {
  padding: var(--space-6) var(--space-4);
  text-align: center;
  font-size: var(--fs-small);
  color: var(--color-text-tertiary);
  border: 1px dashed var(--color-border-strong);
  border-radius: var(--radius-md);
}
@media (max-width: 640px) {
  .blrl-card {
    flex-direction: column;
  }
  .blrl-actions {
    justify-content: flex-start;
  }
}
</style>
