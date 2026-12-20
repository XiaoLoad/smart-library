<template>
  <div class="abg" role="status" aria-live="polite">
    <div class="abg-visual" aria-hidden="true">
      <span class="abg-ring abg-ring--outer"></span>
      <span class="abg-ring abg-ring--inner"></span>
      <span class="abg-orbit"><i></i></span>
      <span class="abg-books">
        <span
          v-for="i in BOOK_COUNT"
          :key="i"
          class="abg-book"
          :style="{ '--abg-i': i - 1 }"
        ><i></i></span>
      </span>
      <span class="abg-spark abg-spark--a"></span>
      <span class="abg-spark abg-spark--b"></span>
    </div>

    <p class="abg-title">
      正在为你编排书单<em class="abg-dots" aria-hidden="true"><i>.</i><i>.</i><i>.</i></em>
    </p>

    <ol class="abg-steps">
      <li
        v-for="(step, i) in STEPS"
        :key="step"
        class="abg-step"
        :class="{ 'is-active': i === activeStep, 'is-done': i < activeStep }"
      >
        <span class="abg-step-no">{{ String(i + 1).padStart(2, '0') }}</span>
        <span class="abg-step-text">{{ step }}</span>
        <span class="abg-step-mark" aria-hidden="true"></span>
      </li>
    </ol>

    <p class="abg-tip">AI 暂不可用时会自动生成基础书单，不会中断流程</p>
  </div>
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'

const STEPS = [
  '分析你的借阅记录与阅读偏好',
  '从馆藏中通过协同过滤与主题语义召回候选',
  '生成阅读线、导读与每本书的推荐理由',
]
const BOOK_COUNT = 3
const STEP_INTERVAL = 1500

const activeStep = ref(0)
let timer = 0

// 生成接口耗时不定，步骤按固定节奏依次点亮，停在最后一步并持续脉冲直到结果返回
onMounted(() => {
  timer = window.setInterval(() => {
    if (activeStep.value >= STEPS.length - 1) {
      window.clearInterval(timer)
      return
    }
    activeStep.value += 1
  }, STEP_INTERVAL)
})

onBeforeUnmount(() => {
  window.clearInterval(timer)
})
</script>

<style scoped>
.abg {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: var(--space-7) var(--space-5) var(--space-6);
  text-align: center;
  animation: abg-in var(--duration) var(--ease-out) both;
}
@keyframes abg-in {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.abg-visual {
  position: relative;
  width: 136px;
  height: 124px;
  display: grid;
  place-items: center;
}
.abg-ring {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
}
.abg-ring--outer {
  width: 124px;
  height: 124px;
  border: 1px dashed var(--color-border-strong);
  animation: abg-spin 18s linear infinite;
}
.abg-ring--inner {
  width: 92px;
  height: 92px;
  border: 1px solid var(--color-border);
  background: radial-gradient(
    circle,
    color-mix(in srgb, var(--color-primary) 12%, transparent) 0%,
    transparent 70%
  );
  animation: abg-pulse 2.6s var(--ease-soft) infinite;
}
@keyframes abg-pulse {
  0%,
  100% {
    transform: scale(0.92);
    opacity: 0.55;
  }
  50% {
    transform: scale(1.04);
    opacity: 1;
  }
}
.abg-orbit {
  position: absolute;
  width: 68px;
  height: 68px;
  border: 1px solid var(--color-border-strong);
  border-radius: 50%;
  animation: abg-spin 2.6s linear infinite;
}
.abg-orbit i {
  position: absolute;
  top: -4px;
  left: 50%;
  width: 8px;
  height: 8px;
  margin-left: -4px;
  border-radius: 50%;
  background: var(--color-primary);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--color-primary) 18%, transparent);
}
@keyframes abg-spin {
  to {
    transform: rotate(360deg);
  }
}
.abg-books {
  position: relative;
  display: flex;
  align-items: flex-end;
  gap: 5px;
  height: 48px;
}
.abg-book {
  position: relative;
  width: 18px;
  height: 40px;
  border: 1px solid var(--color-border-strong);
  border-radius: 2px 3px 3px 2px;
  background: linear-gradient(180deg, var(--color-bg-elevated) 0%, var(--color-primary-light) 100%);
  box-shadow: var(--shadow-sm);
  transform-origin: 50% 100%;
  animation: abg-book-float 2.2s var(--ease-soft) infinite;
  animation-delay: calc(var(--abg-i) * 0.16s);
}
.abg-book:nth-child(2) {
  height: 46px;
}
.abg-book:nth-child(3) {
  height: 36px;
}
.abg-book i {
  position: absolute;
  top: 7px;
  left: 50%;
  width: 3px;
  height: 16px;
  margin-left: -1.5px;
  border-radius: 2px;
  background: color-mix(in srgb, var(--color-primary) 55%, transparent);
}
@keyframes abg-book-float {
  0%,
  100% {
    transform: translateY(2px) rotate(-1deg);
  }
  50% {
    transform: translateY(-4px) rotate(1deg);
  }
}
.abg-spark {
  position: absolute;
  width: 6px;
  height: 6px;
  background: var(--color-primary);
  transform: rotate(45deg);
  animation: abg-twinkle 1.8s var(--ease-soft) infinite;
}
.abg-spark--a {
  top: 14px;
  right: 14px;
}
.abg-spark--b {
  bottom: 18px;
  left: 12px;
  width: 4px;
  height: 4px;
  background: var(--color-secondary);
  animation-delay: 0.6s;
}
@keyframes abg-twinkle {
  0%,
  100% {
    transform: rotate(45deg) scale(0.6);
    opacity: 0.25;
  }
  50% {
    transform: rotate(45deg) scale(1.1);
    opacity: 0.9;
  }
}

