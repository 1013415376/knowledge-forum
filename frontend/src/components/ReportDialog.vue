<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'
import AppIcon from './AppIcon.vue'
import { reportApi } from '../api'
import { showToast } from '../store/toast'

/**
 * 可复用的举报弹窗（帖子 / 评论）。
 *
 * 使用方通过 v-model:open 控制显隐，提交成功后组件会依次：
 * showToast → emit('submitted', 返回值) → emit('update:open', false) → 重置表单。
 * 提交期间禁止关闭；关闭后恢复页面滚动并把焦点还给打开弹窗前的元素。
 */
const REASONS = ['垃圾广告', '人身攻击', '违法违规', '虚假信息', '侵权抄袭', '其他']
const DETAIL_MAX = 500
const FOCUSABLE_SELECTOR =
  'a[href], button:not([disabled]), textarea:not([disabled]), input:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])'

const props = defineProps({
  open: { type: Boolean, default: false },
  targetType: {
    type: String,
    default: 'POST',
    validator: (value) => value === 'POST' || value === 'COMMENT',
  },
  targetId: { type: [Number, String], default: null },
  targetTitle: { type: String, default: '' },
})

const emit = defineEmits(['update:open', 'submitted'])

// useId 由 Vue 3.5 提供，确保同页多个弹窗实例的 label / radio name 不会互相冲突
const uid = useId()
const titleId = `report-dialog-title-${uid}`
const descId = `report-dialog-desc-${uid}`
const detailId = `report-dialog-detail-${uid}`
const detailHintId = `report-dialog-detail-hint-${uid}`
const reasonErrorId = `report-dialog-reason-error-${uid}`
const reasonName = `report-reason-${uid}`

const dialogRef = ref(null)
const reason = ref('')
const detail = ref('')
const submitting = ref(false)
const reasonError = ref('')
const targetError = ref('')
const submitError = ref('')

// 非响应式的 DOM 副作用状态：焦点归还目标、body 原始 overflow、提交序号
let previouslyFocused = null
let previousBodyOverflow = ''
let bodyLocked = false
// 必须是 ref：Vite 开发模式下 <script setup> 模板与脚本分编译，模板里给普通 let 赋值不会写回闭包变量
const overlayPressed = ref(false)
let submitSeq = 0

const isComment = computed(() => props.targetType === 'COMMENT')
const typeLabel = computed(() => (isComment.value ? '评论' : '帖子'))
const dialogTitle = computed(() => `举报这条${typeLabel.value}`)

/**
 * 后端约定 targetId 为 Long；这里仅接受正的安全整数（数字或纯数字字符串），
 * 避免把 "12abc"、小数、负数等脏值发给接口后才得到含糊的 400。
 */
const normalizedTargetId = computed(() => {
  const value = props.targetId
  if (typeof value === 'number') {
    return Number.isSafeInteger(value) && value > 0 ? value : null
  }
  if (typeof value === 'string') {
    const text = value.trim()
    if (!/^[1-9]\d{0,15}$/.test(text)) return null
    const num = Number(text)
    return Number.isSafeInteger(num) ? num : null
  }
  return null
})

// 目标摘要可截断展示；标题为空时退回到「帖子 #id」，仍然让用户知道在举报什么
const targetSummary = computed(() => {
  const title = props.targetTitle.trim()
  if (title) return title
  const id = normalizedTargetId.value
  return id === null ? `${typeLabel.value}（目标无效）` : `${typeLabel.value} #${id}`
})

const detailCountClass = computed(() => (detail.value.length >= DETAIL_MAX ? 'is-limit' : ''))

function resetForm() {
  // 让任何仍在途中的旧请求失效：关闭或切换举报目标后，旧响应不得再改写当前表单状态
  submitSeq += 1
  submitting.value = false
  overlayPressed.value = false
  reason.value = ''
  detail.value = ''
  reasonError.value = ''
  targetError.value = ''
  submitError.value = ''
}

function lockBody() {
  if (bodyLocked) return
  previousBodyOverflow = document.body.style.overflow
  document.body.style.overflow = 'hidden'
  bodyLocked = true
}

