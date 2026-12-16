<template>
  <el-dialog
    v-model="dialog.visible"
    class="cate-dialog"
    modal-class="cate-dialog-overlay"
    width="min(520px, calc(100vw - 32px))"
    align-center
    append-to-body
    destroy-on-close
    :title="dialogTitle"
    :show-close="false"
    :close-on-click-modal="false"
    :close-on-press-escape="!dialog.loading"
    @opened="onOpened"
    @closed="onClosed"
  >
    <template #header>
      <header class="dlg-head">
        <div class="dlg-head-copy">
          <h2 class="dlg-title">{{ dialogTitle }}</h2>
          <p class="dlg-sub">{{ dialogParentPath ? `上级分类：${dialogParentPath}` : '一级分类' }}</p>
        </div>
        <button type="button" class="dlg-close" aria-label="关闭" :disabled="dialog.loading" @click="closeDialog">
          <AppIcon name="close" :size="16" />
        </button>
      </header>
    </template>

    <div class="dlg-body">
      <el-form
        ref="formRef"
        :model="dialog"
        :rules="rules"
        label-position="top"
        class="dlg-form"
        @submit.prevent="onConfirm"
      >
        <el-form-item label="分类名称" prop="categoryName">
          <el-input
            ref="nameInputRef"
            v-model="dialog.categoryName"
            placeholder="如：文学"
            @keydown.enter.prevent="onConfirm"
          />
        </el-form-item>
        <div class="dlg-grid">
          <el-form-item label="分类编码" prop="categoryCode">
            <el-input
              v-model="dialog.categoryCode"
              placeholder="如：LIT"
              :disabled="dialog.mode === 'edit'"
              @keydown.enter.prevent="onConfirm"
            />
            <span v-if="dialog.mode === 'edit'" class="field-note">编码创建后不可修改</span>
          </el-form-item>
          <el-form-item label="排序">
            <div class="sort-stepper">
              <button type="button" class="step-btn" aria-label="减小排序" @click="stepSort(-1)">−</button>
              <input
                v-model.number="dialog.sortOrder"
                type="number"
                min="1"
                step="1"
                class="step-input"
                aria-label="排序"
                @blur="normalizeSort"
                @keydown.enter.prevent="onConfirm"
              />
              <button type="button" class="step-btn" aria-label="增大排序" @click="stepSort(1)">＋</button>
            </div>
          </el-form-item>
        </div>
      </el-form>
    </div>

    <template #footer>
      <footer class="dlg-foot">
        <span class="dlg-foot-note">
          {{ dialog.mode === 'edit' ? '修改后立即生效' : '编码用于检索与展示，需保持唯一' }}
        </span>
        <div class="dlg-foot-act">
          <button type="button" class="dlg-btn" :disabled="dialog.loading" @click="closeDialog">取消</button>
          <button type="button" class="dlg-btn dlg-btn--primary" :disabled="dialog.loading" @click="onConfirm">
            <span v-if="dialog.loading" class="dlg-spinner" aria-hidden="true"></span>
            <span>{{ dialog.loading ? '提交中…' : dialog.mode === 'edit' ? '保存修改' : '确认新增' }}</span>
          </button>
        </div>
      </footer>
    </template>
  </el-dialog>
</template>

<script setup>
import { ref, inject } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import { CategoryCatalogKey, normalizeSortOrder } from './useCategoryCatalog'

const { dialog, dialogTitle, dialogParentPath, submitDialog } = inject(CategoryCatalogKey)

const formRef = ref(null)
const nameInputRef = ref(null)

const requiredText = (message) => ({
  validator: (_rule, value, callback) => {
    if (!String(value || '').trim()) callback(new Error(message))
    else callback()
  },
  trigger: ['blur', 'change'],
})
const rules = {
  categoryName: [requiredText('请输入分类名称')],
  categoryCode: [requiredText('请输入分类编码')],
}

const normalizeSort = () => {
  dialog.sortOrder = normalizeSortOrder(dialog.sortOrder)
}

const stepSort = (delta) => {
  dialog.sortOrder = Math.max(1, normalizeSortOrder(dialog.sortOrder) + delta)
}

const closeDialog = () => {
  if (dialog.loading) return
  dialog.visible = false
}

const onOpened = () => {
  nameInputRef.value?.focus?.()
  nameInputRef.value?.select?.()
}

const onClosed = () => {
  formRef.value?.clearValidate?.()
}

const onConfirm = async () => {
  if (!formRef.value || dialog.loading) return
  try {
    const valid = await formRef.value.validate()
    if (!valid) return
  } catch {
    return // 校验未通过，错误文案已由表单项展示
  }
  await submitDialog()
}
</script>

<style scoped>
/* Element Plus 弹窗外壳：去掉默认内边距，交由三段式自绘 */
:global(.el-dialog.cate-dialog) {
  padding: 0;
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-elevated);
  box-shadow: var(--shadow-lg);
}

:global(.el-dialog.cate-dialog .el-dialog__header) {
  padding: 0;
  margin: 0;
}

:global(.el-dialog.cate-dialog .el-dialog__body) {
  padding: 0;
}

:global(.el-dialog.cate-dialog .el-dialog__footer) {
  padding: 0;
}

:global(.cate-dialog-overlay) {
  backdrop-filter: blur(3px);
}

