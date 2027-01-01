<template>
    <!-- 顶部操作栏 -->
    <el-card shadow="never" class="toolbar-card">
      <div class="toolbar">
        <div class="toolbar-left">
          <el-tag type="primary" effect="dark" size="large" round>📅 赛程编排</el-tag>
          <span class="hint">先配置运动会日期/时段/年级顺序，再一键生成赛程（径赛串行、田赛并行）</span>
        </div>
        <div class="toolbar-right">
          <!-- U39/B36：规则模式 / 优化模式 / AI 模式 切换（三级求解梯度的最低层 vs 全链路求解 vs 全 AI 编排） -->
          <el-tooltip placement="top" effect="light">
            <template #content>
              <div style="max-width: 360px; line-height: 1.7">
                <b>规则模式</b>：确定性规则编排（蛇形分组 + 固定分道 + 时间栅格顺序放置），毫秒级出结果、完全可复现、参数透明可解释——与豪杰/索美同级<br/>
                <b>优化模式</b>：Timefold 约束求解 + 遗传算法 + 大邻域搜索，权衡兼项冲突与场地利用率，秒级出更优方案——本项目独有<br/>
                <b>AI 模式</b>：在优化链之上再跑 <b>ONNX 全本地推理</b>——算法选择器判「硬解 / 取消」、冲突簇 GNN 给单元定着色优先级、
                推理时自对抗（生成器 G↔判别器 D 多轮博弈择优）、道次由 AI 派遣款型排布，并回传可解性诊断与 AI 自检报告；
                模型缺失自动降级为优化模式，不会编排失败<br/>
                三种模式都经过同一套自检（场地重叠 / 赶场 / 漏排）与下界 gap 评估
              </div>
            </template>
            <el-radio-group :model-value="arrangeMode" size="default" class="mode-switch" @change="$emit('update:arrangeMode', $event)">
              <el-radio-button value="rule">规则模式</el-radio-button>
              <el-radio-button value="optimize">优化模式</el-radio-button>
              <!-- 无 onnx 模型时（CI / 仓库默认源码包）后端 aiAvailable=false，AI 模式置灰不可用 -->
              <el-radio-button value="ai" :disabled="!aiAvailable" :class="{ 'is-ai-mode': true }">
                AI 模式<span v-if="!aiAvailable" style="font-size:11px">（模型未就绪）</span>
              </el-radio-button>
            </el-radio-group>
          </el-tooltip>
          <el-button v-if="arrangeMode === 'rule'" :icon="Operation" @click="$emit('open-rule-params')">规则参数</el-button>
          <el-button :icon="Setting" @click="$emit('open-meet-config')">运动会日程配置</el-button>
          <el-button :icon="Calendar" @click="$emit('open-protection')">规避时间</el-button>
          <el-button type="primary" :icon="MagicStick" data-guide="schedule-auto" @click="$emit('auto-schedule')">
            {{ arrangeMode === 'rule' ? '按规则编排' : (arrangeMode === 'ai' ? 'AI 智能编排' : '一键编排赛程') }}
          </el-button>
          <el-button type="success" :icon="Download" @click="$emit('export-sheet')" :disabled="!items.length">导出赛程表</el-button>
          <el-button type="warning" :icon="RefreshLeft" @click="$emit('clear-all')" :disabled="!items.length">清空</el-button>
        </div>
      </div>
    </el-card>

    <!-- 编排进度：编排要跑「求解 → GA/LNS/MNSA/ALNS/Fix-opt 精修链 → 对抗自检」，秒级到十秒级。
         进度条把「看不见的等待」变成「看得见的阶段」，也是长链路卡死时唯一的现场信号。 -->
    <el-card v-if="arrangeProgress.active" shadow="never" style="border-radius: 10px; margin-bottom: 12px">
      <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px">
        <span style="font-weight: 600">
          <el-icon class="is-loading" style="vertical-align: -2px; margin-right: 6px"><MagicStick /></el-icon>
          {{ arrangeProgress.stage || '编排中' }}
        </span>
        <span style="color: #909399; font-size: 13px">{{ arrangeProgress.message }}</span>
        <span style="font-weight: 600; color: #409eff">{{ arrangeProgress.percent }}%</span>
      </div>
      <el-progress :percentage="arrangeProgress.percent" :stroke-width="14" striped striped-flow
                   :status="arrangeProgress.percent >= 100 ? 'success' : ''" />
    </el-card>

    <!-- 可解性诊断：编排完成不等于「排得下」。这里如实回显「哪些排不下、为什么、怎么办」——
         容量缺口/超大单元/团下界三类原因分开呈现，并给出加天/加场地/取消报名的建议。 -->
    <el-alert v-if="lastFeasibility && !lastFeasibility.feasible" type="warning" show-icon
              :closable="false" style="border-radius: 10px; margin-bottom: 12px">
      <template #title>
        可解性诊断：{{ lastFeasibility.summary?.placed }}/{{ lastFeasibility.summary?.tasks }} 个组次可排
        （{{ Math.round((lastFeasibility.summary?.placedRatio || 0) * 100) }}%），
        {{ lastFeasibility.summary?.unplaced }} 个组次排不下
      </template>
      <template #default>
        <div style="line-height: 1.9; font-size: 13px">
          <div v-for="(c, i) in (lastFeasibility.conflicts || []).slice(0, 3)" :key="i">
            · <b>{{ conflictKindLabel(c.type) }}</b>：{{ c.message }}
          </div>
          <div v-if="(lastFeasibility.actions || []).length" style="margin-top: 4px; color: #b88230">
            建议：{{ actionSummary(lastFeasibility.actions) }}
          </div>
        </div>
      </template>
    </el-alert>

    <el-alert type="info" show-icon :closable="false" style="border-radius: 10px">
      <template #title>
        编排规则：项目按年级出场顺序展开（可在「运动会日程配置」中自定义，或跟随系统设置的年级管理）；
        径赛默认串行独占跑道依次进行，田赛默认并行多场地同时开赛；时长按报名人数估算并受项目最大用时封顶，项目之间留出间隔。日期/时段全部来自日程配置，可每天不同。
      </template>
      <div v-if="lastArrangeMode" style="margin-top: 4px">
        <el-tag size="small" :type="lastArrangeMode === 'rule' ? 'warning' : (lastArrangeMode === 'ai' ? 'danger' : 'success')" effect="plain">
          当前赛程由「{{ modeLabel(lastArrangeMode) }}」生成
          <template v-if="lastArrangeMode === 'rule' && lastRuleInfo">
            · 耗时 {{ lastRuleInfo.elapsedMillis }}ms · 残余兼项冲突 {{ lastRuleInfo.residualConflicts }} 处
          </template>
        </el-tag>
        <span v-if="lastArrangeMode === 'rule'" style="margin-left: 8px; font-size: 12px; color: #909399">
          想要更优的兼项规避与场地利用率？切换「优化模式 / AI 模式」重新编排
        </span>
        <!-- AI 模式专属：把「模型到底跑了没有 / 博弈了几轮 / 候选方案是否更优」如实回显，
             避免「点了 AI 模式其实静默回退规则」却看不出来（模型缺失时后端会降级并写在 note 里）。 -->
        <template v-if="lastMode === 'ai' && lastAiReport">
          <el-tag size="small" :type="lastAiReport.adversarial === 'enabled' ? 'danger' : 'info'" effect="plain"
                  style="margin-left: 8px">
            AI 自对抗：{{ lastAiReport.adversarial === 'enabled'
              ? `${lastAiReport.roundsUsed || 0} 轮 · D 分 ${lastAiReport.dScore} · 候选冲突 ${lastAiReport.conflict}${lastAiReport.improved ? '（优于单次生成）' : ''}`
              : (lastAiReport.adversarial === 'error' ? '执行异常' : '不可用（已降级）') }}
          </el-tag>
          <span v-if="lastAiReport.note" style="margin-left: 8px; font-size: 12px; color: #909399">
            {{ lastAiReport.note }}
          </span>
        </template>
        <!-- 精修链可观测性：后端 algorithmPortfolio 里有没有 ga/lns/mnsa/alns/fixopt 回执，
             直接反映「精修链是不是真的跑了」。曾在生产环境整轮没跑（调参在构造期被读成 0），
             页面却毫无异常 —— 所以这里必须显式回显，不能只在「有数据时」才展示。 -->
        <template v-if="lastPortfolio">
          <el-tag size="small" :type="refineChainOn > 0 ? 'success' : 'warning'" effect="plain"
                  style="margin-left: 8px">
            精修链：{{ refineChainOn > 0 ? `${refineChainOn}/5 环已启用` : '未启用（调参为 0，已回退仅求解器）' }}
          </el-tag>
          <el-button link type="primary" size="small" style="margin-left: 6px" @click="$emit('open-algo-dialog')">
            算法详情
          </el-button>
        </template>
      </div>
    </el-alert>

    <!-- 规则编排决策明细：折叠展示每个单元为什么落在这里（后端 RuleBasedScheduler 真实输出） -->
    <el-collapse v-if="lastArrangeMode === 'rule' && lastRuleInfo?.decisions?.length" :model-value="ruleDecisionsOpen" @update:model-value="$emit('update:ruleDecisionsOpen', $event)" class="rule-decisions">
      <el-collapse-item name="decisions" :title="`规则编排决策明细（${lastRuleInfo.decisions.length} 个单元 · 点击查看落位依据）`">
        <el-table :data="lastRuleInfo.decisions" size="small" border stripe max-height="360">
          <el-table-column prop="eventName" label="项目" min-width="110" />
          <el-table-column prop="grade" label="年级" width="100" />
          <el-table-column prop="pool" label="并发池" width="90" />
          <el-table-column prop="dayTime" label="落位时间" min-width="150" />
          <el-table-column prop="venue" label="场地" min-width="100" />
          <el-table-column prop="duration" label="时长(分)" width="80" align="center" />
          <el-table-column prop="candidatesTried" label="考察候选" width="85" align="center" />
          <el-table-column prop="rule" label="命中规则" min-width="200" />
        </el-table>
      </el-collapse-item>
    </el-collapse>
