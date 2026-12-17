/**
 * 校验登录后的跳转地址，仅允许站内相对路径，避免开放重定向
 * @param {unknown} target 待校验的 redirect 参数
 * @param {string} fallback 兜底地址
 */
export function safeRedirect(target, fallback = '/') {
  if (typeof target !== 'string') return fallback
  const value = target.trim()
  if (!value) return fallback
  if (!value.startsWith('/')) return fallback
  if (value.startsWith('//') || value.startsWith('/\\')) return fallback
  const path = value.split('?')[0].split('#')[0]
  if (path === '/login' || path === '/register') return fallback
  return value
}
