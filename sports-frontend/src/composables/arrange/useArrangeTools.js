import { ref, reactive } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'

/**
 * 编排辅助工具域：对抗式自检报告、预留模拟空位与「重排全部决赛」。
 */
export function useArrangeTools (deps = {}) {
const selectedEvent = deps.selectedEvent
const { refreshArrangement } = deps
// 编排自检（对抗式校验）
const verifyDialogVisible = ref(false)
const verifyResult = ref(null)
const verifying = ref(false)
const selfCheck = async () => {
  if (!selectedEvent.value) { ElMessage.warning('请先选择项目'); return }
  verifying.value = true
  try {
    const r = await request.get('/arrange/events/' + selectedEvent.value.id + '/verify')
    verifyResult.value = r
    verifyDialogVisible.value = true
    if (r.valid) ElMessage.success('自检通过：编排满足全部硬约束')
    else ElMessage.warning('自检发现 ' + (r.violationCount || 0) + ' 处问题')
  } catch (e) {
    ElMessage.error('自检失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  } finally {
    verifying.value = false
  }
}

// 模拟空位（项目级编排预留）与两阶段「重排全部决赛」
const reservationDialogVisible = ref(false)
const reservations = ref([])
const resvSubmitting = ref(false)
const rebuildingFinals = ref(false)
const resvForm = reactive({ grade: '', gender: '', round: 'final', heat: 1, count: 1, scheduledTime: null, note: '' })

const loadReservations = async () => {
  if (!selectedEvent.value) return
  try {
    reservations.value = (await request.get('/arrange/events/' + selectedEvent.value.id + '/reservations')) || []
  } catch (e) {
    reservations.value = []
  }
}
const openReservationDialog = async () => {
  if (!selectedEvent.value) { ElMessage.warning('请先选择项目'); return }
  if (!resvForm.grade) resvForm.grade = deps.arrangeConfig.grade || deps.gradeOptions.value[0] || ''
  reservationDialogVisible.value = true
  await loadReservations()
}
const submitReservation = async () => {
  if (!resvForm.grade) { ElMessage.warning('请选择年级'); return }
  resvSubmitting.value = true
  try {
    await request.post('/arrange/events/' + selectedEvent.value.id + '/reservations/reserve', {
      grade: resvForm.grade,
      gender: resvForm.gender || null,
      round: resvForm.round,
      heat: resvForm.heat,
      count: resvForm.count,
      scheduledTime: resvForm.scheduledTime || null,
      note: resvForm.note || null
    })
    ElMessage.success('已预留模拟空位')
    await loadReservations()
    await refreshArrangement()
  } catch (e) {
    ElMessage.error(e.response?.data?.message || e.message || '预留失败')
  } finally {
    resvSubmitting.value = false
  }
}
const removeReservation = async (row) => {
  try {
    await request.delete('/arrange/reservations/' + row.id)
    ElMessage.success('已删除')
    await loadReservations()
    await refreshArrangement()
  } catch (e) {
    ElMessage.error(e?.message || '删除失败')
  }
}
const rebuildAllFinals = async () => {
  try {
    await ElMessageBox.confirm('将对全部已录入预赛成绩的项目重新计算晋级并重排决赛，是否继续？', '重排全部决赛', { type: 'warning' })
  } catch {
    return
  }
  rebuildingFinals.value = true
  try {
    const r = await request.post('/arrange/finals/rebuild-all')
    ElMessage.success('决赛重排完成：重排 ' + (r?.rebuiltSlices || 0) + ' 个年级×性别切片')
    await refreshArrangement()
  } catch (e) {
    ElMessage.error(e.response?.data?.message || e.message || '重排失败')
  } finally {
    rebuildingFinals.value = false
  }
}

  return {
    verifyDialogVisible, verifyResult, verifying, selfCheck,
    reservationDialogVisible, reservations, resvSubmitting, rebuildingFinals, resvForm,
    loadReservations, openReservationDialog, submitReservation, removeReservation, rebuildAllFinals
  }
}
