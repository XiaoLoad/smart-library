<template>
  <article class="ac-assist" :data-msg-id="m.id">
    <header class="ac-assist-who">
      <span class="ac-seal" aria-hidden="true">智</span>
      <span class="ac-assist-name">助手</span>
    </header>

    <!-- 思考与工具调用：进行中展开并带实时状态，结束后折叠成一行汇总 -->
    <ProcessBlock v-if="hasProcess" :m="m" />
    <div v-else-if="m.pending" class="ac-status" role="status">
      <span class="ac-status-bar" aria-hidden="true"></span>
      <span>正在思考…</span>
    </div>

    <SourceReferences v-if="m.ragSources && m.ragSources.length" ref="srcEl" :m="m" />

    <!-- 正文、数据卡与授权卡按出现顺序交替：卡片排在模型写下引用标记的位置，通常紧跟它前面那段引导语。
         授权卡没被点名时排在末尾；它在这里而不是正文上方，才能跟着「为您办理…：」这句话走 -->
    <div v-if="segments.length" class="ac-assist-body" @click="onBodyClick">
      <template v-for="(seg, si) in segments" :key="si">
        <div v-if="seg.type === 'text'" class="markdown" v-html="seg.html"></div>
        <AuthCard v-else-if="seg.card.kind === 'auth'" :card="seg.card" :batch="!!seg.card.batchFlag" :history="!!seg.card._fromHistory" />
        <GenCard v-else :card="seg.card" />
      </template>
    </div>

    <div v-if="m.degraded" class="ac-note is-warn" role="status">
      <AiIcon name="alert" :size="14" />
      <span>{{ m.degradeMessage }}</span>
    </div>
    <div v-if="m.error" class="ac-note is-error" role="alert">
      <AiIcon name="alert" :size="14" />
      <span>{{ m.error.text }}</span>
      <button
        v-if="m.error.retryable"
        type="button"
        class="ac-text-btn is-strong"
        :disabled="currentStreaming"
        @click="retryTurn(m)"
      >重试</button>
    </div>

    <div v-if="followUps.length" class="ac-follow">
      <span class="ac-follow-label">接着问</span>
      <button v-for="(s, i) in followUps" :key="i" type="button" class="ac-follow-btn" @click="sendFollowUp(s)">
        {{ s }}
      </button>
    </div>

    <div
      v-if="!m.pending && m.content && !streamingThis"
      class="ac-assist-acts"
      :class="{ 'is-active': speakingId === m.id }"
    >
      <button type="button" class="ac-text-btn" @click="copy">{{ copied ? '已复制' : '复制' }}</button>
      <button v-if="speechSupported" type="button" class="ac-text-btn" @click="toggleSpeak">
        {{ speakingId === m.id ? '停止朗读' : '朗读' }}
      </button>
    </div>
  </article>
</template>

<script setup>
import { ref, computed, inject } from 'vue'
import { ElMessage } from 'element-plus'
import AiIcon from './AiIcon.vue'
import ProcessBlock from './ProcessBlock.vue'
import GenCard from './GenCard.vue'
import AuthCard from './AuthCard.vue'
import SourceReferences from './SourceReferences.vue'
import { AiChatKey } from '../useAiChat'
import { useSpeech } from '../useSpeech'
import { handleCodeCopyClick } from '@/utils/markdown'
import { stripCardMarkers } from '@/utils/messageSegments'

const props = defineProps({
  m: { type: Object, required: true },
  /** 是否是会话里的最后一条：最后一条才跟随「生成中」状态 */
  last: { type: Boolean, default: false },
})

const chat = inject(AiChatKey)
const { currentStreaming, sendFollowUp, retryTurn } = chat

const srcEl = ref(null)

const hasProcess = computed(() => (props.m.timeline?.length || 0) > 0)
// 正文与内联卡片的分段视图由 useAiChat 维护（流式增量、卡片到达、终态时重算）
const segments = computed(() => props.m.segments || [])
const streamingThis = computed(() => props.last && currentStreaming.value && !props.m.error)
const followUps = computed(() =>
  !props.m.pending && !props.m.error && props.m.followUps?.length ? props.m.followUps : []
)

/** 事件委托：v-html 里的内容无法直接绑事件。先处理代码块复制，再处理正文里的引用角标 */
const onBodyClick = (e) => {
  if (handleCodeCopyClick(e)) return
  const badge = e.target.closest('.cite-badge')
  if (!badge) return
  const n = Number(badge.dataset.src)
  const idx = (props.m.ragSources || []).findIndex((s) => s.sourceNo === n)
  if (idx < 0) return
  // 片段露出来时再点才是收起；整块收起着的时候点角标只负责展开
  if (srcEl.value?.open && props.m.ragOpenIndex === idx) props.m.ragOpenIndex = -1
  else srcEl.value?.reveal(idx)
}

