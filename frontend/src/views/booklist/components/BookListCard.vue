<template>
  <article
    class="blc"
    tabindex="0"
    role="button"
    :aria-label="`打开书单《${item.title}》`"
    @click="emit('open', item)"
    @keyup.enter="emit('open', item)"
  >
    <!-- 封面舞台：把书单前几本封面扇形摊开，一眼看出这是什么书单 -->
    <div class="blc-stage">
      <div class="blc-stage-glow" aria-hidden="true"></div>
      <div
        class="blc-stack"
        :class="[`is-count-${stackCount}`, { 'is-empty': !covers.length }]"
      >
        <template v-if="covers.length">
          <div v-for="(url, i) in covers" :key="url + i" class="blc-book" :class="'book-' + i">
            <img
              v-if="!brokenCovers.has(url)"
              :src="url"
              :alt="item.title"
              loading="lazy"
              @error="brokenCovers.add(url)"
            />
            <span v-else class="blc-book-fb">{{ item.title?.charAt(0) || '书' }}</span>
          </div>
        </template>
        <div v-else class="blc-fallback">
          <span class="blc-fallback-char">{{ item.title?.charAt(0) || '书' }}</span>
          <em>READING LIST</em>
        </div>
      </div>

      <span class="blc-source" :class="{ 'is-ai': item.source === BOOK_LIST_SOURCE_AI }">
        {{ sourceLabel(item.source) }}
      </span>
      <span v-if="isDone" class="blc-state-badge is-done">已读完</span>
      <span v-else-if="item.readingCount > 0" class="blc-state-badge is-reading">在读 {{ item.readingCount }} 本</span>
    </div>

    <div class="blc-body">
      <div class="blc-kicker">
        <span>{{ item.bookCount || 0 }} 本图书</span>
        <span v-if="item.strategyLabel" class="blc-strategy" :title="item.strategyLabel">{{ item.strategyLabel }}</span>
      </div>
      <h3 class="blc-title" :title="item.title">{{ item.title }}</h3>
      <p class="blc-desc">{{ item.description || '还没有简介，打开书单看看书目吧。' }}</p>

      <div class="blc-progress">
        <div class="blc-progress-head">
          <span>已读完 {{ item.completedCount || 0 }} / {{ item.bookCount || 0 }} 本</span>
          <strong>{{ percent }}%</strong>
        </div>
        <div class="blc-track" role="progressbar" :aria-valuenow="percent" aria-valuemin="0" aria-valuemax="100">
          <span class="blc-fill" :style="{ width: percent + '%' }"></span>
        </div>
        <div class="blc-progress-foot">
          <span v-if="item.readingCount > 0">在读 {{ item.readingCount }} 本</span>
          <span v-if="item.pendingPickupCount > 0">待取书 {{ item.pendingPickupCount }} 本</span>
          <span v-if="!item.bookCount" class="blc-muted">空书单 · 等你添书</span>
          <span v-if="isDone" class="blc-all-done">全部读完</span>
        </div>
      </div>
    </div>

    <footer class="blc-foot">
      <span class="blc-time">{{ updatedText }}</span>
      <span class="blc-go">打开书单 <i aria-hidden="true">→</i></span>
    </footer>
  </article>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { formatDateTime } from '@/utils/datetime.js'
import { BOOK_LIST_SOURCE_AI, clampPercent, sourceLabel } from '@/utils/bookList'

const props = defineProps({
  item: { type: Object, required: true },
})
const emit = defineEmits(['open'])

const MAX_STACK_COVERS = 3
const brokenCovers = reactive(new Set())
const covers = computed(() => {
  const list = Array.isArray(props.item.coverUrls) ? props.item.coverUrls.filter(Boolean) : []
  return list.slice(0, MAX_STACK_COVERS)
})
const stackCount = computed(() => Math.max(1, covers.value.length))
const percent = computed(() => clampPercent(props.item.progressPercent))
const isDone = computed(() => props.item.bookCount > 0 && props.item.progressPercent >= 100)
const updatedText = computed(() => {
  const text = formatDateTime(props.item.updateTime)
  return text ? `更新于 ${text}` : ''
})
</script>

<style scoped>
.blc {
  position: relative;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-elevated);
  overflow: hidden;
  cursor: pointer;
  transition: border-color var(--duration) var(--ease-soft),
    box-shadow var(--duration) var(--ease-soft), transform var(--duration) var(--ease-out);
}
.blc:hover,
.blc:focus-visible {
  border-color: color-mix(in srgb, var(--color-primary) 55%, var(--color-border));
  box-shadow: var(--shadow-lg);
  transform: translateY(-3px);
  outline: none;
}
.blc:focus-visible {
  box-shadow: 0 0 0 2px var(--color-primary-light), var(--shadow-lg);
}

