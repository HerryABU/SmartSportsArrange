<template>
    <el-dialog :model-value="modelValue" @update:model-value="$emit('update:modelValue', $event)" title="编排自检报告" width="580px">
      <div v-if="verifyResult">
        <el-alert
          :title="verifyResult.valid ? '编排正确：全部硬约束通过' : ('发现 ' + (verifyResult.violationCount || 0) + ' 处问题')"
          :type="verifyResult.valid ? 'success' : 'error'"
          :closable="false"
          show-icon
        />
        <div v-if="verifyResult.violations && verifyResult.violations.length" class="verify-list">
          <div v-for="(v, i) in verifyResult.violations" :key="i" class="verify-item">
            <el-tag size="small" type="danger">{{ v.type }}</el-tag>
            <span class="verify-msg">{{ v.message }}</span>
          </div>
        </div>
        <div class="verify-meta">
          校验组次：{{ verifyResult.checkedHeats }} · 生成时间：{{ verifyResult.generatedAt }}
        </div>
      </div>
      <el-empty v-else description="点击「自检」开始校验" />
      <template #footer>
        <el-button type="primary" @click="$emit('recheck')" :loading="verifying" :icon="CircleCheck">重新自检</el-button>
        <el-button @click="$emit('update:modelValue', false)">关闭</el-button>
      </template>
    </el-dialog>
</template>

<script setup>
/** 编排自检报告对话框：硬约束校验结果展示，重新自检由父页 useArrangeTools 执行。 */
import { CircleCheck } from '@element-plus/icons-vue'

defineProps({
  modelValue: { type: Boolean, default: false },
  verifyResult: { type: Object, default: null },
  verifying: { type: Boolean, default: false }
})

import '@/styles/arrange-dialogs.css'

defineEmits(['update:modelValue', 'recheck'])
</script>
