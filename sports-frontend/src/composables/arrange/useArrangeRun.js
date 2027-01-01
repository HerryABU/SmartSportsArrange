import { ref, reactive, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import { downloadApi } from '@/utils/download'

/**
 * 编排执行域：编排配置（款型/AI 派遣/对抗轮数）、执行/预览、导出与款型持久化。
 */
export function useArrangeRun (deps = {}) {
const selectedEvent = deps.selectedEvent
const { refreshArrangement, loadRefereeAssignments } = deps
const dialogVisible = ref(false)
const arranging = ref(false)
const previewData = ref(null)

const arrangeConfig = reactive({
  grade: '',
  gender: 'M',
  lanes: 8,
  // 对抗重排次数：自检不通过时换随机种子重排的最大轮数（后端默认 5，可在 application.yml 调整）
  adversarialRounds: 5,
  ruleConfig: {
    preferDiffHeat: true,
    preferDiffLane: true,
    banSameClassSameLane: true,
    // 「自定义规则」款型：class=班级均衡（默认）；snake=蛇形排布。可在「分组款型」下拉里选择。
    styleRule: 'class'
  }
})

// 分组款型目录（后端拉取，动态渲染可选项；后端新增款型无需改前端）
const styleRules = ref([])
const styleRuleDesc = computed(
  () => styleRules.value.find(r => r.id === arrangeConfig.ruleConfig.styleRule)?.description || ''
)
async function loadArrangeStyles() {
  try {
    const rs = await request.get('/arrange/styles')
    styleRules.value = Array.isArray(rs) ? rs : (rs?.records || [])
    // 仅在目录非空且不含当前款型时回退默认（目录未就绪时不覆盖，避免冲掉服务端已保存的款型）
    if (styleRules.value.length && !styleRules.value.some(r => r.id === arrangeConfig.ruleConfig.styleRule)) {
      arrangeConfig.ruleConfig.styleRule = 'class'
    }
  } catch (e) {
    // 拉取失败时保底两款，避免下拉空白
    styleRules.value = [
      { id: 'class', label: '班级均衡', description: '同组不同班，组内按班级错开道次（默认）' },
      { id: 'snake', label: '蛇形排布', description: '按年级→班级排序后 S 形分散到各组' }
    ]
  }
}

// ---- AI 模式（道次编排）：切到「AI 派遣」款型，并如实告知模型是否就绪 ----
// 只换「谁先派」（模型给出的派遣优先级），分组/分道的既有规则不变，因此不会破坏硬约束校验。
const aiStyleReady = ref(false)
const aiStyleHint = computed(() => {
  if (arrangeConfig.ruleConfig.styleRule !== 'ai') return ''
  return aiStyleReady.value
    ? 'AI 派遣款型已生效：按模型输出的派遣优先级依次落位（模型不可用时自动回退成绩种子）'
    : 'AI 派遣款型已生效，但模型当前未就绪，本次编排将自动回退成绩种子'
})

async function refreshAiAvailability() {
  try {
    const st = (await request.get('/api/ai/status')) || {}
    const d = st?.data ?? st
    aiStyleReady.value = !!(d?.laneAdvisorAvailable || d?.models?.laneAdvisorAvailable || d?.models?.laneAdvisor?.loaded)
  } catch {
    aiStyleReady.value = false
  }
}

function useAiStyle() {
  arrangeConfig.ruleConfig.styleRule = 'ai'
  refreshAiAvailability()
  ElMessage.success('已切换为「AI 派遣」款型：点「开始编排」即按模型输出的派遣优先级排道')
}

/** 工具条「AI 模式」：切款型 + 打开既有编排弹窗（复用同一条编排链路，不另造流程） */
function useAiArrangeMode() {
  useAiStyle()
  showArrangeDialog()
}

// ----  款型持久化：记住上次选的款型 ----
// 已保存的编排规则快照（写回时合并，避免覆盖其它规则项——后端 saveArrangeRule 是整份替换）
let savedArrangeRule = null
async function persistArrangeStyle(id) {
  try {
    const base = savedArrangeRule || (await request.get('/system/arrange-rule')) || {}
    const body = { ...base, style_rule: id }
    await request.put('/system/arrange-rule', body)
    savedArrangeRule = body
  } catch (e) {
    console.error('保存  款型失败', e)
  }
}
watch(() => arrangeConfig.ruleConfig.styleRule, (id) => {
  if (!id) return
  if (savedArrangeRule && savedArrangeRule.style_rule === id) return // 与已保存一致，无需回写
  persistArrangeStyle(id)
})

/** 加载已保存的编排规则作为默认参数（含款型 style_rule —— 记住上次选的款型）；进入页面时调用一次 */
async function initArrangeRule () {
  try {
    const rule = await request.get('/system/arrange-rule')
    savedArrangeRule = rule || null
    if (rule && rule.soft_constraints) {
      const s = rule.soft_constraints
      if (s.prefer_diff_heat !== undefined) arrangeConfig.ruleConfig.preferDiffHeat = !!s.prefer_diff_heat
      if (s.prefer_diff_lane !== undefined) arrangeConfig.ruleConfig.preferDiffLane = !!s.prefer_diff_lane
      if (s.ban_same_class_same_lane !== undefined) arrangeConfig.ruleConfig.banSameClassSameLane = !!s.ban_same_class_same_lane
    }
    const savedStyle = rule.style_rule ?? rule.style_rule
    if (rule && savedStyle) arrangeConfig.ruleConfig.styleRule = String(savedStyle)
  } catch (e) {
    console.error('加载编排规则失败', e)
  }
}

const showArrangeDialog = () => {
  if (!selectedEvent.value) {
    ElMessage.warning('请先选择项目')
    return
  }
  dialogVisible.value = true
}

const executeArrange = async () => {
  arranging.value = true
  try {
    const result = await request.post(
      '/arrange/events/' + selectedEvent.value.id,
      {
        grade: arrangeConfig.grade,
        gender: arrangeConfig.gender,
        lanes: arrangeConfig.lanes,
        adversarialRounds: arrangeConfig.adversarialRounds,
        ruleConfig: arrangeConfig.ruleConfig
      }
    )
    await refreshArrangement()
    await loadRefereeAssignments()
    previewData.value = null
    dialogVisible.value = false
    const timeInfo = result.executionTimeMs != null
      ? '，耗时 ' + result.executionTimeMs + 'ms'
      : ''
    ElMessage.success('编排完成！共 ' + (result.statistics?.totalHeats || 0) + ' 组' + timeInfo)
    // 规则注入（形态一）：把命中情况如实反馈（规则已作为动态约束参与编排）
    if (result.ruleInjection && result.ruleInjection.hitCount > 0) {
      const ri = result.ruleInjection
      const msg = `规则注入：命中 ${ri.hitCount} 条（hard=${ri.hard}，medium=${ri.medium}，`
        + `soft=${ri.soft}，否决=${ri.veto ? '是' : '否'}）`
      if (ri.veto || ri.hard > 0) ElMessage.warning(msg)
      else ElMessage.info(msg)
    }
    // 编排后对抗式自检：后端已在校验不通过时自动重排，此处仅把结果反馈给操作者
    if (result.selfCheck) {
      if (result.selfCheck.valid) {
        if (result.selfCheck.rearrangeCount > 0) {
          ElMessage.info('对抗式自检通过：自动重排 ' + result.selfCheck.rearrangeCount + ' 次后满足全部硬约束')
        }
      } else {
        ElMessage.warning('自检仍发现 ' + (result.selfCheck.violations?.length || 0)
          + ' 处硬约束违反，请点击「自检」查看详情并人工处理')
      }
    }
  } catch (e) {
    ElMessage.error('编排失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  } finally {
    arranging.value = false
  }
}

const previewArrange = async () => {
  if (!selectedEvent.value) {
    ElMessage.warning('请先选择项目')
    return
  }
  try {
    const result = await request.post('/arrange/preview', {
      eventId: selectedEvent.value.id,
      grade: arrangeConfig.grade,
      gender: arrangeConfig.gender,
      lanes: arrangeConfig.lanes
    })
    previewData.value = result
    ElMessage.success('预览生成成功（未保存）')
  } catch (e) {
    ElMessage.error('预览失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  }
}

const exportSheet = async () => {
  if (!selectedEvent.value) { ElMessage.warning('请先选择项目'); return }
  try {
    await downloadApi('/arrange/events/' + selectedEvent.value.id + '/export', '编排道次.xlsx')
    ElMessage.success('导出成功')
  } catch (e) { ElMessage.error(e?.message || '导出失败，请重新登录后再试') }
}

  return {
    dialogVisible, arranging, previewData,
    arrangeConfig, styleRules, styleRuleDesc,
    aiStyleReady, aiStyleHint,
    loadArrangeStyles, refreshAiAvailability, useAiStyle, useAiArrangeMode,
    initArrangeRule, showArrangeDialog, executeArrange, previewArrange, exportSheet
  }
}
