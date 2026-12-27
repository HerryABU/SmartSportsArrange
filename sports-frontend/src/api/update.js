import request from '@/utils/request'

/** 检查 GitHub Release 最新版本（公开只读，后端 60 秒缓存） */
export function checkUpdate(force = false) {
  return request.get('/system/update/check', { params: { force }, _skipAuthRefresh: true })
}

/** 下载最新版 Release jar 到服务器 data/updates（仅超管） */
export function downloadUpdate() {
  return request.post('/system/update/download')
}

/** 安装更新并自动重启服务（仅超管） */
export function applyUpdate() {
  return request.post('/system/update/apply', {}, { timeout: 60000 })
}

/** 读取/保存应用运行配置（含启动时自动拉取更新开关 autoUpdate） */
export function getAppRuntimeConfig() {
  return request.get('/system/app-config')
}

export function saveAppRuntimeConfig(data) {
  return request.put('/system/app-config', data)
}
