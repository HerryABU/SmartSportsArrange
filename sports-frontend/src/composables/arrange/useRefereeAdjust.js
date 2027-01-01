import { ref, computed } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

/**
 * 裁判域：组次裁判分配查看、手工调整（覆盖智能分配的自动结果）、全局裁判编排开关。
 */
export function useRefereeAdjust (deps = {}) {
const selectedEvent = deps.selectedEvent
const { refreshArrangement } = deps
// ===== 裁判分配（查看 + 手工调整） =====
const refereeAssignments = ref(null)   // { items:[{grade,gender,round,heat,referees:[{id,name}]}], refereesPerGroup }
const allReferees = ref([])             // 裁判池（/system/referees）
const refereeArrangeEnabled = ref(true) // 全局「裁判编排」开关（设置 → 编排规则）
const refereeDialogVisible = ref(false)
const refereeAdjusting = ref(false)
const refereeEditItems = ref([])        // 可编辑副本
// 是否需要裁判：项目设置了组次裁判数量 > 0
const needReferees = computed(() =>
  refereeAssignments.value && refereeAssignments.value.refereesPerGroup > 0
)

/** 拉取某项目全部组次裁判分配（含裁判数量配置） */
const loadRefereeAssignments = async () => {
  if (!selectedEvent.value) return
  try {
    refereeAssignments.value = await request.get('/arrange/events/' + selectedEvent.value.id + '/referees')
  } catch (e) {
    refereeAssignments.value = null
  }
}

/** 全局「裁判编排」开关（关闭时编排不分配裁判）；进入页面时调用一次 */
async function initRefereeFlag () {
  try {
    const flag = await request.get('/arrange/referee-arrange-enabled')
    refereeArrangeEnabled.value = flag?.enabled !== false
  } catch (e) {
    refereeArrangeEnabled.value = true
  }
}

// ==================== 裁判调整（手工覆盖智能编排的自动分配） ====================
/** 打开裁判调整对话框：拉取裁判池 + 当前分配，构建可编辑副本 */
const openRefereeDialog = async () => {
  if (!selectedEvent.value) { ElMessage.warning('请先选择项目'); return }
  refereeDialogVisible.value = true
  refereeAdjusting.value = false
  // 拉取裁判池（兼作专长提示）
  try {
    const list = await request.get('/system/referees')
    allReferees.value = Array.isArray(list) ? list : (list?.records || [])
  } catch (e) {
    allReferees.value = []
  }
  // 用当前分配初始化可编辑副本
  const items = (refereeAssignments.value && refereeAssignments.value.items) || []
  refereeEditItems.value = items.map(it => ({
    grade: it.grade,
    gender: it.gender,
    round: it.round,
    heat: it.heat,
    selectedIds: (it.referees || []).map(r => r.id)
  }))
}

/** 保存裁判调整：逐组次 PUT（仅在该项目下更新对应组次裁判） */
const saveRefereeAdjust = async () => {
  if (!selectedEvent.value) return
  refereeAdjusting.value = true
  try {
    let ok = 0
    for (const it of refereeEditItems.value) {
      await request.put('/arrange/events/' + selectedEvent.value.id + '/referees/heat', {
        grade: it.grade,
        gender: it.gender,
        round: it.round,
        heat: it.heat,
        refereeIds: it.selectedIds || []
      })
      ok++
    }
    ElMessage.success(`已更新 ${ok} 个组次的裁判安排`)
    refereeDialogVisible.value = false
    await loadRefereeAssignments()
    await refreshArrangement()
  } catch (e) {
    ElMessage.error('裁判调整失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  } finally {
    refereeAdjusting.value = false
  }
}

  return {
    refereeAssignments, allReferees, refereeArrangeEnabled, refereeDialogVisible,
    refereeAdjusting, refereeEditItems, needReferees,
    loadRefereeAssignments, openRefereeDialog, saveRefereeAdjust, initRefereeFlag
  }
}
