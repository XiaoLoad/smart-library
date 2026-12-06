<template>
  <div class="ac-vc" role="group" aria-label="正在录音">
    <div class="ac-vc-top">
      <span class="ac-vc-dot" aria-hidden="true"></span>
      <span class="ac-vc-title">正在聆听</span>
      <span class="ac-vc-clock" aria-live="off">
        {{ clock(elapsed) }}<span class="ac-vc-limit"> / {{ clock(max) }}</span>
      </span>
    </div>

    <!-- 电平条：随音量起伏；系统设置了减弱动效时改为一根静止的音量条 -->
    <div class="ac-vc-meter" :class="{ 'is-still': still }" aria-hidden="true">
      <i v-if="still" class="ac-vc-level" :style="{ width: levelPercent + '%' }"></i>
      <i v-for="(h, i) in bars" v-else :key="i" :style="{ height: h + '%' }"></i>
    </div>

    <div class="ac-vc-track" aria-hidden="true">
      <i :class="{ 'is-warn': nearLimit }" :style="{ width: progress + '%' }"></i>
    </div>

    <div class="ac-vc-foot">
      <span class="ac-vc-hint">说完后点「结束并转写」，按 Esc 取消</span>
      <div class="ac-vc-actions">
        <button type="button" class="ac-btn" @click="$emit('cancel')">取消</button>
        <button type="button" class="ac-btn is-primary" :disabled="elapsed < 1" @click="$emit('finish')">结束并转写</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { clock } from '../labels'

const props = defineProps({
  /** 已录秒数 */
  elapsed: { type: Number, default: 0 },
  /** 平滑后的音量 0~1 */
  level: { type: Number, default: 0 },
  /** 时长上限（秒） */
  max: { type: Number, default: 120 },
})

const BAR_COUNT = 36
const bars = ref(Array(BAR_COUNT).fill(10))
const still = typeof window !== 'undefined'
  && window.matchMedia('(prefers-reduced-motion: reduce)').matches

const progress = computed(() => Math.min(100, (props.elapsed / props.max) * 100))
const nearLimit = computed(() => props.max - props.elapsed <= 15)
const levelPercent = computed(() => Math.round(Math.min(1, props.level * 1.6) * 100))

let frame = 0
// 每根条按各自相位的两个正弦波起伏，再乘以当前音量：出声时整片跳动，安静时只剩底噪
const draw = (now) => {
  const lv = props.level
  for (let i = 0; i < BAR_COUNT; i++) {
    const wave = 0.5 + 0.5 * Math.sin(i * 0.9 + now / 170) * Math.sin(i * 0.37 - now / 290)
    bars.value[i] = Math.max(10, Math.min(100, lv * (60 + 140 * wave)))
  }
  frame = requestAnimationFrame(draw)
}

onMounted(() => {
  if (!still) frame = requestAnimationFrame(draw)
})
onBeforeUnmount(() => cancelAnimationFrame(frame))
</script>

<style scoped>
.ac-vc {
  padding: 14px 16px 12px;
}

.ac-vc-top {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  line-height: 1.5;
}
.ac-vc-dot {
  flex-shrink: 0;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--ai-vermilion);
  animation: ac-breathe 1.4s ease-in-out infinite;
}
@keyframes ac-breathe {
  0%, 100% { opacity: 0.35; transform: scale(0.85); }
  50% { opacity: 1; transform: scale(1.1); }
}
.ac-vc-title {
  font-weight: 600;
  color: var(--ai-vermilion);
}
.ac-vc-clock {
  margin-left: auto;
  color: var(--ai-ink);
  font-variant-numeric: tabular-nums;
}
.ac-vc-limit {
  color: var(--ai-ink-3);
}

.ac-vc-meter {
  display: flex;
  align-items: center;
  gap: 3px;
  height: 44px;
  margin: 10px 0 8px;
}
.ac-vc-meter i {
  flex: 1;
  min-width: 2px;
  max-width: 4px;
  border-radius: 2px;
  background: var(--ai-vermilion);
}
/* 减弱动效：一根横向的音量条 */
.ac-vc-meter.is-still {
  height: 6px;
  border-radius: 3px;
  background: var(--ai-vermilion-tint);
}
.ac-vc-meter.is-still .ac-vc-level {
  height: 100%;
  max-width: none;
  transition: width 120ms linear;
}

/* 距上限的进度，临近时转为警示色 */
.ac-vc-track {
  height: 2px;
  border-radius: 1px;
  background: var(--ai-line-soft);
}
.ac-vc-track i {
  display: block;
  height: 100%;
  border-radius: 1px;
  background: var(--ai-vermilion);
  transition: width 1s linear, background-color var(--duration) var(--ease-soft);
}
.ac-vc-track i.is-warn {
  background: var(--ai-amber);
}

.ac-vc-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
}
.ac-vc-hint {
  min-width: 0;
  font-size: 12.5px;
  line-height: 1.5;
  color: var(--ai-ink-3);
}
.ac-vc-actions {
  flex-shrink: 0;
  display: flex;
  gap: 8px;
}

@media (max-width: 520px) {
  .ac-vc-foot {
    flex-direction: column;
    align-items: stretch;
  }
  .ac-vc-actions {
    justify-content: flex-end;
  }
}
</style>
