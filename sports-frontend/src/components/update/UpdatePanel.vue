<template>
  <div class="update-panel">
    <el-alert
      v-if="info?.error"
      type="warning"
      :closable="false"
      show-icon
      :title="`无法连接 GitHub Release：${info.error}`"
      description="离线或网络受限时不影响系统使用，启动脚本与界面稍后可重试。"
      style="margin-bottom: 16px" />

    <el-card shadow="never" class="update-card">
      <template #header>
        <div class="card-header">
          <span>GitHub Release 自动更新</span>
          <div class="header-actions">
            <el-tag v-if="info?.updateAvailable" type="warning" effect="dark" size="small">发现新版本</el-tag>
            <el-tag v-else-if="!info?.error" type="success" effect="plain" size="small">已是最新</el-tag>
            <el-button :icon="Refresh" :loading="loading" @click="handleCheck(true)">检查更新</el-button>
          </div>
        </div>
      </template>

      <div v-loading="loading">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="当前运行版本">
            <strong>v{{ info?.currentVersion || '—' }}</strong>
          </el-descriptions-item>
          <el-descriptions-item label="GitHub 最新版本">
            <strong :class="info?.updateAvailable ? 'new-version' : ''">
              {{ info?.latestVersion ? 'v' + info.latestVersion : '—' }}
            </strong>
            <el-tag v-if="info?.prerelease" size="small" type="info" style="margin-left:8px">预发布</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="发布时间">{{ info?.publishedAt || '—' }}</el-descriptions-item>
          <el-descriptions-item label="更新包">
            {{ info?.assetName || '—' }}
            <span v-if="info?.assetSize" class="muted">（{{ formatSize(info.assetSize) }}）</span>
          </el-descriptions-item>
          <el-descriptions-item label="检查时间">{{ info?.checkedAt || '—' }}</el-descriptions-item>
          <el-descriptions-item label="更新来源">
            <a v-if="info?.releaseUrl" :href="info.releaseUrl" target="_blank" rel="noopener noreferrer" class="link">
              {{ info?.tagName || 'GitHub Release' }}
            </a>
            <span v-else>—</span>
          </el-descriptions-item>
        </el-descriptions>

        <div class="update-actions">
          <el-button
            v-if="info?.updateAvailable"
            type="primary"
            :icon="Download"
            :loading="downloading"
            :disabled="restarting"
            @click="handleDownload">
            {{ info?.staged ? '重新下载更新包' : '下载更新包' }}
          </el-button>
          <el-button
            v-if="info?.updateAvailable"
            type="success"
            :icon="Upload"
            :loading="installing"
            :disabled="!info?.staged || restarting"
            @click="handleApply">
            安装并自动重启
          </el-button>
          <span v-if="info?.staged" class="staged-hint">更新包已就绪：data/updates/{{ info?.assetName }}</span>
        </div>

        <el-alert
          v-if="restarting"
          type="info"
          :closable="false"
          show-icon
          :title="`正在安装 v${restartTarget} 并重启服务（${restartElapsed} 秒）`"
          description="服务重启期间页面暂时无法访问，新版本就绪后会自动提示，也可手动刷新浏览器。"
          style="margin-top: 16px" />

        <el-alert
          v-if="info?.releaseNotes"
          type="info"
          :closable="false"
          class="notes-alert"
          :title="`Release 说明 · ${info?.releaseName || info?.tagName || ''}`">
          <pre class="release-notes">{{ info.releaseNotes }}</pre>
        </el-alert>
      </div>
    </el-card>

    <el-card shadow="never" class="update-card" style="margin-top: 16px">
      <template #header><span>自动拉取设置</span></template>
      <div class="auto-row">
        <div>
          <div class="auto-title">启动时自动从 GitHub 拉取最新 Release</div>
          <div class="auto-desc">每次通过 start.ps1 / start.bat 启动时自动检查，发现更高版本则下载、备份旧 jar 并替换；网络异常不阻断启动。只升不降。</div>
        </div>
        <el-switch
          v-model="autoUpdate"
          :loading="configLoading"
          @change="toggleAutoUpdate" />
      </div>
      <div class="auto-desc" style="margin-top: 10px">
        开关保存在 <code>data/app-config.json</code> 的 <code>autoUpdate</code> 字段，可用 <code>.\start.ps1 -NoUpdate</code> 单次跳过。
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Download, Upload } from '@element-plus/icons-vue'
import { checkUpdate, downloadUpdate, applyUpdate, getAppRuntimeConfig, saveAppRuntimeConfig } from '@/api/update'
import { apiBase } from '@/utils/base'

const loading = ref(false)
const downloading = ref(false)
const installing = ref(false)
const restarting = ref(false)
const restartTarget = ref('')
const restartElapsed = ref(0)
const autoUpdate = ref(true)
const configLoading = ref(false)
const info = ref(null)

