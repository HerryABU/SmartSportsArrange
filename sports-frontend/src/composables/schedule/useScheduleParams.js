import { ref, reactive, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'

/**
 * 赛程编排参数域：运动会日程配置、场地、项目顺序、拖拽调序、命名顺序方案。
 *
 * <p>所有与「日程配置表单」相关的状态与持久化都收敛在此，供赛程页与编排执行域共用。
 * <p>{@code deps} 延迟注入运行域的 {@code arrangePayload} 与冲突域的 {@code loadConflicts}，
 * 避免 composable 之间形成循环依赖。
 */
export function useScheduleParams (deps = {}) {
  const savingConfig = ref(false)
// 场地：名称 + 编码（并数上限取决于场地数量）
const defaultVenueList = () => ([
  { name: '田径场', code: 'TRACK' },
  { name: '田赛A区', code: 'FIELD_A' },
  { name: '田赛B区', code: 'FIELD_B' }
])

const emptySlot = { key: 'AM', name: '上午', start: '08:00', end: '11:30' }

const meetForm = reactive({
  meetName: '',
  startDate: '',
  days: 2,
  autoDays: false,
  // 时间三态（与球类 daysLimit 同一契约）：fixed=限定天数 / unlimited=0 不限 / minimize=-1 尽可能减少
  dayMode: 'fixed',
  // 兼项缓冲分钟（后端 ruleConflictBufferMinutes）：原来前端硬编码 15、后端无入口，
  // 调大 = 兼项避让更保守（留更多赶场时间），调小 = 赛程更紧凑。
  conflictBufferMinutes: 15,
  // AI 自对抗轮数（后端 aiAdversarialRounds，仅 AI 模式生效）：轮数越多方案越优、耗时越长。
  aiAdversarialRounds: 3,
  gradeOrder: [],
  dayConfigs: [
    { day: 1, date: '', extraMinutes: 0, slots: [{ ...emptySlot }, { key: 'PM', name: '下午', start: '14:00', end: '17:30' }] },
    { day: 2, date: '', extraMinutes: 0, slots: [{ ...emptySlot }, { key: 'PM', name: '下午', start: '14:00', end: '17:30' }] }
  ],
  trackSlots: 1,
  fieldSlots: 2,
  eventOrder: [],
  fieldGroups: [],
  defaultDurationMinutes: 30,
  defaultIntervalMinutes: 5,
  heatMinutes: 6,
  fieldPerAthleteMinutes: 3,
  // B05/U07：项目间隔下限 + 压缩告警阈值（被压到预计用时的 1/ratio 以下即告警）
  minIntervalMinutes: 5,
  compressionWarnRatio: 1.5,
  // B07/U06：预赛→决赛最小间隔（默认 45 分钟）
  finalMinGapMinutes: 45,
  venues: defaultVenueList()
})

/** 有效场地数（名称为空的不计），至少 1 —— 并数上限取决于它 */
const venueCount = computed(() =>
  Math.max(1, meetForm.venues.filter(v => v && String(v.name || '').trim()).length))

function addVenue() {
  meetForm.venues.push({ name: '', code: '' })
}

function removeVenue(index) {
  if (meetForm.venues.length <= 1) return
  meetForm.venues.splice(index, 1)
}

// ==================== 项目编排顺序 / 田赛分组 ====================
const allEvents = ref([])
const eventOrderList = ref([])
const fieldEvents = computed(() => allEvents.value.filter(e => !e.isTrack))

/** 按 meetForm.eventOrder 排出可编辑列表；未列入的项目按 sortOrder 追加在后 */
function buildEventOrder() {
  const pos = new Map((meetForm.eventOrder || []).map((id, i) => [id, i]))
  eventOrderList.value = [...allEvents.value].sort((a, b) => {
    const pa = pos.has(a.id) ? pos.get(a.id) : Number.MAX_SAFE_INTEGER
    const pb = pos.has(b.id) ? pos.get(b.id) : Number.MAX_SAFE_INTEGER
    if (pa !== pb) return pa - pb
    return (a.sortOrder ?? 0) - (b.sortOrder ?? 0)
  })
}

/** dir: -1 上移 / 1 下移 / 0 置顶 / 999 置底 */
function moveEvent(index, dir) {
  const arr = [...eventOrderList.value]
  if (dir === 0) {
    const [it] = arr.splice(index, 1)
    arr.unshift(it)
  } else if (dir === 999) {
    const [it] = arr.splice(index, 1)
    arr.push(it)
  } else {
    const target = index + dir
    if (target < 0 || target >= arr.length) return
    ;[arr[index], arr[target]] = [arr[target], arr[index]]
  }
  eventOrderList.value = arr
}

function resetEventOrder() {
  eventOrderList.value = [...allEvents.value].sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0))
}

