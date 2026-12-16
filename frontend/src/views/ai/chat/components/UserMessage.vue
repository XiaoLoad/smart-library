<template>
  <div class="ac-user" :data-anchor="String(m.id)">
    <div class="ac-user-col">
      <!-- 同一轮有多个编辑重发版本时：« 2/3 » 切换兄弟分支 -->
      <div v-if="m.branchInfo && m.branchInfo.total > 1" class="ac-branch">
        <button
          type="button"
          class="ac-branch-btn"
          :disabled="m.branchInfo.index === 0"
          title="上一版本"
          :aria-label="`上一版本，当前第 ${m.branchInfo.index + 1} 个`"
          @click="switchBranch(m, -1)"
        >
          <AppIcon name="chevron-left" :size="13" />
        </button>
        <span class="ac-branch-pos">{{ m.branchInfo.index + 1 }}/{{ m.branchInfo.total }}</span>
        <button
          type="button"
          class="ac-branch-btn flip"
          :disabled="m.branchInfo.index === m.branchInfo.total - 1"
          title="下一版本"
          :aria-label="`下一版本，当前第 ${m.branchInfo.index + 1} 个`"
          @click="switchBranch(m, 1)"
        >
          <AppIcon name="chevron-left" :size="13" />
        </button>
      </div>

      <div class="ac-user-bubble">{{ m.content }}</div>

      <!-- 编辑 / 重新生成只对已落库的消息开放：本轮还在生成时先不显示，避免点了没反应 -->
      <div v-if="m._fromHistory && !m.editing" class="ac-user-acts">
        <button type="button" class="ac-text-btn" title="编辑后重新提问，会产生一个新版本" @click="startEditResend(m)">编辑</button>
        <button type="button" class="ac-text-btn" title="换一个回答，会产生一个新版本" :disabled="currentStreaming" @click="regenerate(m)">重新生成</button>
      </div>

      <div v-if="m.editing" class="ac-edit">
        <textarea
          v-model="m.editText"
          rows="3"
          placeholder="修改你的提问"
          aria-label="修改你的提问"
          @keydown.esc="m.editing = false"
        ></textarea>
        <div class="ac-edit-acts">
          <button type="button" class="ac-btn" @click="m.editing = false">取消</button>
          <button type="button" class="ac-btn is-primary" :disabled="!m.editText?.trim()" @click="confirmEditResend(m)">发送新版本</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { inject } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import { AiChatKey } from '../useAiChat'

defineProps({
  m: { type: Object, required: true },
})

const chat = inject(AiChatKey)
const { currentStreaming, switchBranch, startEditResend, confirmEditResend, regenerate } = chat
</script>

<style scoped>
.ac-user {
  display: flex;
  justify-content: flex-end;
  margin: 20px 0;
  /* 与助手消息对称的入场：从右侧轻轻滑入 */
  animation: ac-user-in 0.3s var(--ease-out) backwards;
}

@keyframes ac-user-in {
  from {
    opacity: 0;
    transform: translateX(8px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}
.ac-user-col {
  max-width: 80%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
}

.ac-branch {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 22px;
  font-size: 12px;
  color: var(--ai-ink-3);
  font-variant-numeric: tabular-nums;
}
.ac-branch-btn {
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: 6px;
  background: none;
  color: var(--ai-ink-2);
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-branch-btn.flip {
  transform: rotate(180deg);
}
.ac-branch-btn:hover:not(:disabled) {
  background: var(--ai-paper-2);
  color: var(--ai-indigo);
}
.ac-branch-btn:disabled {
  opacity: 0.3;
  cursor: default;
}
.ac-branch-pos {
  min-width: 30px;
  text-align: center;
}

.ac-user-bubble {
  max-width: 100%;
  padding: 10px 14px;
  border-radius: var(--ai-r-l) var(--ai-r-l) 6px var(--ai-r-l);
  background: var(--ai-indigo);
  color: var(--color-text-inverse);
  font-size: 15px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}

.ac-user-acts {
  display: flex;
  gap: 12px;
  padding: 0 4px;
}

.ac-edit {
  width: min(520px, 100%);
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--ai-line-strong);
  border-radius: var(--ai-r-m);
  background: var(--ai-paper);
}
.ac-edit textarea {
  min-height: 72px;
  border: none;
  outline: none;
  resize: vertical;
  background: none;
  color: var(--ai-ink);
  font: inherit;
  font-size: 14px;
  line-height: 1.7;
}
.ac-edit-acts {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

@media (max-width: 520px) {
  .ac-user-col {
    max-width: 90%;
  }
}
</style>
