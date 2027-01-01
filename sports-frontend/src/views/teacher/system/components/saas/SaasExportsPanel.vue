<template>
  <el-card shadow="never">
    <template #header>
      <div class="card-head">
        <span>{{ isAdmin ? '地区导出申请审核与下载' : '本地区数据导出申请与下载' }}</span>
        <div style="display:flex;gap:8px;align-items:center">
          <template v-if="!isAdmin">
            <el-select v-model="newFormat" size="small" style="width:130px">
              <el-option label="SQLite 数据库" value="SQLITE" />
              <el-option label="MySQL 脚本" value="MYSQL" />
            </el-select>
            <el-button type="primary" size="small" :loading="submitting" @click="submitRequest">申请导出全部内容</el-button>
          </template>
          <el-button size="small" @click="load">刷新</el-button>
        </div>
      </div>
    </template>
    <el-table :data="rows" border stripe v-loading="loading">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="organizationCode" label="地区代码" width="120" />
      <el-table-column prop="organizationName" label="地区名称" width="150" />
      <el-table-column label="格式" width="100">
        <template #default="{ row }">{{ row.format === 'MYSQL' ? 'MySQL 脚本' : 'SQLite' }}</template>
      </el-table-column>
      <el-table-column label="状态" width="110">
        <template #default="{ row }"><el-tag :type="statusType(row.status)" size="small">{{ statusLabel(row.status) }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="requestedBy" label="申请人" width="100" />
      <el-table-column prop="reviewedBy" label="审核人" width="100" />
      <el-table-column label="有效期至" width="160">
        <template #default="{ row }">{{ fmt(row.expiresAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" min-width="280">
        <template #default="{ row }">
          <template v-if="isAdmin && row.status === 'PENDING'">
            <el-button type="success" link size="small" @click="review(row, true)">审核通过</el-button>
            <el-button type="danger" link size="small" @click="review(row, false)">驳回</el-button>
          </template>
          <el-button v-if="isAdmin && row.status === 'APPROVED'" type="primary" link size="small"
                     :loading="generatingId === row.id" @click="generate(row)">生成导出包</el-button>
          <el-button v-if="row.status === 'READY'" type="primary" link size="small" @click="download(row)">下载压缩包</el-button>
          <el-button v-if="row.status === 'FAILED' || row.status === 'REJECTED'" link type="info" size="small"
                     @click="showReason(row)">查看原因</el-button>
        </template>
      </el-table-column>
    </el-table>
    <div v-if="!rows.length && !loading" class="empty">暂无导出申请</div>
  </el-card>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import { apiBase } from '@/utils/base'
import { useAuthStore } from '@/stores/auth'

const authStore = useAuthStore()
const isAdmin = computed(() => authStore.isAdmin)
const loading = ref(false); const submitting = ref(false); const generatingId = ref(null)
const rows = ref([]); const newFormat = ref('SQLITE')

const statusLabel = s => ({
  PENDING: '待审核', APPROVED: '审核通过', REJECTED: '已驳回',
  GENERATING: '生成中', READY: '可下载', EXPIRED: '已过期', FAILED: '生成失败'
}[s] || s)
const statusType = s => ({
  PENDING: 'warning', APPROVED: 'primary', REJECTED: 'danger',
  GENERATING: 'info', READY: 'success', EXPIRED: 'info', FAILED: 'danger'
}[s] || 'info')
const fmt = v => v ? String(v).replace('T', ' ').slice(0, 19) : '—'

async function load () {
  loading.value = true
  try { rows.value = await request.get('/saas/exports') } catch (e) { ElMessage.error(e.message || '加载失败') } finally { loading.value = false }
}
async function submitRequest () {
  submitting.value = true
  try {
    await request.post('/saas/exports', { format: newFormat.value })
    ElMessage.success('申请已提交，等待服务器管理员审核')
    await load()
  } catch (e) { ElMessage.error(e.message || '申请失败') } finally { submitting.value = false }
}
async function review (row, approve) {
  let reason = ''
  if (!approve) {
    try { const r = await ElMessageBox.prompt('请输入驳回原因', '驳回导出申请', { inputType: 'textarea' }); reason = r.value || '' }
    catch { return }
  }
  try {
    await request.post(`/saas/exports/${row.id}/review`, { approve, reason })
    ElMessage.success(approve ? '已审核通过，可点击「生成导出包」' : '已驳回')
    await load()
  } catch (e) { ElMessage.error(e.message || '审核失败') }
}
async function generate (row) {
  generatingId.value = row.id
  try {
    const task = await request.post(`/saas/exports/${row.id}/generate-async`)
    ElMessage.info('异步导出任务已提交，正在生成数据库与日志压缩包…')
    let done = null
    for (let i = 0; i < 60; i++) {
      await new Promise(r => setTimeout(r, 500))
      done = await request.get(`/saas/tasks/${task.id}`)
      if (done?.status === 'SUCCESS' || done?.status === 'FAILED') break
    }
    if (done?.status === 'SUCCESS') ElMessage.success('导出包已生成，可下载')
    else if (done?.status === 'FAILED') ElMessage.error(done.message || '异步生成失败')
    else ElMessage.warning('任务仍在后台执行，可在「异步任务」页签查看进度')
    await load()
  } catch (e) { ElMessage.error(e.message || '提交生成失败') } finally { generatingId.value = null }
}
async function download (row) {
  try {
    const res = await fetch(`${apiBase()}/saas/exports/${row.id}/download`, {
      credentials: 'include', headers: { 'X-Requested-With': 'XMLHttpRequest' }
    })
    if (!res.ok) throw new Error((await res.json().catch(() => ({})))?.message || '下载失败')
    const blob = await res.blob()
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url; a.download = row.id + '_' + row.format.toLowerCase() + '.zip'
    document.body.appendChild(a); a.click(); a.remove()
    URL.revokeObjectURL(url)
    await load()
  } catch (e) { ElMessage.error(e.message || '下载失败') }
}
async function showReason (row) { await ElMessageBox.alert(row.rejectReason || '无原因说明', '处理说明', { type: 'info' }) }
onMounted(load)
</script>

<style scoped>
.card-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
.empty { text-align: center; color: var(--text-muted); padding: 24px; }
</style>
