<script setup>
import { onBeforeUnmount, onMounted, watch } from 'vue'
import AppIcon from './AppIcon.vue'

const props = defineProps({
  open: { type: Boolean, default: false },
  title: { type: String, default: '确认操作' },
  message: { type: String, default: '' },
  confirmText: { type: String, default: '确认' },
  cancelText: { type: String, default: '取消' },
  danger: { type: Boolean, default: true },
  loading: { type: Boolean, default: false },
})

const emit = defineEmits(['confirm', 'cancel'])

function handleCancel() {
  if (props.loading) return
  emit('cancel')
}

function handleConfirm() {
  if (props.loading) return
  emit('confirm')
}

function onKeydown(event) {
  if (event.key === 'Escape' && props.open) handleCancel()
}

function syncBodyLock(open) {
  document.body.style.overflow = open ? 'hidden' : ''
}

watch(
  () => props.open,
  (open) => syncBodyLock(open)
)

onMounted(() => {
  document.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
  syncBodyLock(false)
})
</script>

<template>
  <Teleport to="body">
    <Transition name="modal">
      <div
        v-if="open"
        class="modal-backdrop"
        role="presentation"
        @click.self="handleCancel"
      >
        <div class="modal-card" role="dialog" aria-modal="true" :aria-label="title">
          <button
            type="button"
            class="modal-close"
            aria-label="关闭"
            :disabled="loading"
            @click="handleCancel"
          >
            <AppIcon name="close" :size="16" />
          </button>
          <div class="modal-icon" :class="{ danger }" aria-hidden="true">
            <AppIcon name="trash" :size="24" />
          </div>
          <h3 class="modal-title">{{ title }}</h3>
          <p v-if="message" class="modal-message">{{ message }}</p>
          <div class="modal-actions">
            <button
              type="button"
              class="btn btn-outline"
              :disabled="loading"
              @click="handleCancel"
            >
              {{ cancelText }}
            </button>
            <button
              type="button"
              class="btn"
              :class="danger ? 'btn-danger-solid' : 'btn-primary'"
              :disabled="loading"
              @click="handleConfirm"
            >
              <span v-if="loading" class="spinner"></span>
              {{ loading ? '处理中…' : confirmText }}
            </button>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.modal-backdrop {
  position: fixed;
  inset: 0;
  z-index: 300;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
}

.modal-card {
  position: relative;
  width: 100%;
  max-width: 400px;
  padding: 26px 24px 22px;
  border: 1px solid var(--color-border);
  border-radius: 22px;
  background: #fff;
  text-align: center;
  box-shadow: var(--shadow-lg);
}

.modal-close {
  position: absolute;
  top: 12px;
  right: 12px;
  display: inline-grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: var(--color-text-muted);
}

.modal-close:hover {
  background: #f1f5f9;
  color: var(--color-text);
}

.modal-icon {
  display: inline-grid;
  place-items: center;
  width: 54px;
  height: 54px;
  margin-bottom: 14px;
  border-radius: 17px;
  background: var(--color-primary-soft);
  color: var(--color-primary);
}

.modal-icon.danger {
  background: #fef2f2;
  color: #dc2626;
}

.modal-title {
  font-size: 1.1rem;
  font-weight: 700;
}

.modal-message {
  margin-top: 8px;
  color: var(--color-text-secondary);
  font-size: 0.89rem;
  line-height: 1.75;
}

.modal-actions {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  margin-top: 22px;
}

.modal-enter-active,
.modal-leave-active {
  transition: opacity 0.18s ease;
}

.modal-enter-active .modal-card,
.modal-leave-active .modal-card {
  transition: transform 0.18s ease;
}

.modal-enter-from,
.modal-leave-to {
  opacity: 0;
}

.modal-enter-from .modal-card,
.modal-leave-to .modal-card {
  transform: translateY(10px) scale(0.97);
}
</style>
