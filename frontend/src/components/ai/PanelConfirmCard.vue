<template>
  <!--
    写操作授权卡（悬浮球面板版）：含参数明细与有效期倒计时（与 /ai/chat 页一致，样式紧凑版）
  -->
  <div class="confirm-card" :class="[card.state, { batch, history }]">
    <div class="confirm-eyebrow">
      <el-icon><Lock /></el-icon>
      <span>{{ eyebrow }}</span>
      <span v-if="history" class="confirm-ttl">{{ (card.createTime || '').slice(5, 10) }}</span>
    </div>
    <div class="confirm-title">{{ card.title }}</div>
    <div v-if="card.rows && card.rows.length" class="confirm-rows">
      <div v-for="(r, ri) in card.rows" :key="ri" class="confirm-row">
        <span class="confirm-k">{{ r.key }}</span>
        <span class="confirm-v">{{ r.value }}</span>
      </div>
    </div>
    <div v-if="!history && state === 'pending'" class="confirm-actions">
      <label v-if="!batch" class="confirm-allow" title="勾选后本会话内同类写操作不再弹卡，直接执行">
        <input
          v-model="card.alwaysAllow"
          type="checkbox"
          class="confirm-allow-box"
        />
        <span>始终允许此类操作</span>
      </label>
      <button v-if="!batch" class="confirm-btn primary" @click="emit('confirm', card)">确认办理</button>
      <button v-if="batch" class="confirm-btn primary" @click="emit('confirm', card)">
        全部确认（{{ card.count }} 项）
      </button>
      <button class="confirm-btn" @click="emit('cancel', card)">取消</button>
      <span class="confirm-ttl">{{ card.remain ?? card.ttlSeconds }} 秒内有效</span>
    </div>
    <div v-else-if="!history && state === 'submitting'" class="confirm-state">
      <el-icon class="is-loading"><Loading /></el-icon>
      <span>{{ batch ? '正在批量办理…' : '正在办理…' }}</span>
    </div>
    <div v-else-if="!history && state === 'confirmed'" class="confirm-state ok" :class="{ 'confirm-batch-result': !batch }">
      <el-icon><Check /></el-icon>
      <span>{{ card.result?.message || (batch ? '批量办理完成' : '已确认并执行') }}</span>
      <div v-if="!batch && card.result?.results?.length" class="batch-result-list">
        <div
          v-for="(r, ri) in card.result.results"
          :key="ri"
          class="batch-result-item"
          :class="{ fail: r.success === false }"
        >
          <span class="batch-result-title">{{ r.borrowNo || r.title || r.tool }}</span>
          <span class="batch-result-msg">{{ r.message || (r.success ? '成功' : '失败') }}</span>
        </div>
      </div>
    </div>
    <div v-else-if="!history && state === 'cancelled'" class="confirm-state muted">
      <el-icon><Close /></el-icon>
      <span>{{ batch ? '已取消本批操作' : '已取消本次操作' }}</span>
    </div>
    <div v-else-if="!history" class="confirm-state err">
      <el-icon><Warning /></el-icon>
      <span>{{ card.error || (batch ? '批量授权已失效，请重新发起' : '授权已失效，请重新发起') }}</span>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { Check, Close, Loading, Lock, Warning } from '@element-plus/icons-vue'

const props = defineProps({
  card: { type: Object, required: true },
  /** M7 批量授权卡（batch 档位）：本轮多个写操作合并一张卡，一次确认整批 */
  batch: { type: Boolean, default: false },
  /** M9 历史授权卡（只读）：决策态落库，刷新后仍可见 */
  history: { type: Boolean, default: false },
})
const emit = defineEmits(['confirm', 'cancel'])

const state = computed(() => props.card.state)

// 授权卡眉标文案（与 /ai/chat 页保持一致）
const EYEBROWS = {
  pending: '需要你的授权',
  submitting: '正在办理',
  confirmed: '已确认',
  cancelled: '已取消',
  expired: '授权失效',
  failed: '办理失败',
}
// M7 批量授权卡眉标
const BATCH_EYEBROWS = {
  submitting: '正在批量办理',
  confirmed: '批量办理完成',
  cancelled: '已取消',
}
// M9 历史授权卡（只读）眉标的状态文案
const HISTORY_TEXT = {
  confirmed: '已确认',
  cancelled: '已取消',
  expired: '已过期',
  failed: '办理失败',
}
const eyebrow = computed(() => {
  const card = props.card
  if (props.history) {
    const prefix = card.batch ? '批量授权' : '授权'
    return `${prefix} · ${HISTORY_TEXT[state.value] || state.value}`
  }
  if (props.batch) {
    if (state.value === 'pending') return `批量授权 · ${card.count} 项操作待确认`
    return BATCH_EYEBROWS[state.value] || '批量授权失效'
  }
  return EYEBROWS[state.value] || '需要你的授权'
})
</script>

