<template>
  <el-drawer v-model="drawerOpen" title="登录安全与登录日志" size="720px" destroy-on-close @open="load">
    <template #header>
      <div class="sec-head">
        <div>
          <div class="sec-title">登录安全与登录日志</div>
          <div class="sec-sub">JWT 仅存于 HttpOnly Cookie · 新浏览器/系统登录自动检测并告警</div>
        </div>
        <el-button :icon="Refresh" size="small" :loading="loading" @click="load">刷新</el-button>
      </div>
    </template>

    <div class="sec-body">
      <el-alert type="success" :closable="false" show-icon class="sec-notice">
        <template #title>当前采用 HttpOnly Cookie 认证，前端脚本无法读取令牌；登出、修改密码、禁用账号会立即撤销服务端会话。</template>
      </el-alert>

      <div class="stat-row">
        <div class="stat-card">
          <div class="stat-num">{{ records.length }}</div>
          <div class="stat-label">登录记录</div>
        </div>
        <div class="stat-card danger" :class="{ active: abnormalCount > 0 }">
          <div class="stat-num">{{ abnormalCount }}</div>
          <div class="stat-label">异常 / 风险</div>
        </div>
        <div class="stat-card">
          <div class="stat-num">{{ deviceCount }}</div>
          <div class="stat-label">已用设备环境</div>
        </div>
      </div>

      <div class="filter-row">
        <el-checkbox v-model="abnormalOnly" @change="load">仅看异常</el-checkbox>
        <el-checkbox v-if="isAdmin" v-model="allUsers" @change="load">查看全部用户</el-checkbox>
        <el-select v-model="limit" size="small" style="width:125px;margin-left:auto" @change="load">
          <el-option v-for="n in [50,100,200,500]" :key="n" :label="`最近 ${n} 条`" :value="n" />
        </el-select>
        <el-button size="small" :icon="Download" @click="exportCsv">导出 CSV</el-button>
      </div>

      <div v-loading="loading">
        <el-alert v-if="!loading && !records.length" type="info" :closable="false" title="暂无登录记录" />
        <el-collapse v-else v-model="expanded" accordion>
          <el-collapse-item v-for="r in records" :key="r.id" :name="r.id">
            <template #title>
              <div class="log-row">
                <span class="log-time">{{ formatTime(r.createdAt) }}</span>
                <el-tag size="small" :type="statusTag(r.status)">{{ statusText(r.status) }}</el-tag>
                <span v-if="isAdmin || allUsers" class="log-user">{{ r.username || '—' }}</span>
                <span class="log-env">{{ r.browser }} / {{ r.os }}</span>
                <el-tag v-if="r.isAbnormal" size="small" type="danger" effect="dark">异常</el-tag>
                <el-tag v-else-if="r.riskLevel === 'LOW'" size="small" type="success" effect="plain">正常</el-tag>
              </div>
            </template>
            <div class="log-detail">
              <div><span>来源 IP</span><b>{{ r.ip || '—' }}</b></div>
              <div><span>设备形态</span><b>{{ r.device || '—' }}</b></div>
              <div><span>设备指纹</span><b class="mono">{{ r.deviceFingerprint || '—' }}</b></div>
              <div><span>风险等级</span><b>{{ r.riskLevel || 'LOW' }}</b></div>
              <div><span>会话状态</span><b>{{ r.revoked ? '已撤销' : '有效' }}</b></div>
              <div><span>登出时间</span><b>{{ r.loggedOutAt ? formatTime(r.loggedOutAt) : '—' }}</b></div>
              <div class="reason-line" v-if="r.anomalyReason">
                <span>判定说明</span><b>{{ r.anomalyReason }}</b>
              </div>
            </div>
          </el-collapse-item>
        </el-collapse>
      </div>
    </div>
  </el-drawer>
</template>

<script setup>
import { ref, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Download } from '@element-plus/icons-vue'
import request from '@/utils/request'
import { useAuthStore } from '@/stores/auth'

const props = defineProps({ modelValue: Boolean })
const emit = defineEmits(['update:modelValue'])
const authStore = useAuthStore()
const isAdmin = computed(() => authStore.isAdmin)

