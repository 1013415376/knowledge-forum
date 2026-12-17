<script setup>
import AppIcon from './AppIcon.vue'
import { toasts, dismissToast } from '../store/toast'

const ICON_MAP = {
  success: 'check-circle',
  error: 'alert-circle',
  warning: 'alert-circle',
  info: 'info',
}

function iconOf(type) {
  return ICON_MAP[type] || 'info'
}
</script>

<template>
  <Teleport to="body">
    <div class="toast-host" aria-live="polite" aria-atomic="false">
      <TransitionGroup name="toast">
        <div
          v-for="toast in toasts"
          :key="toast.id"
          class="toast-item"
          :class="`toast-${toast.type || 'info'}`"
          role="status"
        >
          <span class="toast-icon">
            <AppIcon :name="iconOf(toast.type)" :size="18" />
          </span>
          <span class="toast-message">{{ toast.message }}</span>
          <button
            type="button"
            class="toast-close"
            aria-label="关闭提示"
            @click="dismissToast(toast.id)"
          >
            <AppIcon name="close" :size="14" />
          </button>
        </div>
      </TransitionGroup>
    </div>
  </Teleport>
</template>

<style scoped>
.toast-host {
  position: fixed;
  top: 84px;
  right: 22px;
  z-index: 200;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 10px;
  max-width: min(380px, calc(100vw - 32px));
  pointer-events: none;
}

.toast-item {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  width: fit-content;
  max-width: 100%;
  padding: 11px 12px 11px 13px;
  border: 1px solid var(--color-border);
  border-radius: 14px;
  background: #fff;
  color: var(--color-text);
  font-size: 0.89rem;
  font-weight: 500;
  line-height: 1.5;
  box-shadow: var(--shadow-lg);
  pointer-events: auto;
}

.toast-icon {
  display: inline-flex;
  margin-top: 1px;
  color: var(--color-primary);
}

.toast-success {
  border-color: #a7f3d0;
  background: #f0fdf9;
}
.toast-success .toast-icon {
  color: #059669;
}

.toast-error {
  border-color: #fecaca;
  background: #fff5f5;
}
.toast-error .toast-icon {
  color: #dc2626;
}

.toast-warning {
  border-color: #fde68a;
  background: #fffbeb;
}
.toast-warning .toast-icon {
  color: #d97706;
}

.toast-info .toast-icon {
  color: var(--color-primary);
}

.toast-message {
  min-width: 0;
  word-break: break-word;
}

.toast-close {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  width: 22px;
  height: 22px;
  margin-top: 0;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: var(--color-text-muted);
}

.toast-close:hover {
  background: rgba(15, 23, 42, 0.06);
  color: var(--color-text);
}

.toast-enter-active,
.toast-leave-active {
  transition: opacity 0.2s ease, transform 0.2s ease;
}

.toast-enter-from,
.toast-leave-to {
  opacity: 0;
  transform: translateX(24px);
}

.toast-move {
  transition: transform 0.2s ease;
}

@media (max-width: 560px) {
  .toast-host {
    top: 76px;
    right: 12px;
    left: 12px;
    max-width: none;
    align-items: stretch;
  }

  .toast-item {
    width: 100%;
  }
}
</style>
