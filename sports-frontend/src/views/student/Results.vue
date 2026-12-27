<template>
  <div class="student-results" v-loading="loading">
    <div class="page-head">
      <div>
        <h2>🏅 我的成绩</h2>
        <p>成绩、名次与积分由体育老师录入并计算排名后自动同步。</p>
      </div>
      <el-tag size="small" effect="plain" round>共 {{ resultData.length }} 条</el-tag>
    </div>

    <div class="summary-grid">
      <div class="summary-card"><div class="s-num">{{ resultData.length }}</div><div class="s-label">有效成绩</div></div>
      <div class="summary-card"><div class="s-num gold">{{ medalCount.gold }}</div><div class="s-label">🥇 金牌</div></div>
      <div class="summary-card"><div class="s-num silver">{{ medalCount.silver }}</div><div class="s-label">🥈 银牌</div></div>
      <div class="summary-card"><div class="s-num bronze">{{ medalCount.bronze }}</div><div class="s-label">🥉 铜牌</div></div>
      <div class="summary-card"><div class="s-num pts">{{ totalPoints }}</div><div class="s-label">总积分</div></div>
    </div>

    <div class="filter-bar">
      <el-input v-model="keyword" placeholder="搜索项目" clearable size="small" style="flex:1" :prefix-icon="Search" />
      <el-select v-model="onlyAward" size="small" style="width:130px">
        <el-option label="全部成绩" value="" />
        <el-option label="仅前三名" value="award" />
        <el-option label="仅破纪录" value="record" />
      </el-select>
    </div>

    <div v-if="filteredResults.length" class="result-list">
      <div v-for="r in filteredResults" :key="r.id" class="result-card">
        <div class="result-header">
          <div class="result-title">
            <span class="result-event">{{ r.eventName }}</span>
            <el-tag v-if="r.eventType" size="small" :type="r.eventType === '径赛' ? 'danger' : 'warning'" effect="light">
              {{ r.eventType }}
            </el-tag>
            <el-tag v-if="r.isRecord" type="danger" size="small" effect="dark">🏆 破纪录</el-tag>
          </div>
          <el-tag :type="rankType(r.rank)" size="small" effect="dark">
            {{ r.rank ? (medalOf(r.rank) + ' 第 ' + r.rank + ' 名') : '未排名' }}
          </el-tag>
        </div>
        <div class="result-body">
          <div class="kv"><span class="k">成绩</span><span class="v score">{{ r.score || '-' }}</span></div>
          <div class="kv"><span class="k">积分</span><span class="v pts">{{ r.points != null ? r.points : 0 }} 分</span></div>
          <div class="kv" v-if="r.heatRank != null"><span class="k">组名次</span><span class="v">第 {{ r.heatRank }} 名</span></div>
          <div class="kv" v-if="r.heat != null"><span class="k">组次</span><span class="v">第 {{ r.heat }} 组{{ r.lane != null ? ' · 第 ' + r.lane + ' 道' : '' }}</span></div>
          <div class="kv" v-if="r.meetName"><span class="k">届次</span><span class="v">{{ r.meetName }}</span></div>
        </div>
        <div v-if="r.remark" class="result-remark">备注：{{ r.remark }}</div>
      </div>
    </div>
    <el-empty v-else description="暂无成绩记录" :image-size="80" />
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { Search } from '@element-plus/icons-vue'
import request from '@/utils/request'

const loading = ref(false)
const resultData = ref([])
const keyword = ref('')
const onlyAward = ref('')

const filteredResults = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return resultData.value.filter(r => {
    if (onlyAward.value === 'award' && !(r.rank && r.rank <= 3)) return false
    if (onlyAward.value === 'record' && !r.isRecord) return false
    if (!kw) return true
    return (r.eventName || '').toLowerCase().includes(kw)
  })
})
const medalCount = computed(() => ({
  gold: resultData.value.filter(r => r.rank === 1).length,
  silver: resultData.value.filter(r => r.rank === 2).length,
  bronze: resultData.value.filter(r => r.rank === 3).length
}))
const totalPoints = computed(() => Math.round(resultData.value.reduce((n, r) => n + Number(r.points || 0), 0) * 100) / 100)

function rankType(rank) {
  if (rank === 1) return 'danger'
  if (rank === 2) return 'warning'
  if (rank === 3) return 'success'
  return 'info'
}
function medalOf(rank) {
  return rank === 1 ? '🥇' : rank === 2 ? '🥈' : rank === 3 ? '🥉' : ''
}

async function fetchData() {
  loading.value = true
  try {
    const res = await request.get('/student/results')
    resultData.value = Array.isArray(res) ? res : (res.records || [])
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

onMounted(fetchData)
</script>

<style scoped>
.student-results { display: flex; flex-direction: column; gap: 12px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; }
.page-head h2 { margin: 0 0 4px; font-size: 18px; color: var(--text-primary); }
.page-head p { margin: 0; font-size: 12px; color: var(--text-muted); }
.summary-grid { display: grid; grid-template-columns: repeat(5, 1fr); gap: 8px; }
.summary-card { text-align: center; padding: 12px 4px; border-radius: 10px; background: var(--bg-elevated); border: 1px solid var(--border-light); }
.s-num { font-size: 20px; font-weight: 800; font-variant-numeric: tabular-nums; color: var(--text-primary); }
.s-num.gold { color: var(--accent-amber-text); }
.s-num.silver { color: var(--text-secondary); }
.s-num.bronze { color: var(--accent-orange-text); }
.s-num.pts { color: var(--accent-blue-text); }
.s-label { font-size: 11px; color: var(--text-muted); margin-top: 3px; }
.filter-bar { display: flex; gap: 8px; }
.result-list { display: flex; flex-direction: column; gap: 10px; }
.result-card { background: var(--bg-elevated); border: 1px solid var(--border-light); border-radius: 12px; padding: 12px 14px; }
.result-header { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.result-title { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.result-event { font-size: 15px; font-weight: 700; color: var(--text-primary); }
.result-body { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px 12px; margin-top: 10px; padding-top: 8px; border-top: 1px solid var(--border-light); }
.kv { display: flex; gap: 6px; font-size: 12px; }
.k { color: var(--text-muted); flex-shrink: 0; }
.v { color: var(--text-primary); font-weight: 500; }
.v.score { font-size: 14px; font-weight: 700; }
.v.pts { color: var(--accent-blue-text); font-weight: 700; }
.result-remark { margin-top: 8px; font-size: 12px; color: var(--text-muted); }
@media (max-width: 560px) {
  .summary-grid { grid-template-columns: repeat(3, 1fr); }
  .result-body { grid-template-columns: repeat(2, 1fr); }
}
</style>
