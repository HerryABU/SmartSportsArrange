<template>
  <ConsoleShell
    brand="单位管理台" icon="🏫" role-label="单位管理员" badge-type="primary"
    accent="linear-gradient(135deg,#1d4ed8,#0e7490)" :nav-groups="navGroups" show-meet-pill>
    <router-view />
  </ConsoleShell>
</template>

<script setup>
import ConsoleShell from './components/ConsoleShell.vue'

const navGroups = [
  {
    items: [
      { path: '/unit/overview', label: '单位工作台', icon: '🏫' },
      { path: '/unit/dashboard', label: '工作台', icon: '📊' }
    ]
  },
  {
    title: '① 本单位设置',
    items: [
      { path: '/unit/meets', label: '届 / 运动会', icon: '📅' },
      { path: '/unit/classes', label: '班级管理', icon: '🏫' },
      { path: '/unit/athletes', label: '运动员名单', icon: '🏃' },
      { path: '/unit/events', label: '比赛项目', icon: '🏅' },
      { path: '/unit/venues', label: '场地管理', icon: '📍' },
      { path: '/unit/registrations', label: '报名表导入·审核', icon: '📝' },
      { path: '/unit/bulk-import', label: '多表导入', icon: '📥' }
    ]
  },
  {
    title: '② 编排与成绩',
    items: [
      { path: '/unit/schedule', label: '赛程编排', icon: '📆' },
      { path: '/unit/arrange', label: '道次编排', icon: '🏁' },
      { path: '/unit/rules', label: '规则注入', icon: '✨' },
      { path: '/unit/scores', label: '成绩录入', icon: '✍️' },
      { path: '/unit/ranking', label: '合分排行', icon: '📈' },
      { path: '/unit/reports', label: '报表中心', icon: '📊' },
      { path: '/unit/progress', label: '跨届进步榜', icon: '📈' }
    ]
  },
  {
    title: '③ 秩序册与系统',
    items: [
      { path: '/unit/order-book', label: '秩序册设计', icon: '📘' },
      { path: '/unit/ball-tournament', label: '球类赛程编排', icon: '🏐' },
      { path: '/unit/custom-projects', label: '自定义项目区', icon: '⭐' },
      { path: '/unit/referee-board', label: '裁判工作安排', icon: '🎖️' },
      { path: '/unit/settings', label: '系统设置', icon: '⚙️' },
      { path: '/unit/help', label: '说明书', icon: '📖' }
    ]
  }
]
</script>
