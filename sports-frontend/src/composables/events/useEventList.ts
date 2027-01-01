import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import type { EventItem } from '@/types/event'

/** 项目列表查询、筛选、分页、年级下拉与行级启停/删除。 */
export function useEventList () {
const loading = ref(false)

const tableData = ref<EventItem[]>([])

// 年级下拉：动态来自 系统设置·年级管理（不硬编码）

const gradeOptions = ref<string[]>([])

const filters = reactive({
  grade: '',
  gender: '',
  eventType: '',
})

const pagination = reactive({
  page: 1,
  size: 10,
  total: 0,
})

// ==================== 方法 ====================

// 加载数据
async function fetchData() {
  loading.value = true
  try {
    const params: Record<string, string | number> = {
      page: pagination.page,
      size: pagination.size,
    }
    if (filters.grade) params.grade = filters.grade
    if (filters.gender) params.gender = filters.gender
    if (filters.eventType) params.eventType = filters.eventType

    const res = await request.get('/events', { params })
    // 拦截器已解包 res.data，可能是 { records, total } 或直接是数组
    if (Array.isArray(res)) {
      tableData.value = res
      pagination.total = res.length
    } else if (res && res.records) {
      tableData.value = res.records
      pagination.total = res.total ?? 0
    } else if (res && res.total !== undefined) {
      tableData.value = res.records ?? []
      pagination.total = res.total
    } else {
      tableData.value = (res as any) ?? []
      pagination.total = tableData.value.length
    }
  } catch {
    // 错误由拦截器统一处理
  } finally {
    loading.value = false
  }
}

// 筛选变化
function handleFilterChange() {
  pagination.page = 1
  fetchData()
}

// 分页
function handlePageChange(page: number) {
  pagination.page = page
  fetchData()
}

function handleSizeChange(size: number) {
  pagination.size = size
  pagination.page = 1
  fetchData()
}

// ==================== 生命周期 ====================
async function loadGradeOptions() {
  try {
    const res = await request.get('/system/grades')
    const list = Array.isArray(res) ? res : (res?.records || [])
    gradeOptions.value = list.map((g: any) => (g && g.name) || '').filter(Boolean)
  } catch {
    gradeOptions.value = []
  }
}

onMounted(() => {
  fetchData()
  loadGradeOptions()
})

// 启用/禁用
async function handleToggleStatus(row: EventItem, val: boolean) {
  const action = val ? '启用' : '禁用'
  try {
    await ElMessageBox.confirm(
      `确定要${action}项目"${row.name}"吗？`,
      `${action}确认`,
      {
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        type: 'warning',
      }
    )
  } catch {
    // 用户取消，回滚 switch
    fetchData()
    return
  }

  try {
    await request.put(`/events/${row.id}/status`, { enabled: val })
    ElMessage.success(`项目已${action}`)
    fetchData()
  } catch {
    fetchData()
  }
}

// 删除
async function handleDelete(row: EventItem) {
  try {
    await ElMessageBox.confirm(
      `确定要删除项目"${row.name}"吗？删除后不可恢复。`,
      '删除确认',
      {
        confirmButtonText: '确定删除',
        cancelButtonText: '取消',
        type: 'warning',
      }
    )
  } catch {
    return
  }

  try {
    await request.delete(`/events/${row.id}`)
    ElMessage.success('项目已删除')
    // 如果当前页删空，回到上一页
    if (tableData.value.length === 1 && pagination.page > 1) {
      pagination.page--
    }
    fetchData()
  } catch {
    // 错误由拦截器统一处理
  }
}

  return {
    loading, tableData, gradeOptions, filters, pagination,
    fetchData, handleFilterChange, handlePageChange, handleSizeChange,
    handleToggleStatus, handleDelete, loadGradeOptions
  }
}
