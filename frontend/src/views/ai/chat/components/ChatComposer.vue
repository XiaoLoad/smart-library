<template>
  <footer ref="wrapEl" class="ac-comp-wrap">
    <!-- 排队中的消息：显示在输入框上方，可以取消 -->
    <div v-if="queued" class="ac-queued">
      <span class="ac-queued-label">上一轮结束后发送</span>
      <span class="ac-queued-text" :title="queued.content">{{ queued.content }}</span>
      <button type="button" class="ac-queued-x" title="不发送了" aria-label="取消发送这条消息" @click="cancelQueued()">
        <AiIcon name="close" :size="13" />
      </button>
    </div>

    <div class="ac-comp" :class="{ 'is-blocked': blocked, 'is-recording': recording }">
      <div v-if="blocked && !recording" class="ac-comp-notice" role="status">
        <AppIcon name="lock" :size="14" />
        <span>有一项操作等你确认，处理后才能继续对话</span>
        <button type="button" class="ac-text-btn is-strong" @click="focusPendingCard()">去确认</button>
      </div>

      <!-- 录音时整块输入区变成录音面板 -->
      <VoiceCapture v-if="recording" :elapsed="elapsedSec" :level="level" @cancel="cancelVoice" @finish="finishVoice" />

      <template v-else>
        <textarea
          ref="taEl"
          v-model="input"
          class="ac-comp-input"
          :class="{ 'is-voice-in': voiceIn }"
          rows="1"
          :placeholder="blocked ? '可以先写下来，确认后再发送' : '给助手发消息'"
          aria-label="给助手发消息"
          @input="autofit"
          @keydown="onKeydown"
        ></textarea>

        <div v-if="voiceMessage" class="ac-comp-voice" :class="voiceMessage.tone" role="status">
          <span class="ac-comp-voice-text">{{ voiceMessage.text }}</span>
          <button v-if="voiceMessage.retry" type="button" class="ac-text-btn is-strong" @click="retryVoice()">重试</button>
          <button type="button" class="ac-comp-voice-x" aria-label="关闭提示" @click="clearMessage()">
            <AiIcon name="close" :size="12" />
          </button>
        </div>

        <div class="ac-comp-bar">
          <!-- 写操作档位：会话级属性，收在工具栏里 -->
          <el-dropdown trigger="click" placement="top-start" popper-class="ac-perm-popper" @command="switchPermMode">
            <button
              type="button"
              class="ac-perm"
              :class="{ 'is-danger': permMode === 'auto' }"
              :aria-label="`写操作：${currentPerm.label}，点击切换`"
            >
              <span>写操作</span>
              <span class="ac-perm-val">{{ currentPerm.label }}</span>
              <AppIcon name="chevron-down" :size="12" />
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item
                  v-for="opt in permOptions"
                  :key="opt.value"
                  :command="opt.value"
                  :class="{ 'is-current': opt.value === permMode }"
                  :disabled="opt.adminOnly && !isAdminUser"
                >
                  <span class="ac-perm-opt-label">{{ opt.label }}</span>
                  <span class="ac-perm-opt-desc">{{ opt.title }}</span>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>

          <div class="ac-comp-right">
            <span v-if="transcribing" class="ac-transcribing" role="status">正在转写…</span>
            <button
              v-if="asrAvailable"
              type="button"
              class="ac-mic"
              :disabled="transcribing"
              title="语音输入"
              aria-label="语音输入"
              @click="startVoice()"
            >
              <AppIcon name="mic" :size="17" />
            </button>
            <button v-if="currentStreaming" type="button" class="ac-stop" @click="stopGenerate()">
              <AiIcon name="stop" :size="11" />
              <span>停止</span>
            </button>
            <button v-else type="button" class="ac-send" :disabled="!canSend" @click="send()">
              <span>发送</span>
              <AppIcon name="arrow-up" :size="15" />
            </button>
          </div>
        </div>
      </template>
    </div>

    <p v-if="permMode === 'auto'" class="ac-comp-foot is-warn">
      <AiIcon name="alert" :size="13" />
      <span>自动执行已开启：借阅、续借等操作无需确认，直接生效</span>
    </p>
    <p v-else class="ac-comp-foot">回答由 AI 生成，请以馆藏实际数据为准</p>
  </footer>
</template>

<script setup>
import { ref, computed, watch, nextTick, onMounted, onBeforeUnmount, inject } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import AiIcon from './AiIcon.vue'
import VoiceCapture from './VoiceCapture.vue'
import { AiChatKey } from '../useAiChat'
import { useVoiceInput } from '../useVoiceInput'

const chat = inject(AiChatKey)
const {
  input, send, currentStreaming, stopGenerate, queuedForCurrent: _queuedForCurrent, cancelQueued, hasPendingConfirm,
  permMode, permOptions, switchPermMode, isAdminUser, isAutoFollow, scrollToBottom, focusPendingCard,
} = chat

