<template>
  <div class="ac-welcome">
    <h1 class="ac-welcome-title">{{ greeting }}<template v-if="name">，{{ name }}</template></h1>
    <p class="ac-welcome-lead">{{ lead }}</p>

    <!-- 目次页式的提问清单：左问题、右类别，中间点线引导 -->
    <ul class="ac-toc">
      <li v-for="(p, i) in prompts" :key="p.text" :style="{ '--i': i }">
        <button type="button" class="ac-toc-row" @click="sendPrompt(p.text)">
          <span class="ac-toc-text">{{ p.text }}</span>
          <span class="ac-toc-dots" aria-hidden="true"></span>
          <span class="ac-toc-cat">{{ p.cat }}</span>
        </button>
      </li>
    </ul>
  </div>
</template>

<script setup>
import { computed, inject } from 'vue'
import { useUserStore } from '@/stores/user'
import { AiChatKey } from '../useAiChat'

const chat = inject(AiChatKey)
const { sendPrompt } = chat
const userStore = useUserStore()

const greetingByHour = (h) => {
  if (h < 5) return '夜深了'
  if (h < 11) return '早上好'
  if (h < 13) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
}
const greeting = greetingByHour(new Date().getHours())
const name = String(userStore.user?.realName || '').trim()

const isAdmin = computed(() => userStore.isAdmin)
const lead = computed(() => (isAdmin.value
  ? '我能查全馆的借阅、罚款和馆藏统计，也能代办柜台业务。涉及办理的操作，会先请你确认。'
  : '我能查馆藏、看借阅和罚款，也能帮你借书、续借。涉及办理的操作，会先请你确认。'))

// 读者与管理员可用的工具不同，建议提问各给一套
const READER_PROMPTS = [
  { text: '根据我的借阅记录生成一份书单', cat: '书单' },
  { text: '我当前借了哪些书？', cat: '借阅' },
  { text: '查找哲学类图书', cat: '馆藏' },
  { text: '本月借阅最多的书是什么？', cat: '排行' },
  { text: '我有未缴罚款吗？', cat: '罚款' },
]
const ADMIN_PROMPTS = [
  { text: '今天全馆的借还情况如何？', cat: '借阅' },
  { text: '查找哲学类图书', cat: '馆藏' },
  { text: '本月借阅最多的书是什么？', cat: '排行' },
  { text: '现在有哪些逾期未还的记录？', cat: '催还' },
]
const prompts = computed(() => (isAdmin.value ? ADMIN_PROMPTS : READER_PROMPTS))
</script>

<style scoped>
/* margin: auto —— 在消息区剩余空间内垂直居中。
   纵向尺寸从紧：整块空态（约 350px）要在常见笔记本视口里一屏放下，不出滚动条 */
.ac-welcome {
  width: 100%;
  max-width: 600px;
  margin: auto;
  padding: 20px 28px 28px;
}

/* 全页唯一一处非用户触发的动效：问候语自下而上揭开 */
.ac-welcome-title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: clamp(24px, 2.8vw, 32px);
  font-weight: 600;
  line-height: 1.3;
  letter-spacing: var(--ls-tight);
  color: var(--ai-ink);
  animation: ac-unveil 760ms var(--ease-out) 100ms both;
}
.ac-welcome-lead {
  max-width: 30em;
  margin: 12px 0 0;
  font-size: 14px;
  line-height: 1.75;
  color: var(--ai-ink-2);
  animation: ac-fade 640ms var(--ease-out) 260ms both;
}

.ac-toc {
  list-style: none;
  margin: 24px 0 0;
}
.ac-toc-row {
  position: relative;
  display: flex;
  align-items: baseline;
  width: 100%;
  padding: 11px 8px 11px 16px;
  border: none;
  background: none;
  color: var(--ai-ink);
  font: inherit;
  text-align: left;
  cursor: pointer;
  animation: ac-fade 560ms var(--ease-out) calc(380ms + var(--i) * 80ms) both;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-toc-row::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  width: 2.5px;
  height: 0;
  border-radius: 0 2px 2px 0;
  background: var(--ai-indigo);
  transform: translateY(-50%);
  transition: height var(--duration) var(--ease-out);
}
.ac-toc-row:hover,
.ac-toc-row:focus-visible {
  background: var(--ai-tint);
  color: var(--ai-indigo);
}
.ac-toc-row:hover::before,
.ac-toc-row:focus-visible::before {
  height: 20px;
}
.ac-toc-text {
  font-size: 15px;
}
/* 点线引导：空元素的下边框，上移到接近文字基线 */
.ac-toc-dots {
  flex: 1;
  margin: 0 12px;
  border-bottom: 1px dotted var(--ai-line-strong);
  transform: translateY(-4px);
}
.ac-toc-cat {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--ai-ink-3);
}

@keyframes ac-fade {
  from { opacity: 0; }
}
@keyframes ac-unveil {
  from {
    opacity: 0.3;
    transform: translateY(6px);
    clip-path: inset(0 0 100% 0);
  }
  to {
    opacity: 1;
    transform: translateY(0);
    clip-path: inset(-20% 0 -20% 0);
  }
}

@media (max-width: 520px) {
  .ac-welcome {
    padding: 12px 4px 20px;
  }
  .ac-toc {
    margin-top: 18px;
  }
  .ac-toc-cat,
  .ac-toc-dots {
    display: none;
  }
}

/* 矮视口（横屏手机、开着调试工具）：再收一档，优先保证不滚动 */
@media (max-height: 640px) {
  .ac-welcome {
    padding: 8px 28px 12px;
  }
  .ac-welcome-lead {
    margin-top: 8px;
  }
  .ac-toc {
    margin-top: 14px;
  }
  .ac-toc-row {
    padding-top: 8px;
    padding-bottom: 8px;
  }
}
</style>