function unlockBody() {
  if (!bodyLocked) return
  document.body.style.overflow = previousBodyOverflow || ''
  previousBodyOverflow = ''
  bodyLocked = false
}

function requestClose() {
  // 提交中禁止任何方式关闭，避免请求在途时用户误以为已经取消
  if (submitting.value) return
  emit('update:open', false)
}

function onOverlayClick() {
  // 只有按下与抬起都发生在遮罩本身时才视为「点击遮罩」，防止在 textarea 里拖选文本时误关
  const pressedOnOverlay = overlayPressed.value
  overlayPressed.value = false
  if (!pressedOnOverlay) return
  requestClose()
}

function onDocumentKeydown(event) {
  if (!props.open || event.key !== 'Escape') return
  // 阻止 Esc 继续冒泡到下层页面/父级弹窗（例如帖子详情页自己的关闭逻辑）
  event.stopPropagation()
  if (submitting.value) return
  event.preventDefault()
  requestClose()
}

function onDialogKeydown(event) {
  if (event.key !== 'Tab') return
  const panel = dialogRef.value
  if (!panel) return
  const nodes = Array.from(panel.querySelectorAll(FOCUSABLE_SELECTOR)).filter(
    (el) => el.getClientRects().length > 0
  )
  if (!nodes.length) {
    event.preventDefault()
    panel.focus()
    return
  }
  const first = nodes[0]
  const last = nodes[nodes.length - 1]
  const active = document.activeElement
  if (event.shiftKey) {
    if (active === first || active === panel || !panel.contains(active)) {
      event.preventDefault()
      last.focus()
    }
  } else if (active === last || !panel.contains(active)) {
    event.preventDefault()
    first.focus()
  }
}

async function handleSubmit() {
  if (submitting.value) return
  reasonError.value = ''
  targetError.value = ''
  submitError.value = ''

  const id = normalizedTargetId.value
  const pickedReason = reason.value
  let valid = true
  if (id === null) {
    targetError.value = '无法识别被举报的内容，请关闭弹窗后刷新页面重试'
    valid = false
  }
  if (!REASONS.includes(pickedReason)) {
    reasonError.value = '请先选择举报原因'
    valid = false
  }
  if (!valid) return

  const seq = ++submitSeq
  submitting.value = true
  try {
    const data = await reportApi.create({
      targetType: isComment.value ? 'COMMENT' : 'POST',
      targetId: id,
      reason: pickedReason,
      detail: detail.value.trim().slice(0, DETAIL_MAX),
    })
    if (seq !== submitSeq) return
    showToast('举报已提交，管理员会尽快处理', 'success')
    emit('submitted', data)
    emit('update:open', false)
    resetForm()
  } catch (error) {
    if (seq !== submitSeq) return
    submitting.value = false
    // http 封装已把后端 BusinessException 的 message 透传到 error.message；silent 模式下不会另行弹 toast
    submitError.value = (error && error.message) || '举报提交失败，请稍后重试'
  }
}

function onReasonChange() {
  if (reasonError.value) reasonError.value = ''
}

// 打开 / 切换被举报目标时总是回到干净表单（不预选任何原因，符合「默认空、必选」）
watch(
  () => [props.open, props.targetType, props.targetId],
  () => {
    resetForm()
  },
  { flush: 'post' }
)

watch(
  () => props.open,
  async (open) => {
    if (open) {
      const active = document.activeElement
      previouslyFocused =
        active && active !== document.body && typeof active.focus === 'function' ? active : null
      lockBody()
      await nextTick()
      if (dialogRef.value) dialogRef.value.focus()
    } else {
      unlockBody()
      const target = previouslyFocused
      previouslyFocused = null
      if (target && document.contains(target)) {
        nextTick(() => {
          try {
            target.focus({ preventScroll: true })
          } catch (e) {
            target.focus()
          }
        })
      }
    }
  },
  { immediate: true, flush: 'post' }
)

onMounted(() => {
  document.addEventListener('keydown', onDocumentKeydown, true)
})

