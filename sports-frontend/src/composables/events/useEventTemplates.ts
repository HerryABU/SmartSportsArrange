import { ref, reactive, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import type { TemplateItem, TemplatePreset } from '@/types/event'

/**
 * 项目预设模板方案：命名方案拉取、另存/覆盖/删除/恢复、本地增删模板项。
 * 供 EventTemplateDialog 使用；选择某条模板由对话框 emit('select', tpl) 交给父组件打开新增表单。
 */
export function useEventTemplates () {
  const templateDialogVisible = ref(false)
  const templateCategory = ref('跑步类')
const FALLBACK_TEMPLATES: TemplateItem[] = [
  { name: '100米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '100米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '200米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '200米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '400米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '400米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '800米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '800米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '1500米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '1500米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '跳高', eventType: '田赛', gender: '男子组', category: '跳跃类' },
  { name: '跳高', eventType: '田赛', gender: '女子组', category: '跳跃类' },
  { name: '跳远', eventType: '田赛', gender: '男子组', category: '跳跃类' },
  { name: '跳远', eventType: '田赛', gender: '女子组', category: '跳跃类' },
  { name: '铅球', eventType: '田赛', gender: '男子组', category: '投掷类' },
  { name: '铅球', eventType: '田赛', gender: '女子组', category: '投掷类' },
  { name: '实心球', eventType: '田赛', gender: '男子组', category: '投掷类' },
  { name: '实心球', eventType: '田赛', gender: '女子组', category: '投掷类' },
  { name: '4×100米接力', eventType: '径赛', gender: '男子组', category: '接力类' },
  { name: '4×100米接力', eventType: '径赛', gender: '女子组', category: '接力类' },
  { name: '4×100米接力', eventType: '径赛', gender: '混合组', category: '接力类' },
]

interface TemplatePreset {
  id: number
  name: string
  note?: string
  templates: TemplateItem[]
  builtin?: boolean
  deleted?: boolean
}
const templatePresets = ref<TemplatePreset[]>([])
const activePresetId = ref<number | null>(null)
const activePreset = computed(() => templatePresets.value.find(p => p.id === activePresetId.value) || null)
// 当前方案的项目，按分类投影给四个 Tab；分类缺失的按项目类型兜底归入跑步/跳跃类
const activeTemplates = computed<TemplateItem[]>(() =>
  activePreset.value?.templates || FALLBACK_TEMPLATES)
const runningTemplates = computed(() => activeTemplates.value.filter(t =>
  (t.category || (t.eventType === '径赛' ? '跑步类' : '跳跃类')) === '跑步类'))
const jumpingTemplates = computed(() => activeTemplates.value.filter(t =>
  (t.category || '') === '跳跃类'))
const throwingTemplates = computed(() => activeTemplates.value.filter(t =>
  (t.category || '') === '投掷类'))
const relayTemplates = computed(() => activeTemplates.value.filter(t =>
  (t.category || '') === '接力类' || (t.name || '').includes('接力')))
// 仅「自定义 + 未删除」方案允许增删模板项与覆盖更新；内置/已删方案只读
const editablePreset = computed(() =>
  !!activePreset.value && !activePreset.value.builtin && !activePreset.value.deleted)
const newTemplate = reactive({ name: '', eventType: '径赛', gender: '男子组', category: '跑步类' })

async function loadTemplatePresets() {
  try {
    const res: any = await request.get('/system/template-presets')
    const list = Array.isArray(res?.data) ? res.data : (Array.isArray(res) ? res : [])
    templatePresets.value = list
    // 列表含软删方案（供恢复），默认选中第一个「未删除」的方案
    if (!activePresetId.value || !list.some((p: TemplatePreset) => p.id === activePresetId.value && !p.deleted)) {
      const first = list.find((p: TemplatePreset) => !p.deleted)
      activePresetId.value = first ? first.id : (list.length ? list[0].id : null)
    }
  } catch {
    templatePresets.value = []
    activePresetId.value = null
  }
}

function onPresetChange() { /* activeTemplates 是 computed，切换 id 自动重算 */ }

async function saveCurrentAsPreset() {
  try {
    const { value: name } = await ElMessageBox.prompt('给这套模板起个名字', '另存为模板方案', {
      confirmButtonText: '保存', cancelButtonText: '取消', inputPattern: /\S+/,
      inputErrorMessage: '方案名不能为空'
    })
    await request.post('/system/template-presets', {
      name, note: '自定义模板方案', templates: activeTemplates.value.map(t => ({
        name: t.name, eventType: t.eventType, gender: t.gender, category: t.category || ''
      }))
    })
    ElMessage.success('模板方案已保存')
    await loadTemplatePresets()
  } catch (e: any) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '保存失败')
  }
}

