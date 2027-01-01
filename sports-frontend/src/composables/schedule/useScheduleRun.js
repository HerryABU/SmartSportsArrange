import { ref, reactive, computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import axios from 'axios'
import request from '@/utils/request'
import { apiBase } from '@/utils/base'

/**
 * 赛程编排执行域：异步编排提交与进度轮询、规则参数、规划预演、
 * 可解性诊断与算法组合（精修链/MoE）可观测性。
 *
 * <p>依赖 {@code deps.meetForm}（参数域）与 {@code deps.items / applyConflicts /
 * conflictSummary / loadCooccurrence}（列表与冲突域），本域自身不持有赛程行数据。
 */
export function useScheduleRun (deps = {}) {
  const arranging = ref(false)
// ==================== 编排进度（异步提交 + 轮询） ====================
// 为什么需要：编排要走「构造启发式 → 算法组合波次 → GA/LNS/MNSA/ALNS/Fix-opt 精修链 →
// 对抗式自检」，真实学校规模下是秒级到十秒级的阻塞操作。同步等待既会撞 axios 的 30s 超时，
// 也让操作者只能盯着一个转圈图标、无从判断「在算」还是「卡死」。
const arrangeProgress = ref({ active: false, percent: 0, stage: '', message: '' })
const lastFeasibility = ref(null)     // 可解性诊断（编排响应里的 algorithmPortfolio.feasibility）
let progressTimer = null
let progressAbort = false

function stopProgressPolling () {
  if (progressTimer) {
    clearInterval(progressTimer)
    progressTimer = null
  }
}

/**
 * 进度查询刻意走原生 axios：绕开全局请求拦截器的 ElMessage 弹窗。
 * 轮询是高频后台请求，偶发失败（网络抖动/后端重启）不该连弹多条错误提示打扰操作者。
 */
async function fetchArrangeProgress (taskId) {
  const { data } = await axios.get(apiBase() + '/schedule/progress/' + taskId, {
    withCredentials: true,
    headers: { 'X-Requested-With': 'XMLHttpRequest' }
  })
  return data && data.data !== undefined ? data.data : data
}

function pollArrangeProgress (taskId) {
  return new Promise((resolve, reject) => {
    let misses = 0
    progressTimer = setInterval(async () => {
      if (progressAbort) {
        stopProgressPolling()
        reject(new Error('已取消编排'))
        return
      }
      try {
        const p = await fetchArrangeProgress(taskId)
        misses = 0
        arrangeProgress.value = {
          active: !p.done && !p.failed,
          percent: p.percent || 0,
          stage: p.stage || '',
          message: p.message || ''
        }
        if (p.done) {
          stopProgressPolling()
          resolve(p.result || {})
        } else if (p.failed) {
          stopProgressPolling()
          reject(new Error(p.error || '编排失败'))
        }
      } catch (e) {
        // 单次轮询失败不致命；连续多次才判定任务失联（避免网络抖动误报）
        if (++misses >= 5) {
          stopProgressPolling()
          reject(e)
        }
      }
    }, 500)
  })
}

/** 可解性冲突类型 → 中文标签（与后端 report.py / ScheduleFeasibilityService 的 type 对齐）。 */
function conflictKindLabel (type) {
  return ({
    capacity_shortfall: '容量缺口',
    oversized_unit: '超大单元',
    clique_exceeds_periods: '结构性不可解（团超时段）',
    athlete_clash: '兼项无法错开',
    athlete_clash_summary: '兼项无法错开（汇总）'
  })[type] || type
}

/** 把建议动作汇总成一句话（同类合并、去重）。 */
function actionSummary (actions) {
  const kinds = new Set()
  let needDays = null
  let lanes = new Set()
  let cancels = 0
  ;(actions || []).forEach(a => {
    if (a.action === 'extend_days') {
      kinds.add('延长天数')
      if (a.needDays && (!needDays || a.needDays > needDays)) needDays = a.needDays
    } else if (a.action === 'add_lanes') {
      kinds.add('增加场地/并发位')
      if (a.scope) lanes.add(a.scope)
    } else if (a.action === 'cancel_entry') {
      cancels++
    }
  })
  const parts = []
  if (kinds.has('延长天数')) parts.push(`延长至 ${needDays || '?'} 天`)
  if (kinds.has('增加场地/并发位')) parts.push(`为${[...lanes].join('/') || '紧张池'}增加场地或并发位`)
  if (cancels) parts.push(`取消 ${cancels} 名运动员的最优冲突项报名（交班主任确认）`)
  return parts.join('；') || '人工调整'
}


// U39/B36：编排模式（rule=规则模式，确定性毫秒级；optimize=优化模式，Timefold+GA+LNS）。
// 记忆到 localStorage：用户上次的选择在下次登录后保持，避免误用不期望的模式
const arrangeMode = ref(localStorage.getItem('spt.arrangeMode') || 'optimize')
// AI 模式可用性：由后端 /api/ai/status 的聚合开关 aiAvailable 决定。
// 源码包不含 *.onnx 时为 false → AI 模式置灰；探测失败一律按不可用处理（保守，避免灰条点了报错）。
const aiAvailable = ref(false)
async function loadAiAvailability() {
  try {
    const st = (await request.get('/api/ai/status')) || {}
    const d = st?.data ?? st
    aiAvailable.value = !!d?.aiAvailable
  } catch {
    aiAvailable.value = false
  }
  // 上次若选了 AI 模式，但本次环境无模型 → 自动回退优化模式，避免进来就卡在灰色 AI 上
  if (!aiAvailable.value && arrangeMode.value === 'ai') {
    arrangeMode.value = 'optimize'
    localStorage.setItem('spt.arrangeMode', 'optimize')
  }
}

// ---------------------------------------------------------------------------
// 规划层预演：秒级回答「排不排得下、卡在哪」，**只读不落库**
// 后端 /api/schedule/plan 走确定性启发 + 前向剪枝 + 局部回退，
// 返回 unmatched/violations/diagnostics 三组信息：
//   · unplaced    —— 排不下（容量/兼项约束导致），是「客观差多少」
//   · violations  —— 非法落位（超容/兼项撞），**必须恒为 0**；非 0 即是缺陷
//   · diagnostics —— 节点扩展数/回退/修复/重启，把「排不出来」变成可定位的数字
// ---------------------------------------------------------------------------
const planDialog = ref(false)
const planResult = ref(null)
const planLoading = ref(false)
// 规划器参数。默认值与后端 DEFAULT_MAX_BACKTRACKS / maxRestarts 保持一致，
// 前端不传时后端走同一套默认，所以「不改也能跑，改了立刻生效」。
const planOpts = reactive({ maxBacktracks: 20000, maxRestarts: 3 })

async function doPlanPreview () {
  planLoading.value = true
  try {
    // 与编排同构的配置 + 规划器专有参数（后者仅预演端点消费）
    const res = await request.post('/schedule/plan', {
      ...arrangePayload(),
      maxBacktracks: planOpts.maxBacktracks,
      maxRestarts: planOpts.maxRestarts
    })
    planResult.value = res
    planDialog.value = true
    if (!res.feasible) {
      ElMessage.warning(`预演未完全排下：${res.unplaced || 0} 个单元排不下`)
    } else {
      ElMessage.success(`预演可行（${res.assignment?.length || 0} 个单元，耗时 ${res.elapsedMs}ms）`)
    }
  } catch (e) {
    ElMessage.error('规划预演失败：' + (e?.message || e))
  } finally {
    planLoading.value = false
  }
}

/**
 * 一键采纳「给某天多配容量」的建议。
 *
 * ⚠️ 只改本地表单，**不自动保存**：日程配置里还有别的字段（时段、场地、项目顺序…），
 * 静默落库会覆盖用户正在编辑的内容。保存必须是用户显式动作。
 * 用「追加」而不是「赋值」：用户可能已经手工加过，再点一次应当是累加。
 */
function applyExtraMinutes(day, minutes) {
  const idx = Number(day)
  const dc = deps.meetForm.dayConfigs[idx]
  if (!dc) {
    ElMessage.warning(`日程配置里没有第 ${idx + 1} 天，请先打开配置新增该天`)
    return
  }
  dc.extraMinutes = Number(dc.extraMinutes || 0) + Number(minutes || 0)
  ElMessage.success(`已给第 ${idx + 1} 天追加 ${minutes} 分钟容量，保存配置后重新预演即生效`)
}

// 规则编排参数（竞品式「参数配置 → 生成结果」）：全部真实进入后端 RuleScheduleConfig
const showRuleParams = ref(false)
const ruleDecisionsOpen = ref([])
const ruleParams = reactive({
  ruleLanePolicy: 'registration',
  ruleAdvanceCount: 8,
  ruleConflictBufferMinutes: 15,
  ruleConflictCheckEnabled: true,
  spreadSharedAcrossDays: false
})
try {
  const saved = JSON.parse(localStorage.getItem('spt.ruleParams') || 'null')
  if (saved && typeof saved === 'object') Object.assign(ruleParams, saved)
} catch (e) {}
watch(ruleParams, v => localStorage.setItem('spt.ruleParams', JSON.stringify(v)), { deep: true })
// 打开参数抽屉时同步一次日程配置里的兼项缓冲（回调在 setup 完成后才触发，避免 TDZ）
watch(showRuleParams, v => {
  if (v && deps.meetForm.conflictBufferMinutes != null && !Number.isNaN(Number(deps.meetForm.conflictBufferMinutes))) {
    ruleParams.ruleConflictBufferMinutes = Number(deps.meetForm.conflictBufferMinutes)
  }
})

function arrangePayload() {
  const payload = {
    mode: arrangeMode.value,
    ruleConflictBufferMinutes: deps.meetForm.conflictBufferMinutes,
    aiAdversarialRounds: deps.meetForm.aiAdversarialRounds,
  }
  if (arrangeMode.value === 'rule') {
    Object.assign(payload, {
      ruleLanePolicy: ruleParams.ruleLanePolicy,
      ruleAdvanceCount: ruleParams.ruleAdvanceCount,
      ruleConflictBufferMinutes: ruleParams.ruleConflictBufferMinutes,
      ruleConflictCheckEnabled: ruleParams.ruleConflictCheckEnabled,
      spreadSharedAcrossDays: ruleParams.spreadSharedAcrossDays
    })
  }
  return payload
}
function onArrangeModeChange() {
  localStorage.setItem('spt.arrangeMode', arrangeMode.value)
}
// 最近一次编排的模式回显（来自后端结果，防止前后端认知漂移）
const lastArrangeMode = ref('')
// 最近一次 AI 模式的自对抗自检报告（来自后端 aiReport，若模型不可用则为空）
const lastAiReport = ref(null)
// 本次编排实际生效的模式（后端回显），用于 AI 报告的条件展示
const lastMode = computed(() => lastArrangeMode.value || '')
/** 模式 → 中文名（三态：rule / optimize / ai） */
function modeLabel(m) {
  return m === 'rule' ? '规则模式' : (m === 'ai' ? 'AI 模式' : '优化模式')
}
// 最近一次规则编排的观测信息（algorithmPortfolio.rule）
const lastRuleInfo = ref(null)

// ==================== 算法详情（精修链可观测性）====================
// 编排结果里的 algorithmPortfolio 全量。后端在这个对象里给出「精修链到底跑了没有」：
// ga / lns / mnsa / alns / fixopt 各自的回执文案与分数变化。
// 前端此前只取 .rule 与 .aiReport 两处，精修链的观测数据**全部被丢弃**——而这条链曾因
// 调参在构造期被读成 0（Spring 的 @Value 是字段注入，晚于构造器）而在生产环境整轮没跑，
// 页面上却看不出任何异常。这里如实回显：有键=该环跑了，无键=该环未启用。
const lastPortfolio = ref(null)
const algoDialog = ref(false)

/** 精修链五环：名称 / 作用 / 后端回执 / 分数变化。名称用语义名，不用 L1/L2/L3 这类内部代号。 */
const refineChain = computed(() => {
  const p = lastPortfolio.value || {}
  return [
    { key: 'ga', name: '遗传算法', desc: '种群 + 交叉 + 变异，让好解之间繁殖', text: p.ga, score: p.gaScore },
    { key: 'lns', name: '大邻域搜索', desc: '破坏一块 → 只重建这一块 → 只接受更优', text: p.lns, score: p.lnsScore },
    { key: 'mnsa', name: '多邻域退火', desc: '六种邻域移动 + UCB1 自适应 + 退火接受', text: p.mnsa, score: p.mnsaScore },
    { key: 'alns', name: '自适应大邻域', desc: '四种破坏算子按实际收益由老虎机切换', text: p.alns, score: p.alnsScore },
    { key: 'fixopt', name: '冲突切片精修', desc: '冻结其余，只对兼项冲突连通分量精确重排', text: p.fixopt, score: p.fixoptScore }
  ]
})

/** 已启用的环数（后端有回执即视为跑了） */
const refineChainOn = computed(() => refineChain.value.filter(s => !!s.text).length)

/** 实例特征（后端 AlgorithmPortfolio.extract 的产物）→ 可渲染的键值行 */
const portfolioFeatures = computed(() => {
  const f = (lastPortfolio.value && lastPortfolio.value.features) || null
  if (!f || typeof f !== 'object') return []
  return Object.keys(f).map(k => ({ key: k, value: f[k] }))
})

/** 真实冲突精修（把「评估口径 ≡ 交付口径」后的真实残余冲突）→ 可渲染的行 */
const realRefine = computed(() => (lastPortfolio.value && lastPortfolio.value.realConflictRefine) || null)

/** 主 MoE 的介入情况（是否真的用它给出的优先级重排了求解初始顺序） */
const primaryMoe = computed(() => (lastPortfolio.value && lastPortfolio.value.primaryMoe) || null)

/** 数值/字符串统一格式化（分数变化形如 "12.5 → 11.8"） */
function fmtCell(v) {
  if (v === null || v === undefined || v === '') return '—'
  return typeof v === 'number' ? String(Math.round(v * 10000) / 10000) : String(v)
}

// ==================== 一键编排（赛程 + 自动道次） ====================
// U39/B36：带上编排模式——rule=规则模式（确定性、毫秒级、可复现）；optimize=优化模式；ai=AI 模式
async function doAutoSchedule() {
  arranging.value = true
  progressAbort = false
  lastFeasibility.value = null
  arrangeProgress.value = { active: true, percent: 0, stage: '提交', message: '正在提交编排任务…' }
  try {
    // 异步提交 + 轮询进度：编排链路长（求解 → 精修 → 自检），同步等待会撞前端 30s 超时
    const submitted = await request.post('/schedule/auto/async', arrangePayload())
    const taskId = submitted && submitted.taskId
    if (!taskId) throw new Error('未能获取编排任务号')
    const res = await pollArrangeProgress(taskId)
    deps.items.value = res.items || []
    // 模式回显（以服务端为准）
    lastArrangeMode.value = res.mode || arrangeMode.value
    lastRuleInfo.value = res.algorithmPortfolio?.rule || null
    lastAiReport.value = res.aiReport || res.algorithmPortfolio?.aiReport || null
    // 算法组合观测全量留存（精修链有没有跑、跑了有没有改进，看这一份）
    lastPortfolio.value = res.algorithmPortfolio || null
    // B06/U05：编排响应本身已带 conflicts，直接用，省一次往返
    deps.applyConflicts({ summary: null, list: res.conflicts })
    if (res.conflicts) {
      const severe = res.conflicts.filter(c => c.severity === '严重').length
      deps.conflictSummary.value = {
        total: res.conflicts.length, blocker: severe, warn: res.conflicts.length - severe,
        athleteCount: new Set(res.conflicts.map(c => c.athleteId)).size, bufferMinutes: 15
      }
    }
    const auto = res.autoArrange || null
    let autoTip = ''
    if (auto) {
      autoTip = `；已自动生成道次编排 ${auto.ok} 个（性别组）${auto.failed ? '，' + auto.failed + ' 个失败' : ''}`
    }
    const modeTag = lastArrangeMode.value === 'rule' ? '【规则模式】' : '【优化模式】'
    let ruleTip = ''
    if (lastArrangeMode.value === 'rule' && lastRuleInfo.value) {
      ruleTip = `（耗时 ${lastRuleInfo.value.elapsedMillis}ms` +
        (lastRuleInfo.value.unplaced > 0 ? `，${lastRuleInfo.value.unplaced} 个单元排不下已告警` : '') + '）'
    }
    const dayTip = res.estimatedDays ? `（自动推算需 ${res.estimatedDays} 天）` : ''
    if (res.warnings && res.warnings.length) {
      ElMessage.warning(modeTag + '编排完成，但有 ' + res.warnings.length + ' 条提示：' + res.warnings[0] + autoTip + ruleTip + dayTip)
    } else {
      ElMessage.success(modeTag + '赛程编排完成！共 ' + (res.total || 0) + ' 个单元' + autoTip + ruleTip + dayTip)
    }
    if (auto && auto.fails && auto.fails.length) console.warn('自动道次失败明细', auto.fails)

    // 编排/道次落库后，兼项运动员名单可能随之变化（自动排道会补齐此前未编排的项目），刷新一次
    deps.loadCooccurrence(true)

    // 可解性诊断：编排完成 ≠ 排得下。响应里带 feasibility 时把结论落在页面上，
    // 让操作者当场看到「哪些排不下、为什么、怎么办」，而不是只看到一句「编排完成」。
    const feas = res.algorithmPortfolio?.feasibility || null
    lastFeasibility.value = feas
    if (feas && !feas.feasible) {
      const s = feas.summary || {}
      const first = (feas.conflicts || [])[0]
      ElMessage.warning('可解性诊断：' + (s.placed || 0) + '/' + (s.tasks || 0) + ' 个组次可排，'
        + (s.unplaced || 0) + ' 个排不下' + (first ? '（' + conflictKindLabel(first.type) + '）' : ''))
    }
  } catch (e) {
    if (e && e.message) ElMessage.error(e.message)
  } finally {
    stopProgressPolling()
    arranging.value = false
    arrangeProgress.value = { active: false, percent: 0, stage: '', message: '' }
  }
}

async function clearAll() {
  try {
    await ElMessageBox.confirm(
      '确定清空全部项目赛程吗？道次编排（含裁判分配与预留空位）将一并清空，需重新编排。',
      '确认清空', { type: 'warning' })
    await request.delete('/schedule')
    deps.items.value = []
    ElMessage.success('赛程与道次编排已清空')
  } catch (e) {
    if (e !== 'cancel') console.error(e)
  }
}

  /** 供冲突域「一键消解」回写最近一次编排的模式与算法观测 */
  function applyRunResult (res) {
    lastArrangeMode.value = res.mode || arrangeMode.value
    lastRuleInfo.value = res.algorithmPortfolio?.rule || null
    lastAiReport.value = res.aiReport || res.algorithmPortfolio?.aiReport || null
    lastPortfolio.value = res.algorithmPortfolio || null
  }

  return {
    arranging, arrangeProgress, lastFeasibility,
    arrangeMode, aiAvailable, loadAiAvailability, onArrangeModeChange,
    showRuleParams, ruleDecisionsOpen, ruleParams, arrangePayload,
    lastArrangeMode, lastAiReport, lastMode, modeLabel, lastRuleInfo,
    lastPortfolio, algoDialog, refineChain, refineChainOn,
    portfolioFeatures, realRefine, primaryMoe, fmtCell,
    conflictKindLabel, actionSummary,
    planDialog, planResult, planLoading, planOpts, doPlanPreview, applyExtraMinutes,
    doAutoSchedule, applyRunResult, clearAll,
    stopProgressPolling
  }
}