/* ---------- 自适应高度 ---------- */
const wrapEl = ref(null)
const taEl = ref(null)

// 高度上限写在样式里（窄屏更低，免得把消息区挤没），这里读取实际生效的值
const maxHeightOf = (el) => {
  const px = parseFloat(getComputedStyle(el).maxHeight)
  return Number.isFinite(px) && px > 0 ? px : 200
}

// 一行起步，随内容长高；超过上限后在框内滚动
const autofit = () => {
  const el = taEl.value
  if (!el) return
  const max = maxHeightOf(el)
  el.style.height = 'auto'
  el.style.height = Math.min(el.scrollHeight, max) + 'px'
  el.style.overflowY = el.scrollHeight > max ? 'auto' : 'hidden'
}
watch(input, () => nextTick(autofit))
// 窗口跨过窄屏断点时上限会变，已有草稿的高度要跟着重算
const onResize = () => autofit()

// 输入区变高会挤占消息区：若正跟随底部，保持最后一条贴底
let observer = null
onMounted(() => {
  autofit()
  if (typeof ResizeObserver !== 'undefined' && wrapEl.value) {
    observer = new ResizeObserver(() => {
      if (isAutoFollow.value) scrollToBottom()
    })
    observer.observe(wrapEl.value)
  }
  voice.checkStatus()
  window.addEventListener('resize', onResize)
})
onBeforeUnmount(() => {
  observer?.disconnect()
  window.removeEventListener('resize', onResize)
})

/* ---------- 键盘 ---------- */
const blocked = hasPendingConfirm
const canSend = computed(() => !!input.value.trim() && !blocked.value)

const onKeydown = (e) => {
  // 中文输入法选词时的回车不是发送
  if (e.isComposing || e.keyCode === 229) return
  // Enter 发送；Shift+Enter 换行，Ctrl / Alt / Meta+Enter 也按换行处理
  if (e.key !== 'Enter' || e.shiftKey || e.ctrlKey || e.altKey || e.metaKey) return
  e.preventDefault()
  send()
}

/* ---------- 写操作档位 ---------- */
const currentPerm = computed(() => permOptions.find((o) => o.value === permMode.value) || permOptions[0])

/* ---------- 语音 ---------- */
// 转写文字落入输入框时闪一下底色，提示「这段是刚转出来的」
const voiceIn = ref(false)
let voiceInTimer = 0

const voice = useVoiceInput({
  onText: (text) => {
    // 已有草稿时追加，不覆盖
    input.value = input.value ? `${input.value} ${text}` : text
    voiceIn.value = true
    clearTimeout(voiceInTimer)
    voiceInTimer = setTimeout(() => { voiceIn.value = false }, 1400)
    nextTick(() => taEl.value?.focus())
  },
})
const {
  available: asrAvailable, recording, transcribing, elapsedSec, level, message: voiceMessage,
} = voice

const focusInput = () => nextTick(() => taEl.value?.focus())
const startVoice = () => voice.start()
const cancelVoice = () => {
  voice.cancel()
  focusInput()
}
const finishVoice = () => {
  voice.finish()
  focusInput()
}
const retryVoice = () => voice.retry()
const clearMessage = () => voice.clearMessage()

onBeforeUnmount(() => clearTimeout(voiceInTimer))
</script>

<style scoped>
.ac-comp-wrap {
  flex-shrink: 0;
  width: 100%;
  max-width: calc(var(--ai-col) + 48px);
  margin: 0 auto;
  padding: 0 24px 12px;
}

