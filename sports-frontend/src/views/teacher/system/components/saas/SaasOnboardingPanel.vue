<template>
  <el-card shadow="never">
    <template #header>
      <div class="panel-head">
        <span>地区入驻上传（既有同软件数据库压缩包）</span>
        <el-button size="small" @click="load">刷新</el-button>
      </div>
    </template>

    <el-alert :type="cap?.uploadEnabled ? 'success' : 'warning'" :closable="false" show-icon
              :title="cap?.reason || '正在检测数据库能力…'" style="margin-bottom:12px" />

    <el-form :model="form" inline size="small" style="margin-bottom:12px">
      <el-form-item label="地区代码"><el-input v-model="form.organizationCode" placeholder="如 REGION_01" style="width:140px" /></el-form-item>
      <el-form-item label="地区名称"><el-input v-model="form.organizationName" style="width:150px" /></el-form-item>
      <el-form-item label="联系人"><el-input v-model="form.contact" style="width:120px" /></el-form-item>
      <el-form-item label="压缩包">
        <el-upload :auto-upload="false" :limit="1" accept=".zip" :show-file-list="false" :on-change="onFile">
          <el-button :icon="UploadFilled" :disabled="!cap?.uploadEnabled">
            {{ file ? file.name : '选择 .zip 数据库压缩包' }}
          </el-button>
        </el-upload>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="submitting" :disabled="!cap?.uploadEnabled || !file" @click="submit">
          上传并执行安全扫描
        </el-button>
      </el-form-item>
    </el-form>

    <el-table :data="rows" border stripe v-loading="loading" size="small">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="organizationCode" label="地区代码" width="130" />
      <el-table-column prop="organizationName" label="地区名称" width="150" />
      <el-table-column prop="originalName" label="原始压缩包" />
      <el-table-column label="扫描结果" width="180">
        <template #default="{ row }">
          <span v-if="row.scanSummary">条目 {{ scanOf(row).entryCount }} · 数据库 {{ scanOf(row).dbFileCount }} · 日志 {{ scanOf(row).logFileCount }}</span>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="row.status === 'ARCHIVED' ? 'success' : row.status === 'PENDING' ? 'warning' : 'danger'" size="small">
            {{ statusLabel(row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column v-if="isAdmin" label="操作" width="160">
        <template #default="{ row }">
          <template v-if="row.status === 'PENDING'">
            <el-button type="success" link size="small" @click="review(row, true)">通过并归档</el-button>
            <el-button type="danger" link size="small" @click="review(row, false)">驳回</el-button>
          </template>
          <span v-else>—</span>
        </template>
      </el-table-column>
    </el-table>
  </el-card>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { UploadFilled } from '@element-plus/icons-vue'
import request from '@/utils/request'
import { useAuthStore } from '@/stores/auth'

const authStore = useAuthStore()
const isAdmin = computed(() => authStore.isAdmin)
const loading = ref(false)
const submitting = ref(false)
const rows = ref([])
const cap = ref(null)
const file = ref(null)
const form = reactive({ organizationCode: '', organizationName: '', contact: '' })
const statusLabel = s => ({ PENDING: '待审核', APPROVED: '已通过', REJECTED: '已驳回', ARCHIVED: '已安全归档' }[s] || s)
const scanOf = row => { try { return JSON.parse(row.scanSummary || '{}') } catch { return {} } }

function onFile (f) { file.value = f?.raw || null }
async function load () {
  loading.value = true
  try { rows.value = await request.get('/saas/onboarding') } catch (e) { ElMessage.error(e.message || '加载失败') } finally { loading.value = false }
}
async function submit () {
  submitting.value = true
  try {
    const fd = new FormData()
    fd.append('file', file.value)
    fd.append('organizationCode', form.organizationCode)
    fd.append('organizationName', form.organizationName || '')
    fd.append('contact', form.contact || '')
    const res = await request.post('/saas/onboarding', fd, {
      headers: { 'Content-Type': 'multipart/form-data' }
    })
    ElMessage.success(res?.message || '安全扫描通过，等待审核')
    file.value = null
    await load()
  } catch (e) { ElMessage.error(e.message || '上传失败') } finally { submitting.value = false }
}
async function review (row, approve) {
  let reason = ''
  if (!approve) {
    try { reason = (await ElMessageBox.prompt('驳回原因', '驳回入驻申请', { inputType: 'textarea' })).value || '' }
    catch { return }
  }
  try {
    await request.post(`/saas/onboarding/${row.id}/review`, { approve, reason })
    ElMessage.success('审核已处理')
    await load()
  } catch (e) { ElMessage.error(e.message || '审核失败') }
}
onMounted(async () => {
  try { cap.value = await request.get('/saas/onboarding/capabilities') } catch { cap.value = null }
  await load()
})
</script>

<style scoped>
.panel-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
</style>
