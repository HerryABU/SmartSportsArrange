<template>
    <!-- ===== 批量新增（公共字段 + 每行一个项目名[可选,编码]） ===== -->
    <el-dialog v-model="batchAddVisible" title="批量新增比赛项目" width="760px" :close-on-click-modal="false"
      top="5vh" @closed="resetBatchAdd">
      <el-alert type="info" show-icon :closable="false" style="margin-bottom:12px"
        title="下方先填好公共属性，再在文本区每行输入一个项目（支持「项目名」或「项目名,编码」），实时预览后可一次创建。单条失败不影响其它项目。" />
      <div class="batch-common">
        <el-form label-width="96px" label-position="top" class="bc-grid">
          <el-form-item label="项目类型" required>
            <el-radio-group v-model="batchAddForm.eventType" size="default">
              <el-radio-button value="径赛">径赛</el-radio-button>
              <el-radio-button value="田赛">田赛</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="性别组" required>
            <el-select v-model="batchAddForm.gender" style="width: 100%">
              <el-option label="男子组" value="男子组" />
              <el-option label="女子组" value="女子组" />
              <el-option label="混合组" value="混合组" />
            </el-select>
          </el-form-item>
          <el-form-item label="年级组">
            <el-select v-model="batchAddForm.gradeGroup" placeholder="可多选年级组" clearable filterable multiple collapse-tags collapse-tags-tooltip style="width: 100%">
              <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
            </el-select>
          </el-form-item>
          <el-form-item label="团体人数">
            <el-input-number v-model="batchAddForm.teamSize" :min="0" :max="99" style="width: 100%" />
            <div class="form-tip">0 = 个人项目；&gt;0（如接力4）为团体</div>
          </el-form-item>
          <el-form-item v-if="batchAddForm.eventType === '径赛'" label="预赛淘汰">
            <el-switch v-model="batchAddForm.needHeats" inline-prompt active-text="预赛→决赛"
              inactive-text="直接决赛" />
            <template v-if="batchAddForm.needHeats">
              <div class="form-tip" style="margin-top:4px">筛选后人数
                <el-input-number v-model="batchAddForm.advanceCount" :min="1" :max="99" size="small"
                  :clearable="true" value-on-clear="null" style="width:130px"
                  @change="onBatchAddCountChange" />
                <span style="margin-left:8px">或百分比</span>
                <el-input-number v-model="batchAddForm.advancePercent" :min="0.1" :max="100" :step="0.1"
                  size="small" :clearable="true" value-on-clear="null" style="width:120px;margin-left:6px"
                  @change="onBatchAddPercentChange" />
                <span style="margin-left:4px">%</span>
              </div>
              <div class="form-tip">改一个另一个自动算出（基数：最大报名人数，新增时还没有报名数）。百分比向上取整、至少 1 人</div>
            </template>
          </el-form-item>
          <el-form-item v-if="batchAddForm.eventType === '径赛'" label="排名顺序">
            <el-select v-model="batchAddForm.rankOrder" size="small" style="width: 100%">
              <el-option label="从小到大（成绩越小越靠前 · 径赛时间）" :value="0" />
              <el-option label="从大到小（成绩越大越靠前）" :value="1" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="batchAddForm.eventType === '田赛'" label="排名顺序">
            <el-select v-model="batchAddForm.rankOrder" size="small" style="width: 100%">
              <el-option label="从大到小（成绩越大越靠前 · 田赛距离/高度）" :value="1" />
              <el-option label="从小到大（成绩越小越靠前）" :value="0" />
            </el-select>
          </el-form-item>
          <el-form-item label="最大报名人数">
            <el-input-number v-model="batchAddForm.maxParticipants" :min="1" :max="999" style="width: 100%" />
          </el-form-item>
          <el-form-item label="默认场地">
            <el-input v-model="batchAddForm.defaultVenue" placeholder="如 田径场（选填）" maxlength="50" style="width:100%" />
          </el-form-item>
        </el-form>
      </div>

      <div class="batch-names-head">
        <span class="batch-label2">项目名称列表（一行一个）</span>
        <span class="batch-hint">支持「项目名,编码」两段，如：<code>100米,100M</code></span>
      </div>
      <el-input v-model="batchAddNames" type="textarea" :rows="6" class="batch-names"
        placeholder="100米,100M&#10;200米,200M&#10;4×100米接力,4X100M" />
      <div v-if="batchItems.length" class="batch-preview">
        <span class="bp-title">预览（共 {{ batchItems.length }} 项，将按上方公共属性创建）：</span>
        <div class="bp-tiles">
          <el-tag v-for="(it, i) in batchItems" :key="i" closable size="large" effect="plain"
            @close="removePreviewItem(i)">
            <b>{{ it.name }}</b><span v-if="it.code" class="bp-code">{{ it.code }}</span>
          </el-tag>
        </div>
      </div>
      <template #footer>
        <el-button @click="batchAddVisible = false">取消</el-button>
        <el-button :disabled="!batchItems.length" @click="batchAddNames = ''">清空名称</el-button>
        <el-button type="primary" :loading="batchAddSubmitting" :disabled="!batchItems.length"
          @click="submitBatchAdd">
          创建 {{ batchItems.length }} 个项目
        </el-button>
      </template>
    </el-dialog>

</template>

<script setup lang="ts">
import { useEventBatchAdd } from '@/composables/events/dialogs/useEventBatchAdd'
import type { QualifyBaseMode } from '@/types/event'
import '@/styles/events-dialogs.css'

const props = defineProps<{
  modelValue: boolean
  gradeOptions: string[]
  totalCount: number
  qualifyBaseMode: QualifyBaseMode
}>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; saved: [] }>()

const {
  batchAddVisible, batchAddSubmitting, batchAddNames, batchItems, batchAddForm,
  removePreviewItem, onBatchAddCountChange, onBatchAddPercentChange,
  resetBatchAdd, submitBatchAdd
} = useEventBatchAdd(props, emit)
</script>
