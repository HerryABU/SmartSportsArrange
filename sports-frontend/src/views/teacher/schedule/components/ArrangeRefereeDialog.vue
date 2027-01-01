<template>
    <el-dialog :model-value="modelValue" @update:model-value="$emit('update:modelValue', $event)" title="组次裁判调整" width="760px" :close-on-click-modal="false">
      <div v-if="refereeAssignments" class="referee-adjust">
        <div class="ref-adjust-tip">
          <el-icon><Medal /></el-icon>
          <span>本项目每组次需安排 <b>{{ refereeAssignments.refereesPerGroup }}</b> 名裁判。
          下方逐组次勾选裁判，保存后即时生效；重新「执行编排」会按「组次裁判数量」自动重排并覆盖此处调整。</span>
        </div>
        <el-table :data="refereeEditItems" size="small" border max-height="420">
          <el-table-column label="年级组" prop="grade" width="110" align="center" />
          <el-table-column label="性别" width="80" align="center">
            <template #default="{ row }">{{ row.gender === 'M' ? '男' : (row.gender === 'F' ? '女' : row.gender) }}</template>
          </el-table-column>
          <el-table-column label="赛次" width="80" align="center">
            <template #default="{ row }">{{ row.round === 'final' ? '决赛' : (row.round === 'preliminary' ? '预赛' : row.round) }}</template>
          </el-table-column>
          <el-table-column label="组次" width="70" align="center" prop="heat" />
          <el-table-column label="裁判">
            <template #default="{ row }">
              <el-select v-model="row.selectedIds" multiple filterable placeholder="选择裁判" style="width:100%">
                <el-option v-for="r in allReferees" :key="r.id" :label="r.name + (r.specialties?.length ? '（' + r.specialties.join('/') + '）' : '')" :value="r.id" />
              </el-select>
            </template>
          </el-table-column>
        </el-table>
      </div>
      <el-empty v-else description="暂无可调整的裁判分配（请先执行编排）" />
      <template #footer>
        <el-button @click="$emit('update:modelValue', false)">取消</el-button>
        <el-button type="primary" @click="$emit('save')" :loading="refereeAdjusting" :icon="Medal">
          保存调整
        </el-button>
      </template>
    </el-dialog>
</template>

<script setup>
/** 组次裁判调整对话框：逐组次勾选裁判（手工覆盖智能分配），保存逻辑在父页 useRefereeAdjust。 */
import { Medal } from '@element-plus/icons-vue'

defineProps({
  modelValue: { type: Boolean, default: false },
  refereeAssignments: { type: Object, default: null },
  refereeEditItems: { type: Array, default: () => [] },
  allReferees: { type: Array, default: () => [] },
  refereeAdjusting: { type: Boolean, default: false }
})

import '@/styles/arrange-dialogs.css'

defineEmits(['update:modelValue', 'save'])
</script>
