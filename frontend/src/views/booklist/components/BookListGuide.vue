<template>
  <section class="blg">
    <header class="blg-head">
      <span class="blg-eyebrow">阅读导读</span>
      <h2>怎么读这份书单</h2>
    </header>

    <div v-if="metaChips.length" class="blg-meta">
      <span v-for="chip in metaChips" :key="chip.label" class="blg-chip" :class="{ 'is-warn': chip.warn }">
        {{ chip.label }}
      </span>
    </div>

    <div v-if="detail.guide" class="blg-guide">
      <template v-for="(line, i) in guideLines" :key="i">
        <h3 v-if="line.type === 'heading'" class="blg-guide-heading">{{ line.text }}</h3>
        <p v-else-if="line.type === 'text'" class="blg-guide-p">{{ line.text }}</p>
        <div v-else class="blg-guide-gap"></div>
      </template>
    </div>
    <p v-else class="blg-empty">
      这份书单还没有导读。可以点击上方「编辑」补充阅读建议，或让 AI 帮你生成一份新书单。
    </p>

    <div class="blg-legend" aria-label="阅读状态统计">
      <span class="blg-legend-item">
        <i class="is-reading" aria-hidden="true"></i>在读 {{ detail.readingCount || 0 }}
      </span>
      <span class="blg-legend-item">
        <i class="is-pending" aria-hidden="true"></i>待取书 {{ detail.pendingPickupCount || 0 }}
      </span>
      <span class="blg-legend-item">
        <i class="is-idle" aria-hidden="true"></i>未开始 {{ detail.notStartedCount || 0 }}
      </span>
    </div>

    <p class="blg-tip">进度按借阅历史自动统计：已归还的图书计为已读完，无需手动打卡。</p>
    <p v-if="detail.source === BOOK_LIST_SOURCE_AI" class="blg-disclaimer">
      导读与推荐理由由 AI 生成，仅供参考；书目均来自馆藏并已校验，请以实际馆藏状态为准。
    </p>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { BOOK_LIST_SOURCE_AI, parseGuideLines } from '@/utils/bookList'

const props = defineProps({
  detail: { type: Object, required: true },
})

const meta = computed(() => props.detail.generationMeta || {})
const guideLines = computed(() => parseGuideLines(props.detail.guide || ''))
const metaChips = computed(() => {
  const m = meta.value
  const chips = []
  if (m.theme) chips.push({ label: `主题：${m.theme}`, warn: false })
  if (props.detail.strategyLabel) chips.push({ label: props.detail.strategyLabel, warn: false })
  if (m.historyCount != null) chips.push({ label: `基于 ${m.historyCount} 本历史借阅`, warn: false })
  if (m.filteredCount > 0) chips.push({ label: `已过滤 ${m.filteredCount} 本未收录`, warn: true })
  if (m.fallbackUsed) chips.push({ label: 'AI 暂不可用 · 基础书单', warn: true })
  return chips
})
</script>

<style scoped>
.blg {
  position: relative;
  padding: var(--space-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-elevated);
  overflow: hidden;
}
.blg::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, var(--color-primary), var(--color-secondary));
}
.blg-head {
  margin-bottom: var(--space-3);
}
.blg-eyebrow {
  display: block;
  margin-bottom: var(--space-1);
  font-size: var(--fs-caption);
  letter-spacing: var(--ls-wide);
  color: var(--color-primary);
}
.blg-head h2 {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-h3);
  font-weight: 600;
  color: var(--color-text);
}
.blg-meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1);
  margin-bottom: var(--space-4);
}
.blg-chip {
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--color-bg-subtle);
  color: var(--color-text-secondary);
  font-size: var(--fs-caption);
  line-height: 1.7;
}
.blg-chip.is-warn {
  background: color-mix(in srgb, var(--color-warning) 14%, transparent);
  color: var(--color-warning);
}
.blg-guide-heading {
  margin: var(--space-3) 0 var(--space-1);
  font-family: var(--font-serif);
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--color-text);
}
.blg-guide-heading:first-child {
  margin-top: 0;
}
.blg-guide-p {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.85;
  color: var(--color-text-secondary);
  white-space: pre-wrap;
  word-break: break-word;
}
.blg-guide-gap {
  height: var(--space-2);
}
.blg-empty {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.75;
  color: var(--color-text-tertiary);
}
.blg-legend {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2) var(--space-3);
  margin-top: var(--space-4);
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-divider);
  font-size: var(--fs-caption);
  color: var(--color-text-secondary);
}
.blg-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.blg-legend-item i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--color-border-strong);
}
.blg-legend-item i.is-reading { background: var(--color-primary); }
.blg-legend-item i.is-pending { background: var(--color-warning); }
.blg-tip {
  margin: var(--space-3) 0 0;
  font-size: var(--fs-caption);
  line-height: 1.65;
  color: var(--color-text-tertiary);
}
.blg-disclaimer {
  margin: var(--space-3) 0 0;
  padding-top: var(--space-3);
  border-top: 1px dashed var(--color-divider);
  font-size: var(--fs-caption);
  line-height: 1.65;
  color: var(--color-text-tertiary);
}
</style>
