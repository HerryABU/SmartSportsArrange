import { ref, reactive, computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import { syncQualifyPair } from '@/composables/events/core/useQualifyBase'
import type { QualifyBaseMode } from '@/types/event'

/** 批量新增：公共字段 + 每行项目名[可选,编码] 解析、预览与提交。 */
export function useEventBatchAdd (props: {
  modelValue: boolean
  gradeOptions: string[]
  totalCount: number
  qualifyBaseMode: QualifyBaseMode
}, emit: (event: any, ...args: any[]) => void) {
const batchAddSubmitting = ref(false)
const batchAddVisible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
})
const batchAddNames = ref('')
const batchItems = ref<{ name: string; code?: string }[]>([])

const batchAddForm = reactive({
  eventType: '径赛',
  gender: '男子组',
  gradeGroup: [] as string[],
  teamSize: 0,
  needHeats: true,
  advanceCount: 8,
  /** 筛选链：排名顺序（1=从大到小 / 0=从小到大）与筛选后百分比；两者都只进筛选链 */
  rankOrder: 0,
  advancePercent: null as number | null,
  maxParticipants: 1,
  defaultVenue: '',
  defaultVenueCode: '',
})

// 批量新增名称行解析（watch 文本域 → 重建可编辑列表）
watch(batchAddNames, () => {
  const arr: { name: string; code?: string }[] = []
  batchAddNames.value.split('\n').forEach(line => {
    const s = line.trim()
    if (!s) return
    const parts = s.split(/[,，]/).map(x => x.trim())
    const name = parts[0] || ''
    if (!name) return
    arr.push({ name, code: parts.length > 1 && parts[1] ? parts[1] : undefined })
  })
  batchItems.value = arr
})
function removePreviewItem(i: number) {
  batchItems.value.splice(i, 1)
  batchAddNames.value = batchItems.value.map(x => (x.code ? `${x.name},${x.code}` : x.name)).join('\n')
}

function onBatchAddCountChange() {
  syncQualifyPair(batchAddForm, 'count', () => Number(batchAddForm.maxParticipants) || 0)
}
function onBatchAddPercentChange() {
  syncQualifyPair(batchAddForm, 'percent', () => Number(batchAddForm.maxParticipants) || 0)
}

/** 批量新增表单的复位：与 openBatchAdd 共用一份清单（原先 `@closed` 挂的 resetBatchAdd 根本没定义，
 *  靠 openBatchAdd 里的 Object.assign 兜住，改动时极易漏一处）。 */
function resetBatchAdd() {
  Object.assign(batchAddForm, {
    eventType: '径赛', gender: '男子组', gradeGroup: [] as string[], teamSize: 0,
    needHeats: true, advanceCount: 8, rankOrder: 0, advancePercent: null,
    maxParticipants: 1, defaultVenue: '', defaultVenueCode: '',
  })
  batchAddNames.value = ''
}

watch(() => props.modelValue, open => { if (open) resetBatchAdd() })

function buildBatchItem(it: { name: string; code?: string }, idx: number) {
  const isTrack = batchAddForm.eventType !== '田赛'
  const needHeats = isTrack && batchAddForm.needHeats
  const item: Record<string, any> = {
    name: it.name,
    eventType: batchAddForm.eventType,
    gender: batchAddForm.gender,
    maxParticipants: batchAddForm.maxParticipants,
    isTrack,
    laneCount: isTrack ? 8 : 0,
    isTeam: batchAddForm.teamSize > 0,
    teamSize: batchAddForm.teamSize || 0,
    needHeats,
    advanceCount: needHeats ? batchAddForm.advanceCount : null,
    // 筛选链：排名顺序对径赛/田赛都生效；百分比属预赛淘汰口径，非预赛项目置空。
    rankOrder: batchAddForm.rankOrder === 1 ? 1 : 0,
    advancePercent: needHeats ? (batchAddForm.advancePercent ?? null) : null,
    maxPerHeat: isTrack ? 8 : 1,
    concurrency: isTrack ? 8 : 1,
    groupSize: isTrack ? 8 : 1,
    defaultVenue: batchAddForm.defaultVenue.trim() || undefined,
    defaultVenueCode: batchAddForm.defaultVenueCode.trim() || undefined,
    enabled: true,
    sortOrder: props.totalCount + idx,
  }
  if (it.code) item.code = it.code
  if (batchAddForm.gradeGroup && Array.isArray(batchAddForm.gradeGroup) && batchAddForm.gradeGroup.length) item.gradeGroup = batchAddForm.gradeGroup.join(',')
  return item
}

async function submitBatchAdd() {
  if (!batchItems.value.length) return
  batchAddSubmitting.value = true
  try {
    const payload = batchItems.value.map((it, i) => buildBatchItem(it, i))
    const res: any = await request.post('/events/batch', payload)
    ElMessage.success(`批量创建完成：成功 ${res?.success || 0} 条，失败 ${res?.failed || 0} 条`)
    if (res?.failed) {
      const first = (res.errors || [])[0]
      if (first) ElMessage.warning(`失败示例：${first.name || first.message}`)
      console.warn(res.errors)
    }
    batchAddVisible.value = false
    emit('saved')
  } catch {
    // 拦截器已提示
  } finally {
    batchAddSubmitting.value = false
  }
}

  return {
    batchAddVisible, batchAddSubmitting, batchAddNames, batchItems, batchAddForm,
    removePreviewItem, onBatchAddCountChange, onBatchAddPercentChange,
    resetBatchAdd, submitBatchAdd
  }
}
