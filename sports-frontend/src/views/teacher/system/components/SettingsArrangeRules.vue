<template>
      <el-tab-pane label="编排规则" name="arrange">
        <el-card shadow="never">
          <template #header><span>编排规则（软约束与算法参数）</span></template>
          <el-form label-width="170px" style="max-width: 640px">
            <div class="section-title">🎯 软约束</div>
            <el-form-item label="同班尽量不同组">
              <el-switch v-model="arrangeRuleForm.soft.prefer_diff_heat" />
            </el-form-item>
            <el-form-item label="同班尽量不同道">
              <el-switch v-model="arrangeRuleForm.soft.prefer_diff_lane" />
            </el-form-item>
            <el-form-item label="禁止同班同组">
              <el-switch v-model="arrangeRuleForm.soft.ban_same_class_same_lane" />
            </el-form-item>
            <el-form-item label="同年级打散">
              <el-switch v-model="arrangeRuleForm.soft.scramble_across_classes" />
            </el-form-item>
            <el-form-item label="成绩优秀者居中">
              <el-switch v-model="arrangeRuleForm.soft.center_best_athletes" />
            </el-form-item>
            <el-form-item label="同班同组最多人数">
              <el-input-number v-model="arrangeRuleForm.soft.same_class_max_per_heat" :min="0" :max="20" />
              <span class="rule-desc">0 表示不限制</span>
            </el-form-item>

            <el-divider content-position="left">🧑‍⚖️ 裁判编排</el-divider>
            <el-form-item label="启用裁判编排">
              <el-switch v-model="refereeArrangeEnabled" :loading="refereeArrangeSaving" @change="saveRefereeArrange" />
              <span class="rule-desc">
                关闭后编排<b>不分配裁判</b>（组次裁判数量将被忽略）；裁判池为空时同样自动跳过。关闭不影响分组/分道等其它编排
              </span>
            </el-form-item>

            <el-divider content-position="left">⚙️ 算法参数</el-divider>
            <el-form-item label="最大尝试次数">
              <el-input-number v-model="arrangeRuleForm.params.max_attempts" :min="0" :max="64" :step="1" />
              <el-button size="small" style="margin-left:8px" @click="arrangeRuleForm.params.max_attempts = 0">设为无限次</el-button>
              <span class="rule-desc">0 = 无限轮（持续用不同随机顺序收敛到最优，内置安全上限）</span>
            </el-form-item>
            <el-form-item label="超时时间(秒)">
              <el-input-number v-model="arrangeRuleForm.params.timeout_seconds" :min="0" :max="600" />
              <el-button size="small" style="margin-left:8px" @click="arrangeRuleForm.params.timeout_seconds = 0">设为不限时</el-button>
              <span class="rule-desc">0 = 不限时（不限制求解时长）</span>
            </el-form-item>
            <el-form-item label="局部优化轮数">
              <el-input-number v-model="arrangeRuleForm.params.optimization_rounds" :min="0" :max="50" />
              <el-button size="small" style="margin-left:8px" @click="arrangeRuleForm.params.optimization_rounds = 0">设为无限轮</el-button>
              <span class="rule-desc">0 = 无限轮（持续用不同随机顺序收敛到最优）</span>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="saveArrangeRule">保存编排规则</el-button>
            </el-form-item>
          </el-form>
        </el-card>
      </el-tab-pane>
</template>

<script setup>
import { onMounted } from 'vue'
import { useRuleSettings } from '@/composables/settings/useRuleSettings'

const {
  saving, arrangeRuleForm, refereeArrangeEnabled, refereeArrangeSaving,
  saveArrangeRule, saveRefereeArrange, fetchArrangeRule
} = useRuleSettings()

onMounted(fetchArrangeRule)
</script>

<style scoped>
.section-title { font-size:14px; font-weight:600; color: var(--text-primary); margin-bottom:12px; }
.rule-desc { font-size:12px; color: var(--text-muted); margin-left:8px; }
</style>
