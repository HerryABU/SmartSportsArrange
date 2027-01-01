import { ref, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

/** 积分规则（含报名限制）与编排规则（含裁判编排开关）的读写。 */
export function useRuleSettings () {
  const saving = ref(false)

const scoringForm = reactive({ '0':9,'1':7,'2':6,'3':5,'4':4,'5':3,'6':2,'7':1 })
const recordBonus = ref(5)
const participationPoints = ref(1)
const maxEventsPerAthlete = ref(3)
const maxAthletesPerEvent = ref(3)
const tieHandling = ref('same_rank')
const recordBonusEnabled = ref(false)
const participationEnabled = ref(false)
const relayMultiplier = ref(2)
const teamScoreType = ref('class')
const teamScoreSort = ref('total_score')

const arrangeRuleForm = reactive({
  // 「自定义规则」款型（class / snake / snakeSeed / ai / plan）：此处仅做整份回写时的保留，
  // 避免保存其它规则时被清掉；款型的选择入口在「道次编排」页（那里从 /api/arrange/styles
  // 动态拉取目录，新增款型无需改前端），选择后自动持久化到本配置。
  styleRule: 'class',
  soft: {
    prefer_diff_heat: true,
    prefer_diff_lane: true,
    ban_same_class_same_lane: true,
    scramble_across_classes: false,
    center_best_athletes: false,
    same_class_max_per_heat: 0
  },
  params: {
    max_attempts: 4,
    timeout_seconds: 30,
    optimization_rounds: 3
  }
})

async function saveScoring() {
  saving.value = true
  try {
    const rankScores = {}
    for (let i = 0; i < 8; i++) rankScores[String(i + 1)] = scoringForm[String(i)] || 0
    // 保存完整积分规则（scoring_rule）
    await request.put('/system/scoring-rule', {
      rank_scores: rankScores,
      tie_handling: tieHandling.value,
      record_bonus_enabled: recordBonusEnabled.value,
      record_bonus: recordBonus.value,
      participation_score_enabled: participationEnabled.value,
      participation_score: participationPoints.value,
      relay_multiplier: relayMultiplier.value,
      team_score_type: teamScoreType.value,
      team_score_sort: teamScoreSort.value
    })
    // 兼容旧配置（报名限制等独立 key）
    await request.put('/system/config/scoring', {
      scoringRules: { ...scoringForm },
      recordBonus: recordBonus.value,
      participationPoints: participationPoints.value,
      maxEventsPerAthlete: maxEventsPerAthlete.value,
      maxAthletesPerEvent: maxAthletesPerEvent.value
    })
    ElMessage.success('积分规则与报名限制保存成功')
  } catch (e) { console.error(e) }
  finally { saving.value = false }
}

// ---- 编排规则 ----
// 裁判编排开关（独立持久化，切换即保存）
const refereeArrangeEnabled = ref(true)
const refereeArrangeSaving = ref(false)
async function fetchRefereeArrangeEnabled() {
  try {
    const res = await request.get('/arrange/referee-arrange-enabled')
    refereeArrangeEnabled.value = res?.enabled !== false
  } catch (e) { /* 默认开启 */ }
}
async function saveRefereeArrange(val) {
  refereeArrangeSaving.value = true
  try {
    await request.put('/arrange/referee-arrange-enabled', { enabled: !!val })
    ElMessage.success(val ? '已启用裁判编排' : '已关闭裁判编排（编排不分配裁判）')
  } catch (e) {
    refereeArrangeEnabled.value = !val // 回滚
    ElMessage.error(e.response?.data?.message || e.message || '保存失败')
  } finally {
    refereeArrangeSaving.value = false
  }
}

async function fetchArrangeRule() {
  await fetchRefereeArrangeEnabled()
  try {
    const res = await request.get('/system/arrange-rule')
    if (res) {
      if (res.soft_constraints) Object.assign(arrangeRuleForm.soft, res.soft_constraints)
      if (res.algorithm_params) Object.assign(arrangeRuleForm.params, res.algorithm_params)
      const savedStyle = res.style_rule ?? res.style_rule
      if (savedStyle) arrangeRuleForm.styleRule = String(savedStyle)
    }
  } catch (e) { console.error(e) }
}
async function saveArrangeRule() {
  saving.value = true
  try {
    await request.put('/system/arrange-rule', {
      style_rule: arrangeRuleForm.styleRule,
      soft_constraints: { ...arrangeRuleForm.soft },
      algorithm_params: { ...arrangeRuleForm.params }
    })
    ElMessage.success('编排规则保存成功')
  } catch (e) { console.error(e) }
  finally { saving.value = false }
}

// ---- 积分规则（高级项）加载 ----
async function fetchScoringRule() {
  try {
    const res = await request.get('/system/scoring-rule')
    if (res) {
      if (res.rank_scores) {
        for (let i = 0; i < 8; i++) {
          const v = res.rank_scores[String(i + 1)]
          if (v !== undefined) scoringForm[String(i)] = Number(v)
        }
      }
      if (res.tie_handling) tieHandling.value = res.tie_handling
      if (res.record_bonus_enabled !== undefined) recordBonusEnabled.value = !!res.record_bonus_enabled
      if (res.record_bonus !== undefined) recordBonus.value = Number(res.record_bonus)
      if (res.participation_score_enabled !== undefined) participationEnabled.value = !!res.participation_score_enabled
      if (res.participation_score !== undefined) participationPoints.value = Number(res.participation_score)
      if (res.relay_multiplier !== undefined) relayMultiplier.value = Number(res.relay_multiplier)
      if (res.team_score_type) teamScoreType.value = res.team_score_type
      if (res.team_score_sort) teamScoreSort.value = res.team_score_sort
    }
  } catch (e) { console.error(e) }
}

  return {
    saving, scoringForm, recordBonus, participationPoints, maxEventsPerAthlete,
    maxAthletesPerEvent, tieHandling, recordBonusEnabled, participationEnabled,
    relayMultiplier, teamScoreType, teamScoreSort,
    arrangeRuleForm, refereeArrangeEnabled, refereeArrangeSaving,
    saveScoring, fetchScoringRule,
    fetchRefereeArrangeEnabled, saveRefereeArrange, fetchArrangeRule, saveArrangeRule
  }
}
