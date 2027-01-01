<template>
  <ConsoleShell
    brand="地区管理平台" icon="🌍" role-label="地区管理员" badge-type="success"
    accent="linear-gradient(135deg,#0f766e,#115e59)" :nav-groups="navGroups">
    <router-view />
  </ConsoleShell>
</template>

<script setup>
import ConsoleShell from './components/ConsoleShell.vue'

const navGroups = [
  { items: [{ path: '/region/overview', label: '地区工作台', icon: '🌍' }] },
  {
    title: '地区管理',
    items: [
      { path: '/region/organizations', label: '下属组织与代码', icon: '🏢' },
      { path: '/region/leagues', label: '地区联赛编排', icon: '🏆' },
      { path: '/region/exports', label: '地区导出申请', icon: '⬇️' },
      { path: '/region/onboarding', label: '入驻上传', icon: '📦' },
      { path: '/region/logs', label: '日志目录', icon: '📁' }
    ]
  },
  { items: [{ path: '/region/help', label: '说明书', icon: '📖' }] }
]
</script>
