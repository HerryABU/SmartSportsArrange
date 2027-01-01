<template>
    <el-dialog :model-value="modelValue" @update:model-value="$emit('update:modelValue', $event)" title="预留模拟空位（项目级编排）" width="720px">
      <el-form :inline="true" class="resv-form">
        <el-form-item label="年级">
          <el-select v-model="resvForm.grade" style="width: 130px">
            <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="性别">
          <el-select v-model="resvForm.gender" clearable style="width: 100px">
            <el-option label="男子" value="M" />
            <el-option label="女子" value="F" />
          </el-select>
        </el-form-item>
        <el-form-item label="赛次">
          <el-select v-model="resvForm.round" style="width: 100px">
            <el-option label="决赛" value="final" />
            <el-option label="预赛" value="preliminary" />
          </el-select>
        </el-form-item>
        <el-form-item label="起始组次">
          <el-input-number v-model="resvForm.heat" :min="1" :max="99" style="width: 110px" />
        </el-form-item>
        <el-form-item label="预留数">
          <el-input-number v-model="resvForm.count" :min="1" :max="20" style="width: 110px" />
        </el-form-item>
        <el-form-item label="时间">
          <el-date-picker v-model="resvForm.scheduledTime" type="datetime" placeholder="预留时间"
            format="YYYY-MM-DD HH:mm" value-format="YYYY-MM-DDTHH:mm" style="width: 190px" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="resvForm.note" style="width: 150px" maxlength="50" placeholder="如：决赛待定名额" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="$emit('submit')" :loading="resvSubmitting" :icon="Grid">预留空位</el-button>
        </el-form-item>
      </el-form>
      <el-divider />
      <el-table v-if="reservations.length" :data="reservations" size="small" max-height="320">
        <el-table-column label="年级" prop="grade" width="110" />
        <el-table-column label="性别" width="70">
          <template #default="{ row }">{{ row.gender === 'M' ? '男' : (row.gender === 'F' ? '女' : '-') }}</template>
        </el-table-column>
        <el-table-column label="赛次" width="70">
          <template #default="{ row }">{{ row.round === 'preliminary' ? '预赛' : '决赛' }}</template>
        </el-table-column>
        <el-table-column label="组次" prop="heat" width="60" align="center" />
        <el-table-column label="道次" prop="lane" width="60" align="center" />
        <el-table-column label="时间" min-width="130">
          <template #default="{ row }">{{ row.scheduledTime ? row.scheduledTime.replace('T', ' ') : '-' }}</template>
        </el-table-column>
        <el-table-column label="备注" prop="note" show-overflow-tooltip />
        <el-table-column label="操作" width="70" align="center">
          <template #default="{ row }">
            <el-button size="small" type="danger" link @click="$emit('remove', row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else description="暂无预留空位" />
      <template #footer>
        <el-button @click="$emit('update:modelValue', false)">关闭</el-button>
      </template>
    </el-dialog>
</template>

<script setup>
/** 预留模拟空位对话框：预留表单与已预留清单，落库逻辑在父页 useArrangeTools。 */
import { Grid } from '@element-plus/icons-vue'

defineProps({
  modelValue: { type: Boolean, default: false },
  resvForm: { type: Object, required: true },
  reservations: { type: Array, default: () => [] },
  resvSubmitting: { type: Boolean, default: false },
  gradeOptions: { type: Array, default: () => [] }
})

import '@/styles/arrange-dialogs.css'

defineEmits(['update:modelValue', 'submit', 'remove'])
</script>