const drawerOpen = computed({
  get: () => props.modelValue,
  set: v => emit('update:modelValue', v)
})

const records = ref([])
const loading = ref(false)
const abnormalOnly = ref(false)
const allUsers = ref(false)
const limit = ref(100)
const expanded = ref([])

const abnormalCount = computed(() => records.value.filter(r => r.isAbnormal).length)
const deviceCount = computed(() => new Set(records.value.map(r => r.deviceFingerprint).filter(Boolean)).size)

async function load() {
  loading.value = true
  try {
    const res = await request.get('/auth/login-logs', {
      params: {
        limit: limit.value,
        abnormalOnly: abnormalOnly.value ? 'true' : 'false',
        all: allUsers.value ? 'true' : 'false'
      }
    })
    records.value = Array.isArray(res?.records) ? res.records : []
  } catch {
    ElMessage.error('加载登录日志失败')
  } finally {
    loading.value = false
  }
}

function statusText(s) {
  return { SUCCESS: '登录成功', FAILED: '登录失败', REFRESH: '令牌刷新', LOGOUT: '已登出' }[s] || s || '—'
}
function statusTag(s) {
  if (s === 'FAILED') return 'danger'
  if (s === 'REFRESH') return 'info'
  return 'success'
}
function formatTime(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').slice(0, 19)
}
function exportCsv() {
  if (!records.value.length) { ElMessage.warning('暂无可导出的记录'); return }
  const head = ['时间', '用户名', '结果', 'IP', '浏览器', '系统', '设备', '风险', '异常说明']
  const esc = v => `"${String(v ?? '').replace(/"/g, '""')}"`
  const lines = [head.map(esc).join(',')].concat(
    records.value.map(r => [
      formatTime(r.createdAt), r.username, statusText(r.status), r.ip, r.browser,
      r.os, r.device, r.riskLevel, r.anomalyReason
    ].map(esc).join(','))
  )
  const blob = new Blob(['\ufeff' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `login_security_${Date.now()}.csv`
  a.click()
  URL.revokeObjectURL(url)
}
</script>

<style scoped>
.sec-head { display: flex; align-items: center; justify-content: space-between; width: 100%; gap: 12px; }
.sec-title { font-size: 16px; font-weight: 600; color: var(--text-primary, #1e293b); }
.sec-sub { font-size: 12px; color: var(--text-secondary, #64748b); margin-top: 2px; }
.sec-body { padding: 0 4px; }
.sec-notice { margin-bottom: 14px; }
.stat-row { display: flex; gap: 10px; margin-bottom: 14px; }
.stat-card { flex: 1; padding: 12px 14px; border: 1px solid var(--border-color, #e2e8f0); border-radius: 10px; background: var(--bg-subtle, #f8fafc); }
.stat-card.danger.active { border-color: #fca5a5; background: rgba(239,68,68,.08); }
.stat-num { font-size: 22px; font-weight: 700; color: var(--text-primary, #1e293b); }
.stat-card.danger.active .stat-num { color: #dc2626; }
.stat-label { font-size: 12px; color: var(--text-secondary, #64748b); margin-top: 2px; }
.filter-row { display: flex; align-items: center; gap: 14px; flex-wrap: wrap; margin-bottom: 12px; }
.log-row { display: flex; align-items: center; gap: 8px; width: 100%; min-width: 0; flex-wrap: wrap; }
.log-time { font-size: 12px; color: var(--text-secondary, #64748b); font-variant-numeric: tabular-nums; }
.log-user { font-weight: 600; font-size: 13px; }
.log-env { font-size: 12px; color: var(--text-secondary, #64748b); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.log-detail { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px 16px; padding: 6px 12px 4px; font-size: 12px; }
.log-detail > div { display: flex; gap: 8px; }
.log-detail span { color: var(--text-secondary, #64748b); min-width: 62px; }
.log-detail b { font-weight: 500; word-break: break-all; }
.log-detail .reason-line { grid-column: 1 / -1; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
@media (max-width: 640px) {
  .log-detail { grid-template-columns: 1fr; }
  .filter-row { gap: 8px; }
}
</style>
