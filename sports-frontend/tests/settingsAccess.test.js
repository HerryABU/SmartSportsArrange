import test from 'node:test'
import assert from 'node:assert/strict'
import {
  BUSINESS_TABS, MANAGE_TABS, SERVER_OPS_TABS,
  settingsTabVisible, initialSettingsTab
} from '../src/utils/settingsAccess.js'

const ALL = [...BUSINESS_TABS, ...MANAGE_TABS, ...SERVER_OPS_TABS, 'update']

test('服务器管理员不需要业务设置、批量创建、用户管理与检查更新', () => {
  for (const tab of [...BUSINESS_TABS, ...MANAGE_TABS, 'update']) {
    assert.equal(settingsTabVisible(tab, '/server/settings', 'SUPER_ADMIN'), false, `server 不应显示 ${tab}`)
  }
  for (const tab of ['database', 'backup', 'health']) {
    assert.equal(settingsTabVisible(tab, '/server/settings', 'SUPER_ADMIN'), true, `server 应显示 ${tab}`)
  }
  assert.equal(initialSettingsTab('/server/settings', 'SUPER_ADMIN'), 'database')
})

test('其他角色无权使用数据库迁移、数据库备份、健康检查、检查更新', () => {
  for (const [path, role] of [
    ['/unit/settings', 'UNIT_ADMIN'],
    ['/teacher/settings', 'TEACHER'],
    ['/teacher/settings', 'SUPER_ADMIN'],
    ['/region/settings', 'REGION_ADMIN']
  ]) {
    for (const tab of ['database', 'backup', 'health', 'update']) {
      assert.equal(settingsTabVisible(tab, path, role), false, `${role}@${path} 不应显示 ${tab}`)
    }
  }
})

test('检查更新对全部角色关闭', () => {
  for (const role of ['SUPER_ADMIN', 'REGION_ADMIN', 'UNIT_ADMIN', 'TEACHER', 'STUDENT']) {
    for (const path of ['/server/settings', '/unit/settings', '/teacher/settings']) {
      assert.equal(settingsTabVisible('update', path, role), false)
    }
  }
})

test('单机构模式超管保留业务设置与用户管理，单位管理员不跨单位管用户', () => {
  assert.equal(settingsTabVisible('basic', '/teacher/settings', 'SUPER_ADMIN'), true)
  assert.equal(settingsTabVisible('users', '/teacher/settings', 'SUPER_ADMIN'), true)
  assert.equal(settingsTabVisible('batch', '/teacher/settings', 'SUPER_ADMIN'), true)
  assert.equal(settingsTabVisible('users', '/unit/settings', 'UNIT_ADMIN'), false)
  assert.equal(settingsTabVisible('basic', '/unit/settings', 'UNIT_ADMIN'), true)
  assert.equal(initialSettingsTab('/unit/settings', 'UNIT_ADMIN'), 'basic')
})

test('页签集合无遗漏或重复', () => {
  assert.equal(new Set(ALL).size, ALL.length)
})