/* 封面舞台 */
.blc-stage {
  position: relative;
  height: 156px;
  overflow: hidden;
  background:
    radial-gradient(circle at 18% 20%, var(--color-bg-subtle), transparent 60%),
    linear-gradient(150deg, var(--color-bg-subtle), var(--color-bg-muted));
}
.blc-stage::after {
  content: '';
  position: absolute;
  inset: auto 0 0 0;
  height: 1px;
  background: var(--color-divider);
}
.blc-stage-glow {
  position: absolute;
  width: 180px;
  height: 180px;
  left: 50%;
  top: 50%;
  transform: translate(-50%, -50%);
  border-radius: 50%;
  background: radial-gradient(circle, color-mix(in srgb, var(--color-primary) 14%, transparent), transparent 68%);
  pointer-events: none;
}
.blc-stack {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}
.blc-book {
  position: absolute;
  top: 50%;
  left: 50%;
  width: 70px;
  height: 100px;
  margin: -50px 0 0 -35px;
  border-radius: var(--radius-sm);
  overflow: hidden;
  display: grid;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--color-text) 12%, transparent);
  background: var(--color-bg-elevated);
  box-shadow: 0 14px 24px -14px color-mix(in srgb, var(--color-text) 55%, transparent);
  transition: transform var(--duration-slow) var(--ease-out);
}
.blc-book img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.blc-book-fb {
  font-family: var(--font-serif);
  font-size: 24px;
  color: var(--color-primary);
}
.blc-stack.is-count-1 .book-0 {
  transform: translate(0, -2px) rotate(-3deg);
  z-index: 2;
}
.blc-stack.is-count-2 .book-0 {
  transform: translate(-26px, 4px) rotate(-7deg);
  z-index: 1;
}
.blc-stack.is-count-2 .book-1 {
  transform: translate(26px, -2px) rotate(6deg);
  z-index: 2;
}
.blc-stack.is-count-3 .book-0 {
  transform: translate(-44px, 8px) rotate(-10deg);
  z-index: 1;
}
.blc-stack.is-count-3 .book-1 {
  transform: translate(0, -6px);
  z-index: 2;
}
.blc-stack.is-count-3 .book-2 {
  transform: translate(44px, 8px) rotate(10deg);
  z-index: 1;
}
.blc:hover .blc-stack.is-count-3 .book-0 { transform: translate(-52px, 10px) rotate(-13deg); }
.blc:hover .blc-stack.is-count-3 .book-1 { transform: translate(0, -10px); }
.blc:hover .blc-stack.is-count-3 .book-2 { transform: translate(52px, 10px) rotate(13deg); }
.blc:hover .blc-stack.is-count-2 .book-0 { transform: translate(-32px, 5px) rotate(-9deg); }
.blc:hover .blc-stack.is-count-2 .book-1 { transform: translate(32px, -4px) rotate(8deg); }
.blc-fallback {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--space-1);
  color: var(--color-primary);
}
.blc-fallback-char {
  width: 64px;
  height: 64px;
  display: grid;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--color-primary) 35%, transparent);
  border-radius: 50%;
  font-family: var(--font-serif);
  font-size: 28px;
  background: color-mix(in srgb, var(--color-bg-elevated) 70%, transparent);
}
.blc-fallback em {
  font-style: normal;
  font-family: var(--font-mono);
  font-size: 9px;
  letter-spacing: 0.18em;
  color: var(--color-text-tertiary);
}
.blc-source {
  position: absolute;
  top: var(--space-3);
  left: var(--space-3);
  z-index: 4;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  background: color-mix(in srgb, var(--color-bg-elevated) 86%, transparent);
  color: var(--color-text-secondary);
  font-size: var(--fs-caption);
  line-height: 1.7;
  backdrop-filter: blur(6px);
}
.blc-source.is-ai {
  background: var(--color-primary);
  color: var(--color-text-inverse);
}
.blc-state-badge {
  position: absolute;
  top: var(--space-3);
  right: var(--space-3);
  z-index: 4;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  line-height: 1.7;
  backdrop-filter: blur(6px);
}
.blc-state-badge.is-done {
  background: var(--color-secondary);
  color: var(--color-text-inverse);
}
.blc-state-badge.is-reading {
  background: color-mix(in srgb, var(--color-bg-elevated) 88%, transparent);
  color: var(--color-primary);
  border: 1px solid color-mix(in srgb, var(--color-primary) 35%, transparent);
}

/* 正文 */
.blc-body {
  flex: 1;
  padding: var(--space-4) var(--space-4) var(--space-3);
}
.blc-kicker {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  margin-bottom: var(--space-2);
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.blc-strategy {
  max-width: 60%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--color-primary);
}
.blc-title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-h3);
  font-weight: 600;
  line-height: 1.35;
  color: var(--color-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.blc-desc {
  margin: var(--space-2) 0 var(--space-4);
  min-height: 2.9em;
  font-size: var(--fs-small);
  line-height: 1.6;
  color: var(--color-text-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.blc-progress-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  font-size: var(--fs-caption);
  color: var(--color-text-secondary);
}
.blc-progress-head strong {
  font-family: var(--font-mono);
  font-size: var(--fs-small);
  color: var(--color-primary);
}
.blc-track {
  height: 4px;
  margin-top: 6px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-muted);
  overflow: hidden;
}
.blc-fill {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: linear-gradient(90deg, var(--color-primary), var(--color-secondary));
  transition: width var(--duration-slow) var(--ease-out);
}
.blc-progress-foot {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1) var(--space-3);
  margin-top: 6px;
  min-height: 1.5em;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.blc-all-done {
  color: var(--color-secondary);
}
.blc-muted {
  color: var(--color-text-tertiary);
}
.blc-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: var(--space-2) var(--space-4);
  border-top: 1px solid var(--color-divider);
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.blc-go {
  color: var(--color-primary);
  font-weight: 500;
}
.blc-go i {
  display: inline-block;
  font-style: normal;
  transition: transform var(--duration-fast) var(--ease-soft);
}
.blc:hover .blc-go i {
  transform: translateX(3px);
}
</style>
