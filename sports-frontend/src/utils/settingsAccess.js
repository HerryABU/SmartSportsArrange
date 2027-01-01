/**
 * 系统设置页签的角色可见性单一来源。
 * - 服务器管理平台（/server/settings）：仅运维与模型配置，不含业务设置、批量创建、用户管理、检查更新。
 * - 业务端（/teacher/settings、/unit/settings）：仅业务与本单位用户管理，不含数据库迁移/备份/健康检查/检查更新。
 * - 检查更新：全角色关闭。
 */
export const BUSINESS_TABS = ['basic', 'scoring', 'number', 'arrange', 'grade']
export const MANAGE_TABS = ['batch', 'users']
export const SERVER_OPS_TABS = ['database', 'backup', 'health', 'audit', 'llm']

export function isServerConsole(routePath) {
  return String(routePath || '').startsWith('/server/')
}

export function settingsTabVisible(name, routePath, userRole) {
  if (name === 'update') return false
  const server = isServerConsole(routePath)
  if (name === 'basic' || name === 'scoring' || name === 'number' || name === 'arrange' || name === 'grade') {
    return !server
  }
  if (name === 'batch' || name === 'users') {
    // 单机构模式原 admin 保留用户管理与批量创建；SaaS 单位管理员无权跨单位管理用户
    return !server && userRole === 'SUPER_ADMIN'
  }
  return server && ['SUPER_ADMIN'].includes(userRole)
}

export function initialSettingsTab(routePath, userRole) {
  return isServerConsole(routePath) ? 'database'
    : settingsTabVisible('basic', routePath, userRole) ? 'basic' : 'scoring'
}
