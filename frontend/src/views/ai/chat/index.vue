<template>
  <div class="ai-chat">
    <!-- 窄屏：会话栏变为抽屉，遮罩点击关闭 -->
    <div v-if="drawerOpen" class="side-scrim" @click="drawerOpen = false"></div>

    <ConversationSidebar
      :collapsed="sideCollapsed"
      :drawer-open="drawerOpen"
      @collapse="sideCollapsed = true"
      @close-drawer="drawerOpen = false"
    />

    <main class="chat-main">
      <header class="chat-head">
        <button type="button" class="chat-toggle" :title="toggleTitle" :aria-label="toggleTitle" @click="toggleSide">
          <AiIcon name="panel" :size="18" />
        </button>
        <h2 class="chat-title" :title="headTitle">{{ headTitle }}</h2>
        <span v-if="currentStreaming" class="chat-state" role="status">
          <i aria-hidden="true"></i><i aria-hidden="true"></i><i aria-hidden="true"></i>
          <span>生成中</span>
        </span>
        <button type="button" class="chat-new" @click="newConv()">
          <AppIcon name="plus" :size="15" />
          <span>新对话</span>
        </button>
      </header>

      <MessageList />
      <ChatComposer />
    </main>
  </div>
</template>

<script setup>
import { ref, computed, watch, provide, onMounted, onBeforeUnmount } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import AiIcon from './components/AiIcon.vue'
import ConversationSidebar from './components/ConversationSidebar.vue'
import MessageList from './components/MessageList.vue'
import ChatComposer from './components/ChatComposer.vue'
import { useAiChat, AiChatKey } from './useAiChat'
import './chat.css'

// keep-alive 缓存名单按路由 name 匹配，故显式声明组件名
defineOptions({ name: 'AIChat' })

const chat = useAiChat()
// 逻辑集中在一份 composable 里，子组件按需注入取用
provide(AiChatKey, chat)

const { conversations, currentConvId, currentStreaming, newConv } = chat

/* 会话栏：桌面端在布局内展开 / 收起（宽度过渡），窄屏变为覆盖在内容上的抽屉 */
const NARROW_QUERY = '(max-width: 959px)'
const STORAGE_KEY = 'ai_chat_side_collapsed'
const sideCollapsed = ref(localStorage.getItem(STORAGE_KEY) === '1')
const drawerOpen = ref(false)
const isNarrow = ref(window.matchMedia(NARROW_QUERY).matches)

let narrowQuery = null
const onNarrowChange = (e) => {
  isNarrow.value = e.matches
  // 回到桌面宽度时收起抽屉，交给布局内的展开 / 收起接管
  if (!e.matches) drawerOpen.value = false
}
onMounted(() => {
  narrowQuery = window.matchMedia(NARROW_QUERY)
  isNarrow.value = narrowQuery.matches
  narrowQuery.addEventListener('change', onNarrowChange)
})
onBeforeUnmount(() => narrowQuery?.removeEventListener('change', onNarrowChange))
watch(sideCollapsed, (v) => localStorage.setItem(STORAGE_KEY, v ? '1' : '0'))

const toggleTitle = computed(() =>
  isNarrow.value ? '打开会话列表' : sideCollapsed.value ? '展开会话栏' : '收起会话栏'
)
const toggleSide = () => {
  if (isNarrow.value) {
    drawerOpen.value = !drawerOpen.value
  } else {
    sideCollapsed.value = !sideCollapsed.value
  }
}

// 页头显示当前会话标题；尚未开口的新会话显示「新的对话」
const headTitle = computed(() => {
  const c = conversations.value.find((x) => x.id === currentConvId.value)
  return !c || !c.title || c.title === '新对话' ? '新的对话' : c.title
})
</script>

<style scoped>
.ai-chat {
  display: flex;
  height: calc(100vh - var(--header-height));
  overflow: hidden;
  background: var(--color-bg);
  color: var(--ai-ink);
}

.chat-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  position: relative;
}

.chat-head {
  flex-shrink: 0;
  height: var(--ai-head);
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 14px 0 10px;
  border-bottom: 1px solid var(--ai-line);
  background: var(--ai-paper);
}

.chat-toggle {
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: var(--ai-r-s);
  background: none;
  color: var(--ai-ink-2);
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.chat-toggle:hover {
  background: var(--ai-paper-2);
  color: var(--ai-ink);
}

.chat-title {
  flex: 1;
  min-width: 0;
  margin: 0;
  font-family: var(--font-sans);
  font-size: 15px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: 0;
  color: var(--ai-ink);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 当前会话正在生成：页头一枚安静的动态指示 */
.chat-state {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  height: 24px;
  padding: 0 10px 0 9px;
  border-radius: 999px;
  background: var(--ai-tint);
  color: var(--ai-indigo);
  font-size: 12px;
}
.chat-state i {
  width: 2px;
  height: 8px;
  margin-right: 2px;
  border-radius: 1px;
  background: currentColor;
  animation: chat-eq 1s ease-in-out infinite;
}
.chat-state i:nth-child(2) {
  animation-delay: 0.15s;
}
.chat-state i:nth-child(3) {
  animation-delay: 0.3s;
}
.chat-state span {
  margin-left: 4px;
}
@keyframes chat-eq {
  0%, 100% { transform: scaleY(0.5); }
  50% { transform: scaleY(1.5); }
}

.chat-new {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 12px 0 10px;
  border: 1px solid var(--ai-line-strong);
  border-radius: 999px;
  background: var(--ai-paper);
  color: var(--ai-ink-2);
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition:
    border-color var(--duration-fast) var(--ease-soft),
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.chat-new:hover {
  border-color: var(--ai-indigo);
  background: var(--ai-tint);
  color: var(--ai-indigo);
}

.side-scrim {
  position: fixed;
  inset: var(--header-height) 0 0 0;
  z-index: 29;
  background: rgba(26, 24, 21, 0.38);
}

@media (max-width: 520px) {
  .chat-new span {
    display: none;
  }
  .chat-new {
    width: 34px;
    padding: 0;
    justify-content: center;
  }
}

@media (min-width: 960px) {
  .side-scrim {
    display: none;
  }
}
</style>
