import { ref, reactive, computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import type { EventItem, QualifyBaseMode } from '@/types/event'

/** 批量修改：空白载荷=不修改；只填人数或百分比时交后端按各行基数折算。 */
export function useEventBatchEdit (props: {
  modelValue: boolean
  gradeOptions: string[]
  selectedRows: EventItem[]
  qualifyBaseMode: QualifyBaseMode
}, emit: (event: any, ...args: any[]) => void) {
const batchEditVisible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
})
const batchEditSubmitting = ref(false)

/** 批量修改的空白载荷：留空(null/undefined) = 不修改该属性。集中一处，避免「打开时重置」与
 *  「关闭时重置」两份清单各写一遍、改一处漏一处（此前 `@closed` 挂的 resetBatchEdit 根本没定义）。 */
function emptyBatchPatch(): Record<string, any> {
  return {
    eventType: undefined, gender: undefined, gradeGroup: [] as string[],
    laneCount: null, teamSize: null, concurrency: undefined, groupSize: undefined, bundleGroup: undefined,
    refereesPerGroup: undefined, drawLots: undefined,
    rankOrder: null, advanceCount: null, advancePercent: null,
    defaultVenue: undefined, defaultVenueCode: undefined, enabled: undefined,
  }
}

const batchPatch = reactive<Record<string, any>>(emptyBatchPatch())

function resetBatchEdit() {
  Object.assign(batchPatch, emptyBatchPatch())
}

watch(() => props.modelValue, open => { if (open) resetBatchEdit() })

function buildPatchPayload(): Record<string, any> {
  const p: Record<string, any> = {}
  if (batchPatch.eventType) {
    p.eventType = batchPatch.eventType
    const isTrack = batchPatch.eventType !== '田赛'
    p.isTrack = isTrack
    if (!isTrack) { p.laneCount = 0; p.needHeats = false }
  }
  if (batchPatch.gender) p.gender = batchPatch.gender
  if (batchPatch.gradeGroup && Array.isArray(batchPatch.gradeGroup) && batchPatch.gradeGroup.length) p.gradeGroup = batchPatch.gradeGroup.join(',')
  if (batchPatch.laneCount !== undefined && batchPatch.laneCount !== null) p.laneCount = batchPatch.laneCount
  if (batchPatch.teamSize !== undefined && batchPatch.teamSize !== null) {
    p.teamSize = batchPatch.teamSize
    p.isTeam = batchPatch.teamSize > 0
  }
  if (batchPatch.concurrency !== undefined && batchPatch.concurrency !== null) {
    p.concurrency = batchPatch.concurrency
  }
  if (batchPatch.groupSize !== undefined && batchPatch.groupSize !== null) {
    p.groupSize = batchPatch.groupSize
  }
  if (batchPatch.bundleGroup !== undefined && batchPatch.bundleGroup !== null
      && String(batchPatch.bundleGroup).trim() !== '') {
    p.bundleGroup = String(batchPatch.bundleGroup).trim().toUpperCase()
  }
  if (batchPatch.refereesPerGroup !== undefined && batchPatch.refereesPerGroup !== null) {
    p.refereesPerGroup = batchPatch.refereesPerGroup
  }
  if (batchPatch.drawLots !== undefined && batchPatch.drawLots !== null) {
    p.drawLots = batchPatch.drawLots === true
  }
  // 筛选链字段（只影响预赛淘汰晋级与组内名次，不影响编排与赛程）
  if (batchPatch.rankOrder !== undefined && batchPatch.rankOrder !== null) {
    p.rankOrder = batchPatch.rankOrder === 1 ? 1 : 0
  }
  const hasCount = batchPatch.advanceCount !== undefined && batchPatch.advanceCount !== null
  const hasPercent = batchPatch.advancePercent !== undefined && batchPatch.advancePercent !== null
  if (hasCount) p.advanceCount = batchPatch.advanceCount
  if (hasPercent) p.advancePercent = batchPatch.advancePercent
  // 只填一个时，把「基数」一并交给后端，由它按【每行自己的】基数算出另一个：
  // 各项目的报名数与最大报名人数都不同，前端算不出一个能套用全部行的通用值。
  if (hasCount !== hasPercent) {
    p.qualifyBaseMode = props.qualifyBaseMode
  }
  if (batchPatch.defaultVenue && String(batchPatch.defaultVenue).trim()) {
    p.defaultVenue = String(batchPatch.defaultVenue).trim()
  }
  if (batchPatch.defaultVenueCode && String(batchPatch.defaultVenueCode).trim()) {
    p.defaultVenueCode = String(batchPatch.defaultVenueCode).trim().toUpperCase()
  }
  if (batchPatch.enabled !== undefined && batchPatch.enabled !== null) p.enabled = batchPatch.enabled
  return p
}

async function submitBatchEdit() {
  const ids = props.selectedRows.map(r => r.id).filter(Boolean) as number[]
  if (!ids.length) { ElMessage.info('请先勾选要修改的项目'); return }
  const patch = buildPatchPayload()
  if (!Object.keys(patch).length) { ElMessage.info('请至少填写一个要修改的属性'); return }
  batchEditSubmitting.value = true
  try {
    const res: any = await request.put('/events/batch', { ids, patch })
    ElMessage.success(`批量更新完成：成功 ${res?.success || 0} 条，失败 ${res?.failed || 0} 条`)
    if (res?.failed) console.warn(res.errors)
    batchEditVisible.value = false
    emit('clear-selection')
    emit('saved')
  } catch {
    // 拦截器已提示
  } finally {
    batchEditSubmitting.value = false
  }
}

  return {
    batchEditVisible, batchEditSubmitting, batchPatch,
    resetBatchEdit, submitBatchEdit
  }
}
