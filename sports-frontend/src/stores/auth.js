import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import request from '@/utils/request'

/**
 * 认证状态：JWT 仅存于后端下发的 HttpOnly Cookie，前端不再持有 token。
 * 登录态以 /api/auth/profile 的真实校验结果为准；localStorage 只缓存非敏感的用户展示信息。
 */
export const useAuthStore = defineStore('auth', () => {
  const token = ref('')
  const refreshToken = ref('')
  const user = ref(safeParse(localStorage.getItem('user')))
  const permissions = ref(safeParse(localStorage.getItem('permissions')) || [])
  const authReady = ref(false)

  function safeParse(raw) {
    if (!raw) return null
    try { return JSON.parse(raw) } catch { return null }
  }

  /** 去掉 Spring Security ROLE_ 前缀，返回纯角色名 */
  function stripRolePrefix(role) {
    if (!role) return ''
    return role.replace(/^ROLE_/, '')
  }

  const isLoggedIn = computed(() => !!user.value)

  const userRole = computed(() => stripRolePrefix(user.value?.role || ''))
  const isTeacher = computed(() => ['TEACHER', 'SUPER_ADMIN', 'REGION_ADMIN', 'UNIT_ADMIN'].includes(userRole.value))
  const isAdmin = computed(() => userRole.value === 'SUPER_ADMIN')
  const isClassTeacher = computed(() => userRole.value === 'CLASS_TEACHER')
  const isStudent = computed(() => userRole.value === 'STUDENT')
  const isReferee = computed(() => userRole.value === 'REFEREE')

  function applyUser(info) {
    user.value = info || null
    permissions.value = (info && Array.isArray(info.permissions)) ? info.permissions : []
    if (user.value) localStorage.setItem('user', JSON.stringify(user.value))
    else localStorage.removeItem('user')
    if (permissions.value.length) localStorage.setItem('permissions', JSON.stringify(permissions.value))
    else localStorage.removeItem('permissions')
  }

  /** 页面刷新后通过 Cookie 向后端确认登录态（守卫首次进入时调用一次）；未登录时静默失败 */
  async function ensureAuth() {
    if (authReady.value) return isLoggedIn.value
    try {
      const res = await request.get('/auth/profile', { _skipAuthRefresh: true })
      applyUser(res?.user || res)
    } catch {
      applyUser(null)
    } finally {
      authReady.value = true
    }
    return isLoggedIn.value
  }

  async function login(username, password, extra = {}) {
    try {
      const res = await request.post('/auth/login', { username, password, ...extra })
      applyUser(res.user || null)
      authReady.value = true
      return { success: true, data: res }
    } catch (error) {
      applyUser(null)
      return { success: false, message: error.message || '登录失败' }
    }
  }

  /** 仅清理本地登录态（不发起任何网络请求，供 401 拦截器使用，避免递归请求） */
  function clearSession() {
    token.value = ''
    refreshToken.value = ''
    applyUser(null)
    authReady.value = true
  }

  async function logout() {
    // 先同步清本地态：调用方常在 logout() 后立即 router.push('/login')，
    // 若等请求返回才清 user，路由守卫仍视作已登录会把 /login 重定向回仪表盘。
    const req = request.post('/auth/logout', {}, { _skipAuthRefresh: true }).catch(() => {})
    clearSession()
    await req
  }

  async function refreshTokenAction() {
    try {
      const res = await request.post('/auth/refresh', {}, { _skipAuthRefresh: true })
      applyUser(res?.user || user.value)
      return true
    } catch {
      clearSession()
      return false
    }
  }

  async function fetchProfile() {
    try {
      const res = await request.get('/auth/profile')
      applyUser(res?.user || res)
      return user.value
    } catch {
      return null
    }
  }

  return {
    token,
    refreshToken,
    user,
    permissions,
    authReady,
    isLoggedIn,
    userRole,
    isTeacher,
    isClassTeacher,
    isStudent,
    isReferee,
    isAdmin,
    ensureAuth,
    clearSession,
    login,
    logout,
    refreshTokenAction,
    fetchProfile
  }
})