onBeforeUnmount(() => {
  // 卸载时可能弹窗仍处于打开状态：必须解锁滚动并让在途请求失效
  submitSeq += 1
  document.removeEventListener('keydown', onDocumentKeydown, true)
  unlockBody()
})
</script>

<template>
  <Teleport to="body">
    <Transition name="report-modal">
      <div
        v-if="open"
        class="report-overlay"
        role="presentation"
        @mousedown.self="overlayPressed = true"
        @click.self="onOverlayClick"
      >
        <div
          ref="dialogRef"
          class="report-dialog"
          role="dialog"
          aria-modal="true"
          :aria-labelledby="titleId"
          :aria-describedby="descId"
          tabindex="-1"
          @keydown="onDialogKeydown"
        >
          <div class="dialog-accent" aria-hidden="true"></div>

          <header class="dialog-head">
            <span class="dialog-icon" aria-hidden="true">
              <AppIcon name="shield" :size="22" />
            </span>
            <div class="dialog-heading">
              <p class="dialog-eyebrow">内容治理 · 社区举报</p>
              <h2 :id="titleId" class="dialog-title">{{ dialogTitle }}</h2>
            </div>
            <button
              type="button"
              class="dialog-close"
              aria-label="关闭举报弹窗"
              :disabled="submitting"
              @click="requestClose"
            >
              <AppIcon name="close" :size="18" />
            </button>
          </header>

          <p :id="descId" class="dialog-desc">
             请选择最贴近的举报原因并补充必要说明，管理员会尽快核实处理。举报记录仅管理员可见，不会向被举报者展示举报人信息。
          </p>

          <div class="target-summary">
            <span class="target-type-tag">
              <AppIcon :name="isComment ? 'comment' : 'book'" :size="14" />
              {{ typeLabel }}
            </span>
            <p class="target-title" :title="targetSummary">{{ targetSummary }}</p>
          </div>

          <form class="report-form" novalidate :aria-busy="submitting" @submit.prevent="handleSubmit">
            <p v-if="targetError" class="form-banner" role="alert">
              <AppIcon name="alert-circle" :size="16" />
              <span>{{ targetError }}</span>
            </p>

            <fieldset
              class="reason-fieldset"
              :aria-describedby="reasonError ? reasonErrorId : undefined"
            >
              <legend class="field-label">
                举报原因
                <span class="required" aria-hidden="true">*</span>
              </legend>
              <div class="reason-grid">
                <label v-for="item in REASONS" :key="item" class="reason-option">
                  <input
                    v-model="reason"
                    type="radio"
                    class="reason-input sr-only"
                    :name="reasonName"
                    :value="item"
                    :disabled="submitting"
                    @change="onReasonChange"
                  />
                  <span class="reason-chip">
                    <span class="reason-mark" aria-hidden="true">
                      <AppIcon v-if="reason === item" name="check" :size="12" :stroke-width="3" />
                    </span>
                    <span class="reason-text">{{ item }}</span>
                  </span>
                </label>
              </div>
              <p v-if="reasonError" :id="reasonErrorId" class="field-error" role="alert">
                <AppIcon name="alert-circle" :size="14" />
                {{ reasonError }}
              </p>
            </fieldset>

            <div class="field detail-field">
              <div class="detail-head">
                <label :for="detailId" class="field-label">
                  补充说明
                  <span class="optional">选填</span>
                </label>
                <span class="field-count" :class="detailCountClass" aria-hidden="true">
                  {{ detail.length }}/{{ DETAIL_MAX }}
                </span>
              </div>
              <textarea
                :id="detailId"
                v-model="detail"
                class="textarea report-textarea"
                rows="4"
                :maxlength="DETAIL_MAX"
                :disabled="submitting"
                placeholder="可以补充具体位置、上下文，或你希望管理员了解的情况…"
                :aria-describedby="detailHintId"
              ></textarea>
              <p :id="detailHintId" class="field-hint">
                请勿填写手机号、住址等敏感个人信息；最多 {{ DETAIL_MAX }} 字。
              </p>
            </div>

            <p v-if="submitError" class="form-banner" role="alert" aria-live="assertive">
              <AppIcon name="alert-circle" :size="16" />
              <span>{{ submitError }}</span>
            </p>

            <div class="dialog-actions">
              <button
                type="button"
                class="btn btn-outline"
                :disabled="submitting"
                @click="requestClose"
              >
                取消
              </button>
              <button type="submit" class="btn btn-primary submit-btn" :disabled="submitting">
                <span v-if="submitting" class="spinner"></span>
                <AppIcon v-else name="send" :size="16" />
                {{ submitting ? '提交中…' : '提交举报' }}
              </button>
            </div>
          </form>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.report-overlay {
  position: fixed;
  inset: 0;
  z-index: 320;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 24px 16px;
  overflow-y: auto;
  overscroll-behavior: contain;
  background: rgba(15, 23, 42, 0.55);
  backdrop-filter: blur(6px);
  -webkit-backdrop-filter: blur(6px);
}