.abg-title {
  display: inline-flex;
  align-items: baseline;
  margin: var(--space-2) 0 var(--space-4);
  font-family: var(--font-serif);
  font-size: var(--fs-h3);
  font-weight: 600;
  color: var(--color-text);
}
.abg-dots {
  display: inline-flex;
  margin-left: 2px;
  font-style: normal;
}
.abg-dots i {
  font-style: normal;
  animation: abg-dot 1.2s var(--ease-soft) infinite;
}
.abg-dots i:nth-child(2) {
  animation-delay: 0.15s;
}
.abg-dots i:nth-child(3) {
  animation-delay: 0.3s;
}
@keyframes abg-dot {
  0%,
  60%,
  100% {
    opacity: 0.2;
    transform: translateY(0);
  }
  30% {
    opacity: 1;
    transform: translateY(-2px);
  }
}

.abg-steps {
  width: 100%;
  max-width: 380px;
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  text-align: left;
}
.abg-step {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: 8px 12px;
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  color: var(--color-text-tertiary);
  font-size: var(--fs-small);
  transition: color var(--duration) var(--ease-soft),
    border-color var(--duration) var(--ease-soft),
    background var(--duration) var(--ease-soft);
}
.abg-step.is-active {
  border-color: var(--color-border);
  background: var(--color-bg-subtle);
  color: var(--color-text);
  font-weight: 500;
}
.abg-step.is-done {
  color: var(--color-text-secondary);
}
.abg-step-no {
  flex-shrink: 0;
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
  transition: color var(--duration) var(--ease-soft);
}
.abg-step.is-active .abg-step-no {
  color: var(--color-primary);
}
.abg-step.is-done .abg-step-no {
  color: var(--color-secondary);
}
.abg-step-text {
  flex: 1;
  min-width: 0;
  line-height: 1.5;
}
.abg-step-mark {
  position: relative;
  flex-shrink: 0;
  width: 16px;
  height: 16px;
  border: 1px solid var(--color-border-strong);
  border-radius: 50%;
  transition: border-color var(--duration) var(--ease-soft),
    background var(--duration) var(--ease-soft);
}
.abg-step.is-active .abg-step-mark {
  border-color: var(--color-primary);
  background: color-mix(in srgb, var(--color-primary) 12%, transparent);
}
.abg-step.is-active .abg-step-mark::after {
  content: '';
  position: absolute;
  inset: 4px;
  border-radius: 50%;
  background: var(--color-primary);
  animation: abg-mark-pulse 1.1s var(--ease-soft) infinite;
}
.abg-step.is-done .abg-step-mark {
  border-color: var(--color-secondary);
  background: var(--color-secondary);
}
.abg-step.is-done .abg-step-mark::after {
  content: '';
  position: absolute;
  left: 4px;
  top: 4px;
  width: 6px;
  height: 3px;
  border-left: 1.5px solid var(--color-text-inverse);
  border-bottom: 1.5px solid var(--color-text-inverse);
  transform: rotate(-45deg);
}
@keyframes abg-mark-pulse {
  0%,
  100% {
    transform: scale(0.7);
    opacity: 0.5;
  }
  50% {
    transform: scale(1);
    opacity: 1;
  }
}

.abg-tip {
  margin: var(--space-4) 0 0;
  font-size: var(--fs-caption);
  color: var(--color-text-tertiary);
}

@media (prefers-reduced-motion: reduce) {
  .abg,
  .abg * {
    animation: none !important;
  }
}
</style>
