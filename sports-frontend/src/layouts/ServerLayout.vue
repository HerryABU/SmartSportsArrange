<template>
  <ConsoleShell
    brand="服务器管理平台" icon="🖥️" role-label="服务器管理员" badge-type="danger"
    accent="linear-gradient(135deg,#312e81,#1e3a8a)" :nav-groups="navGroups">
    <router-view />
  </ConsoleShell>
</template>

<script setup>
import ConsoleShell from './components/ConsoleShell.vue'

const navGroups = [
  { items: [{ path: '/server/overview', label: '服务器总览', icon: '🖥️' }] },
  {
    title: '租户与组织',
    items: [
      { path: '/server/organizations', label: '组织与代码审核', icon: '🏢' },
      { path: '/server/onboarding', label: '入驻上传与扫描', icon: '📦' }
    ]
  },
  {
    title: '数据与任务',
    items: [
      { path: '/server/exports', label: '地区导出审核与下载', icon: '⬇️' },
      { path: '/server/tasks', label: '异步任务', icon: '⚙️' },
      { path: '/server/logs', label: '日志目录与归档', icon: '📁' }
    ]
  },
  {
    title: '系统',
    items: [
      { path: '/server/settings', label: '系统设置', icon: '🔧' },
      { path: '/server/help', label: '说明书', icon: '📖' }
    ]
  }
]
</script>
