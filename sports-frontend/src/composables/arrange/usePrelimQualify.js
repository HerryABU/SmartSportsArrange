import { ref, reactive, computed } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

/**
 * 预赛淘汰域：生成预赛、录入预赛成绩、计算晋级与秩序册自动生成开关。
 */
export function usePrelimQualify (deps = {}) {
const selectedEvent = deps.selectedEvent
const { refreshArrangement, applyActiveRound, activeRound, roundsData } = deps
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

// ==================== 秩序册自动生成开关（自动编排设置） ====================
const loadAutoOrderBook = async () => {
  try {
    const r = await request.get('/excel/order-book/auto')
    autoOrderBook.value = !!(r && r.enabled)
  } catch (e) { /* 忽略：默认关闭 */ }
}
const saveAutoOrderBook = async (val) => {
  try {
    await request.post('/excel/order-book/auto', { enabled: !!val })
    ElMessage.success('已' + (val ? '开启' : '关闭') + '「生成预赛后自动生成秩序册」')
  } catch (e) {
    ElMessage.error('保存开关失败: ' + (e.response?.data?.message || e.message || ''))
    autoOrderBook.value = !val
  }
}

// ==================== 预赛淘汰动作 ====================
const generatePrelim = async () => {
  if (!selectedEvent.value) return
  prelimWorking.value = true
  try {
    await request.post('/arrange/events/' + selectedEvent.value.id + '/preliminary', {
      grade: prelimGrade.value,
      gender: prelimGender.value
    })
    await refreshArrangement()
    activeRound.value = 'preliminary'
    applyActiveRound()
    // 预赛成绩回填到输入框
    const items = []
    prelimHeats.value.forEach(h => (h.lanes || []).forEach(l => {
      if (l.athleteId && l.prelimTime) {
        items.push([l.athleteId, l.prelimTime])
      }
    }))
    Object.keys(prelimTimeMap).forEach(k => delete prelimTimeMap[k])
    items.forEach(([id, t]) => { prelimTimeMap[id] = t })
    qualifiers.value = []
    ElMessage.success('预赛编排完成，请在下方录入各组预赛成绩')
  } catch (e) {
    ElMessage.error('生成预赛失败: ' + (e.response?.data?.message || e.message || ''))
  } finally {
    prelimWorking.value = false
  }
}

const submitPrelimTimes = async () => {
  const items = []
  prelimHeats.value.forEach(h => (h.lanes || []).forEach(l => {
    const t = (prelimTimeMap[l.athleteId] || '').trim()
    if (l.athleteId && t) items.push({ athleteId: l.athleteId, time: t })
  }))
  if (!items.length) {
    ElMessage.warning('请先填写预赛成绩')
    return
  }
  prelimWorking.value = true
  try {
    await request.post('/arrange/events/' + selectedEvent.value.id + '/prelim-results', {
      grade: prelimGrade.value,
      gender: prelimGender.value,
      items
    })
    ElMessage.success(`已保存 ${items.length} 条预赛成绩，点击「③ 立即计算晋级」生成决赛`)
    await loadQualifiers(true)
  } catch (e) {
    ElMessage.error('保存预赛成绩失败: ' + (e.response?.data?.message || e.message || ''))
  } finally {
    prelimWorking.value = false
  }
}

const computeQualify = async () => {
  prelimWorking.value = true
  try {
    const res = await request.post('/arrange/events/' + selectedEvent.value.id + '/qualify', {
      grade: prelimGrade.value,
      gender: prelimGender.value,
      advanceCount: prelimAdvance.value
    })
    await refreshArrangement()
    qualifiers.value = res.qualifiers || []
    activeRound.value = 'final'
    applyActiveRound()
    const fs = res.finalSchedule
    const slotInfo = fs ? `，决赛已排入赛程表（第${fs.day}天 ${fs.timeSlot || ''} ${fs.startTime || ''}-${fs.endTime || ''} @${fs.venue || '-'}）` : ''
    ElMessage.success(`晋级计算完成：${res.participants || 0} 人参赛，前 ${res.qualifierCount || 0} 名晋级，决赛已自动排好${slotInfo}`, { duration: 6000 })
  } catch (e) {
    ElMessage.error('晋级计算失败: ' + (e.response?.data?.message || e.message || ''))
  } finally {
    prelimWorking.value = false
  }
}

const loadQualifiers = async (silent) => {
  try {
    const res = await request.get('/arrange/events/' + selectedEvent.value.id + '/qualifiers', {
      params: { grade: prelimGrade.value, gender: prelimGender.value }
    })
    qualifiers.value = Array.isArray(res) ? res : (res.records || [])
    if (!silent) ElMessage.success('晋级名单已加载')
  } catch (e) {
    qualifiers.value = []
  }
}

  return {
    prelimGrade, prelimGender, prelimWorking, autoOrderBook, prelimAdvance,
    qualifiers, prelimTimeMap, prelimEnabled, prelimHeats,
    loadAutoOrderBook, saveAutoOrderBook,
    generatePrelim, submitPrelimTimes, computeQualify, loadQualifiers
  }
}
