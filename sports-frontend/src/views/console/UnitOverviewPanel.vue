<template>
  <div class="unit-overview">
    <div class="bar">
      <el-alert type="info" :closable="false" show-icon
                title="单位管理台：管理本单位班级、运动员、报名、编排、成绩与秩序册；联赛届由地区管理员开启并激活后在此编排" />
      <el-button size="small" @click="router.push('/unit/meets')">届 / 运动会</el-button>
    </div>
    <div class="kpis">
      <div class="kpi"><div class="kpi-label">当前届</div><div class="kpi-value">{{ meetName || '未设置' }}</div><div class="kpi-sub">{{ currentMeet?.year || '—' }} · {{ currentMeet?.season || '—' }}</div></div>
      <div class="kpi"><div class="kpi-label">单位代码</div><div class="kpi-value">{{ authStore.user?.unitCode || '—' }}</div><div class="kpi-sub">区组织代码 {{ authStore.user?.regionCode || '—' }}</div></div>
      <div class="kpi"><div class="kpi-label">登录账号</div><div class="kpi-value">{{ authStore.user?.realName || authStore.user?.username }}</div><div class="kpi-sub">单位管理员</div></div>
    </div>
    <el-card shadow="never" header="常用入口">
      <div class="quick">
        <el-button v-for="q in links" :key="q.path" type="primary" plain @click="router.push(q.path)">{{ q.label }}</el-button>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useAppStore } from '@/stores/app'

const router = useRouter()
const authStore = useAuthStore()
const appStore = useAppStore()
const currentMeet = computed(() => appStore.currentMeet)
const meetName = computed(() => appStore.meetName)
const links = [
  { path: '/unit/bulk-import', label: '📥 多表导入' },
  { path: '/unit/schedule', label: '📆 赛程编排' },
  { path: '/unit/arrange', label: '🏁 道次编排' },
  { path: '/unit/scores', label: '✍️ 成绩录入' },
  { path: '/unit/order-book', label: '📘 秩序册设计' },
  { path: '/unit/settings', label: '⚙️ 系统设置' }
]
</script>

<style scoped>
.unit-overview { display: flex; flex-direction: column; gap: 12px; }
.bar { display: flex; align-items: center; gap: 12px; }
.bar :deep(.el-alert) { flex: 1; }
.kpis { display: grid; grid-template-columns: repeat(3, 1fr); gap: 12px; }
.kpi { padding: 14px 16px; border-radius: 10px; background: var(--bg-elevated); border: 1px solid var(--el-border-color-lighter); }
.kpi-label { font-size: 12px; color: var(--text-muted); }
.kpi-value { font-size: 20px; font-weight: 700; margin: 4px 0; color: var(--text-primary); }
.kpi-sub { font-size: 11px; color: var(--text-muted); }
.quick { display: flex; flex-wrap: wrap; gap: 10px; }
@media (max-width: 768px) { .kpis { grid-template-columns: 1fr; } }
</style>