// ==================== 拖拽排序（HTML5 原生，无额外依赖）====================
const dragIndex = ref(-1)
const reordering = ref(false)

/** 构造运动会日程配置提交体（与「保存」共用，确保拖拽调序提交的字段与手动保存完全一致） */
function buildMeetSchedulePayload() {
  const cleanVenues = (meetForm.venues || [])
    .filter(v => v && String(v.name || '').trim())
    .map(v => ({ name: String(v.name).trim(), code: String(v.code || '').trim() }))
  return {
    meetName: meetForm.meetName,
    startDate: meetForm.startDate,
    // 时间三态 → 后端 days：限定=具体天数；不限=0；尽可能减少=-1
    days: meetForm.dayMode === 'fixed'
      ? meetForm.dayConfigs.length
      : (meetForm.dayMode === 'minimize' ? -1 : 0),
    autoDays: meetForm.dayMode !== 'fixed',
    dayMode: meetForm.dayMode,
    dayConfigs: meetForm.dayConfigs,
    // 未自定义时回传空数组 → 服务端归一化，使“年级管理”调整 sortOrder 仍可传导，防止冻结
    gradeOrder: useCustomOrder.value ? meetForm.gradeOrder : [],
    venues: cleanVenues,
    trackSlots: meetForm.trackSlots,
    fieldSlots: meetForm.fieldSlots,
    // 自定义项目顺序（仅提交当前列表顺序，未列入的项目由后端按排序号追加）
    eventOrder: eventOrderList.value.map(e => e.id),
    // 只提交非空分组（组内项目必须同期的田赛）
    fieldGroups: (meetForm.fieldGroups || [])
      .filter(g => g.eventIds && g.eventIds.length)
      .map(g => ({ name: g.name, eventIds: [...g.eventIds] })),
    defaultDurationMinutes: meetForm.defaultDurationMinutes,
    defaultIntervalMinutes: meetForm.defaultIntervalMinutes,
    heatMinutes: meetForm.heatMinutes,
    fieldPerAthleteMinutes: meetForm.fieldPerAthleteMinutes,
    // B05/U07：间隔下限 + 压缩告警阈值随配置提交
    minIntervalMinutes: meetForm.minIntervalMinutes,
    compressionWarnRatio: meetForm.compressionWarnRatio,
    // B07/U06：预赛→决赛最小间隔随配置提交
    finalMinGapMinutes: meetForm.finalMinGapMinutes
  }
}

function onDragStart(idx, ev) {
  dragIndex.value = idx
  if (ev && ev.dataTransfer) {
    ev.dataTransfer.effectAllowed = 'move'
    ev.dataTransfer.setData('text/plain', String(idx))
  }
}

function onDragOver(idx, ev) {
  if (ev) ev.preventDefault()
  if (ev && ev.dataTransfer) ev.dataTransfer.dropEffect = 'move'
}

function onDrop(idx) {
  const from = dragIndex.value
  dragIndex.value = -1
  if (from < 0 || from === idx) return
  const arr = [...eventOrderList.value]
  const [it] = arr.splice(from, 1)
  arr.splice(idx, 0, it)
  eventOrderList.value = arr
  commitEventOrder()
}

function onDragEnd() {
  dragIndex.value = -1
}

/**
 * 拖拽落定后：保存新顺序 → 按新顺序重新编排（规则模式，确定性可复现）→ 重新计算兼项冲突。
 * 与「一键编排」「检测冲突」共用同一套判定，确保人工调序后冲突结果与自动编排一致。
 */
