<template>
  <div class="saas-manage">
    <div class="pg-head">
      <div class="pg-titles">
        <span class="pg-ico">🏢</span>
        <div>
          <h3 class="pg-title">SaaS 管理模式</h3>
          <p class="pg-desc">服务器总览 · 组织代码与单位代码 · 地区联赛编排 · 异步导出与下载 · 入驻上传安全扫描</p>
        </div>
      </div>
      <div class="pg-actions">
        <el-tag type="info" effect="plain">导出包有效期 {{ saas?.exportTtlDays ?? 14 }} 天，到期自动清理</el-tag>
      </div>
    </div>

    <el-tabs v-model="activeTab">
      <el-tab-pane v-if="isAdmin" label="服务器总览" name="overview">
        <SaasOverviewPanel />
      </el-tab-pane>

      <el-tab-pane label="地区导出与审核" name="exports">
        <el-card shadow="never">
          <template #header>
            <div class="card-head">
              <span>导出申请列表</span>
              <div v-if="isRegion || isAdmin" style="display:flex;gap:8px;align-items:center">
                <el-select v-model="newFormat" size="small" style="width:130px">
                  <el-option label="SQLite 数据库" value="SQLITE" />
                  <el-option label="MySQL 脚本" value="MYSQL" />
                </el-select>
                <el-button type="primary" size="small" :loading="submitting" @click="submitRequest">申请导出全部内容</el-button>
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
              <template #default="{ row }">
                <el-tag :type="statusType(row.status)" size="small">{{ statusLabel(row.status) }}</el-tag>
              </template>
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
      </el-tab-pane>

      <el-tab-pane label="组织申请与审核" name="organizations">
        <SaasOrganizationsPanel />
      </el-tab-pane>

      <el-tab-pane v-if="isAdmin || isRegion" label="地区联赛编排" name="leagues">
        <SaasLeaguePanel />
      </el-tab-pane>

      <el-tab-pane label="异步任务" name="tasks">
        <SaasTasksPanel />
      </el-tab-pane>

      <el-tab-pane label="地区入驻上传" name="onboarding">
        <SaasOnboardingPanel />
      </el-tab-pane>

      <el-tab-pane label="日志目录与归档" name="logs">
        <el-card shadow="never">
          <template #header>
            <div class="card-head"><span>分类日志与分层归档（log/&lt;type&gt;/&lt;date&gt;/）</span><el-button size="small" @click="loadLogs">刷新</el-button></div>
          </template>
          <el-alert type="info" :closable="false" show-icon
                    title="按 nvs 分层归档方案：日志按类型与日期分目录，日包聚合为周包；产物比源新则幂等跳过，随导出压缩包一并打包供下载。" />
          <h4 style="margin:14px 0 8px">归档产物</h4>
          <el-table :data="logs.archives || []" border size="small">
            <el-table-column prop="level" label="层级" width="100" />
            <el-table-column prop="name" label="文件" />
            <el-table-column label="大小" width="120">
              <template #default="{ row }">{{ formatSize(row.size) }}</template>
            </el-table-column>
            <el-table-column prop="modifiedAt" label="时间" width="220" />
          </el-table>
          <h4 style="margin:14px 0 8px">源日志目录</h4>
          <el-table :data="logs.sources || []" border size="small">
            <el-table-column prop="path" label="相对路径" />
            <el-table-column label="大小" width="120">
              <template #default="{ row }">{{ formatSize(row.size) }}</template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import { apiBase } from '@/utils/base'
import { useAuthStore } from '@/stores/auth'
import SaasOverviewPanel from './components/saas/SaasOverviewPanel.vue'
import SaasOrganizationsPanel from './components/saas/SaasOrganizationsPanel.vue'
import SaasLeaguePanel from './components/saas/SaasLeaguePanel.vue'
import SaasTasksPanel from './components/saas/SaasTasksPanel.vue'
import SaasOnboardingPanel from './components/saas/SaasOnboardingPanel.vue'

const authStore = useAuthStore()
const isAdmin = computed(() => authStore.isAdmin)
const isRegion = computed(() => authStore.userRole === 'REGION_ADMIN')
const activeTab = ref(isAdmin.value ? 'overview' : 'exports')
const loading = ref(false)
const submitting = ref(false)
const generatingId = ref(null)
const rows = ref([])
const logs = ref({ archives: [], sources: [] })
const saas = ref(null)
const newFormat = ref('SQLITE')

const statusLabel = s => ({
  PENDING: '待审核', APPROVED: '审核通过', REJECTED: '已驳回',
  GENERATING: '生成中', READY: '可下载', EXPIRED: '已过期', FAILED: '生成失败'
}[s] || s)
const statusType = s => ({
  PENDING: 'warning', APPROVED: 'primary', REJECTED: 'danger',
  GENERATING: 'info', READY: 'success', EXPIRED: 'info', FAILED: 'danger'
}[s] || 'info')
const fmt = v => v ? String(v).replace('T', ' ').slice(0, 19) : '—'
const formatSize = n => !n ? '0 B' : n < 1024 ? n + ' B' : n < 1048576 ? (n / 1024).toFixed(1) + ' KB' : (n / 1048576).toFixed(1) + ' MB'

async function load () {
  loading.value = true
  try { rows.value = await request.get('/saas/exports') } catch (e) { ElMessage.error(e.message || '加载失败') } finally { loading.value = false }
}
async function loadLogs () {
  try { logs.value = await request.get('/saas/exports/logs') } catch (e) { ElMessage.error(e.message || '加载日志失败') }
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
    try {
      const r = await ElMessageBox.prompt('请输入驳回原因', '驳回导出申请', { inputType: 'textarea' })
      reason = r.value || ''
    } catch { return }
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
    if (done?.status === 'SUCCESS') {
      ElMessage.success('导出包已生成，可下载')
      await loadLogs()
    } else if (done?.status === 'FAILED') {
      ElMessage.error(done.message || '异步生成失败')
    } else {
      ElMessage.warning('任务仍在后台执行，可在「异步任务」页签查看进度')
    }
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
    a.href = url
    a.download = row.id + '_' + row.format.toLowerCase() + '.zip'
    document.body.appendChild(a)
    a.click(); a.remove()
    URL.revokeObjectURL(url)
    await load()
  } catch (e) { ElMessage.error(e.message || '下载失败') }
}
async function showReason (row) {
  await ElMessageBox.alert(row.rejectReason || '无原因说明', '处理说明', { type: 'info' })
}
onMounted(async () => {
  request.get('/auth/saas-status', { _skipAuthRefresh: true }).then(r => { saas.value = r }).catch(() => {})
  await load()
  await loadLogs()
})
</script>

<style scoped>
.saas-manage { display: flex; flex-direction: column; gap: 12px; }
.pg-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px;
  padding: 12px 16px; background: var(--bg-elevated); border: 1px solid var(--el-border-color-lighter); border-radius: 10px; }
.pg-titles { display: flex; gap: 10px; }
.pg-ico { display: inline-flex; align-items: center; justify-content: center; width: 34px; height: 34px;
  border-radius: 8px; background: var(--tint-primary); font-size: 18px; }
.pg-title { margin: 0 0 2px; font-size: 17px; font-weight: 700; }
.pg-desc { margin: 0; font-size: 13px; color: var(--text-muted); }
.card-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
.empty { text-align: center; color: var(--text-muted); padding: 24px; }
</style>
