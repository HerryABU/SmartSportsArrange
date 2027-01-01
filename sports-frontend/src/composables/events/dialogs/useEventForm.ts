import { ref, reactive, computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import { syncQualifyPair } from '@/composables/events/core/useQualifyBase'
import type { FormInstance, FormRules } from 'element-plus'
import type { EventItem, TemplateItem, QualifyBaseMode } from '@/types/event'

/** 项目新增/编辑表单状态与提交；由 EventFormDialog 自包含调用。 */
export function useEventForm (props: {
  modelValue: boolean
  editRow: EventItem | null
  template: TemplateItem | null
  gradeOptions: string[]
  qualifyBaseMode: QualifyBaseMode
}, emit: (event: any, ...args: any[]) => void) {
const formRef = ref<FormInstance>()
const submitLoading = ref(false)
const isEdit = ref(false)
const editingId = ref<number | null>(null)

const formDialogVisible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
})
const formData = reactive<EventItem>({
  name: '',
  eventType: '',
  gender: '',
  gradeGroup: [] as string[],
  maxParticipants: 1,
  description: '',
  sortOrder: 0,
  enabled: true,
  code: '',
  isTrack: true,
  laneCount: 8,
  isTeam: false,
  teamSize: 0,
  concurrency: undefined,
  groupSize: undefined,
  bundleGroup: '',
  defaultVenue: '',
  defaultVenueCode: '',
  maxDurationMinutes: undefined,
  intervalMinutes: undefined,
  needHeats: true,
  advanceCount: 8,
  /** 排名顺序（筛选链专用）：1 = 从大到小（田赛距离/高度），0 = 从小到大（径赛时间）。
   *  ⚠️ 只影响「预赛淘汰晋级 / 组内名次」，不影响编排与赛程。 */
  rankOrder: 0,
  /** 筛选后剩下的百分比（与 advanceCount 二选一，百分比优先）；不进编排 */
  advancePercent: undefined,
  /** 已审核报名人数（服务端回填）——编辑态下按「实际报名人数」折算时的分母 */
  approvedCount: 0,
  maxPerHeat: 8,
  refereesPerGroup: undefined,
  drawLots: false,
  funSports: false,
  cooperative: false,
  occupiesTrack: false,
  maxPerClass: undefined,
  perBatchMinutes: undefined,
})

const formRules: FormRules = {
  name: [{ required: true, message: '请输入项目名称', trigger: 'blur' }],
  eventType: [{ required: true, message: '请选择项目类型', trigger: 'change' }],
  gender: [{ required: true, message: '请选择性别组', trigger: 'change' }],
  gradeGroup: [{ required: true, message: '请选择年级组', trigger: 'change' }],
  maxParticipants: [{ required: true, message: '请输入最大报名人数', trigger: 'blur' }],
}

function resolveFormBase() {
  const max = Number(formData.maxParticipants) > 0 ? Number(formData.maxParticipants) : 0
  const actual = Number(formData.approvedCount) > 0 ? Number(formData.approvedCount) : 0
  return props.qualifyBaseMode === 'actual' && actual > 0 ? actual : (max || actual)
}
function onFormCountChange() {
  syncQualifyPair(formData, 'count', resolveFormBase)
}
function onFormPercentChange() {
  syncQualifyPair(formData, 'percent', resolveFormBase)
}
function formQualifyBaseLabel() {
  const b = resolveFormBase()
  return b > 0 ? `折算基数 ${b} 人` : '无可用基数'
}

/** 从预设模板填充新增表单 */
function applyTemplate(tpl: TemplateItem) {
  resetFormData()
  formData.name = tpl.name
  formData.eventType = tpl.eventType
  formData.gender = tpl.gender
  formData.gradeGroup = []
  formData.maxParticipants = 1
  formData.description = ''
  formData.sortOrder = 0
  formData.enabled = true
  onEventTypeChange(tpl.eventType)

  isEdit.value = false
  editingId.value = null
  formDialogVisible.value = true
}

function openAddDialog() {
  isEdit.value = false
  editingId.value = null
  resetFormData()
  formDialogVisible.value = true
}

// 编辑
function openEditDialog(row: EventItem) {
  isEdit.value = true
  editingId.value = row.id ?? null
  fillFormFromRow(row)
  formDialogVisible.value = true
}

// 重置表单数据
function resetFormData() {
  formData.name = ''
  formData.eventType = ''
  formData.gender = ''
  formData.gradeGroup = []
  formData.maxParticipants = 1
  formData.description = ''
  formData.sortOrder = 0
  formData.enabled = true
  formData.code = ''
  formData.isTrack = true
  formData.laneCount = 8
  formData.isTeam = false
  formData.teamSize = 0
  formData.concurrency = undefined
  formData.groupSize = undefined
  formData.bundleGroup = ''
  formData.defaultVenue = ''
  formData.defaultVenueCode = ''
  formData.maxDurationMinutes = undefined
  formData.intervalMinutes = undefined
  formData.needHeats = true
  formData.advanceCount = 8
  formData.rankOrder = 0
  formData.advancePercent = undefined
  formData.approvedCount = 0
  formData.maxPerHeat = 8
  formData.refereesPerGroup = undefined
  formData.drawLots = false
  formData.funSports = false
  formData.cooperative = false
  formData.occupiesTrack = false
  formData.maxPerClass = undefined
  formData.perBatchMinutes = undefined
}

