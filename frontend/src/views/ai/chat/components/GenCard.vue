<template>
  <!-- 工具返回的可视化快照（图书卡、排行、额度、表格…），直接平铺在对话里，不必再去翻工具结果 -->
  <section class="ac-gen">
    <header v-if="hasCaption" class="ac-gen-cap">
      <span class="ac-gen-title">{{ genCardTitle(card) }}</span>
      <span v-if="arg" class="ac-gen-arg" :title="'检索参数：' + arg">{{ arg }}</span>
      <span v-if="card._mergeCount > 1" class="ac-gen-meta">合并了 {{ card._mergeCount }} 次检索</span>
      <span v-if="card._fromHistory" class="ac-gen-meta">{{ formatSnapTime(card._snapshotTime) }} 查询</span>
    </header>
    <AiGenUi
      :snapshot="snapshot"
      @detail="openBookDetail"
      @borrow="borrowFromCard"
      @saved="onBookListSaved"
      @open="openBookList"
    />
  </section>
</template>

<script setup>
import { computed, inject } from 'vue'
import AiGenUi from '@/components/ai/AiGenUi.vue'
import { AiChatKey } from '../useAiChat'
import { genCardTitle, parseSnapshot, formatSnapTime } from '../labels'
import { genCardArgLabel } from '@/utils/genUiCards'

const props = defineProps({
  card: { type: Object, required: true },
})

const chat = inject(AiChatKey)
const { openBookDetail, openBookList, borrowFromCard, onBookListSaved } = chat

// 合并视图带 _mergedData（多卡去重后的快照），否则取原快照
const snapshot = computed(() => parseSnapshot(props.card._mergedData || props.card.data))
// 多面检索时靠参数摘要把几张图书卡区分开（如「关键词：中国历史」）
const arg = computed(() => genCardArgLabel(props.card))
const hasCaption = computed(() => !!arg.value || props.card._mergeCount > 1 || props.card._fromHistory)
</script>

<style scoped>
.ac-gen {
  margin: 10px 0 6px;
  padding: 12px 14px 14px;
  border-radius: var(--ai-r-m);
  background: var(--ai-paper-2);
}
.ac-gen-cap {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 10px;
  margin-bottom: 10px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--ai-ink-3);
}
.ac-gen-title {
  font-weight: 500;
  color: var(--ai-ink-2);
}
.ac-gen-arg {
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 查询时点：快照是落库时的数据，不是当前值 */
.ac-gen-meta {
  margin-left: auto;
  font-variant-numeric: tabular-nums;
}
</style>
