<template>
  <el-card shadow="never">
    <template #header>
      <div class="panel-head">
        <span>异步任务状态（导出包生成 / 入驻扫描）</span>
        <el-button size="small" :loading="loading" @click="load">刷新</el-button>
      </div>
    </template>
    <el-table :data="rows" border stripe size="small" v-loading="loading">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="taskType" label="任务类型" width="170" />
      <el-table-column prop="refId" label="单据 ID" width="90" />
      <el-table-column prop="organizationCode" label="组织代码" width="140" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="row.status === 'SUCCESS' ? 'success' : row.status === 'FAILED' ? 'danger' : 'warning'" size="small">
            {{ statusLabel(row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="进度" width="140">
        <template #default="{ row }"><el-progress :percentage="row.progress || 0" :stroke-width="10" /></template>
      </el-table-column>
      <el-table-column prop="message" label="说明" min-width="180" show-overflow-tooltip />
      <el-table-column prop="resultPath" label="产物" width="200" show-overflow-tooltip />
      <el-table-column label="提交 / 完成" width="170">
        <template #default="{ row }">{{ fmt(row.finishedAt || row.createdAt) }}</template>
      </el-table-column>
    </el-table>
    <div v-if="!rows.length && !loading" class="empty">暂无异步任务</div>
  </el-card>
</template>

<script setup>
import { ref, onMounted, onUnmounted } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

const loading = ref(false)
const rows = ref([])
const statusLabel = s => ({ PENDING: '排队中', RUNNING: '执行中', SUCCESS: '成功', FAILED: '失败' }[s] || s)
const fmt = v => v ? String(v).replace('T', ' ').slice(0, 19) : '—'

async function load () {
  loading.value = true
  try { rows.value = await request.get('/saas/tasks') }
  catch (e) { ElMessage.error(e.message || '加载任务失败') }
  finally { loading.value = false }
}
let timer = null
onMounted(() => {
  load()
  timer = setInterval(() => {
    if (rows.value.some(r => r.status === 'PENDING' || r.status === 'RUNNING')) load()
  }, 3000)
})
onUnmounted(() => { if (timer) clearInterval(timer) })
</script>

<style scoped>
.panel-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
.empty { text-align: center; color: var(--text-muted); padding: 24px; }
</style>
