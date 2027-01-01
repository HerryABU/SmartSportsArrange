<template>
    <!-- 新增/编辑对话框 -->
    <el-dialog
      v-model="formDialogVisible"
      :title="isEdit ? '编辑项目' : '新增项目'"
      width="550px"
      :close-on-click-modal="false"
      @close="resetForm"
    >
      <el-form
        ref="formRef"
        :model="formData"
        :rules="formRules"
        label-width="110px"
      >
        <el-form-item label="项目名称" prop="name">
          <el-input v-model="formData.name" placeholder="请输入项目名称" maxlength="50" show-word-limit />
        </el-form-item>
        <el-form-item label="项目类型" prop="eventType">
          <el-select v-model="formData.eventType" placeholder="请选择项目类型" style="width: 100%"
                     @change="onEventTypeChange">
            <el-option label="径赛（田径/竞速，占道次）" value="径赛" />
            <el-option label="田赛（跳跃/投掷，不占道次）" value="田赛" />
          </el-select>
        </el-form-item>
        <el-form-item label="性别" prop="gender">
          <el-select v-model="formData.gender" placeholder="请选择性别组" style="width: 100%">
            <el-option label="男子组" value="男子组" />
            <el-option label="女子组" value="女子组" />
            <el-option label="混合组" value="混合组" />
          </el-select>
        </el-form-item>
        <el-form-item label="项目编码" prop="code">
          <el-input v-model="formData.code" placeholder="如 100M / TY_F（报名表 F 列可填）" maxlength="20" />
        </el-form-item>
        <el-form-item label="道次" prop="laneCount">
          <el-input-number
            v-model="formData.laneCount"
            :min="0"
            :max="12"
            :disabled="formData.eventType === '田赛'"
            placeholder="径赛填道次，田赛为 0"
            style="width: 100%"
          />
          <div class="form-tip" v-if="formData.eventType === '田赛'">田赛不占道次，固定为 0</div>
          <div class="form-tip" v-else>径赛跑道数（默认 8）</div>
        </el-form-item>
        <template v-if="formData.eventType === '径赛'">
          <el-form-item label="预赛淘汰">
            <el-switch v-model="formData.needHeats" inline-prompt active-text="需要预赛淘汰"
              inactive-text="直接决赛" />
            <div class="form-tip">需要预赛的项目：编排页先「生成预赛 → 录预赛成绩 → 立即计算晋级」，系统自动排出决赛</div>
          </el-form-item>
          <el-form-item label="排名顺序" v-if="formData.needHeats">
            <el-select v-model="formData.rankOrder" style="width: 100%">
              <el-option label="从小到大（成绩越小越靠前 · 径赛时间）" :value="0" />
              <el-option label="从大到小（成绩越大越靠前 · 田赛距离/高度）" :value="1" />
            </el-select>
            <div class="form-tip">筛选链口径：决定按成绩排名时哪一端靠前。<b>田赛必须选「从大到小」</b>，
              否则会把成绩最差的先晋级。只影响预赛淘汰与组内名次，<b>不影响编排与赛程</b>。</div>
          </el-form-item>
          <el-form-item label="筛选后人数" v-if="formData.needHeats">
            <el-input-number v-model="formData.advanceCount" :min="1" :max="99" :clearable="true"
              value-on-clear="null" placeholder="留空 = 按百分比" style="width: 100%"
              @change="onFormCountChange" />
            <div class="form-tip">按<b>人数</b>筛选：全场取前 N 名晋级决赛。
              改这里会自动算出下面的百分比（基数：{{ formQualifyBaseLabel() }}）</div>
          </el-form-item>
          <el-form-item label="筛选后百分比" v-if="formData.needHeats">
            <el-input-number v-model="formData.advancePercent" :min="0.1" :max="100" :step="0.1" :clearable="true"
              value-on-clear="null" placeholder="留空 = 按人数" style="width: 100%"
              @change="onFormPercentChange" />
            <div class="form-tip">按<b>百分比</b>筛选：取前 P%（向上取整、至少 1 人、至多全员）。
              改这里会自动算出上面的人数；两者都填时<b>百分比优先</b>（人数带默认值 8，否则会被它悄悄顶掉）</div>
          </el-form-item>
          <el-form-item label="每组需要人数">
            <el-input-number v-model="formData.maxPerHeat" :min="1" :max="12" style="width: 100%" />
            <div class="form-tip">标准口径：先定每组需要多少人，再按实际报名人数与场地容量算几组、
              每组几道；不满员组从中间道向两翼排，<b>两边道不选</b>（8 道 6 人占 4/5/3/6/2/7）</div>
          </el-form-item>
        </template>
        <el-form-item label="排名顺序" v-if="formData.eventType !== '径赛'">
          <el-select v-model="formData.rankOrder" style="width: 100%">
            <el-option label="从大到小（成绩越大越靠前 · 田赛距离/高度）" :value="1" />
            <el-option label="从小到大（成绩越小越靠前）" :value="0" />
          </el-select>
          <div class="form-tip">筛选链口径：田赛成绩是距离/高度，通常选「从大到小」。
            只影响成绩排名与组内名次，<b>不影响编排与赛程</b>。</div>
        </el-form-item>
        <el-form-item label="团体每队人数" prop="teamSize">
          <el-input-number
            v-model="formData.teamSize"
            :min="0"
            :max="99"
            placeholder="0 = 非团体赛"
            style="width: 100%"
          />
          <div class="form-tip">接力等团体项目填写每队人数（4×100 → 4）；0 表示个人项目</div>
        </el-form-item>
        <el-form-item label="项目内并发" prop="concurrency">
          <el-input-number v-model="formData.concurrency" :min="1" :max="60" style="width: 100%"
            placeholder="同时进行人数" />
          <div class="form-tip">同一时刻该项目可同时进行的人数（田赛=工位数，径赛=每组人数）；留空按道次数（径赛）或 1 人（田赛）</div>
        </el-form-item>
        <el-form-item label="每组次几人" prop="groupSize">
          <el-input-number v-model="formData.groupSize" :min="1" :max="200" style="width: 100%"
            placeholder="单组人数" />
          <div class="form-tip">田赛单组同时进行的人数（如跳远每组 1 人、游泳每组 4 人）；径赛一般等于道次数</div>
        </el-form-item>
        <el-form-item label="并行捆绑组" prop="bundleGroup">
          <el-input v-model="formData.bundleGroup" placeholder="如 A / B / C" maxlength="10" />
          <div class="form-tip">田赛并行捆绑：填<b>相同字母</b>的项目会安排在同一时段并行进行；留空则由编排自动安排</div>
        </el-form-item>
        <el-form-item label="组次裁判数量" prop="refereesPerGroup">
          <el-input-number v-model="formData.refereesPerGroup" :min="0" :max="20" style="width: 100%" placeholder="每个组次需几名裁判" />
          <div class="form-tip">每个组次（heat/组/轮）需安排的裁判人数。田赛如立定跳远一组 5 人填 x 名裁判即填 x；拔河一组 3 人填 3；N 组并行仍按单组填写，系统自动为每组分别安排。留空/0 表示不安排裁判</div>
        </el-form-item>
        <el-form-item label="抽签（随机道次）" prop="drawLots">
          <el-switch v-model="formData.drawLots" active-text="开启" inactive-text="关闭" />
          <div class="form-tip">开启后，组内道次按随机抽签分配（xxx、yyy 同组随机占位），而非按班级顺序固定 x 在 1 道、y 在 2 道。仅作用于非人工锁定占用的道次</div>
        </el-form-item>
        <el-form-item label="默认场地" prop="defaultVenue">
          <el-input v-model="formData.defaultVenue" placeholder="如 田径场 / 田赛A区" maxlength="50" />
        </el-form-item>
        <el-form-item label="场地编码" prop="defaultVenueCode">
          <el-input v-model="formData.defaultVenueCode" placeholder="如 TRACK / FIELD_A / SWIM" maxlength="20" />
          <div class="form-tip">与全局场地编码一致时，该项目固定使用对应场地（独立并发池），可与其他场地并行（如游泳指定独立场馆即与主径赛同排）</div>
        </el-form-item>
        <el-form-item label="最大用时/间隔">
          <div style="display:flex;gap:8px;width:100%;flex-wrap:wrap">
            <el-input-number v-model="formData.maxDurationMinutes" :min="1" :max="600" placeholder="最大用时(分)" style="flex:1" />
            <el-input-number v-model="formData.intervalMinutes" :min="0" :max="120" placeholder="间隔(分)" style="flex:1" />
          </div>
        </el-form-item>
        <el-form-item label="年级组" prop="gradeGroup">
          <el-select v-model="formData.gradeGroup" placeholder="可多选年级组" style="width: 100%" filterable multiple collapse-tags collapse-tags-tooltip>
            <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="最大报名人数" prop="maxParticipants">
          <el-input-number
            v-model="formData.maxParticipants"
            :min="1"
            :max="999"
            placeholder="请输入最大报名人数"
            style="width: 100%"
          />
        </el-form-item>

        <!-- ===== 趣味 / 合作 / 占道 调度开关 ===== -->
        <el-form-item label="趣味运动会">
          <el-switch v-model="formData.funSports" active-text="是(特殊田赛)" inactive-text="否" />
          <div class="form-tip">趣味项目作为「特殊田赛」处理：不占道次、走田赛并行逻辑（含球赛等集体趣味项目）</div>
        </el-form-item>
        <el-form-item label="小组合作">
          <el-switch v-model="formData.cooperative" active-text="是(合并同批)" inactive-text="否" />
          <div class="form-tip">开启后，该项目与同年级同合作组其他项目自动合并到同一时段并行进行</div>
        </el-form-item>
        <el-form-item label="占跑道用田赛法">
          <el-switch v-model="formData.occupiesTrack" active-text="是(需错开径赛)" inactive-text="否" />
          <div class="form-tip">该项目虽用田赛方法（不占道次、并行），但实体占用跑道，必须与真实径赛在时间上错开，避免跑道冲突</div>
        </el-form-item>
        <el-form-item label="每班人数限制" prop="maxPerClass">
          <el-input-number
            v-model="formData.maxPerClass"
            :min="0"
            :max="999"
            placeholder="0=不限制"
            style="width: 100%"
          />
          <div class="form-tip">该项目每个班级最多可报名人数（0 或不填表示不限制）</div>
        </el-form-item>
        <el-form-item label="每批所需时间(分)" prop="perBatchMinutes">
          <el-input-number
            v-model="formData.perBatchMinutes"
            :min="1"
            :max="600"
            placeholder="覆盖全局每批耗时"
            style="width: 100%"
          />
          <div class="form-tip">一组/一批同时上场所需时间，覆盖全局 heatMinutes / fieldPerAthleteMinutes 估算</div>
        </el-form-item>

        <el-form-item label="排序号" prop="sortOrder">
          <el-input-number
            v-model="formData.sortOrder"
            :min="0"
            :max="9999"
            placeholder="数字越小越靠前"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="项目描述" prop="description">
          <el-input
            v-model="formData.description"
            type="textarea"
            :rows="3"
            placeholder="请输入项目描述（选填）"
            maxlength="200"
            show-word-limit
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitLoading" @click="handleSubmit">
          确定
        </el-button>
      </template>
    </el-dialog>

</template>

<script setup lang="ts">
import { useEventForm } from '@/composables/events/dialogs/useEventForm'
import type { EventItem, TemplateItem, QualifyBaseMode } from '@/types/event'
import '@/styles/events-dialogs.css'

const props = defineProps<{
  modelValue: boolean
  editRow: EventItem | null
  template: TemplateItem | null
  gradeOptions: string[]
  qualifyBaseMode: QualifyBaseMode
}>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; saved: [] }>()

const {
  formRef, isEdit, editingId, formDialogVisible, submitLoading,
  formData, formRules, onFormCountChange, onFormPercentChange, formQualifyBaseLabel,
  onEventTypeChange, resetForm, handleSubmit
} = useEventForm(props, emit)
</script>
