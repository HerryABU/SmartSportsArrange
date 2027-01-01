<template>
    <el-dialog :model-value="modelValue" @update:model-value="$emit('update:modelValue', $event)" title="编排配置" width="520px" :close-on-click-modal="false">
      <el-form :model="arrangeConfig" label-width="110px" label-position="left">
        <div class="config-section">
          <div class="section-title">
            <el-icon><Setting /></el-icon>
            基本参数
          </div>
          <el-form-item label="年级">
            <el-select v-model="arrangeConfig.grade" style="width: 100%" filterable>
              <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
            </el-select>
          </el-form-item>
          <el-form-item label="性别">
            <el-radio-group v-model="arrangeConfig.gender">
              <el-radio-button value="M">🏃 男子组</el-radio-button>
              <el-radio-button value="F">🏃‍♀️ 女子组</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="跑道数">
            <el-input-number v-model="arrangeConfig.lanes" :min="2" :max="10" />
          </el-form-item>
          <el-form-item label="对抗重排次数">
            <el-input-number v-model="arrangeConfig.adversarialRounds" :min="1" :max="20" />
            <span class="rule-desc">自检不通过时换随机种子重排的最大轮数（默认 5）</span>
          </el-form-item>
        </div>

        <el-divider />

        <div class="config-section">
          <div class="section-title">
            <el-icon><Switch /></el-icon>
            编排规则
          </div>
          <el-form-item label="分组款型">
            <el-select v-model="arrangeConfig.ruleConfig.styleRule" style="width: 200px">
              <el-option v-for="r in styleRules" :key="r.id" :label="r.label" :value="r.id" />
            </el-select>
            <el-button size="small" type="danger" plain @click="$emit('use-ai-style')" style="margin-left: 8px">AI 模式</el-button>
            <span class="rule-desc">{{ styleRuleDesc }}</span>
          </el-form-item>
          <el-alert v-if="aiStyleHint" type="info" show-icon :closable="false"
                    :title="aiStyleHint" style="margin: -4px 0 12px" />
          <el-form-item label="同班尽量不同组">
            <el-switch v-model="arrangeConfig.ruleConfig.preferDiffHeat" active-color="#13ce66"
              :disabled="arrangeConfig.ruleConfig.styleRule === 'snake'" />
          </el-form-item>
          <el-form-item label="同班尽量不同道">
            <el-switch v-model="arrangeConfig.ruleConfig.preferDiffLane" active-color="#13ce66"
              :disabled="arrangeConfig.ruleConfig.styleRule === 'snake'" />
          </el-form-item>
          <el-form-item label="禁止同班同组">
            <el-switch v-model="arrangeConfig.ruleConfig.banSameClassSameLane" active-color="#ff4949"
              :disabled="arrangeConfig.ruleConfig.styleRule === 'snake'" />
            <span class="rule-desc">严格禁止同一班级在同一组中出现（蛇形排布款型下不适用）</span>
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="$emit('update:modelValue', false)">取消</el-button>
        <el-button type="primary" @click="$emit('execute')" :loading="arranging" :icon="MagicStick">
          {{ arranging ? '编排中...' : '开始编排' }}
        </el-button>
      </template>
    </el-dialog>
</template>

<script setup>
/**
 * 编排配置对话框：年级/性别/跑道/对抗轮数 + 分组款型与软约束。
 * 状态与提交由父页 useArrangeRun 持有，这里只做展示与事件上抛。
 */
import { Setting, Switch, MagicStick } from '@element-plus/icons-vue'

defineProps({
  modelValue: { type: Boolean, default: false },
  arrangeConfig: { type: Object, required: true },
  styleRules: { type: Array, default: () => [] },
  styleRuleDesc: { type: String, default: '' },
  aiStyleHint: { type: String, default: '' },
  gradeOptions: { type: Array, default: () => [] },
  arranging: { type: Boolean, default: false }
})

import '@/styles/arrange-dialogs.css'

defineEmits(['update:modelValue', 'use-ai-style', 'execute'])
</script>