.report-dialog {
  position: relative;
  width: 100%;
  max-width: 548px;
  min-width: 0;
  margin: auto;
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: 24px;
  background: #fff;
  box-shadow: 0 30px 80px rgba(30, 27, 75, 0.35);
  outline: none;
}

.dialog-accent {
  height: 5px;
  background: var(--gradient-brand);
}

.dialog-head {
  display: flex;
  align-items: flex-start;
  gap: 13px;
  padding: 20px 22px 0 24px;
}

.dialog-icon {
  display: grid;
  place-items: center;
  width: 46px;
  height: 46px;
  flex-shrink: 0;
  border-radius: 15px;
  background: linear-gradient(135deg, #eef2ff, #f5f3ff);
  color: var(--color-primary);
  box-shadow: inset 0 0 0 1px rgba(79, 70, 229, 0.12);
}

.dialog-heading {
  flex: 1;
  min-width: 0;
  padding-top: 1px;
}

.dialog-eyebrow {
  color: var(--color-primary);
  font-size: 0.72rem;
  font-weight: 700;
  letter-spacing: 0.06em;
}

.dialog-title {
  margin-top: 2px;
  color: var(--color-text);
  font-size: 1.24rem;
  font-weight: 800;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.dialog-close {
  display: inline-grid;
  place-items: center;
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  margin-top: -2px;
  margin-right: -4px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: var(--color-text-muted);
  transition: background var(--transition), color var(--transition);
}

.dialog-close:hover:not(:disabled) {
  background: #f1f5f9;
  color: var(--color-text);
}

.dialog-close:disabled {
  opacity: 0.45;
}

.dialog-desc {
  margin: 9px 24px 0;
  color: var(--color-text-secondary);
  font-size: 0.84rem;
  line-height: 1.75;
}

.target-summary {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
  margin: 13px 24px 0;
  padding: 9px 12px;
  border: 1px solid #e0e7ff;
  border-radius: 13px;
  background: linear-gradient(135deg, #f8f9ff, #f5f3ff);
}

.target-type-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  padding: 3px 8px;
  border-radius: 7px;
  background: #fff;
  color: var(--color-primary-dark);
  font-size: 0.72rem;
  font-weight: 700;
  line-height: 1.5;
  box-shadow: 0 1px 3px rgba(30, 27, 75, 0.08);
}

.target-title {
  flex: 1;
  min-width: 0;
  color: var(--color-text);
  font-size: 0.86rem;
  font-weight: 600;
  line-height: 1.6;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.report-form {
  display: flex;
  flex-direction: column;
  gap: 15px;
  padding: 15px 24px 22px;
}

.reason-fieldset {
  min-width: 0;
  margin: 0;
  padding: 0;
  border: none;
}

.reason-fieldset legend {
  padding: 0;
  margin-bottom: 8px;
}

.reason-fieldset .field-label,
.detail-head .field-label {
  color: var(--color-text);
  font-size: 0.88rem;
}

.field-label .required {
  color: var(--color-danger);
}

.field-label .optional {
  color: var(--color-text-muted);
  font-size: 0.74rem;
  font-weight: 400;
}

.reason-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.reason-option {
  position: relative;
  display: block;
  min-width: 0;
  cursor: pointer;
}

.reason-input:disabled + .reason-chip {
  cursor: not-allowed;
  opacity: 0.6;
}

.reason-chip {
  display: flex;
  align-items: center;
  gap: 7px;
  min-height: 42px;
  padding: 8px 11px;
  border: 1.5px solid var(--color-border);
  border-radius: 12px;
  background: #fff;
  color: var(--color-text-secondary);
  font-size: 0.86rem;
  font-weight: 600;
  line-height: 1.35;
  transition: border-color var(--transition), background-color var(--transition),
    color var(--transition), box-shadow var(--transition);
}

.reason-option:hover .reason-chip {
  border-color: #c7d2fe;
  background: #fafaff;
  color: var(--color-primary-dark);
}

.reason-mark {
  display: inline-grid;
  place-items: center;
  width: 17px;
  height: 17px;
  flex-shrink: 0;
  border: 1.5px solid var(--color-border-strong);
  border-radius: 50%;
  background: #fff;
  color: #fff;
  transition: background var(--transition), border-color var(--transition);
}

.reason-text {
  min-width: 0;
  overflow-wrap: anywhere;
}

.reason-input:checked + .reason-chip {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
  color: var(--color-primary-dark);
  box-shadow: inset 0 0 0 1px var(--color-primary);
}

.reason-input:checked + .reason-chip .reason-mark {
  border-color: transparent;
  background: var(--gradient-brand);
}

.reason-input:focus-visible + .reason-chip {
  outline: 3px solid rgba(79, 70, 229, 0.35);
  outline-offset: 2px;
}

.reason-fieldset .field-error {
  margin-top: 7px;
}

.detail-field {
  min-width: 0;
}

.detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.field-count {
  color: var(--color-text-muted);
  font-size: 0.74rem;
  font-variant-numeric: tabular-nums;
}

.field-count.is-limit {
  color: #d97706;
  font-weight: 700;
}

.report-textarea {
  min-height: 98px;
  font-size: 0.9rem;
  line-height: 1.7;
  resize: vertical;
}

.report-textarea:disabled {
  background: var(--color-surface-soft);
  color: var(--color-text-secondary);
}

.form-banner {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  padding: 9px 11px;
  border: 1px solid #fecaca;
  border-radius: 11px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 0.82rem;
  font-weight: 500;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.form-banner .app-icon {
  flex-shrink: 0;
  margin-top: 2px;
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 2px;
}

.dialog-actions .btn {
  min-width: 108px;
}

.submit-btn {
  min-width: 132px;
}

/* 适度动画：遮罩淡入 + 卡片轻微上移；prefers-reduced-motion 由全局样式统一降级 */
.report-modal-enter-active,
.report-modal-leave-active {
  transition: opacity 0.2s ease;
}

.report-modal-enter-active .report-dialog,
.report-modal-leave-active .report-dialog {
  transition: transform 0.22s cubic-bezier(0.2, 0.8, 0.2, 1), opacity 0.22s ease;
}

.report-modal-enter-from,
.report-modal-leave-to {
  opacity: 0;
}

.report-modal-enter-from .report-dialog,
.report-modal-leave-to .report-dialog {
  opacity: 0;
  transform: translateY(14px) scale(0.97);
}

@media (max-width: 560px) {
  .report-overlay {
    padding: 14px 12px;
  }

  .report-dialog {
    border-radius: 20px;
  }

  .dialog-head {
    padding: 17px 14px 0 16px;
    gap: 11px;
  }

  .dialog-icon {
    width: 42px;
    height: 42px;
    border-radius: 13px;
  }

  .dialog-title {
    font-size: 1.12rem;
  }

  .dialog-desc {
    margin: 8px 16px 0;
    font-size: 0.8rem;
  }

  .target-summary {
    margin: 11px 16px 0;
  }

  .report-form {
    gap: 14px;
    padding: 14px 16px 18px;
  }

  .reason-grid {
    gap: 7px;
  }

  .reason-chip {
    padding: 8px 8px;
    font-size: 0.82rem;
    gap: 5px;
  }

  .dialog-actions .btn {
    flex: 1;
    min-width: 0;
  }

  .submit-btn {
    min-width: 0;
  }
}

@media (max-width: 380px) {
  .reason-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