async function deleteCurrentPreset() {
  const p = activePreset.value
  if (!p || p.builtin) { ElMessage.warning('内置方案不可删除'); return }
  try {
    await ElMessageBox.confirm(`确定删除模板方案「${p.name}」？`, '提示', { type: 'warning' })
    await request.delete(`/system/template-presets/${p.id}`)
    ElMessage.success('已删除')
    activePresetId.value = null
    await loadTemplatePresets()
  } catch (e: any) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '删除失败')
  }
}

/** 覆盖更新：把当前（可能已增删过）的模板列表写回自定义方案 */
async function updateCurrentPreset() {
  const p = activePreset.value
  if (!p || !editablePreset.value) return
  try {
    await ElMessageBox.confirm(
      `用当前 ${activeTemplates.value.length} 条模板覆盖方案「${p.name}」？`, '覆盖更新',
      { type: 'warning' })
    await request.put(`/system/template-presets/${p.id}`, {
      note: p.note || '', templates: activeTemplates.value.map(t => ({
        name: t.name, eventType: t.eventType, gender: t.gender, category: t.category || ''
      }))
    })
    ElMessage.success('方案已更新')
    await loadTemplatePresets()
  } catch (e: any) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '更新失败')
  }
}

async function restoreCurrentPreset() {
  const p = activePreset.value
  if (!p || !p.deleted) return
  try {
    await request.post(`/system/template-presets/${p.id}/restore`)
    ElMessage.success('方案已恢复')
    await loadTemplatePresets()
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message || '恢复失败')
  }
}

/** 本地增删模板项：直接改响应式方案对象，computed 的四个分类会自动重算 */
function addTemplateItem() {
  const p = activePreset.value
  if (!p || !editablePreset.value) return
  const name = String(newTemplate.name || '').trim()
  if (!name) { ElMessage.warning('请填写项目名称'); return }
  if (!Array.isArray(p.templates)) p.templates = []
  if (p.templates.some(t => t.name === name && t.gender === newTemplate.gender)) {
    ElMessage.warning('同名同组别的项目已存在'); return
  }
  p.templates.push({
    name, eventType: newTemplate.eventType, gender: newTemplate.gender, category: newTemplate.category
  })
  newTemplate.name = ''
  ElMessage.success('已加入当前方案，点「覆盖更新」保存')
}

function removeTemplateItem(tpl: TemplateItem) {
  const p = activePreset.value
  if (!p || !editablePreset.value || !Array.isArray(p.templates)) return
  const i = p.templates.indexOf(tpl)
  if (i >= 0) p.templates.splice(i, 1)
}


// 打开预设模板对话框
function openTemplateDialog() {
  templateCategory.value = '跑步类'
  templateDialogVisible.value = true
  // 每次打开都重新拉取命名方案，保证多端/其他会话的改动即时可见
  loadTemplatePresets()
}

  return {
    templateDialogVisible, templateCategory, templatePresets, activePresetId,
    activePreset, activeTemplates, runningTemplates, jumpingTemplates,
    throwingTemplates, relayTemplates, editablePreset, newTemplate,
    loadTemplatePresets, onPresetChange, saveCurrentAsPreset, deleteCurrentPreset,
    updateCurrentPreset, restoreCurrentPreset, addTemplateItem, removeTemplateItem,
    openTemplateDialog
  }
}
