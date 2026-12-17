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
})

/** 是否已登录（以本地是否存在 token 为准，用户信息稍后由 /auth/me 补齐） */
export const isLoggedIn = computed(() => Boolean(auth.token))

/** 登录 / 注册成功后写入登录态 */
export function setAuth(token, user) {
  auth.token = token || ''
  auth.user = user || null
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
