<template>
    <!-- 规则编排参数抽屉：竞品式「参数配置 → 生成结果」，所有参数真实进入后端规则引擎 -->
    <el-drawer :model-value="modelValue" @update:model-value="$emit('update:modelValue', $event)" title="规则编排参数" size="min(480px, 92vw)" :close-on-click-modal="false">
      <el-alert type="info" show-icon :closable="false" style="margin-bottom:14px"
        title="规则模式为确定性 first-fit：参数改动后点「按规则编排」立即生效，同参数必得同结果。" />
      <el-form label-width="130px" size="default">
        <el-form-item label="分道策略">
          <el-select v-model="ruleParams.ruleLanePolicy" style="width:100%">
            <el-option label="按报名顺序（1,2,3… 道）" value="registration" />
            <el-option label="按成绩种子（4,5,3,6,2,7,1,8 中间道优先）" value="performance" />
          </el-select>
          <div class="param-tip">真实作用于固定分道器 FixedLaneAssignment，不是展示字段</div>
        </el-form-item>
        <el-form-item label="每组晋级人数">
          <el-input-number v-model="ruleParams.ruleAdvanceCount" :min="1" :max="50" style="width:100%" />
          <div class="param-tip">写入预赛赛程行，录入预赛成绩后由晋级计算直接读取</div>
        </el-form-item>
        <el-form-item label="兼项缓冲(分钟)">
          <el-input-number v-model="ruleParams.ruleConflictBufferMinutes" :min="0" :max="120" style="width:100%" />
          <div class="param-tip">同池兼项最小间隔；也与事后冲突检测同口径</div>
        </el-form-item>
        <el-form-item label="启用兼项检查">
          <el-switch v-model="ruleParams.ruleConflictCheckEnabled" active-text="启用" inactive-text="关闭" />
        </el-form-item>
        <el-form-item label="多天错开">
          <el-switch v-model="ruleParams.spreadSharedAcrossDays" active-text="共享运动员错开到不同天" />
        </el-form-item>
      </el-form>
      <div v-if="lastArrangeMode === 'rule' && lastRuleInfo" class="applied-box">
        <div class="applied-title">最近一次编排实际生效</div>
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="分道策略">{{ lastRuleInfo.lanePolicy }}</el-descriptions-item>
          <el-descriptions-item label="晋级人数">{{ lastRuleInfo.advanceCount }}</el-descriptions-item>
          <el-descriptions-item label="兼项缓冲">{{ lastRuleInfo.conflictBufferMinutes }} 分钟</el-descriptions-item>
          <el-descriptions-item label="排入 / 未排">{{ lastRuleInfo.placed }} / {{ lastRuleInfo.unplaced }}</el-descriptions-item>
        </el-descriptions>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <el-button @click="$emit('update:modelValue', false)">关闭</el-button>
          <el-button type="primary" :icon="MagicStick" @click="$emit('update:modelValue', false); $emit('run')">按此参数编排</el-button>
        </div>
      </template>
    </el-drawer>
</template>

<script setup>
/**
 * 规则编排参数抽屉：参数配置 → 生成结果。
 * 参数对象由赛程页提供（useScheduleRun.ruleParams），变化由父组件持久化到 localStorage。
 */
import { MagicStick } from '@element-plus/icons-vue'

defineProps({
  modelValue: { type: Boolean, default: false },
  ruleParams: { type: Object, required: true },
  lastArrangeMode: { type: String, default: '' },
  lastRuleInfo: { type: Object, default: null }
})

defineEmits(['update:modelValue', 'run'])
</script>

<style scoped>
    .param-tip { font-size: 12px; color: var(--text-muted); line-height: 1.5; margin-top: 4px; }
    .applied-box { margin-top: 18px; padding-top: 14px; border-top: 1px solid var(--border-light); }
    .applied-title { font-size: 13px; font-weight: 600; color: var(--text-primary); margin-bottom: 8px; }
    .drawer-footer { display: flex; justify-content: flex-end; gap: 8px; }
</style>
