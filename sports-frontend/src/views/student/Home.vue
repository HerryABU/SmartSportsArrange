<template>
  <div class="student-home" v-loading="loading">
    <!-- 欢迎横幅 -->
    <div class="welcome-card">
      <el-avatar :size="56" icon="UserFilled" class="welcome-avatar" />
      <div class="welcome-info">
        <div class="welcome-name">{{ authStore.user?.realName || authStore.user?.username || '同学' }}</div>
        <div class="welcome-class">{{ classLabel || '我的运动会' }}</div>
      </div>
      <div class="welcome-meet" v-if="stats.meetName">🏅 {{ stats.meetName }}</div>
    </div>

    <!-- 概览 -->
    <div class="stats-grid">
      <div class="stat-card">
        <div class="stat-num">{{ stats.registrationCount || 0 }}</div>
        <div class="stat-txt">报名项目</div>
      </div>
      <div class="stat-card">
        <div class="stat-num success">{{ stats.approvedCount || 0 }}</div>
        <div class="stat-txt">审核通过</div>
      </div>
      <div class="stat-card">
        <div class="stat-num warning">{{ stats.awardCount || 0 }}</div>
        <div class="stat-txt">获奖项数</div>
      </div>
      <div class="stat-card">
        <div class="stat-num info">{{ stats.scheduleCount || 0 }}</div>
        <div class="stat-txt">编排场次</div>
      </div>
    </div>

    <!-- 我的报名 -->
    <el-card shadow="never" class="panel">
      <template #header>
        <div class="panel-head">
          <span>📝 我的报名</span>
          <el-button link type="primary" size="small" @click="$router.push('/student/events')">查看全部项目 →</el-button>
        </div>
      </template>
      <div v-if="myRegistrations.length" class="list">
        <div v-for="reg in myRegistrations" :key="reg.id" class="list-item">
          <div class="item-main">
            <div class="item-title">
              {{ reg.eventName }}
              <el-tag v-if="reg.eventType" size="small" :type="reg.eventType === '径赛' ? 'danger' : 'warning'" effect="light">
                {{ reg.eventType }}
              </el-tag>
              <el-tag v-if="reg.teamTag" size="small" effect="plain">{{ reg.teamTag }}</el-tag>
            </div>
            <div class="item-sub">{{ reg.gender || '不限性别' }}</div>
          </div>
          <el-tag :type="statusType(reg.status)" size="small" effect="dark">{{ statusLabel(reg.status) }}</el-tag>
        </div>
      </div>
      <el-empty v-else description="暂无报名记录，去「项目」看看可报名的项目" :image-size="64" />
    </el-card>

    <!-- 近期赛程 -->
    <el-card shadow="never" class="panel">
      <template #header>
        <div class="panel-head">
          <span>🗓️ 近期赛程</span>
          <el-button link type="primary" size="small" @click="$router.push('/student/schedule')">完整赛程 →</el-button>
        </div>
      </template>
      <div v-if="upcomingSchedule.length" class="list">
        <div v-for="s in upcomingSchedule.slice(0, 6)" :key="s.id" class="list-item">
          <div class="item-main">
            <div class="item-title">{{ s.eventName }}</div>
            <div class="item-sub">
              第 {{ s.heat }} 组 ·
              {{ s.eventType === '田赛' && s.position != null ? ('第 ' + s.position + ' 位出场') : ('第 ' + (s.laneNumber ?? '-') + ' 道') }}
              <span v-if="s.round && s.round !== 'final'"> · {{ roundLabel(s.round) }}</span>
            </div>
          </div>
          <div class="item-right">
            <div class="sched-time">{{ s.time || '时间待定' }}</div>
            <div class="sched-location">{{ s.location || '场地待定' }}</div>
          </div>
        </div>
      </div>
      <el-empty v-else description="暂无赛程，报名审核通过并由体育老师编排后显示" :image-size="64" />
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import request from '@/utils/request'
import { useAuthStore } from '@/stores/auth'

const authStore = useAuthStore()
const loading = ref(false)
const stats = ref({})
const myRegistrations = ref([])
const upcomingSchedule = ref([])

const classLabel = computed(() => authStore.user?.className || '')

function statusType(status) {
  return { pending: 'warning', approved: 'success', rejected: 'danger', withdrawn: 'info' }[status] || 'info'
}
function statusLabel(status) {
  return { pending: '待审核', approved: '已通过', rejected: '已拒绝', withdrawn: '已取消' }[status] || status || '-'
}
function roundLabel(r) {
  return { preliminary: '预赛', final: '决赛', single: '直接决赛' }[r] || r
}

async function fetchData() {
  loading.value = true
  try {
    const res = await request.get('/student/home')
    if (res) {
      stats.value = res.stats || {}
      myRegistrations.value = res.registrations || []
      upcomingSchedule.value = res.schedules || []
    }
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

onMounted(fetchData)
</script>

<style scoped>
.student-home { display: flex; flex-direction: column; gap: 12px; }
.welcome-card {
  display: flex; align-items: center; gap: 12px; flex-wrap: wrap;
  padding: 16px; border-radius: 14px; color: #fff;
  background: linear-gradient(135deg, #4f46e5 0%, #7c3aed 100%);
  box-shadow: 0 6px 18px rgba(79, 70, 229, .22);
}
.welcome-avatar { background: rgba(255, 255, 255, .22); }
.welcome-info { min-width: 0; flex: 1; }
.welcome-name { font-size: 18px; font-weight: 700; }
.welcome-class { font-size: 12px; opacity: .85; margin-top: 2px; }
.welcome-meet {
  font-size: 12px; padding: 5px 10px; border-radius: 999px;
  background: rgba(255, 255, 255, .18); border: 1px solid rgba(255, 255, 255, .28);
}

.stats-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; }
.stat-card {
  text-align: center; padding: 14px 8px; border-radius: 12px;
  background: var(--bg-elevated); border: 1px solid var(--border-light);
}
.stat-num { font-size: 24px; font-weight: 800; font-variant-numeric: tabular-nums; color: var(--accent-blue-text); }
.stat-num.success { color: var(--accent-green-text); }
.stat-num.warning { color: var(--accent-amber-text); }
.stat-num.info { color: var(--accent-violet-text); }
.stat-txt { font-size: 12px; color: var(--text-muted); margin-top: 4px; }

.panel { border-radius: 12px; }
.panel-head { display: flex; justify-content: space-between; align-items: center; font-weight: 600; }
.list { display: flex; flex-direction: column; }
.list-item {
  display: flex; justify-content: space-between; align-items: center; gap: 10px;
  padding: 10px 2px; border-bottom: 1px solid var(--border-light);
}
.list-item:last-child { border-bottom: none; }
.item-main { min-width: 0; }
.item-title { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; font-size: 14px; font-weight: 600; color: var(--text-primary); }
.item-sub { font-size: 12px; color: var(--text-muted); margin-top: 3px; }
.item-right { text-align: right; flex-shrink: 0; }
.sched-time { font-size: 13px; font-weight: 600; color: var(--accent-blue-text); }
.sched-location { font-size: 12px; color: var(--text-muted); margin-top: 2px; }
@media (max-width: 640px) {
  .stats-grid { grid-template-columns: repeat(2, 1fr); }
  .welcome-meet { width: 100%; text-align: center; }
}
</style>
