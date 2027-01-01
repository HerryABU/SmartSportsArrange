<template>
  <el-card shadow="never">
    <template #header>
      <div class="panel-head">
        <span>地区联赛与编排入口（是否搞联赛 → 进入编排逻辑）</span>
        <el-button size="small" @click="load">刷新</el-button>
      </div>
    </template>

    <el-alert type="info" :closable="false" show-icon style="margin-bottom:12px"
              title="地区管理员可决定本地区是否举办跨单位联赛；开启后自动建立并激活联赛届，直接进入分组分道与赛程编排。" />

    <el-form :model="form" inline size="small" style="margin-bottom:12px">
      <el-form-item label="地区组织">
        <el-select v-model="form.regionOrgId" placeholder="选择地区" style="width:200px" clearable>
          <el-option v-for="r in rows" :key="r.id" :label="`${r.name} (${r.code})`" :value="r.id" />
        </el-select>
      </el-form-item>
      <el-form-item label="联赛名称"><el-input v-model="form.leagueName" placeholder="如 海淀区春季联赛" style="width:190px" /></el-form-item>
      <el-form-item label="季节"><el-input v-model="form.season" placeholder="联赛" style="width:100px" /></el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="starting" @click="start(false)">开启联赛并设为当前届</el-button>
        <el-button type="success" :loading="starting" @click="start(true)">开启联赛并进入编排</el-button>
      </el-form-item>
    </el-form>

    <el-table :data="rows" border stripe size="small" v-loading="loading">
      <el-table-column prop="id" label="ID" width="65" />
      <el-table-column prop="code" label="地区代码" width="140" />
      <el-table-column prop="name" label="地区名称" />
      <el-table-column prop="regionCode" label="组织代码" width="140" />
      <el-table-column prop="unitCount" label="下属单位" width="90" />
      <el-table-column label="联赛" width="100">
        <template #default="{ row }">
          <el-tag :type="row.leagueEnabled ? 'success' : 'info'" size="small">{{ row.leagueEnabled ? '已开启' : '未开启' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="leagueMeetId" label="联赛届 ID" width="100" />
      <el-table-column label="操作" width="220">
        <template #default="{ row }">
          <el-button type="primary" link size="small" @click="startFor(row, true)">进入编排</el-button>
          <el-button link size="small" @click="toggle(row)">{{ row.leagueEnabled ? '关闭联赛' : '开启联赛' }}</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

const router = useRouter()
const loading = ref(false)
const starting = ref(false)
const rows = ref([])
const form = reactive({ regionOrgId: null, leagueName: '', season: '联赛' })

async function load () {
  loading.value = true
  try {
    rows.value = await request.get('/saas/leagues')
    if (!form.regionOrgId && rows.value.length) form.regionOrgId = rows.value[0].id
  } catch (e) { ElMessage.error(e.message || '加载联赛配置失败') } finally { loading.value = false }
}

async function start (goArrange) {
  if (!form.regionOrgId) return ElMessage.warning('请先选择地区组织')
  starting.value = true
  try {
    const res = await request.post('/saas/leagues/start', {
      regionOrgId: form.regionOrgId,
      leagueName: form.leagueName || undefined,
      season: form.season || '联赛'
    })
    ElMessage.success(`联赛届「${res?.meetName || ''}」已就绪，参与单位 ${res?.unitCount || 0} 个`)
    await load()
    if (goArrange) router.push('/teacher/schedule')
  } catch (e) { ElMessage.error(e.message || '开启联赛失败') } finally { starting.value = false }
}

async function startFor (row, goArrange) {
  starting.value = true
  try {
    const res = await request.post('/saas/leagues/start', { regionOrgId: row.id })
    ElMessage.success(`已进入「${res?.meetName || ''}」编排，参与单位 ${res?.unitCount || 0} 个`)
    await load()
    if (goArrange) router.push('/teacher/schedule')
  } catch (e) { ElMessage.error(e.message || '进入联赛编排失败') } finally { starting.value = false }
}

async function toggle (row) {
  try {
    await request.post(`/saas/organizations/${row.id}/league`, { leagueEnabled: !row.leagueEnabled })
    ElMessage.success(row.leagueEnabled ? '联赛已关闭' : '联赛已开启')
    await load()
  } catch (e) { ElMessage.error(e.message || '设置联赛失败') }
}
onMounted(load)
</script>

<style scoped>
.panel-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
</style>