/* 排队提示 */
.ac-queued {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0 12px 8px;
  padding: 7px 8px 7px 12px;
  border: 1px dashed var(--ai-line-strong);
  border-radius: var(--ai-r-m);
  background: var(--ai-paper);
  font-size: 13px;
  line-height: 1.5;
  color: var(--ai-ink-2);
  animation: ac-queued-in var(--duration) var(--ease-out);
}
@keyframes ac-queued-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
}
.ac-queued-label {
  flex-shrink: 0;
  color: var(--ai-ink-3);
}
.ac-queued-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--ai-ink);
}
.ac-queued-x {
  flex-shrink: 0;
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: 50%;
  background: none;
  color: var(--ai-ink-3);
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-queued-x:hover {
  background: var(--ai-paper-2);
  color: var(--ai-ink);
}

/* 输入框 */
.ac-comp {
  border: 1px solid var(--ai-line-strong);
  border-radius: var(--ai-r-l);
  background: var(--ai-paper);
  box-shadow: var(--shadow-sm);
  transition:
    border-color var(--duration-fast) var(--ease-soft),
    box-shadow var(--duration-fast) var(--ease-soft);
}
.ac-comp:focus-within {
  border-color: var(--ai-indigo);
  box-shadow: 0 0 0 3px var(--ai-tint);
}
.ac-comp.is-blocked {
  border-color: color-mix(in srgb, var(--ai-amber) 55%, var(--ai-line));
}
.ac-comp.is-recording {
  border-color: var(--ai-vermilion);
  box-shadow: 0 0 0 3px var(--ai-vermilion-tint);
}

.ac-comp-notice {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 10px 12px 0;
  padding: 7px 10px 7px 8px;
  border-radius: var(--ai-r-s);
  background: var(--ai-amber-tint);
  font-size: 13px;
  line-height: 1.5;
  color: var(--ai-ink);
}
.ac-comp-notice svg {
  flex-shrink: 0;
  color: var(--ai-amber);
}
.ac-comp-notice span {
  flex: 1;
  min-width: 0;
}

.ac-comp-input {
  display: block;
  width: 100%;
  min-height: 27px;
  max-height: 200px;
  padding: 13px 16px 5px;
  border: none;
  resize: none;
  background: none;
  color: var(--ai-ink);
  font: inherit;
  font-size: 15px;
  line-height: 1.7;
  overflow-y: hidden;
}
.ac-comp .ac-comp-input {
  outline: none;
}
.ac-comp-input::placeholder {
  color: var(--ai-ink-3);
}
.ac-comp-input.is-voice-in {
  animation: ac-voice-in 1.4s var(--ease-soft) 1;
}
@keyframes ac-voice-in {
  0%, 35% { background-color: var(--ai-tint-strong); }
  100% { background-color: transparent; }
}

/* 语音的内联提示（成功 / 失败 / 原因），失败时带重试 */
.ac-comp-voice {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0 12px;
  padding: 7px 6px 7px 10px;
  border-radius: var(--ai-r-s);
  font-size: 13px;
  line-height: 1.5;
}
.ac-comp-voice.info {
  background: var(--ai-tint);
  color: var(--ai-indigo);
}
.ac-comp-voice.error {
  background: var(--ai-vermilion-tint);
  color: var(--ai-ink);
}
.ac-comp-voice-text {
  flex: 1;
  min-width: 0;
}
.ac-comp-voice-x {
  flex-shrink: 0;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: 50%;
  background: none;
  color: inherit;
  opacity: 0.7;
  cursor: pointer;
  transition: opacity var(--duration-fast) var(--ease-soft);
}
.ac-comp-voice-x:hover {
  opacity: 1;
}

/* 工具栏 */
.ac-comp-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 6px 10px 10px;
}

.ac-perm {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  padding: 0 10px 0 12px;
  border: none;
  border-radius: 999px;
  background: none;
  color: var(--ai-ink-3);
  font: inherit;
  font-size: 12.5px;
  cursor: pointer;
  transition:
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-perm:hover {
  background: var(--ai-paper-2);
  color: var(--ai-ink-2);
}
.ac-perm-val {
  color: var(--ai-ink);
  font-weight: 500;
}
.ac-perm.is-danger .ac-perm-val {
  color: var(--ai-vermilion);
}

.ac-comp-right {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ac-transcribing {
  font-size: 12.5px;
  color: var(--ai-ink-3);
}

.ac-mic {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border: 1px solid var(--ai-line-strong);
  border-radius: 50%;
  background: var(--ai-paper);
  color: var(--ai-ink-2);
  cursor: pointer;
  transition:
    border-color var(--duration-fast) var(--ease-soft),
    background-color var(--duration-fast) var(--ease-soft),
    color var(--duration-fast) var(--ease-soft);
}
.ac-mic:hover:not(:disabled) {
  border-color: var(--ai-indigo);
  background: var(--ai-tint);
  color: var(--ai-indigo);
}
.ac-mic:disabled {
  opacity: 0.5;
  cursor: default;
}

.ac-stop,
.ac-send {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 14px;
  border-radius: 999px;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition:
    border-color var(--duration-fast) var(--ease-soft),
    background-color var(--duration-fast) var(--ease-soft),
    opacity var(--duration-fast) var(--ease-soft);
}
.ac-stop {
  border: 1px solid var(--ai-vermilion);
  background: var(--ai-paper);
  color: var(--ai-vermilion);
}
.ac-stop:hover {
  background: var(--ai-vermilion-tint);
}
.ac-send {
  border: 1px solid var(--ai-indigo);
  background: var(--ai-indigo);
  color: var(--color-text-inverse);
}
.ac-send:hover:not(:disabled) {
  border-color: var(--ai-indigo-deep);
  background: var(--ai-indigo-deep);
}
.ac-send:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

/* 底注 */
.ac-comp-foot {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.5;
  text-align: center;
  color: var(--ai-ink-3);
}
.ac-comp-foot.is-warn {
  color: var(--ai-vermilion);
}

@media (max-width: 520px) {
  .ac-comp-wrap {
    padding: 0 10px 8px;
  }
  /* 小屏上输入框少占一些高度，把空间留给消息 */
  .ac-comp-input {
    max-height: 132px;
  }
}
</style>
