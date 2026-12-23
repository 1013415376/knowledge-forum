import { computed, reactive } from 'vue'

const TOKEN_KEY = 'kf_token'
const USER_KEY = 'kf_user'

function readUser() {
  try {
    const raw = localStorage.getItem(USER_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' ? parsed : null
  } catch (e) {
    return null
  }
}

export const auth = reactive({
  token: localStorage.getItem(TOKEN_KEY) || '',
  user: readUser(),
  // 401 恢复期间会先清 token 再跳登录页。这段短暂窗口不是用户主动退出首页，
  // 页面 watcher 不能用“已是游客”去改写当前地址，否则会丢失登录后的回跳目标。
  redirectingToLogin: false,
})

/** 是否已登录（以本地是否存在 token 为准，用户信息稍后由 /auth/me 补齐） */
export const isLoggedIn = computed(() => Boolean(auth.token))

/** 是否拥有管理员角色；仅控制页面显示，真正的鉴权由后端每次请求查库判定 */
export const isAdmin = computed(() => {
  // token 和 localStorage 里的 user 都可能陈旧或被用户改写；只把 roles 当作后端 /auth/me 返回的界面提示。
  // 每次受保护操作仍由服务端重新读取角色并返回 401/403，不能把这里的 true 当成访问凭证。
  const roles = auth.user && auth.user.roles
  return Array.isArray(roles) && roles.includes('ROLE_ADMIN')
})

/** 登录 / 注册成功后写入登录态 */
export function setAuth(token, user) {
  auth.token = token || ''
  auth.user = user || null
  auth.redirectingToLogin = false
  if (token) {
    localStorage.setItem(TOKEN_KEY, token)
  } else {
    localStorage.removeItem(TOKEN_KEY)
  }
  if (user) {
    localStorage.setItem(USER_KEY, JSON.stringify(user))
  } else {
    localStorage.removeItem(USER_KEY)
  }
}

/** 仅更新用户信息（如 /auth/me 刷新） */
export function setUser(user) {
  auth.user = user || null
  if (user) {
    localStorage.setItem(USER_KEY, JSON.stringify(user))
  } else {
    localStorage.removeItem(USER_KEY)
  }
}

/** 清理登录态（退出登录 / 401） */
export function clearAuth() {
  auth.token = ''
  auth.user = null
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

/** 判断当前登录用户是否为某内容的作者 */
export function isOwnerOf(target) {
  if (!auth.user || !target) return false
  const owner = target.author || target.user
  if (!owner) return false
  return String(owner.id) === String(auth.user.id)
}
