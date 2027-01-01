<template>
      <el-tab-pane v-if="authStore.isAdmin" label="数据库备份" name="backup">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>数据库备份（支持定期自动备份）</span>
              <el-button type="primary" :loading="backingUp" :icon="Upload" @click="doBackupNow">立即备份</el-button>
            </div>
          </template>
          <el-alert type="info" :closable="false" show-icon style="margin-bottom:16px"
            title="系统每天凌晨 3 点自动备份，备份文件保存在 data/backup 目录，保留最近 30 天。" />
          <el-table :data="backupList" v-loading="backupLoading" border stripe>
            <el-table-column prop="fileName" label="文件名" min-width="220" />
            <el-table-column prop="sizeLabel" label="大小" width="100" align="center" />
            <el-table-column prop="time" label="备份时间" width="180" align="center" />
            <el-table-column label="操作" width="160" align="center">
              <template #default="{ row }">
                <el-button type="primary" link size="small" @click="downloadBackup(row)">下载</el-button>
                <el-button type="danger" link size="small" @click="deleteBackup(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!backupLoading && !backupList.length" description="暂无备份" :image-size="80" />
        </el-card>
      </el-tab-pane>
</template>

<script setup>
import { onMounted } from 'vue'
import { Upload } from '@element-plus/icons-vue'
import { useDbBackup } from '@/composables/settings/useDbBackup'

const { backupList, backupLoading, backingUp, fetchBackupList, doBackupNow, deleteBackup, downloadBackup } = useDbBackup()

onMounted(fetchBackupList)
</script>
