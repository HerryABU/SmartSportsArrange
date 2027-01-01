<template>
      <el-tab-pane label="积分规则" name="scoring">
        <el-card shadow="never">
          <template #header><span>积分规则设置（完全自定义）</span></template>
          <el-form label-width="120px" style="max-width: 560px">
            <div class="section-title">🏅 名次积分</div>
            <el-form-item v-for="(_, rank) in scoringForm" :key="rank" :label="'第 '+(Number(rank)+1)+' 名积分'">
              <el-input-number v-model="scoringForm[rank]" :min="0" :max="100" />
            </el-form-item>

            <el-divider />
            <div class="section-title">⚖️ 特殊规则</div>
            <el-form-item label="成绩并列处理">
              <el-select v-model="tieHandling" style="width:200px">
                <el-option label="同名次并列" value="same_rank" />
                <el-option label="顺延名次" value="sequential" />
              </el-select>
            </el-form-item>
            <el-form-item label="破纪录加分">
              <el-switch v-model="recordBonusEnabled" />
              <el-input-number v-if="recordBonusEnabled" v-model="recordBonus" :min="0" :max="50" style="margin-left:12px" />
              <span v-if="recordBonusEnabled" style="margin-left:8px;color:#909399">分</span>
            </el-form-item>
            <el-form-item label="参与基础分">
              <el-switch v-model="participationEnabled" />
              <el-input-number v-if="participationEnabled" v-model="participationPoints" :min="0" :max="20" style="margin-left:12px" />
              <span v-if="participationEnabled" style="margin-left:8px;color:#909399">分</span>
            </el-form-item>
            <el-form-item label="接力积分倍数">
              <el-input-number v-model="relayMultiplier" :min="1" :max="5" :step="0.5" />
            </el-form-item>
            <el-form-item label="团体总分口径">
              <el-select v-model="teamScoreType" style="width:200px">
                <el-option label="按班级" value="class" />
                <el-option label="按年级" value="grade" />
              </el-select>
            </el-form-item>
            <el-form-item label="团体总分排序">
              <el-select v-model="teamScoreSort" style="width:200px">
                <el-option label="总分优先" value="total_score" />
                <el-option label="金牌优先" value="gold_first" />
              </el-select>
            </el-form-item>

            <el-divider />
            <div class="section-title">📋 报名限制</div>
            <el-form-item label="每人最多报项">
              <el-input-number v-model="maxEventsPerAthlete" :min="1" :max="10" />
              <span style="margin-left:8px;color:#909399">项</span>
            </el-form-item>
            <el-form-item label="每班每项最多">
              <el-input-number v-model="maxAthletesPerEvent" :min="1" :max="20" />
              <span style="margin-left:8px;color:#909399">人</span>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="saveScoring">保存积分规则</el-button>
            </el-form-item>
          </el-form>
        </el-card>
      </el-tab-pane>
</template>

<script setup>
import { onMounted } from 'vue'
import { useRuleSettings } from '@/composables/settings/useRuleSettings'

const {
  saving, scoringForm, recordBonus, participationPoints, maxEventsPerAthlete,
  maxAthletesPerEvent, tieHandling, recordBonusEnabled, participationEnabled,
  relayMultiplier, teamScoreType, teamScoreSort, saveScoring, fetchScoringRule
} = useRuleSettings()

onMounted(fetchScoringRule)
</script>

<style scoped>
.section-title { font-size:14px; font-weight:600; color: var(--text-primary); margin-bottom:12px; }
</style>