const copied = ref(false)
const fallbackCopy = (text) => {
  const ta = document.createElement('textarea')
  ta.value = text
  ta.style.position = 'fixed'
  ta.style.opacity = '0'
  document.body.appendChild(ta)
  ta.select()
  const ok = document.execCommand('copy')
  document.body.removeChild(ta)
  if (!ok) throw new Error('copy failed')
}
// 流被中断时正文里可能还留着没来得及清掉的卡片引用标记，复制与朗读不带它
const plainText = computed(() => stripCardMarkers(props.m.content))
const copy = async () => {
  const text = plainText.value
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
    } else {
      fallbackCopy(text)
    }
    copied.value = true
    setTimeout(() => { copied.value = false }, 1600)
  } catch {
    ElMessage.error('复制没有成功，请手动选中文字复制')
  }
}

/* 朗读：浏览器语音合成，没有中文语音的浏览器不显示入口 */
const speech = useSpeech()
const { supported: speechSupported, speakingId } = speech
const toggleSpeak = () => speech.toggle(props.m.id, plainText.value)
</script>

<style scoped>
.ac-assist {
  margin: 20px 0;
}
.ac-assist-who {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
/* 助手的身份印记：细描边的「智」，比实心方块安静 */
.ac-seal {
  width: 20px;
  height: 20px;
  display: grid;
  place-items: center;
  border: 1px solid var(--ai-indigo);
  border-radius: 5px;
  color: var(--ai-indigo);
  font-family: var(--font-serif);
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
}
.ac-assist-name {
  font-size: 12px;
  color: var(--ai-ink-3);
}

.ac-assist-body {
  color: var(--ai-ink);
  word-break: break-word;
}
/* 卡片夹在正文段之间：文本段的首尾外边距被 markdown 样式清零，前后的间距由卡片让出；
   滚到第一张卡片时上方留出引导语的位置 */
.ac-assist-body .ac-gen {
  margin: 12px 0;
  scroll-margin-top: 48px;
}

/* 等待指示：一条来回扫动的细线 + 状态文字 */
.ac-status {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  min-height: 26px;
  font-size: 13px;
  color: var(--ai-ink-3);
}
.ac-status-bar {
  position: relative;
  width: 34px;
  height: 2px;
  overflow: hidden;
  border-radius: 1px;
  background: var(--ai-line-strong);
}
.ac-status-bar::after {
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

/* 提示行：文字用墨色保证可读，颜色只落在图标与左侧刻线上 */
.ac-note {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-top: 10px;
  padding: 9px 12px 9px 10px;
  border-left: 2px solid transparent;
  border-radius: var(--ai-r-s);
  font-size: 13px;
  line-height: 1.65;
  color: var(--ai-ink);
}
.ac-note svg {
  flex-shrink: 0;
  margin-top: 3px;
}
.ac-note span {
  flex: 1;
  min-width: 0;
}
.ac-note.is-warn {
  border-left-color: var(--ai-amber);
  background: var(--ai-amber-tint);
}
.ac-note.is-warn svg {
  color: var(--ai-amber);
}
.ac-note.is-error {
  border-left-color: var(--ai-vermilion);
  background: var(--ai-vermilion-tint);
}
.ac-note.is-error svg {
  color: var(--ai-vermilion);
}
.ac-note.is-error .ac-text-btn {
  flex-shrink: 0;
  text-decoration: underline;
  text-underline-offset: 3px;
}

/* 追问是可选的下一步：用页面上最淡的一档墨色，尽量退到正文后面，悬停才显出可点 */
.ac-follow {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 5px;
  margin-top: 14px;
}
.ac-follow-label {
  font-size: 12px;
  color: var(--ai-ink-3);
}
.ac-follow-btn {
  padding: 0;
  border: none;
  background: none;
  color: var(--ai-ink-3);
  font: inherit;
  font-size: 13.5px;
  line-height: 1.7;
  text-align: left;
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft);
}
/* 行首一枚小点：去掉链接色之后，靠它说明这是一列可以点的条目；比文字再淡一些 */
.ac-follow-btn::before {
  content: '·';
  margin-right: 8px;
  color: color-mix(in srgb, var(--ai-ink-3) 55%, transparent);
}
.ac-follow-btn:hover {
  color: var(--ai-ink);
  text-decoration: underline;
  text-decoration-color: var(--ai-line-strong);
  text-underline-offset: 4px;
}

/* 消息操作：悬停或键盘聚焦时出现；触屏没有悬停，常显 */
.ac-assist-acts {
  display: flex;
  gap: 12px;
  margin-top: 6px;
  opacity: 0;
  transition: opacity var(--duration-fast) var(--ease-soft);
}
.ac-assist:hover .ac-assist-acts,
.ac-assist-acts:focus-within,
/* 正在朗读时保持可见，让人找得到「停止朗读」 */
.ac-assist-acts.is-active {
  opacity: 1;
}
@media (hover: none) {
  .ac-assist-acts {
    opacity: 1;
  }
}
</style>
