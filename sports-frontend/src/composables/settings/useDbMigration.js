import { ref, reactive, computed } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

/**
 * 数据库在线迁移向导（WordPress / Discuz 风格四步）状态与轮询逻辑。
 * 供 SettingsDatabaseMigration 面板使用；DOM 日志滚动由面板自行处理。
 */
export function useDbMigration () {
  let progressTimer = null
const currentDb = ref({})
const targetTypes = ref([])
const step = ref(0)
const targetForm = reactive({
  type: 'mysql', host: 'localhost', port: '3306',
  database: 'sports', username: 'root', password: '', file: './sports_meet.db'
})
const testing = ref(false)
const testResult = reactive({ ok: false, message: '' })
const startingMigration = ref(false)
const migrating = ref(false)
const migration = reactive({
  status: '', progress: 0, step: '', message: '', logs: [],
  rowsDone: 0, rowsTotal: 0, elapsedMs: 0, totalTables: 0
})

const rowProgressPercent = computed(() => {
  if (!migration.rowsTotal) return 0
  return Math.round(100 * (migration.rowsDone || 0) / migration.rowsTotal)
})

/** 毫秒 → mm:ss（超过一小时则 h:mm:ss） */
function formatDuration(ms) {
  const total = Math.max(0, Math.floor((ms || 0) / 1000))
  const h = Math.floor(total / 3600)
  const m = Math.floor((total % 3600) / 60)
  const s = total % 60
  const pad = (n) => String(n).padStart(2, '0')
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`
}

/** 按「已迁移行/总行数」与已用时线性外推剩余时间；样本不足时返回 null */
const etaMs = computed(() => {
  const done = migration.rowsDone || 0
  const total = migration.rowsTotal || 0
  const elapsed = migration.elapsedMs || 0
  if (!done || !total || done >= total || elapsed <= 0) return null
  return Math.round(elapsed * (total - done) / done)
})
const etaText = computed(() => {
  if (migration.status === 'completed') return '已完成'
  if (migration.status === 'failed') return '—'
  const ms = etaMs.value
  return ms == null ? '估算中…' : formatDuration(ms)
})

/** 选择目标库类型：在 MySQL ↔ PostgreSQL 间切换时同步默认端口，避免沿用上一个库的端口 */
function selectTargetType(type) {
  const prev = targetForm.type
  targetForm.type = type
  if (type === 'postgres' && (targetForm.port === '3306' || prev === 'mysql')) targetForm.port = '5432'
  if (type === 'mysql' && (targetForm.port === '5432' || prev === 'postgres')) targetForm.port = '3306'
  if (prev !== type) {
    if (type === 'mysql') { targetForm.database = 'sports'; targetForm.username = 'root' }
    else if (type === 'postgres') { targetForm.database = 'sports_meet'; targetForm.username = 'postgres' }
  }
}

async function fetchDbMigrationInfo() {
  try {
    const [cur, targets] = await Promise.all([
      request.get('/db-migration/current'),
      request.get('/db-migration/targets')
    ])
    currentDb.value = cur || {}
    targetTypes.value = targets || []
    if (targetTypes.value.length && !targetTypes.value.some(t => t.type === targetForm.type)) {
      targetForm.type = targetTypes.value[0].type
    }
  } catch (e) { console.error(e) }
}

async function doTestConnection() {
  testing.value = true
  try {
    const res = await request.post('/db-migration/test', { ...targetForm })
    testResult.ok = !!res.ok
    testResult.message = res.message || ''
    step.value = 2
  } catch (e) { console.error(e) } finally { testing.value = false }
}

async function startMigration() {
  startingMigration.value = true
  try {
    const res = await request.post('/db-migration/start', { ...targetForm })
    migrating.value = true
    migration.status = 'running'
    migration.progress = 0
    migration.rowsDone = 0
    migration.rowsTotal = 0
    migration.elapsedMs = 0
    migration.totalTables = 0
    migration.logs = []
    migration.message = ''
    pollProgress(res.taskId)
  } catch (e) { console.error(e) } finally { startingMigration.value = false }
}

function pollProgress(taskId) {
  if (progressTimer) clearInterval(progressTimer)
  progressTimer = setInterval(async () => {
    try {
      const res = await request.get('/db-migration/progress/' + taskId)
      migration.status = res.status
      migration.progress = res.progress || 0
      migration.step = res.step || ''
      migration.message = res.message || ''
      migration.logs = res.logs || []
      migration.rowsDone = res.rowsDone || 0
      migration.rowsTotal = res.rowsTotal || 0
      migration.elapsedMs = res.elapsedMs || 0
      migration.totalTables = res.totalTables || 0
      if (res.status === 'completed' || res.status === 'failed' || res.status === 'not_found') {
        clearInterval(progressTimer)
        progressTimer = null
        if (res.status === 'completed') ElMessage.success('数据库迁移完成，请重启应用切换连接')
        else if (res.status === 'failed') ElMessage.error('数据库迁移失败')
      }
    } catch (e) { /* 轮询失败忽略 */ }
  }, 1000)
}

  function stopPolling () {
    if (progressTimer) {
      clearInterval(progressTimer)
      progressTimer = null
    }
  }

  return {
    currentDb, targetTypes, step, targetForm, testing, testResult,
    startingMigration, migrating, migration,
    rowProgressPercent, formatDuration, etaText,
    selectTargetType, fetchDbMigrationInfo, doTestConnection, startMigration, stopPolling
  }
}
