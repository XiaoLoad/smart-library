<template>
  <!--
    写操作授权卡：单笔 / 批量 / 历史只读三种共用。
    这是「用户必须做决策」的唯一入口，也是全页唯一的强调元素——右上角的印章。
  -->
  <section
    class="ac-auth"
    :class="['is-' + state, { 'is-batch': batch, 'is-history': history, 'is-flash': card._flash }]"
  >
    <header class="ac-auth-head">
      <AppIcon :name="batch ? 'receipt' : 'lock'" :size="14" />
      <span>{{ eyebrow }}</span>
      <span v-if="history && card.createTime" class="ac-auth-time">{{ formatSnapTime(card.createTime) }}</span>
    </header>

    <h3 class="ac-auth-title">{{ card.title }}</h3>

    <!-- 批量卡：按「操作 N」分组展示，每组之间留出间距，逐项核对不混在一起 -->
    <div v-if="isBatch && groups.length" class="ac-auth-groups">
      <section v-for="(g, gi) in groups" :key="gi" class="ac-auth-group">
        <header class="ac-auth-group-head">
          <span class="ac-auth-group-no" aria-hidden="true">{{ g.no }}</span>
          <span class="ac-auth-group-title">{{ g.title || '写操作' }}</span>
        </header>
        <dl v-if="g.rows.length" class="ac-auth-rows is-group">
          <div v-for="(r, ri) in g.rows" :key="ri" class="ac-auth-row">
            <dt>{{ r.key }}</dt>
            <dd>{{ r.value }}</dd>
          </div>
        </dl>
      </section>
    </div>

    <dl v-else-if="card.rows && card.rows.length" class="ac-auth-rows">
      <div v-for="(r, ri) in card.rows" :key="ri" class="ac-auth-row">
        <dt>{{ r.key }}</dt>
        <dd>{{ r.value }}</dd>
      </div>
    </dl>

    <div v-if="state === 'pending'" class="ac-auth-actions">
      <!-- 一并处理只在本轮还有同类待确认卡时才有意义；范围由服务端按轮次判定，不跨轮 -->
      <label v-if="!batch && siblings > 0" class="ac-auth-allow">
        <input v-model="card.applyToTurn" type="checkbox" />
        <span>本轮其余同类授权一并处理（还有 {{ siblings }} 项）</span>
      </label>
      <div class="ac-auth-btns">
        <button type="button" class="ac-btn" @click="cancel">取消</button>
        <button type="button" class="ac-btn is-primary" @click="confirm">
          {{ batch ? `全部确认（${card.count} 项）` : '确认办理' }}
        </button>
      </div>
      <!-- 有效期：服务端令牌时限的前端镜像，归零即过期 -->
      <div class="ac-auth-ttl" :class="{ 'is-low': remain <= 15 }">
        <i :style="{ width: ttlPercent + '%' }"></i>
        <span>{{ remain }} 秒内有效</span>
      </div>
    </div>

    <div v-else-if="state === 'submitting'" class="ac-auth-result">
      <span class="ac-auth-spin" aria-hidden="true"></span>
      <span>{{ batch ? '正在批量办理…' : '正在办理…' }}</span>
    </div>

    <template v-else-if="state === 'confirmed'">
      <div class="ac-auth-result is-ok">
        <AppIcon name="check" :size="15" />
        <span>{{ card.result?.message || (batch ? '批量办理完成' : '已确认并执行') }}</span>
      </div>
      <ul v-if="results.length" class="ac-auth-list">
        <li v-for="(r, ri) in results" :key="ri" :class="{ 'is-fail': r.success === false }">
          <span class="ac-auth-list-t">{{ r.borrowNo || r.title || r.tool }}</span>
          <span class="ac-auth-list-m">{{ r.message || (r.success ? '成功' : '失败') }}</span>
        </li>
      </ul>
    </template>

    <div v-else-if="state === 'cancelled'" class="ac-auth-result is-muted">
      <AiIcon name="close" :size="13" />
      <span>{{ batch ? '已取消本批操作' : '已取消本次操作' }}</span>
    </div>

    <div v-else class="ac-auth-result is-err">
      <AiIcon name="alert" :size="15" />
      <span>{{ fallbackText }}</span>
    </div>

    <!-- 状态变化时重新挂载，印章重新「盖」一次 -->
    <span :key="state" class="ac-stamp" aria-hidden="true">{{ stampText }}</span>
  </section>
</template>

<script setup>
import { computed, inject } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import AiIcon from './AiIcon.vue'
import { AiChatKey } from '../useAiChat'
import { authEyebrow, authStamp, formatSnapTime } from '../labels'

