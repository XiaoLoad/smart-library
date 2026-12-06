<template>
  <section class="ac-proc" :class="{ 'is-open': open, 'is-running': running }">
    <!-- 折叠头：进行中显示实时状态，结束后显示一行汇总 -->
    <button type="button" class="ac-proc-head" :aria-expanded="open" @click="toggle">
      <span class="ac-proc-glyph" aria-hidden="true">
        <span v-if="running" class="ac-proc-sweep"></span>
        <AppIcon v-else name="sparkles" :size="13" />
      </span>
      <span class="ac-proc-text">{{ running ? liveStatus : summary }}</span>
      <AppIcon name="chevron-down" :size="12" class="ac-proc-chev" />
    </button>

    <div class="ac-proc-fold">
      <div class="ac-proc-body">
        <ol class="ac-steps">
          <li v-for="(node, ni) in m.timeline" :key="ni" class="ac-step" :class="node.kind">
            <template v-if="node.kind === 'reason'">
              <span class="ac-step-label">思考</span>
              <div class="ac-step-reason">{{ m.reasoningSegments[node.seg] }}</div>
            </template>

            <div v-else-if="node.kind === 'thought'" class="ac-step-thought">{{ node.text }}</div>

            <div v-else-if="node.kind === 'tool'" class="ac-tool" :class="node.card.phase">
              <button
                type="button"
                class="ac-tool-row"
                :class="{ 'is-static': !toggleable(node.card) }"
                :aria-expanded="toggleable(node.card) ? !!node.card.expanded : undefined"
                @click="toggleTool(node.card)"
              >
                <span class="ac-tool-dot" aria-hidden="true"></span>
                <span class="ac-tool-name">{{ toolLabel(node.card.name) }}</span>
                <span v-if="node.card.detail" class="ac-tool-detail" :title="node.card.detail">{{ node.card.detail }}</span>
                <span v-if="toggleable(node.card)" class="ac-tool-peek">{{ node.card.expanded ? '收起结果' : '查看结果' }}</span>
              </button>
              <div v-if="node.card.expanded && node.card.data" class="ac-tool-data">
                <AiGenUi :snapshot="snapshots[ni]" @detail="openBookDetail" @borrow="borrowFromCard" />
              </div>
            </div>

            <div v-else class="ac-step-confirm">
              <AppIcon name="lock" :size="13" />
              <span>等你确认授权</span>
            </div>
          </li>
        </ol>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, inject } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import AiGenUi from '@/components/ai/AiGenUi.vue'
import { AiChatKey } from '../useAiChat'
import { toolLabel, processSummary, parseSnapshot } from '../labels'

const props = defineProps({
  m: { type: Object, required: true },
})

const chat = inject(AiChatKey)
const { openBookDetail, borrowFromCard } = chat

const running = computed(() => !!props.m._timelineRunning)
// 运行态恒展开；结束后由读者决定是否展开
const open = computed(() => running.value || !!props.m._timelineOpen)
const summary = computed(() => processSummary(props.m))

/** 实时状态：正在调用的工具 > 等待授权 > 思考 > 检索资料 > 回答 */
const liveStatus = computed(() => {
  const m = props.m
  const runningTool = [...m.toolEvents].reverse().find((t) => t.phase === 'start')
  if (runningTool) return `正在${toolLabel(runningTool.name)}…`
  if ((m.confirmCards || []).some((c) => c.state === 'pending') || m.batchConfirmCard?.state === 'pending') {
    return '等你确认授权'
  }
  if (m.reasoningStreaming) return '正在思考…'
  if (m.ragSources?.length && !m.content) return '正在结合参考资料思考…'
  if (m.pending) return '正在思考…'
  return '正在回答…'
})

// 工具快照按依赖缓存：只在时间线或快照变化时解析一次
const snapshots = computed(() =>
  props.m.timeline.map((n) => (n.kind === 'tool' ? parseSnapshot(n.card?.data) : null))
)

const toggle = () => {
  props.m._timelineOpen = !open.value
}
const toggleable = (card) => card.phase === 'end' && !!card.data
const toggleTool = (card) => {
  if (toggleable(card)) card.expanded = !card.expanded
}
</script>

