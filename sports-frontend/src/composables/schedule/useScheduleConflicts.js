import { ref, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import { downloadApi } from '@/utils/download'

/**
 * 兼项冲突域：冲突检测/清单/导出、一键消解、兼项自动统计（名单与共现项目对）、
 * 取消冲突项目与行政时间保护弹窗开关。
 *
 * <p>依赖 {@code deps.items / arrangePayload / applyRunResult / fetchList}，
 * 与编排执行域共享同一套冲突判定口径。
 */
export function useScheduleConflicts (deps = {}) {
// ==================== B06/U05：兼项冲突检测 ====================
const conflictList = ref([])
const conflictSummary = ref(null)
const conflictLoading = ref(false)
const resolveLoading = ref(false)
const conflictPage = ref(1)
const conflictPageSize = ref(20)
const conflictPaged = computed(() => {
  const from = (conflictPage.value - 1) * conflictPageSize.value
  return conflictList.value.slice(from, from + conflictPageSize.value)
})

/** 把后端冲突条目摊平（eventA/eventB 是对象，表格需要可直接渲染的字段名） */
function normalizeConflicts(list) {
  return (list || []).map(c => ({
    ...c,
    eventAName: (c.eventA && c.eventA.name) || '',
    eventBName: (c.eventB && c.eventB.name) || ''
  }))
}

function applyConflicts(data) {
  conflictSummary.value = (data && data.summary) || null
  conflictList.value = normalizeConflicts(data && data.list)
  conflictPage.value = 1
}

async function loadConflicts() {
  conflictLoading.value = true
  try {
    const res = await request.get('/arrange/conflicts')
    applyConflicts(res || {})
    if (!conflictList.value.length) ElMessage.success('未检测到兼项冲突')
    else {
      const s = conflictSummary.value || {}
      const severe = s.blocker || 0
      const seq = s.sequenced || 0
      if (!severe && seq) ElMessage.info(`仅 ${seq} 处径田兼项可顺延（径赛优先、田赛后放），无需处理`)
      else ElMessage.warning(`检测到 ${conflictList.value.length} 处兼项冲突（严重 ${severe} / 可顺延 ${seq}），请按「调整建议」列处理`)
    }
  } catch (e) {
    console.error(e)
  } finally {
    conflictLoading.value = false
  }
}

async function exportConflicts() {
  try {
    await downloadApi('/arrange/conflicts/export', '兼项冲突清单.xlsx')
    ElMessage.success('导出成功')
  } catch (e) {
    ElMessage.error(e?.message || '导出失败，请重新登录后再试')
  }
}

// ==================== 一键消解兼项冲突 ====================
// 调用后端「无限轮重排」接口：以真实冲突口径反复扰动重排，直到归零或收敛到最低，完成后自动刷新冲突清单
async function resolveConflicts() {
  if (!deps.items.value.length) return
  resolveLoading.value = true
  try {
    const res = await request.post('/schedule/resolve-conflicts', deps.arrangePayload())
    deps.items.value = res.items || []
    deps.applyRunResult(res)
    // 消解后自动重新检测，刷新表格与计数（权威来源为后端 detectConflicts 同口径）
    await loadConflicts()
    const auto = res.autoArrange || null
    let autoTip = ''
    if (auto) {
      autoTip = `；已自动生成道次编排 ${auto.ok} 个（性别组）${auto.failed ? '，' + auto.failed + ' 个失败' : ''}`
    }
    const modeTag = deps.lastArrangeMode.value === 'rule' ? '【规则模式】' : '【优化模式】'
    const left = (conflictSummary.value && conflictSummary.value.total) || 0
    const severe = (conflictSummary.value && conflictSummary.value.blocker) || 0
    if (left === 0) {
      ElMessage.success(modeTag + '兼项冲突已消解至 0 处！' + autoTip)
    } else {
      ElMessage.warning(
        modeTag + `已尽可能优化，残余兼项冲突 ${left} 处（严重 ${severe}），已达当前配置下最低` + autoTip
      )
    }
  } catch (e) {
    if (e && e.message) ElMessage.error(e.message)
  } finally {
    resolveLoading.value = false
  }
}

// ==================== 兼项自动统计（兼项运动员名单 + 高频共现项目对） ====================
// 为什么是「自动」：兼项运动员是编排里的高风险人群，进编排页就该看见，
// 而不是等使用者点一次按钮；编排/审核变化后由各入口显式调用刷新。
const coPairs = ref([])
const coSummary = ref(null)
const coAthletes = ref([])
const coTab = ref('athletes')
const coKeyword = ref('')
const coPage = ref(1)
const coPageSize = ref(10)
const coLoading = ref(false)
let coReqSeq = 0

const coRatioText = computed(() => {
  const s = coSummary.value
  if (!s) return '0%'
  const pct = (s.multiRatio || 0) * 100
  return (pct >= 10 ? pct.toFixed(0) : pct.toFixed(1)) + '%'
})

const coFiltered = computed(() => {
  const kw = (coKeyword.value || '').trim().toLowerCase()
  if (!kw) return coAthletes.value
  return coAthletes.value.filter((a) =>
    [a.name, a.number, a.className, a.grade, a.eventNamesText]
      .some((v) => String(v || '').toLowerCase().includes(kw)))
})

const coPaged = computed(() => {
  const start = (coPage.value - 1) * coPageSize.value
  return coFiltered.value.slice(start, start + coPageSize.value)
})

/** 分布条百分比相对「全部参赛运动员」，最多兼项的一档总是接近 100% 之外的视觉比例 */
function distPercent (d) {
  const base = (coSummary.value && coSummary.value.athleteCount) || 0
  if (!base) return 0
  return Math.round((((d && d.count) || 0) * 1000) / base) / 10
}

/** auto=true 为自动加载（静默）；auto=false 为用户点「刷新」（可提示） */
async function loadCooccurrence (auto = true) {
  if (coLoading.value) return
  const seq = ++coReqSeq
  coLoading.value = true
  try {
    const res = await request.get('/arrange/multi-event', { params: { limit: 500 } })
    if (seq !== coReqSeq) return           // 并发请求只认最后一次结果
    coSummary.value = res || null
    coPairs.value = (res && res.pairs) || []
    coAthletes.value = (res && res.athletes) || []
    coPage.value = 1
    if (!auto && !coAthletes.value.length) ElMessage.info('当前没有兼项运动员（暂无兼项报名）')
  } catch (e) {
    console.error(e)
    if (seq === coReqSeq) coSummary.value = null
  } finally {
    if (seq === coReqSeq) coLoading.value = false
  }
}

function exportMultiEvent () {
  downloadApi('/arrange/multi-event/export', '兼项运动员统计.xlsx')
    .then(() => ElMessage.success('兼项运动员名单已导出'))
    .catch((e) => { if (e && e.message) ElMessage.error(e.message) })
}

// ==================== 取消冲突项目（消解兼项冲突） ====================
const showProtection = ref(false)
const showCancelDialog = ref(false)
const cancelStats = ref([])
const cancelLoading = ref(false)
const cancelStatLoading = ref(false)

function openCancelDialog() {
  showCancelDialog.value = true
  if (!cancelStats.value.length) loadCancelStats()
}

async function loadCancelStats() {
  cancelStatLoading.value = true
  try {
    const res = await request.get('/arrange/conflicts/statistics')
    cancelStats.value = (res && res.pairs) || []
  } catch (e) {
    console.error(e)
  } finally {
    cancelStatLoading.value = false
  }
}

/** 取消某项目（A/B）：把该项目在此事件对中的所有冲突运动员批量退报名+移出编排+通知班主任 */
async function cancelEvent(row, which) {
  const event = which === 'A' ? row.eventA : row.eventB
  const athletes = row.athletes || []
  if (!event || !event.id || !athletes.length) return
  try {
    await ElMessageBox.confirm(
      `将取消「${event.name}」项目，共 ${athletes.length} 名冲突运动员的报名，并同步移出编排、通知班主任。继续？`,
      '取消冲突项目', { type: 'warning', confirmButtonText: '确认取消', cancelButtonText: '再想想' })
  } catch { return }
  cancelLoading.value = true
  try {
    const items = athletes.map(a => ({ athleteId: a.athleteId, eventId: event.id }))
    const r = await request.post('/arrange/conflicts/cancel', { items, notifyTeacher: true })
    ElMessage.success(`已取消 ${r.cancelled} 条报名，通知 ${r.notifiedTeachers} 名班主任`)
    await loadCancelStats()
    await loadConflicts()
    await deps.fetchList()
    loadCooccurrence(true)          // 报名被取消，兼项统计要跟着变
  } catch (e) {
    if (e && e.message) ElMessage.error(e.message)
  } finally {
    cancelLoading.value = false
  }
}

async function exportClassConflicts() {
  try {
    await downloadApi('/arrange/conflicts/class-export', '兼项冲突统计表.xlsx')
    ElMessage.success('统计表已导出，可转交班主任')
  } catch (e) {
    ElMessage.error(e?.message || '导出失败')
  }
}

watch(coKeyword, () => { coPage.value = 1 })

  return {
    conflictList, conflictSummary, conflictLoading, resolveLoading,
    conflictPage, conflictPageSize, conflictPaged,
    applyConflicts, loadConflicts, exportConflicts, resolveConflicts,
    coPairs, coSummary, coAthletes, coTab, coKeyword, coPage, coPageSize, coLoading,
    coRatioText, coFiltered, coPaged, distPercent, loadCooccurrence, exportMultiEvent,
    showProtection, showCancelDialog, cancelStats, cancelLoading, cancelStatLoading,
    openCancelDialog, loadCancelStats, cancelEvent, exportClassConflicts
  }
}