</template>

<script setup>
/**
 * 赛程编排结果条：模式切换、一键编排与导出操作、编排进度、可解性诊断、
 * 本次编排模式/AI 自检/精修链回显与规则决策明细。
 *
 * <p>纯展示 + 事件上抛，不持有业务状态；数据与动作均由赛程页（useScheduleRun）注入。
 */
import { MagicStick, Download, RefreshLeft, Setting, Calendar, Operation } from '@element-plus/icons-vue'

defineProps({
  arrangeMode: { type: String, default: 'optimize' },
  aiAvailable: { type: Boolean, default: false },
  itemsLength: { type: Number, default: 0 },
  arrangeProgress: { type: Object, default: () => ({}) },
  lastFeasibility: { type: Object, default: null },
  lastArrangeMode: { type: String, default: '' },
  lastAiReport: { type: Object, default: null },
  lastMode: { type: String, default: '' },
  lastRuleInfo: { type: Object, default: null },
  lastPortfolio: { type: Object, default: null },
  refineChainOn: { type: Number, default: 0 },
  ruleDecisionsOpen: { type: Array, default: () => [] },
  conflictKindLabel: { type: Function, required: true },
  actionSummary: { type: Function, required: true },
  modeLabel: { type: Function, required: true }
})

defineEmits([
  'update:arrangeMode', 'update:ruleDecisionsOpen',
  'open-rule-params', 'open-meet-config', 'open-protection',
  'auto-schedule', 'export-sheet', 'clear-all', 'open-algo-dialog'
])
</script>

