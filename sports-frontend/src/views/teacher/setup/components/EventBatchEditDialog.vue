<template>
    <!-- ===== 批量修改（留空 = 不修改） ===== -->
    <el-dialog v-model="batchEditVisible" title="批量修改比赛项目" width="620px" :close-on-click-modal="false"
      @closed="resetBatchEdit">
      <el-alert type="warning" show-icon :closable="false" style="margin-bottom:12px"
        title="以下字段留空表示「不修改」该属性；已选项目将全部应用填写项。" />
      <div class="be-names">
        已选：<el-tag v-for="r in selectedRows" :key="r.id" size="small" effect="plain" style="margin:2px">{{ r.name }}</el-tag>
      </div>
      <el-form label-width="100px" style="margin-top:10px">
        <el-form-item label="项目类型">
          <el-select v-model="batchPatch.eventType" placeholder="不修改" clearable style="width: 100%">
            <el-option label="径赛（田径/竞速）" value="径赛" />
            <el-option label="田赛（跳跃/投掷）" value="田赛" />
          </el-select>
          <div class="form-tip">改为田赛会自动置道次 0 并关闭预赛；改为径赛保持原预赛设置</div>
        </el-form-item>
        <el-form-item label="性别组">
          <el-select v-model="batchPatch.gender" placeholder="不修改" clearable style="width: 100%">
            <el-option label="男子组" value="男子组" />
            <el-option label="女子组" value="女子组" />
            <el-option label="混合组" value="混合组" />
          </el-select>
        </el-form-item>
        <!-- 筛选链字段（只影响预赛淘汰晋级与组内名次，不影响编排与赛程） -->
        <el-form-item label="排名顺序">
          <el-select v-model="batchPatch.rankOrder" placeholder="不修改" clearable style="width: 100%">
            <el-option label="从小到大（成绩越小越靠前 · 径赛时间）" :value="0" />
            <el-option label="从大到小（成绩越大越靠前 · 田赛距离/高度）" :value="1" />
          </el-select>
          <div class="form-tip">筛选链口径。田赛项目批量改成「从大到小」，否则晋级会取到成绩最差的</div>
        </el-form-item>
        <el-form-item label="筛选后人数">
          <el-input-number v-model="batchPatch.advanceCount" :min="1" :max="99" :clearable="true"
            value-on-clear="null" placeholder="不修改（按人数）" style="width: 100%" />
          <div class="form-tip">按人数筛选：取前 N 名晋级</div>
        </el-form-item>
        <el-form-item label="筛选后百分比">
          <el-input-number v-model="batchPatch.advancePercent" :min="0.1" :max="100" :step="0.1" :clearable="true"
            value-on-clear="null" placeholder="不修改（按百分比）" style="width: 100%" />
          <div class="form-tip">按百分比筛选：取前 P%。<b>只填一个即可</b>——另一个由后端按每行自己的基数逐行算出
            （各项目报名数不同，所以不能在界面上算一个通用值）。两个都填时以你填的为准</div>
        </el-form-item>
        <el-form-item label="年级组">
            <el-select v-model="batchPatch.gradeGroup" placeholder="不修改（多选覆盖）" clearable filterable multiple collapse-tags collapse-tags-tooltip style="width: 100%">
              <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="道次">
          <el-input-number v-model="batchPatch.laneCount" :min="0" :max="12" :clearable="true"
            value-on-clear="null" placeholder="不修改" style="width: 100%" />
          <div class="form-tip">田赛填 0；径赛为跑道数（默认 8）</div>
        </el-form-item>
        <el-form-item label="团体人数">
          <el-input-number v-model="batchPatch.teamSize" :min="0" :max="99" :clearable="true"
            value-on-clear="null" placeholder="0=个人" style="width: 100%" />
        </el-form-item>
        <el-form-item label="项目内并发">
          <el-input-number v-model="batchPatch.concurrency" :min="1" :max="60" value-on-clear="null"
            placeholder="不修改" style="width: 100%" />
        </el-form-item>
        <el-form-item label="并行捆绑组">
          <el-input v-model="batchPatch.bundleGroup" placeholder="不修改（如 A/B/C，同字母同批并行）" maxlength="10" style="width:100%" />
        </el-form-item>
        <el-form-item label="组次裁判数量">
          <el-input-number v-model="batchPatch.refereesPerGroup" :min="0" :max="20" value-on-clear="null"
            placeholder="不修改" style="width:100%" />
        </el-form-item>
        <el-form-item label="抽签（随机道次）">
          <el-switch v-model="batchPatch.drawLots" />
        </el-form-item>
        <el-form-item label="每组次几人">
          <el-input-number v-model="batchPatch.groupSize" :min="1" :max="200" value-on-clear="null"
            placeholder="不修改（单组人数）" style="width:100%" />
        </el-form-item>
        <el-form-item label="默认场地">
          <el-input v-model="batchPatch.defaultVenue" placeholder="不修改（留空）" maxlength="50" style="width:100%" />
        </el-form-item>
        <el-form-item label="场地编码">
          <el-input v-model="batchPatch.defaultVenueCode" placeholder="不修改（留空，如 TRACK/FIELD_A/SWIM）" maxlength="20" style="width:100%" />
        </el-form-item>
        <el-form-item label="启用状态">
          <el-select v-model="batchPatch.enabled" placeholder="不修改" clearable style="width: 100%">
            <el-option label="启用" :value="true" />
            <el-option label="禁用" :value="false" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="batchEditVisible = false">取消</el-button>
        <el-button type="primary" :loading="batchEditSubmitting" @click="submitBatchEdit">
          应用到 {{ selectedRows.length }} 个项目
        </el-button>
      </template>
    </el-dialog>
</template>

<script setup lang="ts">
import { useEventBatchEdit } from '@/composables/events/dialogs/useEventBatchEdit'
import type { EventItem, QualifyBaseMode } from '@/types/event'
import '@/styles/events-dialogs.css'

const props = defineProps<{
  modelValue: boolean
  gradeOptions: string[]
  selectedRows: EventItem[]
  qualifyBaseMode: QualifyBaseMode
}>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; saved: []; 'clear-selection': [] }>()

const { batchEditVisible, batchEditSubmitting, batchPatch, resetBatchEdit, submitBatchEdit } =
  useEventBatchEdit(props, emit)
</script>