<style scoped>
/* 写操作授权卡（浮动面板简化版：卡片 + 靛蓝竖条，与工具 pill 形态区分） */
.confirm-card {
  margin-bottom: 8px;
  padding: 10px 12px;
  border-radius: 4px;
  border: 1px solid var(--color-border, #e8e3dc);
  border-left: 3px solid var(--color-primary, #3a5a6b);
  background: var(--color-bg-elevated, #fff);
}
.confirm-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 0.08em;
  color: var(--color-primary, #3a5a6b);
}
.confirm-title {
  margin-top: 4px;
  font-family: var(--font-serif, serif);
  font-size: 15px;
  font-weight: 600;
  color: var(--color-text, #2c2825);
}
.confirm-actions { margin-top: 10px; display: flex; align-items: center; gap: 8px; }
.confirm-btn {
  padding: 5px 14px;
  border-radius: 4px;
  border: 1px solid var(--color-border, #e8e3dc);
  background: var(--color-bg-elevated, #fff);
  color: var(--color-text-secondary, #6b6560);
  font-size: 12px;
  cursor: pointer;
  transition: all 150ms cubic-bezier(0.25, 0.1, 0.25, 1);
}
.confirm-btn:hover { border-color: var(--color-border-strong, #d4cdc2); color: var(--color-text, #2c2825); }
.confirm-btn.primary {
  background: var(--color-primary, #3a5a6b);
  border-color: var(--color-primary, #3a5a6b);
  color: var(--color-text-inverse, #faf8f5);
}
.confirm-btn.primary:hover { background: var(--color-primary-hover, #2f4a59); }
.confirm-state {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--color-text-secondary, #6b6560);
}
.confirm-state.ok { color: var(--color-success, #5d8a6b); }
.confirm-state.muted { color: var(--color-text-tertiary, #9c958d); }
.confirm-state.err { color: var(--color-danger, #a85a4a); }
.confirm-card.confirmed,
.confirm-card.cancelled,
.confirm-card.expired { border-left-color: var(--color-border-strong, #d4cdc2); }
.confirm-card.confirmed .confirm-eyebrow { color: var(--color-success, #5d8a6b); }
.confirm-card.cancelled .confirm-eyebrow { color: var(--color-text-tertiary, #9c958d); }
.confirm-card.expired .confirm-eyebrow { color: var(--color-danger, #a85a4a); }
.confirm-card.failed .confirm-eyebrow { color: var(--color-danger, #a85a4a); }

/* 授权卡参数明细与有效期（/ai/chat 页样式的紧凑版，变量带兜底色） */
.confirm-rows {
  margin-top: 10px;
  border-top: 1px solid var(--color-divider, #eae6df);
}
.confirm-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  padding: 6px 0;
  border-bottom: 1px solid var(--color-divider, #eae6df);
}
.confirm-row:last-child { border-bottom: none; }
.confirm-k {
  flex-shrink: 0;
  font-size: var(--fs-caption, 12px);
  color: var(--color-text-tertiary, #9c958d);
}
.confirm-v {
  font-size: var(--fs-caption, 12px);
  color: var(--color-text, #2c2825);
  text-align: right;
  word-break: break-all;
}
.confirm-ttl {
  margin-left: auto;
  font-size: var(--fs-caption, 12px);
  color: var(--color-text-tertiary, #9c958d);
}
/* M8 「始终允许」勾选项（面板紧凑版） */
.confirm-allow {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-right: auto;
  font-size: var(--fs-caption, 12px);
  color: var(--color-text-secondary, #5c564f);
  cursor: pointer;
  user-select: none;
}
.confirm-allow-box {
  accent-color: var(--color-primary, #2f6f4f);
  cursor: pointer;
}
/* M9 历史授权卡（只读）：灰调、无交互 */
.confirm-card.history {
  opacity: 0.75;
  pointer-events: none;
}
.confirm-card.history .confirm-eyebrow {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

/* M10：授权卡结果内联（与 /ai/chat 页样式一致） */
.confirm-batch-result {
  flex-direction: column;
  align-items: stretch;
  gap: 8px;
}
.batch-result-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.batch-result-item {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}
.batch-result-item .batch-result-title { color: var(--color-text-secondary, #5c564f); flex-shrink: 0; }
.batch-result-item .batch-result-msg { color: var(--color-success, #5d8a6b); text-align: right; word-break: break-all; }
.batch-result-item.fail .batch-result-msg { color: var(--color-danger, #a85a4a); }
</style>
