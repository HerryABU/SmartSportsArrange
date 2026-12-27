<template>
  <div class="student-schedule" v-loading="loading">
    <div class="page-head">
      <div>
        <h2>🗓️ 我的赛程</h2>
        <p>按比赛天次展示已审核通过项目的分组、道次与具体时段；赛程由体育老师编排后实时同步。</p>
      </div>
      <el-tag size="small" effect="plain" round>共 {{ scheduleData.length }} 场</el-tag>
    </div>

    <div class="filter-bar">
      <el-input v-model="keyword" placeholder="搜索项目 / 场地" clearable size="small" style="flex:1;min-width:150px" :prefix-icon="Search" />
      <el-select v-model="selectedDay" size="small" clearable placeholder="全部天次" style="width:120px">
        <el-option v-for="d in days" :key="d" :label="'第 ' + d + ' 天'" :value="d" />
      </el-select>
    </div>

    <div v-if="groupedDays.length">
      <div v-for="g in groupedDays" :key="g.key" class="day-block">
        <div class="day-title">
          <span class="day-badge">{{ g.label }}</span>
          <span class="day-count">{{ g.rows.length }} 场</span>
        </div>
        <div v-for="s in g.rows" :key="s.id" class="schedule-card">
          <div class="card-top">
            <div class="card-title">
              <span class="event-name">{{ s.eventName }}</span>
              <el-tag size="small" :type="s.eventType === '径赛' ? 'danger' : 'warning'" effect="light">
                {{ s.eventType || '项目' }}
              </el-tag>
              <el-tag v-if="s.round && s.round !== 'final'" size="small" effect="plain">{{ roundLabel(s.round) }}</el-tag>
            </div>
            <span class="time-text">{{ s.startTime || s.time || '时间待定' }}</span>
          </div>
          <div class="card-body">
            <div class="kv"><span class="k">组次</span><span class="v">第 {{ s.heat ?? '-' }} 组</span></div>
            <div class="kv">
              <span class="k">{{ s.eventType === '田赛' ? '出场序' : '道次' }}</span>
              <span class="v">{{ s.eventType === '田赛' && s.position != null ? ('第 ' + s.position + ' 位') : ('第 ' + (s.laneNumber ?? '-') + ' 道') }}</span>
            </div>
            <div class="kv"><span class="k">时段</span><span class="v">{{ s.timeSlot || '-' }}</span></div>
            <div class="kv"><span class="k">场地</span><span class="v">{{ s.location || '待定' }}</span></div>
            <div class="kv" v-if="s.gender"><span class="k">组别</span><span class="v">{{ s.gender }}</span></div>
            <div class="kv" v-if="s.date"><span class="k">日期</span><span class="v">{{ s.date }}</span></div>
          </div>
        </div>
      </div>
    </div>
    <el-empty v-else description="暂无赛程安排，报名审核通过并完成编排后显示" :image-size="80" />
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { Search } from '@element-plus/icons-vue'
import request from '@/utils/request'

const loading = ref(false)
const scheduleData = ref([])
const keyword = ref('')
const selectedDay = ref(null)

const days = computed(() => [...new Set(scheduleData.value.map(s => s.day).filter(d => d != null))].sort((a, b) => a - b))
const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return scheduleData.value.filter(s => {
    if (selectedDay.value != null && s.day !== selectedDay.value) return false
    if (!kw) return true
    return (s.eventName || '').toLowerCase().includes(kw)
      || (s.location || '').toLowerCase().includes(kw)
      || (s.timeSlot || '').toLowerCase().includes(kw)
  })
})
const groupedDays = computed(() => {
  const map = new Map()
  for (const s of filtered.value) {
    const key = s.day != null ? 'day-' + s.day : 'unscheduled'
    if (!map.has(key)) map.set(key, { key, label: s.day != null ? ('第 ' + s.day + ' 天' + (s.date ? ' · ' + s.date : '')) : '时间待定', rows: [] })
    map.get(key).rows.push(s)
  }
  return [...map.values()]
})

function roundLabel(r) {
  return { preliminary: '预赛', final: '决赛', single: '直接决赛' }[r] || r
}

async function fetchData() {
  loading.value = true
  try {
    const res = await request.get('/student/schedule')
    scheduleData.value = Array.isArray(res) ? res : (res.records || [])
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

onMounted(fetchData)
</script>

<style scoped>
.student-schedule { display: flex; flex-direction: column; gap: 12px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; }
.page-head h2 { margin: 0 0 4px; font-size: 18px; color: var(--text-primary); }
.page-head p { margin: 0; font-size: 12px; color: var(--text-muted); line-height: 1.6; }
.filter-bar { display: flex; gap: 8px; }
.day-block { margin-bottom: 14px; }
.day-title { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; }
.day-badge { font-size: 13px; font-weight: 700; color: var(--accent-blue-text); background: var(--tint-primary); padding: 4px 10px; border-radius: 8px; }
.day-count { font-size: 12px; color: var(--text-muted); }
.schedule-card {
  background: var(--bg-elevated); border: 1px solid var(--border-light);
  border-radius: 12px; padding: 12px 14px; margin-bottom: 8px;
}
.card-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.card-title { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.event-name { font-size: 15px; font-weight: 700; color: var(--text-primary); }
.time-text { font-size: 13px; font-weight: 600; color: var(--accent-blue-text); }
.card-body { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px 12px; margin-top: 10px; padding-top: 8px; border-top: 1px solid var(--border-light); }
.kv { display: flex; gap: 6px; font-size: 12px; }
.k { color: var(--text-muted); flex-shrink: 0; }
.v { color: var(--text-primary); font-weight: 500; }
@media (max-width: 480px) { .card-body { grid-template-columns: repeat(2, 1fr); } }
</style>
