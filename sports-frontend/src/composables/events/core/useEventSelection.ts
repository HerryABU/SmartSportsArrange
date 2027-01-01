import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import type { EventItem } from '@/types/event'

/**
 * 项目表格勾选与批量启停/删除。
 * 依赖列表域的 tableData / pagination / fetchData，由 deps 注入。
 */
export function useEventSelection (deps: {
  tableData: { value: EventItem[] }
  pagination: { page: number; total: number }
  fetchData: () => void
}) {
const tableRef = ref<any>()
const multipleSelection = ref<EventItem[]>([])

function onSelectionChange(rows: EventItem[]) {
  multipleSelection.value = rows
}
function clearSelection() {
  tableRef.value?.clearSelection()
}

async function batchSetStatus(enabled: boolean) {
  const ids = multipleSelection.value.map(r => r.id).filter(Boolean) as number[]
  if (!ids.length) return
  const action = enabled ? '启用' : '禁用'
  try {
    await ElMessageBox.confirm(`确定要${action}已选的 ${ids.length} 个项目吗？`, `${action}确认`, { type: 'warning' })
  } catch {
    return
  }
  try {
    const res: any = await request.post('/events/batch-status', { ids, enabled })
    ElMessage.success(`批量${action}完成：成功 ${res?.success || 0} 条，失败 ${res?.failed || 0} 条`)
    clearSelection()
    deps.fetchData()
  } catch {
    // 拦截器已提示
  }
}

async function confirmBatchDelete() {
  const rows = multipleSelection.value
  const ids = rows.map(r => r.id).filter(Boolean) as number[]
  if (!ids.length) return
  const names = rows.slice(0, 5).map(r => r.name).join('、') + (rows.length > 5 ? ` 等 ${rows.length} 个` : '')
  try {
    await ElMessageBox.confirm(
      `确定删除已选 ${ids.length} 个项目（${names}）吗？删除后不可恢复。`,
      '批量删除确认',
      { confirmButtonText: '确定删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    const res: any = await request.post('/events/batch-delete', { ids })
    ElMessage.success(`批量删除完成：成功 ${res?.success || 0} 条，失败 ${res?.failed || 0} 条`)
    if (deps.tableData.value.length === ids.length && deps.pagination.page > 1) deps.pagination.page--
    clearSelection()
    deps.fetchData()
  } catch {
    // 拦截器已提示
  }
}

  return { tableRef, multipleSelection, onSelectionChange, clearSelection, batchSetStatus, confirmBatchDelete }
}
