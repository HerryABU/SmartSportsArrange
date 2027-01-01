import { ref, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'

/**
 * 道次编排数据域：编排结果（赛次/组次/统计）、赛次切换、锁定道次、清空与回滚。
 * deps.previewData / deps.qualifiers 由执行域与预赛域装配后注入（清空编排时一并复位）。
 */
export function useArrangeData (deps = {}) {
const selectedEvent = deps.selectedEvent
const heats = ref([])
const statistics = ref(null)
const mobileDrawer = ref(false)

const isFieldEvent = computed(() => !!selectedEvent.value && selectedEvent.value.isTrack === false)

// ===== 预赛淘汰 =====
const roundsData = ref([])
const activeRound = ref('final')
const prelimGrade = ref('')
const prelimGender = ref('M')
const prelimWorking = ref(false)
const autoOrderBook = ref(false)
const prelimAdvance = ref(8)
const qualifiers = ref([])
const prelimTimeMap = reactive({})
const prelimEnabled = computed(() =>
  selectedEvent.value && selectedEvent.value.isTrack !== false && selectedEvent.value.needHeats !== false
)
const prelimHeats = computed(() => {
  const r = roundsData.value.find(x => x.round === 'preliminary')
  return (r && r.heats) || []
})

const applyActiveRound = () => {
  const r = roundsData.value.find(x => x.round === activeRound.value)
  if (r) {
    heats.value = r.heats || []
    statistics.value = r.statistics || null
  }
}

/** 拉取编排结果并解析 rounds（兼容旧数据：单一赛次无 rounds） */
const refreshArrangement = async () => {
  try {
    const result = await request.get('/arrange/events/' + selectedEvent.value.id)
    roundsData.value = result.rounds || []
    if (result.rounds && result.rounds.length) {
      // 默认展示决赛
      const def = result.rounds.find(r => r.round === 'final') || result.rounds[result.rounds.length - 1]
      activeRound.value = def.round
      heats.value = def.heats || []
      statistics.value = def.statistics || null
      arranged.value = heats.value.length > 0
    } else if (result.heats && result.heats.length) {
      roundsData.value = [{ round: 'final', heats: result.heats, statistics: result.statistics || null }]
      heats.value = result.heats
      statistics.value = result.statistics || null
      arranged.value = true
    } else {
      roundsData.value = []
      heats.value = []
      statistics.value = null
      arranged.value = false
    }
  } catch (e) {
    roundsData.value = []
    heats.value = []
    statistics.value = null
    arranged.value = false
  }
}

/**
 * U12/B18：锁定 / 解锁单条编排。
 * 锁定后 isManual=true，后续自动编排会「为锁定项占位/让道」而不是覆盖它，
 * 二次编排重建决赛时也会保留被锁定的道次。
 */
const toggleLock = async (lane) => {
  if (!lane || !lane.arrangementId) return
  const next = !lane.locked
  try {
    await request.put(`/arrange/${lane.arrangementId}/lock`, null, { params: { locked: next } })
    ElMessage.success(next
      ? '已锁定：后续自动编排不再覆盖此项'
      : '已解锁：此项将重新参与自动编排')
    await refreshArrangement()
  } catch (e) {
    console.error(e)
  }
}

const clearArrange = async () => {
  try {
    await ElMessageBox.confirm('确定要清除编排结果吗？此操作不可恢复。', '确认清除', { type: 'warning' })
    await request.delete('/arrange/events/' + selectedEvent.value.id)
    roundsData.value = []
    heats.value = []
    statistics.value = null
    arranged.value = false
    deps.previewData.value = null
    deps.qualifiers.value = []
    ElMessage.success('编排已清除')
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('清除失败')
  }
}

const rollbackArrange = async () => {
  try {
    await ElMessageBox.confirm('确定要回滚到上一版本的编排结果吗？', '确认回滚', { type: 'warning' })
    await request.post('/arrange/events/' + selectedEvent.value.id + '/rollback')
    ElMessage.success('回滚成功')
    await refreshArrangement()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('回滚失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  }
}

  return {
    selectedEvent, arranged, heats, statistics, mobileDrawer, isFieldEvent,
    roundsData, activeRound, applyActiveRound, refreshArrangement,
    toggleLock, clearArrange, rollbackArrange
  }
}
