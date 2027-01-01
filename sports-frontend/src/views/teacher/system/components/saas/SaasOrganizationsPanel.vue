<template>
  <el-card shadow="never">
    <template #header>
      <div class="panel-head">
        <span>三级租户组织（服务器 / 地区 / 单位）</span>
        <el-button size="small" @click="load">刷新</el-button>
      </div>
    </template>

    <el-form :model="form" inline size="small" style="margin-bottom:12px">
      <el-form-item label="组织代码"><el-input v-model="form.code" placeholder="如 REGION_01" style="width:140px" /></el-form-item>
      <el-form-item label="名称"><el-input v-model="form.name" placeholder="如 海淀区教育局" style="width:160px" /></el-form-item>
      <el-form-item label="级别">
        <el-select v-model="form.level" style="width:120px">
          <el-option label="地区组织" value="REGION" />
          <el-option label="单位组织" value="UNIT" />
        </el-select>
      </el-form-item>
      <el-form-item label="上级 ID"><el-input v-model="form.parentId" placeholder="有上级时必填" style="width:120px" /></el-form-item>
      <el-form-item label="上级代码"><el-input v-model="form.parentCode" placeholder="可留空" style="width:130px" /></el-form-item>
      <el-form-item label="联系人"><el-input v-model="form.contact" style="width:120px" /></el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="submitting" @click="submit">申请组织</el-button>
      </el-form-item>
    </el-form>

    <el-table :data="rows" border stripe v-loading="loading" size="small">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="code" label="组织代码" width="140" />
      <el-table-column prop="name" label="名称" />
      <el-table-column label="级别" width="100">
        <template #default="{ row }">{{ levelLabel(row.level) }}</template>
      </el-table-column>
      <el-table-column prop="parentCode" label="上级代码" width="120" />
      <el-table-column prop="regionCode" label="组织代码" width="140" />
      <el-table-column prop="unitCode" label="单位代码" width="140" />
      <el-table-column label="联赛" width="90">
        <template #default="{ row }">
          <el-tag :type="row.leagueEnabled ? 'success' : 'info'" size="small">{{ row.leagueEnabled ? '已开启' : '未开启' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="row.status === 'ACTIVE' ? 'success' : row.status === 'PENDING' ? 'warning' : 'danger'" size="small">
            {{ row.status === 'ACTIVE' ? '已通过' : row.status === 'PENDING' ? '待审核' : '已驳回' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="contact" label="联系人" width="120" />
      <el-table-column v-if="isAdmin || isRegion" label="操作" width="160">
        <template #default="{ row }">
          <template v-if="row.status === 'PENDING'">
            <el-button type="success" link size="small" @click="review(row, true)">通过</el-button>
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
import request from '@/utils/request'
import { useAuthStore } from '@/stores/auth'

const authStore = useAuthStore()
const isAdmin = computed(() => authStore.isAdmin)
const isRegion = computed(() => authStore.userRole === 'REGION_ADMIN')
const loading = ref(false)
const submitting = ref(false)
const rows = ref([])
const form = reactive({ code: '', name: '', level: 'UNIT', parentId: '', parentCode: '', contact: '' })
const levelLabel = l => ({ SERVER: '服务器', REGION: '地区', UNIT: '单位' }[l] || l)

async function load () {
  loading.value = true
  try { rows.value = await request.get('/saas/organizations') } catch (e) { ElMessage.error(e.message || '加载失败') } finally { loading.value = false }
}
async function submit () {
  submitting.value = true
  try {
    const payload = { ...form, parentId: form.parentId ? Number(form.parentId) : null }
    await request.post('/saas/organizations/apply', payload)
    ElMessage.success('申请已提交，等待服务器管理员审核')
    Object.assign(form, { code: '', name: '', parentId: '', parentCode: '', contact: '' })
    await load()
  } catch (e) { ElMessage.error(e.message || '申请失败') } finally { submitting.value = false }
}
async function review (row, approve) {
  let reason = ''
  if (!approve) {
    try { reason = (await ElMessageBox.prompt('驳回原因', '驳回组织申请', { inputType: 'textarea' })).value || '' }
    catch { return }
  }
  try {
    await request.post(`/saas/organizations/${row.id}/review`, { approve, reason })
    ElMessage.success('审核已处理')
    await load()
  } catch (e) { ElMessage.error(e.message || '审核失败') }
}
onMounted(load)
</script>

<style scoped>
.panel-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
</style>
