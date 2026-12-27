/**
 * 携带 HttpOnly 认证 Cookie 下载受保护的后端文件（导出 Excel / 下载模板 / 备份包等）。
 * window.open 打开需鉴权接口可能被拦截，统一走 fetch + blob + credentials: 'include'。
 * @param path 以 / 开头的 API 路径（不含 apiBase）
 * @param fallbackName 服务端未给文件名时的兜底名
 */
import { apiBase } from '@/utils/base'

export async function downloadApi(path, fallbackName = 'download') {
  const res = await fetch(apiBase() + path, {
    credentials: 'include',
    headers: { 'X-Requested-With': 'XMLHttpRequest' }
  })
  if (!res.ok) {
    throw new Error(res.status === 401 ? '登录已过期，请重新登录' : `下载失败（HTTP ${res.status}）`)
  }
  const blob = await res.blob()
  let name = fallbackName
  const cd = res.headers.get('Content-Disposition') || ''
  // 兼容 filename*=UTF-8''xxx 与 filename="xxx" 两种写法
  const m = cd.match(/filename\*=UTF-8''([^;]+)/i) || cd.match(/filename="?([^";]+)"?/i)
  if (m && m[1]) {
    try { name = decodeURIComponent(m[1].trim()) } catch { name = m[1].trim() }
  }
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
  return name
}