<style scoped>
.ac-proc {
  margin: 2px 0 12px;
}

.ac-proc-head {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 28px;
  padding: 3px 8px 3px 0;
  border: none;
  background: none;
  color: var(--ai-ink-3);
  font: inherit;
  font-size: 13px;
  line-height: 1.5;
  text-align: left;
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft);
}
.ac-proc-head:hover {
  color: var(--ai-indigo);
}
.ac-proc-glyph {
  flex-shrink: 0;
  width: 16px;
  display: grid;
  place-items: center;
  color: currentColor;
}
.ac-proc-sweep {
  position: relative;
  width: 16px;
  height: 2px;
  overflow: hidden;
  border-radius: 1px;
  background: var(--ai-line-strong);
}
.ac-proc-sweep::after {
  content: '';
  position: absolute;
  inset: 0;
  background: var(--ai-indigo);
  animation: ac-sweep 1.4s var(--ease-soft) infinite;
}
@keyframes ac-sweep {
  0% { transform: scaleX(0); transform-origin: left; }
  50% { transform: scaleX(1); transform-origin: left; }
  51% { transform: scaleX(1); transform-origin: right; }
  100% { transform: scaleX(0); transform-origin: right; }
}
.ac-proc-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ac-proc-chev {
  flex-shrink: 0;
  transition: transform var(--duration) var(--ease-out);
}
.is-open .ac-proc-chev {
  transform: rotate(180deg);
}

/* 高度自适应的展开 / 收起：grid 行高 0fr ↔ 1fr */
.ac-proc-fold {
  display: grid;
  grid-template-rows: 0fr;
  transition: grid-template-rows var(--duration) var(--ease-out);
}
.is-open .ac-proc-fold {
  grid-template-rows: 1fr;
}
.ac-proc-body {
  overflow: hidden;
  min-height: 0;
}

/* 步骤清单：左侧一条细线，像页边的旁注 */
.ac-steps {
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 4px 0 0;
  padding: 2px 0 4px 12px;
  border-left: 1px solid var(--ai-line);
}
.ac-step-label {
  display: block;
  margin-bottom: 2px;
  font-size: 11px;
  color: var(--ai-ink-3);
}
.ac-step-reason {
  font-size: 13px;
  line-height: 1.75;
  color: var(--ai-ink-2);
  white-space: pre-wrap;
  word-break: break-word;
}
.ac-step-thought {
  font-size: 13px;
  line-height: 1.7;
  color: var(--ai-ink-2);
}
.ac-step-confirm {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--ai-ink);
}
.ac-step-confirm svg {
  color: var(--ai-amber);
}

/* 工具调用行：状态点 + 动作 + 参数摘要 + 结果开关 */
.ac-tool-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 2px 0;
  border: none;
  background: none;
  color: var(--ai-ink);
  font: inherit;
  font-size: 13px;
  line-height: 1.6;
  text-align: left;
  cursor: pointer;
}
.ac-tool-row.is-static {
  cursor: default;
}
.ac-tool-dot {
  flex-shrink: 0;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--ai-line-strong);
}
.ac-tool.start .ac-tool-dot {
  background: var(--ai-indigo);
  animation: ac-pulse 1s ease-in-out infinite;
}
.ac-tool.end .ac-tool-dot {
  background: var(--ai-matcha);
}
.ac-tool.error .ac-tool-dot {
  background: var(--ai-vermilion);
}
@keyframes ac-pulse {
  0%, 100% { opacity: 0.35; }
  50% { opacity: 1; }
}
.ac-tool-name {
  font-weight: 500;
}
.ac-tool-detail {
  flex: 1;
  min-width: 0;
  color: var(--ai-ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ac-tool-peek {
  flex-shrink: 0;
  color: var(--ai-indigo);
}
.ac-tool-row:hover:not(.is-static) .ac-tool-peek {
  color: var(--ai-indigo-deep);
  text-decoration: underline;
  text-underline-offset: 3px;
}
.ac-tool-data {
  margin: 4px 0 4px 15px;
  padding: 10px 12px 12px;
  border-radius: var(--ai-r-s);
  background: var(--ai-paper-2);
}
</style>
