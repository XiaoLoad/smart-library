<template>
  <article
    class="blc"
    tabindex="0"
    role="button"
    :aria-label="`打开书单《${item.title}》`"
    @click="emit('open', item)"
    @keyup.enter="emit('open', item)"
  >
    <!-- 封面墙：书单内全部图书按阅读顺序铺满封面区域 -->
    <div class="blc-stage" :class="{ 'is-empty': !covers.length }">
      <div v-if="covers.length" class="blc-wall" :aria-label="`共 ${covers.length} 本书`">
        <div v-for="(row, ri) in coverRows" :key="ri" class="blc-row">
          <div
            v-for="(b, i) in row"
            :key="b.bookId ?? i"
            class="blc-tile"
            :class="'tone-' + b.tone"
          >
            <img
              v-if="b.coverUrl && !brokenCovers.has(b.bookId)"
              :src="b.coverUrl"
              :alt="b.title || item.title"
              loading="lazy"
              @error="brokenCovers.add(b.bookId)"
            />
            <span v-else class="blc-tile-char">{{ b.title?.charAt(0) || '书' }}</span>
          </div>
        </div>
      </div>
      <div v-else class="blc-fallback">
        <span class="blc-fallback-char">{{ item.title?.charAt(0) || '书' }}</span>
        <em>READING LIST</em>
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

const TONE_COUNT = 5
// 行数随书本数量增加，保证每本都有位置且铺满封面区域
const ROW_LIMIT_ONE = 4
const ROW_LIMIT_TWO = 12
const ROW_LIMIT_THREE = 24
const ROW_LIMIT_FOUR = 40
const ROWS_ONE = 1
const ROWS_TWO = 2
const ROWS_THREE = 3
const ROWS_FOUR = 4
const ROWS_FIVE = 5

const props = defineProps({
  item: { type: Object, required: true },
})
const emit = defineEmits(['open'])

const brokenCovers = reactive(new Set())
const covers = computed(() => {
  const raw = Array.isArray(props.item.coverBooks) ? props.item.coverBooks : []
  // 兼容旧接口字段 coverUrls，避免前端先于后端更新时封面区域空白
  const legacy = Array.isArray(props.item.coverUrls) ? props.item.coverUrls : []
  const list = raw.length
    ? raw
    : legacy.map((url, i) => ({ bookId: `legacy-${i}`, title: '', coverUrl: url }))
  return list.map((b, i) => ({
    bookId: b.bookId ?? i,
    title: b.title || '',
    coverUrl: b.coverUrl || '',
    tone: i % TONE_COUNT,
  }))
})
const coverRows = computed(() => {
  const list = covers.value
  const n = list.length
  if (!n) return []
  let rowCount = ROWS_FIVE
  if (n <= ROW_LIMIT_ONE) rowCount = ROWS_ONE
  else if (n <= ROW_LIMIT_TWO) rowCount = ROWS_TWO
  else if (n <= ROW_LIMIT_THREE) rowCount = ROWS_THREE
  else if (n <= ROW_LIMIT_FOUR) rowCount = ROWS_FOUR
  const base = Math.floor(n / rowCount)
  const rem = n % rowCount
  const rows = []
  let cursor = 0
  for (let r = 0; r < rowCount; r++) {
    const size = base + (r < rem ? 1 : 0)
    rows.push(list.slice(cursor, cursor + size))
    cursor += size
  }
  return rows
})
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

/* 封面墙：auto-fit 自动按书本数量铺满整个封面区域 */
.blc-stage {
  position: relative;
  height: 166px;
  overflow: hidden;
  background: linear-gradient(150deg, var(--color-bg-subtle), var(--color-bg-muted));
}
.blc-stage::after {
  content: '';
  position: absolute;
  inset: auto 0 0 0;
  height: 1px;
  background: var(--color-divider);
  z-index: 3;
}
.blc-wall {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
  background: var(--color-border);
}
/* 每行等分高度、行内书本等分宽度，全部书目铺满整个封面区域 */
.blc-row {
  flex: 1;
  min-height: 0;
  display: flex;
  gap: 2px;
}
.blc-tile {
  position: relative;
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: grid;
  place-items: center;
  overflow: hidden;
  background: var(--color-bg-muted);
}
.blc-tile.tone-0 { background: color-mix(in srgb, var(--color-primary) 24%, var(--color-bg-muted)); }
.blc-tile.tone-1 { background: color-mix(in srgb, var(--color-secondary) 26%, var(--color-bg-muted)); }
.blc-tile.tone-2 { background: color-mix(in srgb, var(--color-warning) 24%, var(--color-bg-muted)); }
.blc-tile.tone-3 { background: color-mix(in srgb, var(--color-danger) 20%, var(--color-bg-muted)); }
.blc-tile.tone-4 { background: color-mix(in srgb, var(--color-info) 22%, var(--color-bg-muted)); }
.blc-tile img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
  transition: transform var(--duration-slow) var(--ease-out);
}
.blc:hover .blc-tile img {
  transform: scale(1.05);
}
.blc-tile-char {
  font-family: var(--font-serif);
  font-size: clamp(12px, 2.2vw, 22px);
  font-weight: 600;
  color: color-mix(in srgb, var(--color-text) 72%, transparent);
  user-select: none;
}
.blc-fallback {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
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
