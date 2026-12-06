<template>
  <!-- 本轮注入的知识库来源。生成期间自动展开，结束后收回成一行；点标题栏展开 / 收起，
       展开后点某一条看片段摘要。正文里的 [n] 角标与这里的编号一一对应 -->
  <div ref="rootEl" class="ac-src" :class="{ 'is-open': open }">
    <button type="button" class="ac-src-head" :aria-expanded="open" @click="toggle">
      <AppIcon name="knowledge" :size="13" />
      <span>参考资料</span>
      <span class="ac-src-count">{{ m.ragSources.length }}</span>
      <AppIcon name="chevron-down" :size="12" class="ac-src-chev" />
    </button>

    <div class="ac-src-fold">
      <div class="ac-src-body">
        <ol class="ac-src-list">
          <li v-for="(s, si) in m.ragSources" :key="si" class="ac-src-item">
            <button
              type="button"
              class="ac-src-btn"
              :class="{ 'is-open': m.ragOpenIndex === si }"
              :aria-expanded="m.ragOpenIndex === si"
              :title="s.docTitle"
              @click="toggleItem(si)"
            >
              <span class="ac-src-no">{{ s.sourceNo ?? si + 1 }}</span>
              <span class="ac-src-title">{{ s.docTitle }}</span>
              <AppIcon name="chevron-down" :size="12" class="ac-src-chev" />
            </button>
            <blockquote v-if="m.ragOpenIndex === si" class="ac-src-snippet">{{ s.snippet }}</blockquote>
          </li>
        </ol>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'
import AppIcon from '@/components/AppIcon.vue'

const props = defineProps({
  m: { type: Object, required: true },
})

const rootEl = ref(null)
// 与样式中展开过渡的时长（--duration）对应，略留余量
const FOLD_MS = 290

const running = computed(() => !!props.m._timelineRunning)
// 生成期间展开，看得到正在参考哪些资料；结束后收回，把位置让给正文。
// 读者点过标题栏之后（ragOpenUser 为 true / false）以读者的选择为准
const open = computed(() => props.m.ragOpenUser ?? running.value)

const toggle = () => {
  props.m.ragOpenUser = !open.value
}

// 同一时间只展开一条，再点一次收起
const toggleItem = (si) => {
  props.m.ragOpenIndex = props.m.ragOpenIndex === si ? -1 : si
}

const scrollSnippetIntoView = () => {
  rootEl.value?.querySelector('.ac-src-snippet')?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
}

/** 正文角标 [n] 的入口：确保整块是展开的，并把对应片段滚进视野 */
const reveal = (si) => {
  const wasOpen = open.value
  props.m.ragOpenUser = true
  props.m.ragOpenIndex = si
  if (wasOpen) nextTick(scrollSnippetIntoView)
  else setTimeout(scrollSnippetIntoView, FOLD_MS)
}
defineExpose({ open, reveal })
</script>

<style scoped>
.ac-src {
  margin: 4px 0 12px;
}

/* 标题栏：收起时只有这一行 */
.ac-src-head {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 26px;
  padding: 3px 8px 3px 0;
  border: none;
  border-radius: var(--ai-r-s);
  background: none;
  color: var(--ai-ink-3);
  font: inherit;
  font-size: 12px;
  line-height: 1.5;
  text-align: left;
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft);
}
.ac-src-head:hover {
  color: var(--ai-indigo);
}
.ac-src-count {
  min-width: 16px;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--ai-paper-2);
  color: var(--ai-ink-3);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  text-align: center;
  line-height: 16px;
}
.ac-src-head:hover .ac-src-count {
  color: var(--ai-indigo);
}

/* 高度自适应的展开 / 收起：grid 行高 0fr ↔ 1fr（与过程块同一套交互）。
   内边距放在更里层的列表上：折叠项自己带内边距的话，收起后仍会撑出一条缝 */
.ac-src-fold {
  display: grid;
  grid-template-rows: 0fr;
  transition: grid-template-rows var(--duration) var(--ease-out);
}
.is-open .ac-src-fold {
  grid-template-rows: 1fr;
}
.ac-src-body {
  overflow: hidden;
  min-height: 0;
}
.ac-src-chev {
  flex-shrink: 0;
  transition: transform var(--duration) var(--ease-out);
}
.is-open > .ac-src-head .ac-src-chev {
  transform: rotate(180deg);
}

.ac-src-list {
  list-style: none;
  margin: 0;
  padding: 3px 0 4px 12px;
  border-left: 1px solid var(--ai-line);
}
.ac-src-btn {
  display: flex;
  align-items: center;
  gap: 8px;
  max-width: 100%;
  padding: 4px 6px 4px 0;
  border: none;
  background: none;
  color: var(--ai-ink-2);
  font: inherit;
  font-size: 13px;
  line-height: 1.5;
  text-align: left;
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft);
}
.ac-src-btn:hover,
.ac-src-btn.is-open {
  color: var(--ai-indigo);
}
.ac-src-no {
  flex-shrink: 0;
  min-width: 16px;
  color: var(--ai-ink-3);
  font-variant-numeric: tabular-nums;
}
.ac-src-btn:hover .ac-src-no,
.ac-src-btn.is-open .ac-src-no {
  color: var(--ai-indigo);
}
.ac-src-title {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ac-src-btn.is-open .ac-src-chev {
  transform: rotate(180deg);
}
.ac-src-snippet {
  margin: 2px 0 8px;
  padding: 8px 12px;
  border-left: 2px solid var(--ai-indigo);
  border-radius: 0 var(--ai-r-s) var(--ai-r-s) 0;
  background: var(--ai-paper-2);
  font-size: 13px;
  line-height: 1.75;
  color: var(--ai-ink-2);
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
