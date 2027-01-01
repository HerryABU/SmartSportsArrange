<template>
  <div class="region-overview">
    <div class="bar">
      <el-alert type="info" :closable="false" show-icon
                title="地区管理工作台：统筹下属单位与单位代码、决定是否举办联赛、管理本地区导出申请与入驻资料" />
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
    </div>

    <div class="kpis">
      <div class="kpi"><div class="kpi-label">地区组织</div><div class="kpi-value">{{ ov.region?.name || '—' }}</div><div class="kpi-sub">{{ ov.region?.code || '—' }}</div></div>
      <div class="kpi"><div class="kpi-label">组织代码</div><div class="kpi-value">{{ ov.region?.regionCode || '—' }}</div><div class="kpi-sub">单位登录需填写</div></div>
      <div class="kpi"><div class="kpi-label">下属单位</div><div class="kpi-value">{{ ov.unitCount ?? 0 }}</div><div class="kpi-sub">已启用 {{ ov.activeUnitCount ?? 0 }} · 待审核 {{ ov.pendingUnitCount ?? 0 }}</div></div>
      <div class="kpi"><div class="kpi-label">地区联赛</div><div class="kpi-value">{{ ov.region?.leagueEnabled ? '已开启' : '未开启' }}</div><div class="kpi-sub">联赛届 ID {{ ov.region?.leagueMeetId || '—' }}</div></div>
    </div>

    <el-card shadow="never" header="下属单位清单（组织代码 / 单位代码）">
      <el-table :data="ov.units || []" border stripe size="small" v-loading="loading">
        <el-table-column prop="id" label="ID" width="65" />
        <el-table-column prop="code" label="单位代码" width="140" />
        <el-table-column prop="name" label="单位名称" />
        <el-table-column prop="regionCode" label="所属区组织代码" width="150" />
        <el-table-column prop="unitCode" label="单位代码" width="140" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : row.status === 'PENDING' ? 'warning' : 'danger'" size="small">
              {{ row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="contact" label="联系人" width="120" />
      </el-table>
      <div v-if="!(ov.units || []).length && !loading" class="empty">暂无下属单位，可在「下属组织」中审核入驻申请</div>
    </el-card>

    <el-card shadow="never" header="联赛与编排入口">
      <div class="league-row">
        <div>
          <p>是否举办本地区跨单位联赛？开启后自动建立并激活联赛届，可在「地区联赛编排」中统筹联赛配置与编排入口。</p>
          <p class="sub">当前联赛届：{{ ov.region?.leagueMeetId ? '#' + ov.region.leagueMeetId : '尚未创建' }}</p>
        </div>
        <div class="actions">
          <el-button type="primary" @click="startLeague">开启联赛并配置</el-button>
          <el-button @click="router.push('/region/leagues')">联赛配置</el-button>
        </div>
      </div>
    </el-card>

    <div class="pair">
      <el-card shadow="never" header="本地区导出申请">
        <el-table :data="ov.exports || []" border size="small">
          <el-table-column prop="id" label="ID" width="60" />
          <el-table-column label="格式" width="90"><template #default="{ row }">{{ row.format === 'MYSQL' ? 'MySQL' : 'SQLite' }}</template></el-table-column>
          <el-table-column prop="status" label="状态" width="100" />
          <el-table-column label="有效期至" width="160"><template #default="{ row }">{{ fmt(row.expiresAt) }}</template></el-table-column>
        </el-table>
        <div class="empty" v-if="!(ov.exports || []).length">暂无导出申请</div>
      </el-card>
      <el-card shadow="never" header="入驻上传与安全扫描">
        <el-table :data="ov.onboarding || []" border size="small">
          <el-table-column prop="id" label="ID" width="60" />
          <el-table-column prop="organizationCode" label="组织代码" width="130" />
          <el-table-column prop="originalName" label="压缩包" />
          <el-table-column prop="status" label="状态" width="100" />
        </el-table>
        <div class="empty" v-if="!(ov.onboarding || []).length">暂无入驻上传</div>
      </el-card>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

const router = useRouter()
const loading = ref(false)
const ov = ref({})
const fmt = v => v ? String(v).replace('T', ' ').slice(0, 19) : '—'
async function load () {
  loading.value = true
  try { ov.value = await request.get('/saas/region-overview') } catch (e) { ElMessage.error(e.message || '加载地区工作台失败') } finally { loading.value = false }
}
async function startLeague () {
  try {
    const res = await request.post('/saas/leagues/start', { regionOrgId: ov.value.region?.id })
    ElMessage.success(`联赛届「${res?.meetName || ''}」已就绪`)
    await load()
    router.push('/region/leagues')
  } catch (e) { ElMessage.error(e.message || '开启联赛失败') }
}
onMounted(load)
</script>

<style scoped>
.region-overview { display: flex; flex-direction: column; gap: 12px; }
.bar { display: flex; align-items: center; gap: 12px; }
.bar :deep(.el-alert) { flex: 1; }
.kpis { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; }
.kpi { padding: 14px 16px; border-radius: 10px; background: var(--bg-elevated); border: 1px solid var(--el-border-color-lighter); }
.kpi-label { font-size: 12px; color: var(--text-muted); }
.kpi-value { font-size: 20px; font-weight: 700; margin: 4px 0; color: var(--text-primary); }
.kpi-sub { font-size: 11px; color: var(--text-muted); }
.pair { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.league-row { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.league-row p { margin: 0 0 6px; font-size: 13px; color: var(--text-secondary); }
.league-row .sub { color: var(--text-muted); font-size: 12px; }
.actions { display: flex; gap: 8px; flex-shrink: 0; }
.empty { text-align: center; color: var(--text-muted); padding: 18px; }
@media (max-width: 1024px) { .kpis { grid-template-columns: repeat(2, 1fr); } .pair { grid-template-columns: 1fr; } }
</style>