<style scoped>
.toolbar-card { border-radius: 12px; }
.toolbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; }
.toolbar-left { display: flex; align-items: center; gap: 12px; }
.toolbar-right { display: flex; gap: 8px; flex-wrap: wrap; }
.mode-switch { margin-right: 4px; }
.mode-switch :deep(.el-radio-button__inner) { font-weight: 600; }
/* AI 模式：紫红色，与「规则/优化」的蓝绿区分开，一眼能看出走的是 ONNX 本地推理链路 */
.mode-switch :deep(.el-radio-button.is-ai-mode .el-radio-button__inner) {
  background: linear-gradient(135deg, #7c3aed, #c026d3);
  border-color: var(--accent-violet-text);
  color: #fff;
}
.mode-switch :deep(.el-radio-button.is-ai-mode.is-active .el-radio-button__inner) {
  background: #6d28d9;
  border-color: var(--accent-violet-text);
  box-shadow: -1px 0 0 0 #6d28d9;
}
    .rule-decisions { margin-bottom: 12px; border: 1px solid var(--border-light); border-radius: 10px; padding: 0 12px; background: var(--bg-elevated); }
    .rule-decisions :deep(.el-collapse-item__header) { font-weight: 600; color: var(--text-primary); }
    @media (max-width: 768px) {
      .toolbar { flex-direction: column; align-items: flex-start; }
      .toolbar-right { width: 100%; }
    }
</style>
