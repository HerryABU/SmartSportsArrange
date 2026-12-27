<template>
  <div class="student-events" v-loading="loading">
    <div class="page-head">
      <div>
        <h2>📋 项目浏览</h2>
        <p>查看本届开设的竞赛项目、记录与报名情况；点击卡片展开详情与你自己的报名状态。</p>
      </div>
      <el-tag size="small" effect="plain" round>共 {{ events.length }} 项</el-tag>
    </div>

    <div class="filter-bar">
      <el-input v-model="keyword" placeholder="搜索项目名称 / 编码" clearable size="small" style="flex:1;min-width:140px" :prefix-icon="Search" />
      <el-select v-model="filterType" placeholder="项目类型" clearable size="small" style="width:110px">
        <el-option label="径赛" value="径赛" />
        <el-option label="田赛" value="田赛" />
      </el-select>
      <el-select v-model="filterGender" placeholder="性别组" clearable size="small" style="width:120px">
        <el-option label="男子组" value="男子组" />
        <el-option label="M" value="M" />
        <el-option label="女子组" value="女子组" />
        <el-option label="F" value="F" />
      </el-select>
      <el-select v-model="filterMine" size="small" style="width:110px">
        <el-option label="全部" value="" />
        <el-option label="我已报名" value="mine" />
        <el-option label="未报名" value="other" />
      </el-select>
    </div>

    <div v-if="filteredEvents.length" class="event-list">
      <div v-for="event in filteredEvents" :key="event.id" class="event-card" :class="{ expanded: expandedId === event.id }" @click="toggleDetail(event)">
        <div class="event-header">
          <div class="event-title">
            <span class="event-name">{{ event.name }}</span>
            <el-tag v-if="event.eventType" size="small" :type="event.eventType === '径赛' ? 'danger' : 'warning'" effect="light">
              {{ event.eventType }}
            </el-tag>
            <el-tag v-if="event.isRegistered" size="small" type="success" effect="dark">已报名</el-tag>
            <el-tag v-if="event.isTeam" size="small" effect="plain">团体</el-tag>
          </div>
          <el-icon class="expand-icon"><ArrowDown /></el-icon>
        </div>
        <div class="event-meta">
          <span v-if="event.gender">{{ genderLabel(event.gender) }}</span>
          <span v-if="event.gradeGroup">{{ event.gradeGroup }}</span>
          <span v-if="event.maxParticipants">限报 {{ event.maxParticipants }} 人</span>
          <span v-if="event.record">纪录 {{ event.record }}</span>
        </div>
        <div v-if="expandedId === event.id" class="event-detail" @click.stop>
          <p v-if="event.description" class="event-desc">{{ event.description }}</p>
          <div class="detail-grid">
            <div class="kv"><span class="k">已报名</span><span class="v">{{ event.registrationCount || 0 }}{{ event.maxParticipants ? ' / ' + event.maxParticipants + ' 人' : ' 人' }}</span></div>
            <div class="kv" v-if="event.code"><span class="k">项目编码</span><span class="v">{{ event.code }}</span></div>
            <div class="kv" v-if="event.record"><span class="k">项目纪录</span><span class="v">{{ event.record }}</span></div>
            <div class="kv" v-if="event.defaultVenue"><span class="k">默认场地</span><span class="v">{{ event.defaultVenue }}</span></div>
          </div>
          <div v-if="event.myRegistration" class="my-reg">
            <span>我的报名状态：</span>
            <el-tag :type="statusType(event.myRegistration.status)" size="small" effect="dark">
              {{ statusLabel(event.myRegistration.status) }}
            </el-tag>
            <span v-if="event.myRegistration.teamTag" class="team-tag">队伍：{{ event.myRegistration.teamTag }}</span>
          </div>
          <div v-else class="my-reg muted">你尚未报名该项目，报名由班主任或体育老师统一录入。</div>
        </div>
      </div>
    </div>
    <el-empty v-else description="暂无符合条件的项目" :image-size="80" />
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { Search, ArrowDown } from '@element-plus/icons-vue'
import request from '@/utils/request'

const loading = ref(false)
const events = ref([])
const keyword = ref('')
const filterType = ref('')
const filterGender = ref('')
const filterMine = ref('')
const expandedId = ref(null)

const filteredEvents = computed(() => events.value.filter(e => {
  const kw = keyword.value.trim().toLowerCase()
  if (kw && !(e.name || '').toLowerCase().includes(kw) && !(e.code || '').toLowerCase().includes(kw)) return false
  if (filterType.value && e.eventType !== filterType.value) return false
  if (filterGender.value && e.gender !== filterGender.value) return false
  if (filterMine.value === 'mine' && !e.isRegistered) return false
  if (filterMine.value === 'other' && e.isRegistered) return false
  return true
}))

function genderLabel(g) {
  if (g === 'M' || g === '男') return '男子组'
  if (g === 'F' || g === '女') return '女子组'
  return g
}
function statusType(status) {
  return { pending: 'warning', approved: 'success', rejected: 'danger', withdrawn: 'info' }[status] || 'info'
}
function statusLabel(status) {
  return { pending: '待审核', approved: '已通过', rejected: '已拒绝', withdrawn: '已取消' }[status] || status || '-'
}
function toggleDetail(event) {
  expandedId.value = expandedId.value === event.id ? null : event.id
}

async function fetchData() {
  loading.value = true
  try {
    const res = await request.get('/student/events')
    events.value = Array.isArray(res) ? res : (res.records || [])
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

onMounted(fetchData)
</script>

<style scoped>
.student-events { display: flex; flex-direction: column; gap: 12px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; }
.page-head h2 { margin: 0 0 4px; font-size: 18px; color: var(--text-primary); }
.page-head p { margin: 0; font-size: 12px; color: var(--text-muted); line-height: 1.6; }
.filter-bar { display: flex; gap: 8px; flex-wrap: wrap; }
.event-list { display: flex; flex-direction: column; gap: 10px; }
.event-card {
  background: var(--bg-elevated); border: 1px solid var(--border-light);
  border-radius: 12px; padding: 12px 14px; cursor: pointer; transition: all .2s;
}
.event-card:hover { border-color: var(--border-focus); }
.event-card.expanded { box-shadow: var(--shadow-sm); }
.event-header { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.event-title { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.event-name { font-size: 15px; font-weight: 700; color: var(--text-primary); }
.expand-icon { color: var(--text-muted); transition: transform .2s; }
.event-card.expanded .expand-icon { transform: rotate(180deg); }
.event-meta { display: flex; gap: 12px; flex-wrap: wrap; font-size: 12px; color: var(--text-muted); margin-top: 6px; }
.event-detail { margin-top: 10px; padding-top: 10px; border-top: 1px solid var(--border-light); }
.event-desc { font-size: 12px; color: var(--text-secondary); line-height: 1.6; margin: 0 0 8px; }
.detail-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 8px 12px; }
.kv { display: flex; gap: 6px; font-size: 12px; }
.k { color: var(--text-muted); }
.v { color: var(--text-primary); font-weight: 500; }
.my-reg { margin-top: 10px; font-size: 12px; color: var(--text-secondary); display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.my-reg.muted { color: var(--text-muted); }
.team-tag { color: var(--text-muted); }
@media (max-width: 480px) { .filter-bar > * { width: 100% !important; } }
</style>
