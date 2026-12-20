<template>
  <header class="blh">
    <!-- 背景氛围：用书单前两本封面做模糊底图，文字区仍保证对比度 -->
    <div class="blh-ambient" aria-hidden="true">
      <img v-for="b in ambientBooks" :key="'amb-' + b.key" :src="b.coverUrl" alt="" />
      <div class="blh-veil"></div>
    </div>

    <div class="blh-inner">
      <div class="blh-copy">
        <div class="blh-topline">
          <span class="blh-eyebrow">{{ sourceLabel(detail.source) }} · READING LIST</span>
          <span v-if="detail.updateTime" class="blh-time">更新于 {{ formatDateTime(detail.updateTime) }}</span>
        </div>

        <h1 class="blh-title">{{ detail.title }}</h1>
        <p v-if="detail.description" class="blh-desc">{{ detail.description }}</p>

        <div class="blh-chips">
          <span class="blh-chip">共 {{ detail.totalCount || 0 }} 本</span>
          <span class="blh-chip">已读完 {{ detail.completedCount || 0 }} 本</span>
          <span v-if="detail.readingCount > 0" class="blh-chip">在读 {{ detail.readingCount }} 本</span>
          <span v-if="detail.pendingPickupCount > 0" class="blh-chip">待取书 {{ detail.pendingPickupCount }} 本</span>
          <span v-if="detail.strategyLabel" class="blh-chip">{{ detail.strategyLabel }}</span>
        </div>

        <div class="blh-progress">
          <div class="blh-progress-head">
            <span>阅读进度</span>
            <strong>{{ percent }}%</strong>
          </div>
          <div
            class="blh-track"
            role="progressbar"
            :aria-valuenow="percent"
            aria-valuemin="0"
            aria-valuemax="100"
          >
            <span :style="{ width: percent + '%' }"></span>
          </div>
        </div>

        <div class="blh-cta-row">
          <button v-if="detail.nextBookId != null" type="button" class="blh-cta" @click="emit('next')">
            <span class="blh-cta-label">继续阅读</span>
            <span class="blh-cta-title">《{{ detail.nextBookTitle }}》</span>
            <span class="blh-cta-arrow" aria-hidden="true">→</span>
          </button>
          <span v-else-if="detail.totalCount > 0" class="blh-done-note">书单里的书都读完了</span>
          <span v-else class="blh-done-note">书单还是空的，先添加几本书吧</span>
        </div>
      </div>

      <!-- 右侧封面扇面：一眼看清这份书单读的是哪些书 -->
      <div class="blh-visual" aria-hidden="true">
        <div v-if="books.length" class="blh-stack" :class="`is-count-${stackCount}`">
          <div v-for="(b, i) in books" :key="b.key" class="blh-book" :class="'book-' + i">
            <img
              v-if="b.coverUrl && !brokenCovers.has(b.key)"
              :src="b.coverUrl"
              :alt="b.title"
              @error="brokenCovers.add(b.key)"
            />
            <span v-else class="blh-book-fb">{{ b.title?.charAt(0) || '书' }}</span>
          </div>
        </div>
        <div v-else class="blh-visual-empty">
          <span>{{ detail.title?.charAt(0) || '书' }}</span>
          <em>READING LIST</em>
        </div>
      </div>
    </div>
  </header>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { formatDateTime } from '@/utils/datetime.js'
import { clampPercent, sourceLabel } from '@/utils/bookList'

const MAX_VISUAL_BOOKS = 5
const MAX_AMBIENT_BOOKS = 2

const props = defineProps({
  detail: { type: Object, required: true },
})
const emit = defineEmits(['next'])

const brokenCovers = reactive(new Set())
const percent = computed(() => clampPercent(props.detail.progressPercent))
const books = computed(() => {
  const list = []
  for (const stage of props.detail.stages || []) {
    for (const item of stage.items || []) {
      list.push({
        key: item.itemId ?? `${item.bookId}-${list.length}`,
        title: item.title,
        coverUrl: item.coverUrl || '',
      })
      if (list.length >= MAX_VISUAL_BOOKS) return list
    }
  }
  return list
})
const stackCount = computed(() => Math.min(books.value.length, MAX_VISUAL_BOOKS))
const ambientBooks = computed(() =>
  books.value.filter((b) => b.coverUrl).slice(0, MAX_AMBIENT_BOOKS)
)
</script>

