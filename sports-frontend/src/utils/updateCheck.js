import { ElNotification } from 'element-plus'
import { apiBase } from '@/utils/base'
import { useAuthStore } from '@/stores/auth'

const THROTTLE_KEY = 'sports_update_last_check'
const THROTTLE_MS = 30 * 60 * 1000

/**
 * 前端启动后静默检查 GitHub Release 是否有新版本；
 * 每 30 分钟最多检查一次，仅对超级管理员提示，网络异常完全静默。
 */
export async function autoCheckUpdate() {
  try {
    const last = Number(localStorage.getItem(THROTTLE_KEY) || 0)
    if (Date.now() - last < THROTTLE_MS) return
    localStorage.setItem(THROTTLE_KEY, String(Date.now()))
    const resp = await fetch(`${apiBase()}/system/update/check`, { cache: 'no-store' })
    if (!resp.ok) return
    const body = await resp.json()
    const info = body?.data
    if (!info?.updateAvailable) return
    const authStore = useAuthStore()
    if (!authStore.isAdmin) return
    ElNotification({
      title: `发现新版本 v${info.latestVersion}`,
      message: `当前运行 v${info.currentVersion}，可在「系统设置 → 检查更新」一键下载并自动重启。`,
      type: 'info',
      duration: 9000,
      position: 'bottom-right'
    })
  } catch {
    // 离线 / GitHub 限流时静默，不影响登录与使用
  }
}

export default autoCheckUpdate