/* ===== 三段式内容 ===== */
.dlg-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 20px 24px 16px;
  border-bottom: 1px solid var(--color-divider);
  animation: dlg-in 0.42s var(--ease-out) both;
}

.dlg-head-copy {
  min-width: 0;
}

.dlg-title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: 1.35rem;
  font-weight: 600;
  letter-spacing: -0.02em;
  color: var(--color-text);
}

.dlg-sub {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--color-text-tertiary);
}

.dlg-close {
  flex-shrink: 0;
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--color-text-tertiary);
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft),
    background-color var(--duration-fast) var(--ease-soft), border-color var(--duration-fast) var(--ease-soft);
}

.dlg-close:hover:not(:disabled) {
  color: var(--color-text);
  background: var(--color-bg-subtle);
  border-color: var(--color-border);
}

.dlg-close:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.dlg-body {
  padding: 18px 24px 4px;
}

/* ===== 表单 ===== */
.dlg-form {
  animation: dlg-in 0.42s var(--ease-out) 0.08s both;
}

.dlg-form :deep(.el-form-item) {
  margin-bottom: 16px;
}

.dlg-form :deep(.el-form-item__label) {
  height: auto;
  margin-bottom: 0;
  padding-bottom: 6px;
  font-size: 12px;
  line-height: 1.4;
  color: var(--color-text-secondary);
}

.dlg-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 132px;
  gap: 14px;
}

.field-note {
  display: block;
  margin-top: 5px;
  font-size: 11px;
  line-height: 1.4;
  color: var(--color-text-tertiary);
}

.sort-stepper {
  display: flex;
  align-items: center;
  width: 100%;
  height: 32px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-elevated);
  overflow: hidden;
  transition: border-color var(--duration-fast) var(--ease-soft), box-shadow var(--duration-fast) var(--ease-soft);
}

.sort-stepper:hover {
  border-color: var(--color-border-strong);
}

.sort-stepper:focus-within {
  border-color: var(--color-primary);
  box-shadow: 0 0 0 3px var(--color-primary-light);
}

.step-btn {
  flex: 0 0 32px;
  height: 100%;
  border: none;
  background: transparent;
  font-family: inherit;
  font-size: 15px;
  line-height: 1;
  color: var(--color-text-secondary);
  cursor: pointer;
  transition: background-color var(--duration-fast) var(--ease-soft), color var(--duration-fast) var(--ease-soft);
}

.step-btn:hover {
  background: var(--color-bg-subtle);
  color: var(--color-primary);
}

.step-btn:focus-visible,
.dlg-close:focus-visible,
.dlg-btn:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: -2px;
}

.step-input {
  flex: 1;
  min-width: 0;
  width: 100%;
  height: 100%;
  border: none;
  outline: none;
  background: transparent;
  text-align: center;
  font-family: var(--font-mono);
  font-size: 13px;
  color: var(--color-text);
  appearance: textfield;
  -moz-appearance: textfield;
}

.step-input::-webkit-outer-spin-button,
.step-input::-webkit-inner-spin-button {
  margin: 0;
  -webkit-appearance: none;
}

/* ===== 底部 ===== */
.dlg-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 24px 20px;
  border-top: 1px solid var(--color-divider);
  animation: dlg-in 0.42s var(--ease-out) 0.12s both;
}

.dlg-foot-note {
  min-width: 0;
  font-size: 11px;
  line-height: 1.5;
  color: var(--color-text-tertiary);
}

.dlg-foot-act {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 8px;
}

.dlg-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 36px;
  padding: 0 16px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-md);
  background: transparent;
  font-family: inherit;
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--color-text-secondary);
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--duration-fast) var(--ease-soft),
    border-color var(--duration-fast) var(--ease-soft),
    background-color var(--duration-fast) var(--ease-soft), transform var(--duration-fast) var(--ease-soft);
}

.dlg-btn:hover:not(:disabled) {
  color: var(--color-primary);
  border-color: var(--color-primary);
  background: var(--color-primary-light);
}

.dlg-btn:active:not(:disabled) {
  transform: scale(0.97);
}

.dlg-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.dlg-btn--primary {
  border-color: var(--color-primary);
  background: var(--color-primary);
  color: var(--color-text-inverse);
}

.dlg-btn--primary:hover:not(:disabled) {
  border-color: var(--color-primary-hover);
  background: var(--color-primary-hover);
  color: var(--color-text-inverse);
}

.dlg-spinner {
  width: 12px;
  height: 12px;
  border: 1.5px solid color-mix(in srgb, currentColor 35%, transparent);
  border-top-color: currentColor;
  border-radius: 50%;
  animation: dlg-spin 0.7s linear infinite;
}

@keyframes dlg-spin {
  to { transform: rotate(360deg); }
}

@keyframes dlg-in {
  from { opacity: 0; transform: translateY(8px); }
  to { opacity: 1; transform: translateY(0); }
}

@media (max-width: 480px) {
  .dlg-head,
  .dlg-body {
    padding-left: 18px;
    padding-right: 18px;
  }

  .dlg-foot {
    flex-direction: column;
    align-items: stretch;
    padding: 14px 18px 18px;
  }

  .dlg-foot-act {
    justify-content: flex-end;
  }

  .dlg-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 0;
  }
}
</style>
