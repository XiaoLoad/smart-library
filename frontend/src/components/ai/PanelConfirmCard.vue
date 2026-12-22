<template>
  <!--
    悬浮球面板的写操作授权卡（紧凑版）：单笔 / 批量 / 历史只读三种共用，与助手页的 AuthCard 是同一组状态。
    它是回答正文的一部分，排在模型写下引用标记的位置（见 utils/messageSegments.js），没被点名时排在末尾
  -->
  <div class="confirm-card" :class="[card.state, { batch, history }]">
    <div class="confirm-eyebrow">
      <el-icon><Lock /></el-icon>
      <span>{{ eyebrow }}</span>
      <span v-if="history" class="confirm-ttl">{{ (card.createTime || '').slice(5, 10) }}</span>
    </div>
    <div class="confirm-title">{{ card.title }}</div>
    <!-- 批量卡：按「操作 N」分组展示，组间留出间距，逐项核对不混在一起 -->
    <div v-if="batch && groups.length" class="confirm-groups">
      <div v-for="(g, gi) in groups" :key="gi" class="confirm-group">
        <div class="confirm-group-head">
          <span class="confirm-group-no" aria-hidden="true">{{ g.no }}</span>
          <span class="confirm-group-title">{{ g.title || '写操作' }}</span>
        </div>
        <div v-if="g.rows.length" class="confirm-rows is-group">
          <div v-for="(r, ri) in g.rows" :key="ri" class="confirm-row">
            <span class="confirm-k">{{ r.key }}</span>
            <span class="confirm-v">{{ r.value }}</span>
          </div>
        </div>
      </div>
    </div>
    <div v-else-if="card.rows && card.rows.length" class="confirm-rows">
      <div v-for="(r, ri) in card.rows" :key="ri" class="confirm-row">
        <span class="confirm-k">{{ r.key }}</span>
        <span class="confirm-v">{{ r.value }}</span>
      </div>
    </div>

    <template v-if="!history">
      <div v-if="state === 'pending'" class="confirm-actions">
        <!-- 一并处理只在本轮还有同类待确认卡时才有意义；范围由服务端按轮次判定，不跨轮 -->
        <label v-if="!batch && siblings" class="confirm-allow" title="勾选后本轮里同类、仍待确认的授权一并确认或取消，只限本轮">
          <input v-model="card.applyToTurn" type="checkbox" class="confirm-allow-box" />
          <span>本轮其余同类授权一并处理</span>
        </label>
        <button class="confirm-btn primary" @click="emit('confirm')">
          {{ batch ? `全部确认（${card.count} 项）` : '确认办理' }}
        </button>
        <button class="confirm-btn" @click="emit('cancel')">取消</button>
        <span class="confirm-ttl">{{ card.remain ?? card.ttlSeconds }} 秒内有效</span>
      </div>
      <div v-else-if="state === 'submitting'" class="confirm-state">
        <el-icon class="is-loading"><Loading /></el-icon>
        <span>{{ batch ? '正在批量办理…' : '正在办理…' }}</span>
      </div>
      <div v-else-if="state === 'confirmed'" class="confirm-state ok" :class="{ 'confirm-batch-result': !batch }">
        <el-icon><Check /></el-icon>
        <span>{{ card.result?.message || (batch ? '批量办理完成' : '已确认并执行') }}</span>
        <!-- M10：逐项结果内联，替代回执文字 -->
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
      <div v-else-if="state === 'cancelled'" class="confirm-state muted">
        <el-icon><Close /></el-icon>
        <span>{{ batch ? '已取消本批操作' : '已取消本次操作' }}</span>
      </div>
      <div v-else class="confirm-state err">
        <el-icon><Warning /></el-icon>
        <span>{{ card.error || (batch ? '批量授权已失效，请重新发起' : '授权已失效，请重新发起') }}</span>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { Check, Close, Loading, Lock, Warning } from '@element-plus/icons-vue'

const props = defineProps({
  card: { type: Object, required: true },
  /** 批量授权卡：本轮多个写操作合并确认 */
  batch: { type: Boolean, default: false },
  /** 历史只读卡：决策已落库，刷新后重建 */
  history: { type: Boolean, default: false },
  /** 同一条回复里同类（同工具）、仍待确认的其余卡数：大于 0 才显示「一并确认」 */
  siblings: { type: Number, default: 0 },
})
const emit = defineEmits(['confirm', 'cancel'])

const state = computed(() => props.card.state || 'pending')
// 批量卡明细按「操作 N」行分组（键名由后端 AiBatchConfirmService#mergeRows 生成，改动需两端同步）
const groups = computed(() => {
  if (!props.batch) return []
  const list = []
  let current = null
  for (const r of props.card.rows || []) {
    const m = /^操作\s*(\d+)\s*$/.exec(String(r?.key ?? '').trim())
    if (m) {
      current = { no: m[1], title: r.value || '', rows: [] }
      list.push(current)
    } else if (current) {
      current.rows.push(r)
    } else {
      // 旧数据或缺少「操作 N」行时兜底成一组，避免参数明细丢失
      current = { no: String(list.length + 1), title: '', rows: [r] }
      list.push(current)
    }
  }
  return list
})

// 眉标文案（与助手页 AuthCard 是同一组状态，面板里另有一套措辞）
const EYEBROWS = {
  pending: '需要你的授权',
  submitting: '正在办理',
  confirmed: '已确认',
  cancelled: '已取消',
  expired: '授权失效',
  failed: '办理失败',
}
const BATCH_EYEBROWS = {
  submitting: '正在批量办理',
  confirmed: '批量办理完成',
  cancelled: '已取消',
}
const HISTORY_TEXT = { confirmed: '已确认', cancelled: '已取消', expired: '已过期', failed: '办理失败' }
const eyebrow = computed(() => {
  if (props.history) {
    return `${props.batch ? '批量授权' : '授权'} · ${HISTORY_TEXT[state.value] || state.value}`
  }
  if (props.batch) {
    if (state.value === 'pending') return `批量授权 · ${props.card.count} 项操作待确认`
    return BATCH_EYEBROWS[state.value] || '批量授权失效'
  }
  return EYEBROWS[state.value] || '需要你的授权'
})
</script>

<style scoped>
/* 写操作授权卡（浮动面板简化版：卡片 + 靛蓝竖条，与工具 pill 形态区分） */
.confirm-card {
  margin: 8px 0;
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
/* 批量卡：逐项分组，操作之间留出间距 */
.confirm-groups {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--color-divider, #eae6df);
}
.confirm-group {
  padding: 8px 10px;
  border: 1px solid var(--color-divider, #eae6df);
  border-radius: 4px;
  background: var(--color-bg-subtle, #f7f4ef);
}
.confirm-group-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption, 12px);
  line-height: 1.5;
  color: var(--color-text, #2c2825);
}
.confirm-group-no {
  flex-shrink: 0;
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: color-mix(in srgb, var(--color-primary, #3a5a6b) 10%, transparent);
  color: var(--color-primary, #3a5a6b);
  font-family: var(--font-mono, monospace);
  font-size: 10px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.confirm-group-title {
  font-weight: 500;
  word-break: break-word;
}
.confirm-rows.is-group {
  margin-top: 6px;
  padding-top: 4px;
  border-top: 1px dashed var(--color-divider, #eae6df);
}
.confirm-rows.is-group .confirm-row {
  padding: 4px 0;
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
/* 「本轮同类一并确认」勾选项（面板紧凑版） */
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
.confirm-card.history .confirm-group {
  background: none;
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