async function commitEventOrder() {
  if (!eventOrderList.value.length) return
  reordering.value = true
  try {
    await request.put('/system/meet-schedule', buildMeetSchedulePayload())
    // 拖拽改序后重排：沿用当前模式（AI 模式下跑 AI 派遣款型，与用户所选一致），
    // 不再写死 rule —— 否则「AI 模式改完顺序一点重排就退回规则模式」，模式选择形同虚设
    await request.post('/schedule/auto', deps.arrangePayload())
    await deps.loadConflicts()
    ElMessage.success('顺序已调整，已按新顺序重新编排并检测兼项冲突')
  } catch (e) {
    // 拦截器已提示
  } finally {
    reordering.value = false
  }
}

function addFieldGroup() {
  meetForm.fieldGroups.push({ name: '田赛组' + (meetForm.fieldGroups.length + 1), eventIds: [] })
}

async function fetchEvents() {
  try {
    const res = await request.get('/events')
    const list = Array.isArray(res) ? res : (res?.records || [])
    allEvents.value = list.filter(e => e.isEnabled !== false && e.enabled !== false)
  } catch (e) {
    allEvents.value = []
  }
}

const venueCodeMap = ref({})
async function loadVenueCodes() {
  const map = {}
  try {
    const vs = await request.get('/venues')
    ;(Array.isArray(vs) ? vs : []).forEach(v => { if (v && v.name) map[v.name] = v.code })
  } catch (e) { /* 场地接口不可用时仅显示名称 */ }
  // 合并运动会配置里的场地（兜底旧流程：DB 场地表为空时沿用配置场地）
  ;(meetForm.venues || []).forEach(v => { if (v && v.name && v.code) map[v.name] = v.code })
  venueCodeMap.value = map
}
function venueCode(name) {
  return name ? (venueCodeMap.value[name] || '') : ''
}
const showEditDialog = ref(false)
const showConfigDialog = ref(false)
const editingId = ref(null)
// 年级出场顺序是否自定义（false=跟随系统设置·年级管理的 sortOrder，保存时回传空数组避免冻结）
const useCustomOrder = ref(false)

// ==================== 编排顺序命名方案 ====================
// 本 SFC 是纯 JS（<script setup> 无 lang="ts"），此处不写 TS 类型标注
const orderPresets = ref([])
const activeOrderPresetId = ref(null)
const activeOrderPreset = computed(() =>
  orderPresets.value.find(p => p.id === activeOrderPresetId.value) || null)

async function loadOrderPresets() {
  try {
    const res = await request.get('/system/order-presets')
    const list = Array.isArray(res?.data) ? res.data : (Array.isArray(res) ? res : [])
    orderPresets.value = list
    // 列表含软删方案（供恢复），默认选中第一个未删除的
    if (!activeOrderPresetId.value
        || !list.some(p => p.id === activeOrderPresetId.value && !p.deleted)) {
      const first = list.find(p => !p.deleted)
      activeOrderPresetId.value = first ? first.id : (list.length ? list[0].id : null)
    }
  } catch {
    orderPresets.value = []
    activeOrderPresetId.value = null
  }
}

/** 快照与「保存配置」共用同一份提交体，避免预设与当前配置口径漂移 */
function currentOrderSnapshot() { return buildMeetSchedulePayload() }

async function saveOrderPreset() {
  try {
    const { value: name } = await ElMessageBox.prompt('给这套编排顺序起个名字', '另存为顺序方案', {
      confirmButtonText: '保存', cancelButtonText: '取消', inputPattern: /\S+/,
      inputErrorMessage: '方案名不能为空'
    })
    await request.post('/system/order-presets', {
      name, note: '自定义编排顺序方案', snapshot: currentOrderSnapshot()
    })
    ElMessage.success('顺序方案已保存')
    await loadOrderPresets()
  } catch (e) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '保存失败')
  }
}

async function updateOrderPreset() {
  const p = activeOrderPreset.value
  if (!p || p.deleted) return
  try {
    await ElMessageBox.confirm(`用当前配置覆盖方案「${p.name}」？`, '覆盖更新', { type: 'warning' })
    await request.put(`/system/order-presets/${p.id}`, {
      note: p.note || '', snapshot: currentOrderSnapshot()
    })
    ElMessage.success('方案已更新')
    await loadOrderPresets()
  } catch (e) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '更新失败')
  }
}

