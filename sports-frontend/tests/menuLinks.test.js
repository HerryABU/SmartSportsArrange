import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const SRC = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'src')
const read = p => fs.readFileSync(path.join(SRC, p), 'utf8')

test('单位管理台菜单覆盖全部已注册业务页面', () => {
  const menu = read('layouts/UnitLayout.vue')
  for (const route of [
    '/unit/dashboard', '/unit/registrations', '/unit/custom-projects', '/unit/progress',
    '/unit/overview', '/unit/meets', '/unit/schedule', '/unit/settings', '/unit/help'
  ]) {
    assert.ok(menu.includes(`path: '${route}'`), `UnitLayout 缺少菜单入口 ${route}`)
  }
})

test('地区管理台不再跳转无权运动会编排路由', () => {
  const panel = read('views/console/RegionOverviewPanel.vue')
  assert.ok(!panel.includes("router.push('/unit/schedule')"))
  assert.ok(panel.includes("router.push('/region/leagues')"))
  const league = read('views/teacher/system/components/saas/SaasLeaguePanel.vue')
  assert.ok(!league.includes("router.push('/teacher/schedule')"))
})

test('裁判布局说明书指向已授权路由', () => {
  const referee = read('layouts/RefereeLayout.vue')
  assert.ok(!referee.includes('index="/teacher/help"'))
  assert.ok(referee.includes('index="/referee/help"'))
  const router = read('router/index.js')
  assert.ok(router.includes("path: 'help'"))
})