// 组装提交体：径赛/田赛 自动联动 道次
function buildPayload() {
  const isTrack = formData.eventType !== '田赛'
  return {
    ...formData,
    isTrack,
    laneCount: isTrack ? (formData.laneCount ?? 8) : 0,
    teamSize: formData.teamSize ?? 0,
    needHeats: isTrack ? (formData.needHeats ?? true) : false,
    advanceCount: isTrack ? (formData.advanceCount ?? 8) : null,
    // 筛选链：排名顺序对径赛/田赛都生效（田赛不预赛，但组内名次与成绩排名仍要方向）；
    // 百分比与人数同属预赛淘汰口径，非径赛一并置空。
    rankOrder: formData.rankOrder === 1 ? 1 : 0,
    advancePercent: isTrack ? (formData.advancePercent ?? null) : null,
    maxPerHeat: isTrack ? (formData.maxPerHeat ?? formData.laneCount ?? 8) : 1,
    refereesPerGroup: formData.refereesPerGroup ?? 0,
    drawLots: formData.drawLots === true,
    gradeGroup: Array.isArray(formData.gradeGroup)
      ? (formData.gradeGroup as string[]).join(',')
      : (formData.gradeGroup || ''),
  }
}

// 把服务端行数据填回表单（含表格2/调度字段兼容）
function fillFormFromRow(row: EventItem) {
  const isTrack = row.eventType !== '田赛'
  formData.name = row.name
  formData.eventType = row.eventType
  formData.gender = row.gender
  formData.gradeGroup = row.gradeGroup ? String(row.gradeGroup).split(',').map((s: string) => s.trim()).filter(Boolean) : []
  formData.maxParticipants = row.maxParticipants
  formData.description = row.description ?? ''
  formData.sortOrder = row.sortOrder ?? 0
  formData.enabled = row.enabled
  formData.code = row.code ?? ''
  formData.isTrack = row.isTrack ?? isTrack
  formData.laneCount = isTrack ? (row.laneCount ?? 8) : 0
  formData.isTeam = !!row.isTeam
  formData.teamSize = row.teamSize ?? 0
  // 项目内并发：服务端值优先；缺省时展示实际口径（径赛=道次数、田赛=1 人）
  formData.concurrency = row.concurrency ?? (isTrack ? (row.laneCount ?? 8) : 1)
  formData.groupSize = row.groupSize ?? undefined
  formData.bundleGroup = row.bundleGroup ?? ''
  formData.defaultVenue = row.defaultVenue ?? ''
  formData.defaultVenueCode = row.defaultVenueCode ?? ''
  formData.maxDurationMinutes = row.maxDurationMinutes ?? undefined
  formData.intervalMinutes = row.intervalMinutes ?? undefined
  formData.needHeats = row.needHeats ?? true
  formData.advanceCount = row.advanceCount ?? 8
  // 筛选链字段：服务端没值时的兜底必须与后端一致（排名顺序缺省=从小到大；百分比缺省=不启用），
  // 否则表单会显示一个与真实生效值不同的默认，用户以为改了其实没改。
  formData.rankOrder = row.rankOrder === 1 ? 1 : 0
  formData.advancePercent = row.advancePercent ?? undefined
  formData.approvedCount = row.approvedCount ?? 0
  formData.maxPerHeat = row.maxPerHeat ?? (isTrack ? (row.laneCount ?? 8) : 1)
  formData.refereesPerGroup = row.refereesPerGroup ?? undefined
  formData.drawLots = row.drawLots === true
  formData.funSports = row.funSports === true
  formData.cooperative = row.cooperative === true
  formData.occupiesTrack = row.occupiesTrack === true
  formData.maxPerClass = row.maxPerClass ?? undefined
  formData.perBatchMinutes = row.perBatchMinutes ?? undefined
}

function onEventTypeChange(val: string) {
  formData.eventType = val
  if (val === '田赛') {
    formData.laneCount = 0
    if (!formData.concurrency || formData.concurrency < 1) formData.concurrency = 1
  } else {
    formData.laneCount = formData.laneCount && formData.laneCount > 0 ? formData.laneCount : 8
    formData.concurrency = formData.laneCount
  }
}

// 关闭对话框时重置表单
function resetForm() {
  formRef.value?.resetFields()
}

// 提交表单
async function handleSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  submitLoading.value = true
  try {
    const payload = buildPayload()
    if (isEdit.value && editingId.value !== null) {
      await request.put(`/events/${editingId.value}`, payload)
      ElMessage.success('项目更新成功')
    } else {
      await request.post('/events', payload)
      ElMessage.success('项目创建成功')
    }
    formDialogVisible.value = false
    emit('saved')
  } catch {
    // 错误由拦截器统一处理
  } finally {
    submitLoading.value = false
  }
}

  return {
    formRef, isEdit, editingId, formDialogVisible, submitLoading,
    formData, formRules, onFormCountChange, onFormPercentChange, formQualifyBaseLabel,
    fillFormFromRow, onEventTypeChange, resetForm, handleSubmit
  }
}
