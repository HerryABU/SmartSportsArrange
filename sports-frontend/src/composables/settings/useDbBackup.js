import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'
import { downloadApi } from '@/utils/download'

/** 数据库备份列表、立即备份、删除与下载。 */
export function useDbBackup () {
const backupList = ref([])
const backupLoading = ref(false)
const backingUp = ref(false)

async function fetchBackupList() {
  backupLoading.value = true
  try {
    const res = await request.get('/backup/list')
    backupList.value = Array.isArray(res) ? res : []
  } catch (e) { console.error(e); backupList.value = [] }
  finally { backupLoading.value = false }
}

async function doBackupNow() {
  backingUp.value = true
  try {
    await request.post('/backup/now')
    ElMessage.success('备份完成')
    fetchBackupList()
  } catch (e) { console.error(e) }
  finally { backingUp.value = false }
}

async function deleteBackup(row) {
  try {
    await ElMessageBox.confirm(`确定删除备份「${row.fileName}」吗？`, '提示', { type: 'warning' })
    await request.delete('/backup/' + encodeURIComponent(row.fileName))
    ElMessage.success('删除成功')
    fetchBackupList()
  } catch (e) { if (e !== 'cancel') console.error(e) }
}

async function downloadBackup(row) {
  try {
    await downloadApi('/backup/download/' + encodeURIComponent(row.fileName), row.fileName || 'backup.zip')
    ElMessage.success('备份下载中')
  } catch (e) { ElMessage.error(e?.message || '备份下载失败，请重新登录后再试') }
}

  return { backupList, backupLoading, backingUp, fetchBackupList, doBackupNow, deleteBackup, downloadBackup }
}
