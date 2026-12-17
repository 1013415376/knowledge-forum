import { reactive } from 'vue'

/** 全局 Toast 队列 */
export const toasts = reactive([])

let seed = 0

/**
 * 展示一条轻提示
 * @param {string} message 提示文案
 * @param {'success'|'error'|'info'|'warning'} type 类型
 * @param {number} duration 展示时长（毫秒）
 */
export function showToast(message, type = 'info', duration = 2800) {
  const text = String(message == null ? '' : message).trim()
  if (!text) return
  // 短时间内相同文案只保留一条，避免并发请求刷屏
  const now = Date.now()
  const duplicated = toasts.find((item) => item.message === text && now - item.createdAt < 800)
  if (duplicated) return
  const id = ++seed
  toasts.push({ id, message: text, type, createdAt: now })
  // 最多同时保留 4 条
  if (toasts.length > 4) {
    toasts.splice(0, toasts.length - 4)
  }
  setTimeout(() => dismissToast(id), duration)
}

export function dismissToast(id) {
  const index = toasts.findIndex((item) => item.id === id)
  if (index !== -1) toasts.splice(index, 1)
}
