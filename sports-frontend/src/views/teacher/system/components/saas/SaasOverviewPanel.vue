<template>
  <div class="overview">
    <div class="bar">
      <el-alert type="info" :closable="false" show-icon
                title="服务器管理员全局视图：组织与代码、服务运行、数据库状态、导出下载请求、异步任务、入驻上传与安全扫描" />
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
    </div>

    <div class="kpis">
      <div class="kpi" v-for="k in kpis" :key="k.label">
        <div class="kpi-label">{{ k.label }}</div>
        <div class="kpi-value">{{ k.value }}</div>
        <div class="kpi-sub">{{ k.sub }}</div>
      </div>
    </div>

    <div class="pair">
      <el-card shadow="never" header="服务运行">
        <el-descriptions :column="2" size="small" border v-if="ov.service">
          <el-descriptions-item label="状态">
            <el-tag :type="ov.service.status === 'UP' ? 'success' : 'danger'" size="small">{{ ov.service.status }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="版本">v{{ ov.service.version }}</el-descriptions-item>
          <el-descriptions-item label="运行时长">{{ uptime(ov.service.uptimeSeconds) }}</el-descriptions-item>
          <el-descriptions-item label="启动时间">{{ fmt(ov.service.startedAt) }}</el-descriptions-item>
          <el-descriptions-item label="JVM 内存">{{ ov.service.memory?.usedLabel || '—' }} / {{ ov.service.memory?.maxLabel || '—' }}</el-descriptions-item>
          <el-descriptions-item label="磁盘可用">{{ ov.service.disk?.freeLabel || '—' }}</el-descriptions-item>
          <el-descriptions-item label="Java">{{ ov.service.javaVersion }}</el-descriptions-item>
          <el-descriptions-item label="系统">{{ ov.service.os }}</el-descriptions-item>
        </el-descriptions>
      </el-card>

      <el-card shadow="never" header="数据库状态">
        <el-descriptions :column="2" size="small" border v-if="ov.database">
          <el-descriptions-item label="连接">
            <el-tag :type="ov.database.status === 'UP' ? 'success' : 'danger'" size="small">{{ ov.database.status }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="类型">{{ ov.database.type }}</el-descriptions-item>
          <el-descriptions-item label="产品" :span="2">{{ ov.database.product }}</el-descriptions-item>
          <el-descriptions-item label="表数量">{{ ov.database.tableCount }}</el-descriptions-item>
          <el-descriptions-item label="核心表行数">{{ totalRows }}</el-descriptions-item>
          <el-descriptions-item label="连接地址" :span="2">{{ ov.database.url }}</el-descriptions-item>
        </el-descriptions>
        <div class="row-chips" v-if="ov.database?.coreTableRows">
          <el-tag v-for="(n, t) in ov.database.coreTableRows" :key="t" size="small" effect="plain">{{ t }}: {{ n }}</el-tag>
        </div>
      </el-card>
    </div>

    <el-card shadow="never" header="组织清单（组织代码 / 单位代码 / 联赛）">
      <el-table :data="ov.organizations?.rows || []" border stripe size="small" v-loading="loading">
        <el-table-column prop="id" label="ID" width="65" />
        <el-table-column prop="code" label="代码" width="140" />
        <el-table-column prop="name" label="名称" />
        <el-table-column prop="level" label="级别" width="90" />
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
              {{ row.status }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <div class="pair">
      <el-card shadow="never" header="数据库导出下载请求">
        <el-table :data="ov.exports?.rows || []" border size="small">
          <el-table-column prop="id" label="ID" width="60" />
          <el-table-column prop="organizationCode" label="地区代码" width="125" />
          <el-table-column label="格式" width="90">
            <template #default="{ row }">{{ row.format === 'MYSQL' ? 'MySQL' : 'SQLite' }}</template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="100" />
          <el-table-column label="大小" width="90">
            <template #default="{ row }">{{ fmtSize(row.archiveSize) }}</template>
          </el-table-column>
          <el-table-column label="有效期至" width="155">
            <template #default="{ row }">{{ fmt(row.expiresAt) }}</template>
          </el-table-column>
        </el-table>
        <div class="hint">共 {{ ov.exports?.total || 0 }} 条 · 可下载 {{ ov.exports?.ready || 0 }} · 已下载 {{ ov.exports?.downloaded || 0 }} · 已过期 {{ ov.exports?.expired || 0 }}</div>
      </el-card>

      <el-card shadow="never" header="异步任务（导出生成 / 入驻扫描）">
        <el-table :data="ov.tasks?.rows || []" border size="small">
          <el-table-column prop="id" label="ID" width="60" />
          <el-table-column prop="taskType" label="类型" width="145" />
          <el-table-column prop="refId" label="单据" width="65" />
          <el-table-column prop="status" label="状态" width="95" />
          <el-table-column label="进度" width="110">
            <template #default="{ row }"><el-progress :percentage="row.progress || 0" :stroke-width="10" /></template>
          </el-table-column>
          <el-table-column prop="message" label="说明" min-width="140" show-overflow-tooltip />
        </el-table>
        <div class="hint">总计 {{ ov.tasks?.total || 0 }} · 运行中 {{ ov.tasks?.running || 0 }} · 成功 {{ ov.tasks?.success || 0 }} · 失败 {{ ov.tasks?.failed || 0 }}</div>
      </el-card>
    </div>

    <el-card shadow="never" header="数据库文件上传处理与安全扫描">
      <el-table :data="ov.onboarding?.rows || []" border size="small">
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column prop="organizationCode" label="组织代码" width="140" />
        <el-table-column prop="originalName" label="原始压缩包" />
        <el-table-column label="扫描结果" width="220">
          <template #default="{ row }">
            <span v-if="row.scanSummary">条目 {{ scanOf(row).entryCount }} · 数据库 {{ scanOf(row).dbFileCount }} · 日志 {{ scanOf(row).logFileCount }}</span>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="110" />
        <el-table-column prop="reviewedBy" label="审核人" width="110" />
      </el-table>
      <div class="hint">
        累计 {{ ov.onboarding?.total || 0 }} 份 · 待审核 {{ ov.onboarding?.pending || 0 }} · 已归档 {{ ov.onboarding?.archived || 0 }} ·
        扫描条目 {{ ov.onboarding?.scannedEntries || 0 }} · 数据库文件 {{ ov.onboarding?.scannedDbFiles || 0 }} ·
        日志文件 {{ ov.onboarding?.scannedLogFiles || 0 }} · 日志归档产物 {{ ov.logs?.archiveCount || 0 }} 份
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

const loading = ref(false)
const ov = ref({})
const totalRows = computed(() => Object.values(ov.value.database?.coreTableRows || {}).reduce((a, b) => a + Number(b || 0), 0))
const kpis = computed(() => [
  { label: '组织总数', value: ov.value.organizations?.total ?? '—', sub: `${ov.value.organizations?.regions || 0} 地区 / ${ov.value.organizations?.units || 0} 单位` },
  { label: '待审核', value: (ov.value.organizations?.pending || 0) + (ov.value.exports?.pending || 0) + (ov.value.onboarding?.pending || 0), sub: '组织 + 导出 + 入驻' },
  { label: '数据库', value: ov.value.database?.type || '—', sub: `${ov.value.database?.tableCount || 0} 张表` },
  { label: '导出可下载', value: ov.value.exports?.ready ?? '—', sub: `有效期 ${ov.value.exportTtlDays ?? 14} 天` },
  { label: '异步任务', value: ov.value.tasks?.total ?? '—', sub: `运行中 ${ov.value.tasks?.running || 0} / 失败 ${ov.value.tasks?.failed || 0}` },
  { label: '地区联赛', value: ov.value.organizations?.leagues ?? '—', sub: `入驻归档 ${ov.value.onboarding?.archived || 0}` }
])

const fmt = v => v ? String(v).replace('T', ' ').slice(0, 19) : '—'
const fmtSize = n => !n ? '0 B' : n < 1024 ? n + ' B' : n < 1048576 ? (n / 1024).toFixed(1) + ' KB' : (n / 1048576).toFixed(1) + ' MB'
const scanOf = row => { try { return JSON.parse(row.scanSummary || '{}') } catch { return {} } }
const uptime = s => {
  if (s == null) return '—'
  const d = Math.floor(s / 86400), h = Math.floor(s % 86400 / 3600), m = Math.floor(s % 3600 / 60)
  return `${d}天 ${h}小时 ${m}分`
}

async function load () {
  loading.value = true
  try { ov.value = await request.get('/saas/overview') }
  catch (e) { ElMessage.error(e.message || '加载服务器总览失败') }
  finally { loading.value = false }
}

let timer = null
onMounted(() => {
  load()
  timer = setInterval(() => {
    if ((ov.value.tasks?.running || 0) > 0 || (ov.value.tasks?.pending || 0) > 0) load()
  }, 5000)
})
onUnmounted(() => { if (timer) clearInterval(timer) })
</script>

<style scoped>
.overview { display: flex; flex-direction: column; gap: 12px; }
.bar { display: flex; align-items: center; gap: 10px; }
.bar .el-alert { flex: 1; }
.kpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px; }
.kpi { padding: 12px 14px; background: var(--bg-elevated); border: 1px solid var(--el-border-color-lighter); border-radius: 10px; }
.kpi-label { font-size: 12px; color: var(--text-muted); }
.kpi-value { font-size: 22px; font-weight: 700; margin: 4px 0; }
.kpi-sub { font-size: 12px; color: var(--text-muted); }
.pair { display: grid; grid-template-columns: repeat(auto-fit, minmax(420px, 1fr)); gap: 12px; }
.row-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 10px; }
.hint { margin-top: 8px; font-size: 12px; color: var(--text-muted); }
</style>