const props = defineProps({
  card: { type: Object, required: true },
  /** 批量授权卡：本轮多个写操作合并确认 */
  batch: { type: Boolean, default: false },
  /** 历史只读卡：决策已落库，刷新后重建 */
  history: { type: Boolean, default: false },
  /** 同一条回复里同类（同工具）、仍待确认的其余卡数：大于 0 才显示「一并确认」 */
  siblings: { type: Number, default: 0 },
})

const chat = inject(AiChatKey)

const state = computed(() => props.card.state || 'pending')
// 历史批量卡落库时带的是 batch 字段，实时批量卡由父组件传 batch prop
const isBatch = computed(() => props.batch || props.card.batch === true)
// 批量卡明细按「操作 N」行分组（键名由后端 AiBatchConfirmService#mergeRows 生成，改动需两端同步）
const groups = computed(() => {
  if (!isBatch.value) return []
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
const eyebrow = computed(() => authEyebrow(props.card, props.batch, props.history))
const stampText = computed(() => authStamp(props.card, props.history))
const remain = computed(() => props.card.remain ?? props.card.ttlSeconds ?? 60)
const ttlPercent = computed(() => {
  const total = props.card.ttlSeconds || 60
  return Math.max(0, Math.min(100, (remain.value / total) * 100))
})
const results = computed(() => props.card.result?.results || [])

// 令牌一次性，失效或失败后原卡都不能重试：两种状态都只说明结果
const fallbackText = computed(() => {
  if (props.history) return state.value === 'failed' ? '这次办理没有成功' : '授权已过期，操作没有执行'
  if (state.value === 'failed') return props.card.error || '办理失败，请重新发起'
  return props.card.error || '授权已失效，请重新发起'
})

const confirm = () => (props.batch ? chat.onConfirmBatch(props.card) : chat.onConfirmWrite(props.card))
const cancel = () => (props.batch ? chat.onCancelBatch(props.card) : chat.onCancelWrite(props.card))
</script>

<style scoped>
.ac-auth {
  position: relative;
  margin: 12px 0;
  padding: 14px 16px 16px;
  border: 1px solid var(--ai-line);
  border-left: 3px solid var(--ai-indigo);
  border-radius: var(--ai-r-m);
  background: var(--ai-paper);
  transition: border-color var(--duration) var(--ease-soft);
}
/* 处理完成后收敛视觉重量 */
.ac-auth.is-confirmed,
.ac-auth.is-cancelled,
.ac-auth.is-expired,
.ac-auth.is-failed {
  border-left-color: var(--ai-line-strong);
}
/* 从输入区「去确认」跳过来时，闪一下告诉读者是哪一张 */
.ac-auth.is-flash {
  animation: ac-flash 1.3s var(--ease-soft) 1;
}
@keyframes ac-flash {
  0%, 100% { box-shadow: none; }
  30% { box-shadow: 0 0 0 4px var(--ai-amber-tint), 0 0 0 1px var(--ai-amber); }
}

.ac-auth-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 20px;
  /* 右侧留给印章 */
  padding-right: 96px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--ai-indigo);
}
.ac-auth.is-confirmed .ac-auth-head {
  color: var(--ai-matcha);
}
.ac-auth.is-cancelled .ac-auth-head,
.ac-auth.is-expired .ac-auth-head {
  color: var(--ai-ink-3);
}
.ac-auth.is-failed .ac-auth-head {
  color: var(--ai-vermilion);
}
.ac-auth-time {
  margin-left: auto;
  font-weight: 400;
  color: var(--ai-ink-3);
  font-variant-numeric: tabular-nums;
}

.ac-auth-title {
  margin: 6px 0 0;
  padding-right: 88px;
  font-family: var(--font-sans);
  font-size: 17px;
  font-weight: 600;
  line-height: 1.45;
  letter-spacing: 0;
  color: var(--ai-ink);
}

/* 参数：键值两列，值右对齐 */
.ac-auth-rows {
  margin: 12px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--ai-line-soft);
  font-size: 13px;
  line-height: 1.6;
}
.ac-auth-row {
  display: grid;
  grid-template-columns: minmax(72px, auto) 1fr;
  gap: 12px;
  padding: 3px 0;
}
.ac-auth-row dt {
  color: var(--ai-ink-3);
}
.ac-auth-row dd {
  margin: 0;
  color: var(--ai-ink);
  text-align: right;
  word-break: break-all;
}

/* 批量卡：逐项分组，操作之间留出间距，避免多组键值对连成一片 */
.ac-auth-groups {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--ai-line-soft);
}
.ac-auth-group {
  padding: 10px 12px;
  border: 1px solid var(--ai-line-soft);
  border-radius: var(--ai-r-s);
  background: var(--ai-paper-2);
}
.ac-auth-group-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  line-height: 1.5;
}
.ac-auth-group-no {
  flex-shrink: 0;
  width: 20px;
  height: 20px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--ai-tint);
  color: var(--ai-indigo);
  font-family: var(--font-mono, monospace);
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.ac-auth-group-title {
  font-weight: 500;
  color: var(--ai-ink);
  word-break: break-word;
}
.ac-auth-rows.is-group {
  margin: 8px 0 0;
  padding-top: 8px;
  border-top: 1px dashed var(--ai-line);
}
.ac-auth-rows.is-group .ac-auth-row {
  padding: 2px 0;
}