async function applyOrderPreset() {
  const p = activeOrderPreset.value
  if (!p || p.deleted) return
  try {
    await ElMessageBox.confirm(
      `应用方案「${p.name}」会覆盖当前日程配置，确定继续？`, '应用顺序方案', { type: 'warning' })
    await request.post(`/system/order-presets/${p.id}/apply`)
    // 复用配置加载：回填表单并重建项目顺序列表，保证界面与库里一致
    await openMeetConfig()
    ElMessage.success('方案已应用，重新点击「一键编排赛程」后生效')
  } catch (e) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '应用失败')
  }
}

async function deleteOrderPreset() {
  const p = activeOrderPreset.value
  if (!p) return
  try {
    await ElMessageBox.confirm(`确定删除顺序方案「${p.name}」？`, '提示', { type: 'warning' })
    await request.delete(`/system/order-presets/${p.id}`)
    ElMessage.success('已删除')
    activeOrderPresetId.value = null
    await loadOrderPresets()
  } catch (e) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '删除失败')
  }
}

async function restoreOrderPreset() {
  const p = activeOrderPreset.value
  if (!p || !p.deleted) return
  try {
    await request.post(`/system/order-presets/${p.id}/restore`)
    ElMessage.success('方案已恢复')
    await loadOrderPresets()
  } catch (e) {
    if (e?.message) ElMessage.error(e.message || '恢复失败')
  }
}

// ==================== 运动会日程配置 ====================
function blankSlots() {
  return [{ key: 'AM', name: '上午', start: '08:00', end: '11:30' },
          { key: 'PM', name: '下午', start: '14:00', end: '17:30' }]
}

async function openMeetConfig() {
  showConfigDialog.value = true
  // 每次打开都刷新命名方案列表（多端/其他会话的改动即时可见）
  loadOrderPresets()
  try {
    const res = await request.get('/system/meet-schedule')
    Object.assign(meetForm, res)
    meetForm.autoDays = !!res.autoDays
    // 回填三态：优先用显式 dayMode；否则按 dayConfigs/autoDays 推断（兼容历史配置）
    meetForm.dayMode = res.dayMode
      || (Number(res.days) < 0 ? 'minimize' : (res.autoDays ? 'unlimited' : 'fixed'))
    // 规范化 dayConfigs / slots
    meetForm.dayConfigs = (res.dayConfigs || []).map((dc, i) => ({
      day: dc.day || i + 1,
      date: dc.date || '',
      // 「给某天多配容量」：额外分钟数，默认 0（历史配置无此键也兼容）
      extraMinutes: Number(dc.extraMinutes) > 0 ? Number(dc.extraMinutes) : 0,
      slots: (dc.slots && dc.slots.length ? dc.slots : blankSlots()).map(s => ({
        key: s.key || s.name, name: s.name || '上午', start: s.start || '08:00', end: s.end || '11:30'
      }))
    }))
    // 场地：兼容旧的字符串数组 ["田径场", …] 与新的对象数组 [{name, code}, …]
    const rawVenues = Array.isArray(res.venues) ? res.venues : []
    meetForm.venues = rawVenues.length
      ? rawVenues.map(v => typeof v === 'string'
        ? { name: v, code: '' }
        : { name: v?.name || '', code: v?.code || '' })
      : defaultVenueList()
    // 并发位数（旧串行/并行配置由后端平滑换算为 1~n）
    meetForm.trackSlots = Number(res.trackSlots) > 0 ? Number(res.trackSlots) : 1
    meetForm.fieldSlots = Number(res.fieldSlots) > 0 ? Number(res.fieldSlots) : 2
    // 自定义项目顺序与田赛分组
    meetForm.eventOrder = Array.isArray(res.eventOrder) ? [...res.eventOrder] : []
    meetForm.fieldGroups = (Array.isArray(res.fieldGroups) ? res.fieldGroups : [])
      .map(g => ({ name: g?.name || '', eventIds: Array.isArray(g?.eventIds) ? [...g.eventIds] : [] }))
    buildEventOrder()
    // 服务端已自动填充 gradeOrder（跟随年级设置或已显式定制）
    useCustomOrder.value = !!res.gradeOrderCustom
    meetForm.gradeOrder = (res.gradeOrder && res.gradeOrder.length) ? [...res.gradeOrder] : []
    defaultOrderSnapshot.value = [...meetForm.gradeOrder]
  } catch (e) {
    // 读取失败仍可编辑默认值
  }
}