let pollTimer = null
let elapsedTimer = null

function formatSize(bytes) {
  const n = Number(bytes) || 0
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB'
  return (n / 1024 / 1024).toFixed(1) + ' MB'
}

async function handleCheck(force = false) {
  loading.value = true
  try {
    info.value = await checkUpdate(force)
  } catch (e) {
    info.value = { error: e?.message || '检查失败' }
  } finally {
    loading.value = false
  }
}

async function handleDownload() {
  downloading.value = true
  try {
    const res = await downloadUpdate()
    info.value = { ...(info.value || {}), ...(res || {}) }
    if (res?.ready) ElMessage.success(res.message || '更新包下载完成')
    else if (res?.error) ElMessage.warning(res.error)
  } catch (e) {
    ElMessage.error(e?.message || '下载失败')
  } finally {
    downloading.value = false
  }
}

async function handleApply() {
  try {
    await ElMessageBox.confirm(
      `即将安装 v${info.value?.latestVersion} 并自动重启服务。重启期间系统短暂不可用，旧版 jar 会备份到 data/updates/backup/。是否继续？`,
      '确认安装更新',
      { type: 'warning', confirmButtonText: '立即安装', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  installing.value = true
  try {
    const res = await applyUpdate()
    restartTarget.value = res?.targetVersion || info.value?.latestVersion || ''
    restarting.value = true
    restartElapsed.value = 0
    ElMessage.success(res?.message || '更新已开始')
    elapsedTimer = setInterval(() => { restartElapsed.value++ }, 1000)
    waitForRestart(restartTarget.value, 0)
  } catch (e) {
    ElMessage.error(e?.message || '安装失败')
  } finally {
    installing.value = false
  }
}

function waitForRestart(target, attempt) {
  pollTimer = setTimeout(async () => {
    try {
      const resp = await fetch(`${apiBase()}/system/health`, { cache: 'no-store' })
      if (resp.ok) {
        const body = await resp.json()
        const version = body?.data?.version
        if (version && (!target || version === target)) {
          clearInterval(elapsedTimer)
          restarting.value = false
          ElMessage.success(`已升级到 v${version}`)
          await handleCheck(true)
          return
        }
      }
    } catch {
      // 服务尚未起来，继续轮询
    }
    if (attempt >= 90) {
      clearInterval(elapsedTimer)
      restarting.value = false
      ElMessage.warning('重启等待超时，请手动刷新页面确认版本')
      return
    }
    waitForRestart(target, attempt + 1)
  }, 2000)
}

async function toggleAutoUpdate(val) {
  configLoading.value = true
  try {
    const cfg = await getAppRuntimeConfig()
    await saveAppRuntimeConfig({ ...(cfg || {}), autoUpdate: !!val })
    ElMessage.success(val ? '已开启启动时自动拉取更新' : '已关闭启动时自动拉取更新')
  } catch (e) {
    autoUpdate.value = !val
    ElMessage.error(e?.message || '保存设置失败')
  } finally {
    configLoading.value = false
  }
}

onMounted(async () => {
  await handleCheck(false)
  try {
    const cfg = await getAppRuntimeConfig()
    autoUpdate.value = cfg?.autoUpdate !== false
  } catch {
    // 配置读取失败时保留默认值
  }
})

onBeforeUnmount(() => {
  clearTimeout(pollTimer)
  clearInterval(elapsedTimer)
})
</script>

<style scoped>
.update-panel { padding: 0 2px; }
.update-card :deep(.el-card__header) { padding: 12px 18px; }
.card-header { display: flex; align-items: center; justify-content: space-between; gap: 12px; font-weight: 600; }
.header-actions { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.new-version { color: var(--accent-amber-text, #b45309); }
.muted { color: var(--text-muted, #808b9c); font-size: 12px; }
.link { color: var(--accent-blue-text, #2563eb); text-decoration: none; }
.link:hover { text-decoration: underline; }
.update-actions { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-top: 16px; }
.staged-hint { color: var(--accent-green-text, #047857); font-size: 12px; }
.notes-alert { margin-top: 16px; }
.release-notes {
  margin: 8px 0 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 12px;
  line-height: 1.6;
  max-height: 220px;
  overflow-y: auto;
  color: var(--text-secondary, #475569);
}
.auto-row { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.auto-title { font-weight: 600; color: var(--text-primary, #0f172a); }
.auto-desc { font-size: 12px; line-height: 1.6; color: var(--text-muted, #808b9c); margin-top: 4px; }
.auto-desc code { background: var(--bg-subtle, #f8fafc); padding: 1px 5px; border-radius: 4px; }
</style>
