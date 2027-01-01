<template>
  <el-card shadow="never">
    <template #header>
      <div class="card-head"><span>分类日志与分层归档（log/&lt;type&gt;/&lt;date&gt;/）</span><el-button size="small" @click="load">刷新</el-button></div>
    </template>
    <el-alert type="info" :closable="false" show-icon
              title="按 nvs 分层归档方案：日志按类型与日期分目录，日包聚合为周包；产物比源新则幂等跳过，随导出压缩包一并打包供下载。" />
    <h4 style="margin:14px 0 8px">归档产物</h4>
    <el-table :data="logs.archives || []" border size="small">
      <el-table-column prop="level" label="层级" width="100" />
      <el-table-column prop="name" label="文件" />
      <el-table-column label="大小" width="120"><template #default="{ row }">{{ formatSize(row.size) }}</template></el-table-column>
      <el-table-column prop="modifiedAt" label="时间" width="220" />
    </el-table>
    <h4 style="margin:14px 0 8px">源日志目录</h4>
    <el-table :data="logs.sources || []" border size="small">
      <el-table-column prop="path" label="相对路径" />
      <el-table-column label="大小" width="120"><template #default="{ row }">{{ formatSize(row.size) }}</template></el-table-column>
    </el-table>
  </el-card>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

const logs = ref({ archives: [], sources: [] })
const formatSize = n => !n ? '0 B' : n < 1024 ? n + ' B' : n < 1048576 ? (n / 1024).toFixed(1) + ' KB' : (n / 1048576).toFixed(1) + ' MB'
async function load () {
  try { logs.value = await request.get('/saas/exports/logs') } catch (e) { ElMessage.error(e.message || '加载日志失败') }
}
onMounted(load)
</script>

<style scoped>
.card-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
</style>