function onCustomOrderChange(val) {
  // 从“跟随”切到“自定义”时，以当前（推导）顺序为底稿
  if (val && !meetForm.gradeOrder.length) {
    try {
      meetForm.gradeOrder = [...defaultOrderSnapshot.value]
    } catch (e) { /* ignore */ }
  }
}

function moveGrade(index, dir) {
  const target = index + dir
  if (target < 0 || target >= meetForm.gradeOrder.length) return
  const arr = [...meetForm.gradeOrder]
  ;[arr[index], arr[target]] = [arr[target], arr[index]]
  meetForm.gradeOrder = arr
}

// 打开配置时抓一份“跟随”底稿，供切到自定义时回填
const defaultOrderSnapshot = ref([])

function syncDates() {
  if (!meetForm.startDate) return
  meetForm.dayConfigs.forEach((dc, i) => {
    const d = new Date(meetForm.startDate)
    d.setDate(d.getDate() + i)
    dc.date = d.toISOString().slice(0, 10)
  })
}

function syncDays() {
  const n = Number(meetForm.days) || 2
  while (meetForm.dayConfigs.length < n) {
    meetForm.dayConfigs.push({
      day: meetForm.dayConfigs.length + 1, date: '', extraMinutes: 0, slots: blankSlots()
    })
  }
  meetForm.dayConfigs = meetForm.dayConfigs.slice(0, n)
  meetForm.dayConfigs.forEach((dc, i) => { dc.day = i + 1 })
  syncDates()
}

function onAutoDaysChange() {
  // 切换自动推算时无需额外动作：关闭天数输入，编排阶段由后端按报名规模推算
}

function addSlot(dc) {
  const keys = 'ABCDEFG'.split('')
  const key = keys[dc.slots.length] || 'X' + dc.slots.length
  const start = dc.slots.length ? dc.slots[dc.slots.length - 1].end : '14:00'
  dc.slots.push({ key, name: '下午', start, end: '17:30' })
}

function removeSlot(dc, si) {
  if (dc.slots.length <= 1) return
  dc.slots.splice(si, 1)
}

async function saveMeetConfig() {
  if (!meetForm.startDate) { ElMessage.warning('请选择运动会开始日期'); return }
  const cleanVenues = meetForm.venues
    .filter(v => v && String(v.name || '').trim())
    .map(v => ({ name: String(v.name).trim(), code: String(v.code || '').trim() }))
  if (!cleanVenues.length) { ElMessage.warning('请至少配置一个场地（需填写场地名称）'); return }
  const maxSlots = Math.max(1, cleanVenues.length)
  if (meetForm.trackSlots > maxSlots || meetForm.fieldSlots > maxSlots) {
    ElMessage.warning(`并数不能超过场地数量（当前 ${maxSlots} 个场地）`)
    return
  }
  for (const dc of meetForm.dayConfigs) {
    if (!dc.slots.length) { ElMessage.warning(`第 ${dc.day} 天至少需要一个时段`); return }
  }
  savingConfig.value = true
  try {
    const payload = buildMeetSchedulePayload()
    await request.put('/system/meet-schedule', payload)
    ElMessage.success('运动会日程配置已保存')
    showConfigDialog.value = false
  } catch (e) {
    // 拦截器已提示
  } finally {
    savingConfig.value = false
  }
}

  return {
    showConfigDialog, savingConfig, useCustomOrder,
    meetForm, venueCount, venueCodeMap, loadVenueCodes, venueCode,
    addVenue, removeVenue,
    allEvents, eventOrderList, fieldEvents, buildEventOrder, moveEvent, resetEventOrder,
    dragIndex, reordering, buildMeetSchedulePayload,
    onDragStart, onDragOver, onDrop, onDragEnd, commitEventOrder,
    addFieldGroup, fetchEvents,
    orderPresets, activeOrderPresetId, activeOrderPreset, loadOrderPresets,
    currentOrderSnapshot, saveOrderPreset, updateOrderPreset, applyOrderPreset,
    deleteOrderPreset, restoreOrderPreset,
    blankSlots, openMeetConfig, onCustomOrderChange, moveGrade, defaultOrderSnapshot,
    syncDates, syncDays, onAutoDaysChange, addSlot, removeSlot, saveMeetConfig
  }
}