.ac-auth-actions {
  margin-top: 14px;
}
.ac-auth-allow {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin-bottom: 12px;
  font-size: 13px;
  color: var(--ai-ink-2);
  cursor: pointer;
  user-select: none;
}
.ac-auth-allow input {
  width: 15px;
  height: 15px;
  margin: 0;
  accent-color: var(--ai-indigo);
  cursor: pointer;
}
.ac-auth-btns {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
.ac-auth-ttl {
  position: relative;
  display: flex;
  justify-content: flex-end;
  margin-top: 10px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--ai-ink-3);
  font-variant-numeric: tabular-nums;
}
.ac-auth-ttl i {
  position: absolute;
  left: 0;
  right: 0;
  bottom: -4px;
  height: 2px;
  border-radius: 1px;
  background: var(--ai-tint-strong);
  transition:
    width 1s linear,
    background-color var(--duration) var(--ease-soft);
}
.ac-auth-ttl.is-low {
  color: var(--ai-vermilion);
}
.ac-auth-ttl.is-low i {
  background: var(--ai-vermilion);
}

/* 结果：文字用墨色保证可读，颜色只落在图标上 */
.ac-auth-result {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 14px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--ai-ink-2);
}
.ac-auth-result svg {
  flex-shrink: 0;
}
.ac-auth-result.is-ok svg {
  color: var(--ai-matcha);
}
.ac-auth-result.is-muted {
  color: var(--ai-ink-3);
}
.ac-auth-result.is-err svg {
  color: var(--ai-vermilion);
}
.ac-auth-spin {
  flex-shrink: 0;
  width: 14px;
  height: 14px;
  border: 2px solid var(--ai-tint-strong);
  border-top-color: var(--ai-indigo);
  border-radius: 50%;
  animation: ac-spin 0.8s linear infinite;
}
@keyframes ac-spin {
  to { transform: rotate(360deg); }
}
.ac-auth-list {
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 200px;
  overflow-y: auto;
  margin: 8px 0 0;
  padding-top: 8px;
  border-top: 1px dashed var(--ai-line);
}
.ac-auth-list li {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  font-size: 13px;
  line-height: 1.5;
}
.ac-auth-list-t {
  flex-shrink: 0;
  color: var(--ai-ink-2);
}
.ac-auth-list-m {
  color: var(--ai-matcha);
  text-align: right;
  word-break: break-all;
}
.ac-auth-list li.is-fail .ac-auth-list-m {
  color: var(--ai-vermilion);
}

/* 历史只读卡：已经发生过的事，退到背景里 */
.ac-auth.is-history {
  background: none;
  border-color: var(--ai-line-soft);
}
.ac-auth.is-history .ac-auth-title {
  font-weight: 500;
  color: var(--ai-ink-2);
}
.ac-auth.is-history .ac-auth-group {
  background: none;
}

/* 印章：宋体、描边、微倾。全页唯一的强调元素 */
.ac-stamp {
  position: absolute;
  top: 14px;
  right: 16px;
  padding: 3px 5px 3px 9px;
  border: 1.5px solid currentColor;
  border-radius: 5px;
  color: var(--ai-vermilion);
  font-family: var(--font-serif);
  font-size: 13px;
  font-weight: 600;
  line-height: 1.5;
  letter-spacing: 0.16em;
  white-space: nowrap;
  transform: rotate(-7deg);
  animation: ac-stamp 340ms cubic-bezier(0.2, 1.3, 0.4, 1) both;
  pointer-events: none;
}
@keyframes ac-stamp {
  from {
    opacity: 0;
    transform: rotate(-16deg) scale(1.7);
  }
  to {
    opacity: 1;
    transform: rotate(-7deg) scale(1);
  }
}
.ac-auth.is-submitting .ac-stamp {
  border-style: dashed;
  color: var(--ai-indigo);
}
.ac-auth.is-confirmed .ac-stamp {
  color: var(--ai-matcha);
}
.ac-auth.is-cancelled .ac-stamp,
.ac-auth.is-expired .ac-stamp {
  color: var(--ai-ink-3);
}
.ac-auth.is-history .ac-stamp {
  opacity: 0.75;
}

@media (max-width: 520px) {
  .ac-auth-head {
    padding-right: 0;
  }
  .ac-auth-title {
    padding-right: 0;
    margin-top: 30px;
  }
  .ac-auth-time {
    display: none;
  }
  .ac-stamp {
    top: 12px;
  }
}
</style>