<style scoped>
.blh {
  position: relative;
  overflow: hidden;
  border-radius: var(--radius-lg);
  color: var(--color-text-inverse);
  background: linear-gradient(
    125deg,
    var(--color-primary) 0%,
    color-mix(in srgb, var(--color-primary) 72%, var(--color-text)) 100%
  );
  box-shadow: var(--shadow-md);
}
.blh-ambient {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
}
.blh-ambient img {
  position: absolute;
  top: -20%;
  left: -10%;
  width: 120%;
  height: 140%;
  object-fit: cover;
  filter: blur(46px) saturate(1.25);
  opacity: 0.34;
  transform: scale(1.08);
}
.blh-ambient img:nth-child(2) {
  left: -32%;
  top: -28%;
  opacity: 0.22;
  transform: scale(1.2);
}
.blh-veil {
  position: absolute;
  inset: 0;
  background: linear-gradient(
    100deg,
    color-mix(in srgb, var(--color-primary) 94%, transparent) 0%,
    color-mix(in srgb, var(--color-primary) 78%, transparent) 52%,
    color-mix(in srgb, var(--color-primary) 58%, transparent) 100%
  );
}
.blh-inner {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1.2fr) minmax(240px, 0.8fr);
  align-items: center;
  gap: var(--space-5);
  min-height: 300px;
  padding: var(--space-6);
}
.blh-copy {
  min-width: 0;
}
.blh-topline {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2) var(--space-4);
}
.blh-eyebrow {
  font-size: var(--fs-caption);
  letter-spacing: var(--ls-wide);
  color: color-mix(in srgb, var(--color-text-inverse) 82%, transparent);
}
.blh-time {
  font-size: var(--fs-caption);
  color: color-mix(in srgb, var(--color-text-inverse) 62%, transparent);
}
.blh-title {
  margin: var(--space-3) 0 0;
  max-width: 100%;
  font-family: var(--font-serif);
  font-size: clamp(1.7rem, 3vw, 2.35rem);
  font-weight: 600;
  line-height: 1.25;
  letter-spacing: var(--ls-tight);
  color: var(--color-text-inverse);
  text-wrap: balance;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.blh-desc {
  max-width: 40em;
  margin: var(--space-2) 0 0;
  font-size: var(--fs-body);
  line-height: 1.7;
  color: color-mix(in srgb, var(--color-text-inverse) 80%, transparent);
}
.blh-chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin-top: var(--space-4);
}
.blh-chip {
  padding: 2px 10px;
  border: 1px solid color-mix(in srgb, var(--color-text-inverse) 20%, transparent);
  border-radius: var(--radius-pill);
  background: color-mix(in srgb, var(--color-text-inverse) 10%, transparent);
  color: color-mix(in srgb, var(--color-text-inverse) 90%, transparent);
  font-size: var(--fs-caption);
  line-height: 1.7;
  backdrop-filter: blur(4px);
}
.blh-progress {
  margin-top: var(--space-5);
  max-width: 420px;
}
.blh-progress-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  font-size: var(--fs-caption);
  color: color-mix(in srgb, var(--color-text-inverse) 78%, transparent);
}
.blh-progress-head strong {
  font-family: var(--font-mono);
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--color-text-inverse);
}
.blh-track {
  height: 5px;
  margin-top: 6px;
  border-radius: var(--radius-pill);
  background: color-mix(in srgb, var(--color-text-inverse) 20%, transparent);
  overflow: hidden;
}
.blh-track span {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: linear-gradient(
    90deg,
    var(--color-text-inverse),
    color-mix(in srgb, var(--color-text-inverse) 72%, var(--color-secondary))
  );
  transition: width var(--duration-slow) var(--ease-out);
}
.blh-cta-row {
  margin-top: var(--space-5);
}
.blh-cta {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  max-width: 100%;
  height: 42px;
  padding: 0 var(--space-4);
  border: none;
  border-radius: var(--radius-pill);
  background: var(--color-bg-elevated);
  color: var(--color-primary);
  font: inherit;
  font-size: var(--fs-small);
  cursor: pointer;
  box-shadow: var(--shadow-md);
  transition: transform var(--duration-fast) var(--ease-soft),
    box-shadow var(--duration-fast) var(--ease-soft);
}
.blh-cta:hover {
  transform: translateY(-1px);
  box-shadow: var(--shadow-lg);
}
.blh-cta-label {
  flex-shrink: 0;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}
.blh-cta-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 600;
}
.blh-cta-arrow {
  flex-shrink: 0;
  transition: transform var(--duration-fast) var(--ease-soft);
}
.blh-cta:hover .blh-cta-arrow {
  transform: translateX(3px);
}
.blh-done-note {
  font-size: var(--fs-small);
  color: color-mix(in srgb, var(--color-text-inverse) 80%, transparent);
}

