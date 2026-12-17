import axios from 'axios'
import { auth, clearAuth } from '../store/auth'
import { showToast } from '../store/toast'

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

    // 401：登录态失效，清理本地登录信息并跳转登录页
    if (status === 401 && !config.skipAuthRedirect) {
      const hadToken = Boolean(auth.token)
      clearAuth()
      if (hadToken) {
        try {
          const { default: router } = await import('../router')
          const current = router.currentRoute.value
          if (current && current.path !== '/login' && current.path !== '/register') {
            router.push({
              path: '/login',
              query: {
                redirect: current.fullPath && current.fullPath !== '/' ? current.fullPath : undefined,
              },
            })
          }
        } catch (e) {
          // 忽略路由跳转异常
        }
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
