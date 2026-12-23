import axios from 'axios'
import { auth, clearAuth } from '../store/auth'
import { showToast } from '../store/toast'

// 启动时多个请求可能同时收到 401；只允许最先到达的处理流程清理登录态和跳转，
// 其余 401 直接拒绝，避免重复导航或较晚的请求覆盖已捕获的回跳地址。
let handlingUnauthorized = false

/**
 * 统一 axios 实例
 * 成功响应体 {code:0,message,data}，拦截器直接返回 data
 * 失败为对应 HTTP 状态 + {code:<状态码>,message:"中文",data:null}
 */
const http = axios.create({
  baseURL: '/api',
  timeout: 20000,
})

// 请求拦截：附带 Bearer token
http.interceptors.request.use(
  (config) => {
    if (auth.token) {
      config.headers = config.headers || {}
      config.headers.Authorization = `Bearer ${auth.token}`
    }
    return config
  },
  (error) => Promise.reject(error)
)

// 响应拦截：解包 data.data；统一错误提示与 401 处理
http.interceptors.response.use(
  (response) => {
    const body = response.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 0) return body.data
      // 理论上不会走到这里（非 0 时后端会返回对应 HTTP 状态），但仍做兜底
      const message = body.message || '请求失败，请稍后重试'
      if (!response.config || !response.config.silent) {
        showToast(message, 'error')
      }
      return Promise.reject(new Error(message))
    }
    // 兼容非标准响应
    return body
  },
  async (error) => {
    const config = error.config || {}
    const status = error.response ? error.response.status : 0
    const body = error.response ? error.response.data : null
    let message = ''

    if (body && typeof body === 'object') {
      message = body.message || ''
    } else if (typeof body === 'string' && body.trim()) {
      message = body.trim()
    }

    if (!message) {
      if (error.code === 'ECONNABORTED' || /timeout/i.test(error.message || '')) {
        message = '请求超时，请检查网络后重试'
      } else if (status === 0) {
        message = '无法连接服务器，请确认后端服务已启动'
      } else if (status === 413) {
        message = '文件过大，超出上传限制'
      } else if (status >= 500) {
        message = '服务器开小差了，请稍后重试'
      } else {
        message = '请求失败，请稍后重试'
      }
    }

    // 401：登录态失效，清理本地登录信息并跳转登录页。
    // 只有仍持有 token 的请求才负责恢复会话，匿名请求的 401 仅按普通错误返回。
    if (status === 401 && !config.skipAuthRedirect && !handlingUnauthorized && auth.token) {
      handlingUnauthorized = true
      auth.redirectingToLogin = true
      try {
        let router = null
        let redirectTarget
        let shouldRedirect = false
        try {
          // 动态导入避免 api/http 与 router 的循环依赖；此时还没有清理 token，
          // 所以当前地址仍是用户实际访问的完整页面（例如 ?feed=following&sort=hot）。
          router = (await import('../router')).default
          const current = router.currentRoute.value
          if (current.path !== '/login' && current.path !== '/register') {
            shouldRedirect = true
            redirectTarget = current.fullPath && current.fullPath !== '/' ? current.fullPath : undefined
          }
        } catch (e) {
          // 路由导入异常不能阻止清理失效的登录态。
        }
        clearAuth()
        if (shouldRedirect && router) {
          try {
            await router.replace({ path: '/login', query: { redirect: redirectTarget } })
          } catch (e) {
            // 路由跳转异常不能阻止退出登录；token 已经清理完成。
          }
        }
      } finally {
        auth.redirectingToLogin = false
        handlingUnauthorized = false
      }
    }

    // 避免对同一错误重复提示：调用方可通过 config.silent 自行处理
    if (!config.silent) {
      showToast(message, 'error')
    }

    const wrapped = new Error(message)
    wrapped.status = status
    wrapped.code = body && typeof body === 'object' ? body.code : status
    wrapped.response = error.response
    wrapped.config = config
    wrapped.isApiError = true
    wrapped.isCanceled = error.code === 'ERR_CANCELED'
    return Promise.reject(wrapped)
  }
)

export default http