/* 右侧封面扇面 */
.blh-visual {
  position: relative;
  height: 236px;
  min-width: 0;
}
.blh-stack {
  position: absolute;
  inset: 0;
}
.blh-book {
  position: absolute;
  top: 50%;
  left: 50%;
  width: 106px;
  height: 150px;
  margin: -75px 0 0 -53px;
  display: grid;
  place-items: center;
  overflow: hidden;
  border-radius: var(--radius-sm);
  border: 1px solid color-mix(in srgb, var(--color-text) 18%, transparent);
  background: var(--color-bg-elevated);
  box-shadow: 0 18px 34px -16px color-mix(in srgb, var(--color-text) 65%, transparent);
  transition: transform var(--duration-slow) var(--ease-out);
}
.blh-book img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.blh-book-fb {
  font-family: var(--font-serif);
  font-size: 34px;
  color: var(--color-primary);
}
.blh-stack.is-count-1 .book-0 {
  transform: rotate(-3deg) scale(1.06);
  z-index: 2;
}
.blh-stack.is-count-2 .book-0 {
  transform: translate(-38px, 4px) rotate(-6deg);
  z-index: 1;
}
.blh-stack.is-count-2 .book-1 {
  transform: translate(38px, -2px) rotate(6deg) scale(0.96);
  z-index: 2;
}
.blh-stack.is-count-3 .book-0 {
  transform: translate(-74px, 8px) rotate(-9deg) scale(0.96);
  z-index: 1;
}
.blh-stack.is-count-3 .book-1 {
  transform: translate(0, -6px) scale(1.05);
  z-index: 2;
}
.blh-stack.is-count-3 .book-2 {
  transform: translate(74px, 10px) rotate(9deg) scale(0.92);
  z-index: 1;
}
.blh-stack.is-count-4 .book-0 {
  transform: translate(-88px, 10px) rotate(-10deg) scale(0.92);
  z-index: 1;
}
.blh-stack.is-count-4 .book-1 {
  transform: translate(-20px, -6px) rotate(-2deg) scale(1.02);
  z-index: 2;
}
.blh-stack.is-count-4 .book-2 {
  transform: translate(48px, 6px) rotate(6deg) scale(0.95);
  z-index: 2;
}
.blh-stack.is-count-4 .book-3 {
  transform: translate(104px, 18px) rotate(13deg) scale(0.84);
  z-index: 1;
}
.blh-stack.is-count-5 .book-0 {
  transform: translate(-72px, 2px) rotate(-5deg) scale(1.04);
  z-index: 5;
}
.blh-stack.is-count-5 .book-1 {
  transform: translate(6px, -8px) rotate(4deg);
  z-index: 4;
}
.blh-stack.is-count-5 .book-2 {
  transform: translate(72px, 10px) rotate(11deg) scale(0.92);
  z-index: 3;
}
.blh-stack.is-count-5 .book-3 {
  transform: translate(-128px, 18px) rotate(-12deg) scale(0.86);
  z-index: 2;
}
.blh-stack.is-count-5 .book-4 {
  transform: translate(124px, 24px) rotate(17deg) scale(0.8);
  z-index: 1;
}
.blh:hover .blh-stack.is-count-5 .book-0 { transform: translate(-80px, 0) rotate(-7deg) scale(1.05); }
.blh:hover .blh-stack.is-count-5 .book-1 { transform: translate(8px, -12px) rotate(5deg); }
.blh:hover .blh-stack.is-count-5 .book-2 { transform: translate(82px, 12px) rotate(13deg) scale(0.92); }
.blh:hover .blh-stack.is-count-5 .book-3 { transform: translate(-140px, 20px) rotate(-14deg) scale(0.86); }
.blh:hover .blh-stack.is-count-5 .book-4 { transform: translate(136px, 26px) rotate(19deg) scale(0.8); }
.blh-visual-empty {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  color: color-mix(in srgb, var(--color-text-inverse) 75%, transparent);
}
.blh-visual-empty span {
  width: 92px;
  height: 92px;
  display: grid;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--color-text-inverse) 30%, transparent);
  border-radius: 50%;
  font-family: var(--font-serif);
  font-size: 42px;
}
.blh-visual-empty em {
  font-style: normal;
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.18em;
}
@media (max-width: 900px) {
  .blh-inner {
    grid-template-columns: 1fr;
    min-height: 0;
    padding: var(--space-5);
  }
  .blh-visual {
    display: none;
  }
  .blh-title {
    font-size: var(--fs-h2);
  }
}
</style>
