<template>
  <div class="ac-scroll-wrap">
    <div ref="scrollEl" class="ac-scroll" @scroll="onScroll">
      <WelcomeScreen v-if="!messages.length" />

      <div v-else class="ac-thread">
        <template v-for="(m, i) in messages" :key="m.id">
          <div v-if="needDivider(i)" class="ac-day" role="separator">
            <span>{{ dayLabel(m.createTime) }}</span>
          </div>
          <UserMessage v-if="m.role === 'user'" :m="m" />
          <AssistantMessage v-else :m="m" :last="i === messages.length - 1" />
        </template>
      </div>
    </div>

    <!-- 轮次导轨：宽屏下停靠在消息列右侧的空白处 -->
    <ConversationNav :items="anchors" :scroll-el="scrollEl" :at-bottom="isAutoFollow" @jump="onJumpAnchor" />

    <transition name="ac-jump">
      <button v-if="showJumpBtn" type="button" class="ac-jump" title="回到最新" aria-label="回到最新" @click="scrollToBottomForce()">
        <AppIcon name="arrow-down" :size="16" />
      </button>
    </transition>
  </div>
</template>

<script setup>
import { ref, watch, inject } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import ConversationNav from '@/components/ConversationNav.vue'
import WelcomeScreen from './WelcomeScreen.vue'
import UserMessage from './UserMessage.vue'
import AssistantMessage from './AssistantMessage.vue'
import { AiChatKey } from '../useAiChat'
import { dayLabel } from '../labels'

const chat = inject(AiChatKey)
const {
  messages, anchors, needDivider,
  isAutoFollow, showJumpBtn, onScroll, scrollToBottomForce, onJumpAnchor,
} = chat

// 滚动容器交给 composable：自动跟随、分页加载、卡片定位都作用在它上面
const scrollEl = ref(null)
watch(scrollEl, (el) => { chat.msgListRef.value = el })
</script>

<style scoped>
/* 导轨与「回到最新」都相对这一层定位，后者因此始终贴在输入区上方，不必手调距离 */
.ac-scroll-wrap {
  position: relative;
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.ac-scroll {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  overflow-x: hidden;
  scroll-padding-top: 16px;
}

.ac-thread {
  width: 100%;
  max-width: calc(var(--ai-col) + 48px);
  margin: 0 auto;
  padding: 8px 24px 8px;
}

.ac-day {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 20px 0 0;
  font-size: 12px;
  color: var(--ai-ink-3);
}
.ac-day::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--ai-line-soft);
}

.ac-jump {
  position: absolute;
  left: 50%;
  bottom: 12px;
  transform: translateX(-50%);
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  border: 1px solid var(--ai-line);
  border-radius: 50%;
  background: var(--ai-paper);
  color: var(--ai-indigo);
  box-shadow: var(--shadow-md);
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-jump:hover {
  background: var(--ai-indigo);
  color: var(--color-text-inverse);
}

.ac-jump-enter-active,
.ac-jump-leave-active {
  transition:
    opacity var(--duration) var(--ease-out),
    transform var(--duration) var(--ease-out);
}
.ac-jump-enter-from,
.ac-jump-leave-to {
  opacity: 0;
  transform: translateX(-50%) translateY(8px);
}

@media (max-width: 520px) {
  .ac-thread {
    padding: 4px 14px;
  }
}
</style>
