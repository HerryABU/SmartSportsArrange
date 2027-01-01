import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '@/router'
import { apiBase } from '@/utils/base'
import { useAuthStore } from '@/stores/auth'

/**
 * 统一请求实例：JWT 由后端 HttpOnly Cookie 自动携带（withCredentials），
 * 前端不再读写 localStorage token；写操作统一附加 X-Requested-With 防 CSRF。
 */
const request = axios.create({
  baseURL: apiBase(),
  timeout: 30000,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json',
    'X-Requested-With': 'XMLHttpRequest'
  }
})

let isRefreshing = false
let failedQueue = []

function processQueue(error) {
  failedQueue.forEach(p => {
    if (error) p.reject(error)
    else p.resolve()
  })
  failedQueue = []
}

function clearSessionAndRedirect() {
  const authStore = useAuthStore()
  // 仅本地清理：绝不能再次发起 /auth/logout 请求，否则无会话时 401 会递归触发本函数
  authStore.clearSession()
  ElMessage.error('登录已过期，请重新登录')
  if (router.currentRoute.value.path !== '/login') {
    router.push('/login')
  }
}

// Request interceptor - 确保 Cookie 认证与 CSRF 头始终生效
request.interceptors.request.use(
  (config) => {
    config.withCredentials = true
    config.headers = config.headers || {}
    config.headers['X-Requested-With'] = 'XMLHttpRequest'
    return config
  },
  (error) => Promise.reject(error)
)

// Response interceptor
request.interceptors.response.use(
  (response) => {
    if (response.config.responseType === 'blob') {
      return response.data
    }
    const res = response.data
    if (res.code !== undefined) {
      if (res.code === 200 || res.code === 0) {
        return res.data !== undefined ? res.data : res
      } else if (res.code === 401) {
        clearSessionAndRedirect()
        return Promise.reject(new Error(res.message || '认证失败'))
      } else {
        ElMessage.error(res.message || '请求失败')
        return Promise.reject(new Error(res.message || '请求失败'))
      }
    }
    return res
  },
  (error) => {
    if (error.response) {
      const { status } = error.response
      const originalRequest = error.config
      const url = originalRequest?.url || ''
      const skipRefresh = originalRequest?._skipAuthRefresh
        || ['/auth/login', '/auth/refresh', '/auth/logout', '/auth/profile'].some(p => url.includes(p))

      if (status === 401 && skipRefresh) {
        // 登录/刷新/登出/静默 profile 探测：由调用方自行处理，不自动续期也不弹窗
        return Promise.reject(error)
      }

      if (status === 401 && !skipRefresh && !originalRequest._retry) {
        // 使用 HttpOnly 刷新 Cookie 续期，前端无需接触 refreshToken
        if (isRefreshing) {
          return new Promise((resolve, reject) => {
            failedQueue.push({ resolve, reject })
          }).then(() => request(originalRequest))
        }
        originalRequest._retry = true
        isRefreshing = true
        return new Promise((resolve, reject) => {
          axios.post(apiBase() + '/auth/refresh', {}, {
            withCredentials: true,
            headers: { 'X-Requested-With': 'XMLHttpRequest' }
          })
            .then(() => {
              processQueue(null)
              resolve(request(originalRequest))
            })
            .catch(err => {
              processQueue(err)
              clearSessionAndRedirect()
              reject(err)
            })
            .finally(() => { isRefreshing = false })
        })
      }

      if (status === 401) {
        clearSessionAndRedirect()
      } else if (status === 403) {
        ElMessage.error('没有权限访问')
      } else if (status === 404) {
        ElMessage.error('请求的资源不存在')
      } else if (status >= 500) {
        ElMessage.error('服务器错误，请稍后重试')
      } else {
        ElMessage.error(error.response.data?.message || '请求失败')
      }
    } else if (error.code === 'ECONNABORTED') {
      ElMessage.error('请求超时，请检查网络连接')
    } else {
      ElMessage.error('网络错误，请检查网络连接')
    }
    return Promise.reject(error)
  }
)

export default request
