<template>
  <div class="arrange-page">
    <!-- Desktop left panel -->
    <el-card class="left-panel" shadow="hover">
      <template #header>
        <div class="panel-header">
          <el-icon><Trophy /></el-icon>
          <span>比赛项目</span>
        </div>
      </template>
      <el-input v-model="searchKeyword" placeholder="搜索项目..." size="small" clearable :prefix-icon="Search" />
      <el-tree
        :data="eventTree"
        node-key="id"
        :props="{ label: 'label', children: 'children' }"
        :filter-node-method="filterNode"
        @node-click="onEventClick"
        ref="treeRef"
        style="margin-top: 10px"
        highlight-current
        :default-expand-all="true"
      />
    </el-card>

    <!-- Mobile drawer for project list -->
    <el-drawer v-model="mobileDrawer" direction="ltr" size="280px" :show-close="false">
      <template #header>
        <div class="panel-header">
          <el-icon><Trophy /></el-icon>
          <span>比赛项目</span>
        </div>
      </template>
      <el-input v-model="searchKeyword" placeholder="搜索项目..." size="small" clearable :prefix-icon="Search" />
      <el-tree
        :data="eventTree"
        node-key="id"
        :props="{ label: 'label', children: 'children' }"
        :filter-node-method="filterNode"
        @node-click="(data) => { onEventClick(data); mobileDrawer = false }"
        ref="treeRefMobile"
        style="margin-top: 10px"
        highlight-current
        :default-expand-all="true"
      />
    </el-drawer>

    <!-- 右侧：编排详情 -->
    <div class="right-panel">
      <el-card v-if="!selectedEvent" class="empty-card" shadow="hover">
        <el-empty description="请从左侧选择一个项目开始编排">
          <template #image>
            <div class="empty-icon">🏟️</div>
          </template>
        </el-empty>
      </el-card>

      <template v-if="selectedEvent">
        <!-- 操作栏：专属头部 + 功能按钮（避免与下方"道次编排结果"header 视觉粘连） -->
        <el-card class="toolbar" shadow="hover">
          <template #header>
            <div class="toolbar-header">
              <span class="th-ico">⚙️</span>
              <span class="th-title">编排功能</span>
              <span class="th-tip">先选「执行编排」生成最终道次，再在此处调整</span>
            </div>
          </template>
          <div class="toolbar-content">
            <div class="toolbar-left">
              <el-button class="mobile-project-btn" @click="mobileDrawer = true" :icon="Trophy" size="small">项目列表</el-button>
              <el-tag type="primary" size="large" effect="dark" round>
                {{ selectedEvent.name }}
              </el-tag>
              <el-tag v-if="selectedEvent.gender === 'M'" type="info" size="large" effect="plain" round>🏃 男子组</el-tag>
              <el-tag v-else-if="selectedEvent.gender === 'F'" type="danger" size="large" effect="plain" round>🏃‍♀️ 女子组</el-tag>
              <el-tag v-if="arranged" type="success" size="large" effect="plain" round>
                已编排 {{ heats.length }} 组
              </el-tag>
              <el-tag v-else type="warning" size="large" effect="plain" round>未编排</el-tag>
            </div>
            <div class="toolbar-right">
              <!-- AI 模式：与赛程编排页「规则 / 优化 / AI」三档一致；这里直接作用于道次（分组/分道）编排 -->
              <el-tooltip placement="bottom" effect="light">
                <template #content>
                  <div style="max-width: 320px; line-height: 1.7">
                    <b>AI 模式</b>：由 ONNX 模型（<code>lane_advisor.onnx</code>）输出<b>派遣优先级</b>来代替成绩种子，
                    再走既有的蛇形/班级均衡分组——只换「谁先派」，不换「怎么分」。<br/>
                    模型缺失或加载失败时自动回退成绩种子，编排照常出结果。
                  </div>
                </template>
                <el-button type="danger" @click="useAiArrangeMode" :icon="MagicStick" :disabled="!aiStyleReady">
                  AI 模式<span v-if="!aiStyleReady" style="font-size:11px">（模型未就绪）</span>
                </el-button>
              </el-tooltip>
              <el-button-group>
                <el-button type="primary" data-guide="arrange-auto" @click="showArrangeDialog" :icon="MagicStick">
                  执行编排
                </el-button>
                <el-button @click="previewArrange" :icon="View">
                  预览
                </el-button>
                <el-button type="success" @click="exportSheet" :disabled="!arranged" :icon="Download">
                  导出道次表
                </el-button>
                <el-button type="warning" @click="rollbackArrange" :disabled="!arranged" :icon="RefreshLeft">
                  回滚
                </el-button>
                <el-button type="danger" @click="clearArrange" :disabled="!arranged" :icon="Delete">
                  清除
                </el-button>
                <el-button type="info" @click="selfCheck" :disabled="!arranged" :icon="CircleCheck" :loading="verifying">
                  自检
                </el-button>
              </el-button-group>
              <el-button type="warning" :icon="Medal" :disabled="!arranged"
                @click="openRefereeDialog" style="margin-left:8px">
                裁判调整
              </el-button>
              <el-button type="info" :icon="Grid" :disabled="!selectedEvent"
                @click="openReservationDialog" style="margin-left:8px">
                模拟空位
              </el-button>
              <el-button type="danger" plain :icon="RefreshLeft" :loading="rebuildingFinals"
                @click="rebuildAllFinals" style="margin-left:8px">
                重排全部决赛
              </el-button>
              <el-tooltip
                content="裁判编排已关闭（设置 → 编排规则），编排不会分配裁判；如需分配请到设置中开启"
                placement="bottom"
              >
                <el-tag v-if="!refereeArrangeEnabled" type="info" effect="plain" style="margin-left:8px">
                  🧑‍⚖️ 裁判编排已关闭
                </el-tag>
              </el-tooltip>
            </div>
          </div>
        </el-card>

        <!-- 编排预览提示 -->
        <el-card v-if="previewData" class="preview-card" shadow="hover">
          <template #header>
            <div class="preview-header">
              <el-icon><View /></el-icon>
              <span>编排预览</span>
              <el-tag type="warning" size="small">未保存</el-tag>
            </div>
          </template>
          <div class="heat-grid">
            <HeatGrid :heats="previewData.heats" :statistics="previewData.statistics" :field="isFieldEvent" />
          </div>
        </el-card>

        <!-- 道次网格 -->
        <el-card v-if="arranged" class="heat-grid-card" shadow="hover">
          <template #header>
            <div class="grid-header">
              <el-icon><Grid /></el-icon>
              <span>道次编排结果</span>
              <el-radio-group v-if="roundsData.length > 1" v-model="activeRound" size="small"
                @change="applyActiveRound">
                <el-radio-button value="preliminary">预赛</el-radio-button>
                <el-radio-button value="final">决赛</el-radio-button>
              </el-radio-group>
              <el-tag v-if="statistics && statistics.version != null" type="info" size="small">
                版本 {{ statistics.version }}
              </el-tag>
            </div>
          </template>
          <div class="heat-grid">
            <HeatGrid :heats="heats" :statistics="statistics" :field="isFieldEvent" :lockable="true" :show-referee-slot="needReferees" :lottery="selectedEvent?.drawLots === true" @toggle-lock="toggleLock" />
          </div>
        </el-card>

        <!-- 预赛淘汰（径赛 needHeats）：生成预赛 → 录入预赛成绩 → 立即计算晋级 -->
        <el-card v-if="selectedEvent && prelimEnabled" class="prelim-card" shadow="hover">
          <template #header>
            <div class="prelim-header">
              <el-icon><Timer /></el-icon>
              <span>预赛淘汰（径赛 · 需要预赛时走此流程）</span>
              <el-tag type="warning" size="small">① 生成预赛 → ② 录入预赛成绩 → ③ 立即计算晋级并排决赛</el-tag>
              <span class="auto-ob-switch">
                <el-switch v-model="autoOrderBook" size="small" inline-prompt active-text="自动生成秩序册" inactive-text="不自动"
                  @change="saveAutoOrderBook" />
                <span class="hint" style="font-size:12px">自动编排设置：开启后「生成预赛」自动生成 Word 秩序册</span>
              </span>
            </div>
          </template>
          <div class="prelim-body">
            <div class="prelim-filters">
              <el-select v-model="prelimGrade" size="small" style="width:130px">
                <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
              </el-select>
              <el-radio-group v-model="prelimGender" size="small">
                <el-radio-button value="M">男子</el-radio-button>
                <el-radio-button value="F">女子</el-radio-button>
              </el-radio-group>
              <el-button size="small" type="primary" plain :loading="prelimWorking" @click="generatePrelim">
                ① 生成预赛
              </el-button>
              <el-button size="small" type="success" plain :loading="prelimWorking"
                :disabled="!prelimHeats.length" @click="submitPrelimTimes">② 录入预赛成绩</el-button>
              <el-button size="small" type="danger" plain :loading="prelimWorking"
                :disabled="!prelimHeats.length" @click="computeQualify">③ 立即计算晋级并排决赛</el-button>
              <span class="prelim-advance-label">晋级前</span>
              <el-input-number v-model="prelimAdvance" :min="1" :max="99" size="small" style="width:80px"
                :title="'晋级人数（默认 ' + (selectedEvent.advanceCount || 8) + ' 名）'" />
              <span class="hint" style="font-size:12px">名</span>
              <el-button size="small" plain :disabled="!prelimHeats.length" @click="loadQualifiers">查看晋级名单</el-button>
            </div>

            <!-- 预赛分组：每组输入预赛成绩 -->
            <div v-if="prelimHeats.length" class="prelim-times">
              <div v-for="h in prelimHeats" :key="'h' + h.heat" class="prelim-heat-row">
                <div class="prelim-heat-label">第 {{ h.heat }} 组</div>
                <el-table :data="h.lanes.filter(l => l.athleteId)" size="small" border>
                  <el-table-column prop="lane" label="道" width="50" align="center" />
                  <el-table-column prop="athleteName" label="运动员" min-width="90" />
                  <el-table-column prop="className" label="班级" min-width="110" />
                  <el-table-column label="预赛成绩" width="180">
                    <template #default="{ row }">
                      <el-input v-model="prelimTimeMap[row.athleteId]" size="small" placeholder="如 12.34 / 1:02.5"
                        style="width:150px" />
                    </template>
                  </el-table-column>
                </el-table>
              </div>
            </div>

            <!-- 晋级名单 -->
            <div v-if="qualifiers.length" class="prelim-qualifiers">
              <div class="prelim-qualifiers-title">✅ 晋级名单（{{ qualifiers.length }} 人，将进入决赛）</div>
              <el-tag v-for="q in qualifiers" :key="q.athleteId" class="qualifier-tag" size="large">
                {{ q.prelimRank }}. {{ q.athleteName }}
                <span style="opacity:.7">（{{ q.className }}）</span>
                <span v-if="q.prelimTime" style="opacity:.6;margin-left:4px">{{ q.prelimTime }}</span>
              </el-tag>
            </div>
          </div>
        </el-card>
      </template>
    </div>

    <!-- 编排配置对话框 -->
    <el-dialog v-model="dialogVisible" title="编排配置" width="520px" :close-on-click-modal="false">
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
            <el-button size="small" type="danger" plain @click="useAiStyle" style="margin-left: 8px">AI 模式</el-button>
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
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="executeArrange" :loading="arranging" :icon="MagicStick">
          {{ arranging ? '编排中...' : '开始编排' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 裁判调整对话框 -->
    <el-dialog v-model="refereeDialogVisible" title="组次裁判调整" width="760px" :close-on-click-modal="false">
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
        <el-button @click="refereeDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="saveRefereeAdjust" :loading="refereeAdjusting" :icon="Medal">
          保存调整
        </el-button>
      </template>
    </el-dialog>

    <!-- 编排自检报告 -->
    <el-dialog v-model="verifyDialogVisible" title="编排自检报告" width="580px">
      <div v-if="verifyResult">
        <el-alert
          :title="verifyResult.valid ? '编排正确：全部硬约束通过' : ('发现 ' + (verifyResult.violationCount || 0) + ' 处问题')"
          :type="verifyResult.valid ? 'success' : 'error'"
          :closable="false"
          show-icon
        />
        <div v-if="verifyResult.violations && verifyResult.violations.length" class="verify-list">
          <div v-for="(v, i) in verifyResult.violations" :key="i" class="verify-item">
            <el-tag size="small" type="danger">{{ v.type }}</el-tag>
            <span class="verify-msg">{{ v.message }}</span>
          </div>
        </div>
        <div class="verify-meta">
          校验组次：{{ verifyResult.checkedHeats }} · 生成时间：{{ verifyResult.generatedAt }}
        </div>
      </div>
      <el-empty v-else description="点击「自检」开始校验" />
      <template #footer>
        <el-button type="primary" @click="selfCheck" :loading="verifying" :icon="CircleCheck">重新自检</el-button>
        <el-button @click="verifyDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 模拟空位（项目级编排预留）对话框 -->
    <el-dialog v-model="reservationDialogVisible" title="预留模拟空位（项目级编排）" width="720px">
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
          <el-button type="primary" @click="submitReservation" :loading="resvSubmitting" :icon="Grid">预留空位</el-button>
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
            <el-button size="small" type="danger" link @click="removeReservation(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else description="暂无预留空位" />
      <template #footer>
        <el-button @click="reservationDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
/**
 * 道次编排页：视图装配与项目树。
 *
 * <p>业务域拆分在 composables/arrange/：数据（useArrangeData）、执行（useArrangeRun）、
 * 预赛淘汰（usePrelimQualify）、裁判（useRefereeAdjust）、辅助工具（useArrangeTools）。
 * 各域通过共享 deps 容器按「数据 → 裁判 → 执行 → 预赛 → 工具」顺序装配并互相注入回调。</p>
 */
import { ref, reactive, onMounted, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Search, Trophy, MagicStick, View, Download, Delete, Grid, Setting, Switch, RefreshLeft, Timer, Medal, CircleCheck } from '@element-plus/icons-vue'
import request from '@/utils/request'
import HeatGrid from './components/HeatGrid.vue'
import { useArrangeData } from '@/composables/arrange/useArrangeData'
import { useArrangeRun } from '@/composables/arrange/useArrangeRun'
import { usePrelimQualify } from '@/composables/arrange/usePrelimQualify'
import { useRefereeAdjust } from '@/composables/arrange/useRefereeAdjust'
import { useArrangeTools } from '@/composables/arrange/useArrangeTools'

// ==================== 项目树（本页持有的装配状态） ====================
// 年级列表：动态来自 系统设置·年级管理（严禁硬编码）
const gradeOptions = ref([])
const searchKeyword = ref('')
const eventTree = ref([])
const treeRef = ref(null)
const treeRefMobile = ref(null)

// 各领域按依赖顺序装配：后面的域可以读到前面域注入的回调与状态
const arrangeDeps = { selectedEvent: ref(null), gradeOptions }
const arrData = useArrangeData(arrangeDeps)
Object.assign(arrangeDeps, arrData)
const referee = useRefereeAdjust(arrangeDeps)
Object.assign(arrangeDeps, referee)
const run = useArrangeRun(arrangeDeps)
Object.assign(arrangeDeps, run)
const prelim = usePrelimQualify(arrangeDeps)
Object.assign(arrangeDeps, prelim)
const tools = useArrangeTools(arrangeDeps)
Object.assign(arrangeDeps, tools)

const {
  selectedEvent, arranged, heats, statistics, mobileDrawer, isFieldEvent,
  roundsData, activeRound, applyActiveRound, refreshArrangement,
  toggleLock, clearArrange, rollbackArrange
} = arrData

const {
  refereeAssignments, allReferees, refereeArrangeEnabled, refereeDialogVisible,
  refereeAdjusting, refereeEditItems, needReferees,
  loadRefereeAssignments, openRefereeDialog, saveRefereeAdjust
} = referee

const {
  dialogVisible, arranging, previewData,
  arrangeConfig, styleRules, styleRuleDesc,
  aiStyleReady, aiStyleHint,
  loadArrangeStyles, refreshAiAvailability, useAiStyle, useAiArrangeMode,
  initArrangeRule, showArrangeDialog, executeArrange, previewArrange, exportSheet
} = run

const {
  prelimGrade, prelimGender, prelimWorking, autoOrderBook, prelimAdvance,
  qualifiers, prelimTimeMap, prelimEnabled, prelimHeats,
  loadAutoOrderBook, saveAutoOrderBook,
  generatePrelim, submitPrelimTimes, computeQualify, loadQualifiers
} = prelim

const {
  verifyDialogVisible, verifyResult, verifying, selfCheck,
  reservationDialogVisible, reservations, resvSubmitting, rebuildingFinals, resvForm,
  loadReservations, openReservationDialog, submitReservation, removeReservation, rebuildAllFinals
} = tools

watch(searchKeyword, (val) => {
  treeRef.value?.filter(val)
})

const filterNode = (value, node) => node.label.includes(value)

/** 选中项目：复位预赛输入与赛次视图，刷新编排结果与裁判分配 */
const onEventClick = async (treeNode) => {
  if (!treeNode.event) return
  selectedEvent.value = {
    id: treeNode.event.id,
    name: treeNode.event.name,
    gender: treeNode.event.genderLimit,
    isTrack: treeNode.event.isTrack !== false && treeNode.event.category !== '田赛',
    needHeats: treeNode.event.needHeats !== false,
    advanceCount: treeNode.event.advanceCount ?? 8,
    drawLots: treeNode.event.drawLots === true,
    refereesPerGroup: treeNode.event.refereesPerGroup ?? 0
  }
  prelimAdvance.value = selectedEvent.value.advanceCount
  previewData.value = null
  qualifiers.value = []
  Object.keys(prelimTimeMap).forEach(k => delete prelimTimeMap[k])
  activeRound.value = 'final'
  await refreshArrangement()
  await loadRefereeAssignments()
}

onMounted(async () => {
  // 「自定义规则」款型目录 + AI 派遣款型就绪状态（进页即探，按钮置灰有据）
  loadArrangeStyles()
  refreshAiAvailability()
  // 秩序册自动生成开关
  await loadAutoOrderBook()

  // 年级列表：来自系统设置·年级管理（不硬编码），默认选第一个
  try {
    const gs = await request.get('/system/grades')
    const list = Array.isArray(gs) ? gs : (gs?.records || [])
    gradeOptions.value = list.map(g => (g && g.name) || '').filter(Boolean)
    if (gradeOptions.value.length) {
      arrangeConfig.grade = arrangeConfig.grade || gradeOptions.value[0]
      prelimGrade.value = prelimGrade.value || gradeOptions.value[0]
    }
  } catch (e) {
    gradeOptions.value = []
  }

  // 项目树：按分类分组
  try {
    const events = await request.get('/events')
    if (Array.isArray(events)) {
      const groups = {}
      events.forEach(e => {
        const cat = e.category || '其他'
        if (!groups[cat]) groups[cat] = []
        groups[cat].push({ id: e.id, label: e.name, event: e })
      })
      eventTree.value = Object.entries(groups).map(([cat, items]) => ({
        id: 'cat_' + cat,
        label: cat + ' (' + items.length + ')',
        children: items
      }))
    }
  } catch (e) {
    console.error('加载项目列表失败', e)
  }

  // 已保存的编排规则（默认编排参数与款型）+ 全局裁判编排开关
  await initArrangeRule()
  await referee.initRefereeFlag()
})
</script>

<style scoped>
.arrange-page {
  display: flex;
  gap: 16px;
  height: calc(100vh - 96px);
  padding: 4px;
}

.left-panel {
  width: 260px;
  flex-shrink: 0;
  overflow-y: auto;
  border-radius: 12px;
}

.left-panel :deep(.el-card__header) {
  padding: 14px 16px;
  background: linear-gradient(135deg, #f5f7fa 0%, #e8ecf1 100%);
  border-radius: 12px 12px 0 0;
}

.panel-header {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: var(--text-primary);
}

.right-panel {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding-bottom: 24px;
}
/* 关键修复：卡片禁止被父 flex 压缩（高内容卡会挤压工具栏卡，按钮被裁掉）；
   el-card 新版为 flex column 结构，__body flex:1+overflow 会吞高度 → 强制 natural 布局 */
.right-panel > .el-card {
  flex-shrink: 0;
}
.right-panel :deep(.el-card__body) {
  overflow: visible;
  flex: none;
}

.empty-card {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 12px;
}

.empty-icon {
  font-size: 80px;
  opacity: 0.4;
}

.toolbar {
  border-radius: 12px;
  border-top: 3px solid #409eff;
  position: relative;
  z-index: 5; /* 永远高于下方各卡片的 header 背景，避免视觉粘连 */
}
.toolbar :deep(.el-card__header) {
  background: linear-gradient(135deg, #f5f7fa 0%, #e8ecf1 100%);
  border-radius: 12px 12px 0 0;
  padding: 12px 18px;
}
.toolbar-header {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: var(--text-primary);
}
.toolbar-header .th-ico { font-size: 16px; }
.toolbar-header .th-title { font-size: 14px; }
.toolbar-header .th-tip {
  margin-left: auto;
  font-size: 12px;
  color: var(--text-muted);
  font-weight: 400;
}
@media (max-width: 760px) {
  .toolbar-header .th-tip { display: none; }
}

.toolbar :deep(.el-card__body) {
  padding: 16px 20px;
}

.toolbar-content {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.toolbar-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.toolbar-right {
  display: flex;
  align-items: center;
}

.preview-card {
  border-radius: 12px;
  border: 2px dashed #e6a23c;
}

.preview-card :deep(.el-card__header) {
  background: linear-gradient(135deg, #fef3e2 0%, #fde2b3 100%);
  border-radius: 12px 12px 0 0;
}

.preview-header {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: #e6a23c;
}

.heat-grid-card {
  border-radius: 12px;
  position: relative;
  z-index: 1;
}

.heat-grid-card :deep(.el-card__header) {
  background: linear-gradient(135deg, #fafbfc 0%, #f1f4f8 100%);
  border-bottom: 1px solid #e4e7ed;
  border-radius: 12px 12px 0 0;
  padding: 12px 18px;
}

.grid-header {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: #409eff;
  flex-wrap: wrap;
}

.grid-header .el-tag { vertical-align: middle; }
.grid-header .el-radio-group { margin-left: auto; }
@media (max-width: 900px) {
  .grid-header .el-radio-group { margin-left: 0; }
  .heat-grid-card :deep(.el-card__header), .prelim-card :deep(.el-card__header) { padding: 12px; }
}

/* 长项目名在工具条中不挤压按钮区 */
.toolbar-left .el-tag--large { max-width: 240px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.heat-grid { padding: 8px 2px; }
.lane-athlete .athlete-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.heat-grid {
  padding: 8px 0;
}

.config-section {
  margin-bottom: 8px;
}

.section-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  font-weight: 600;
  color: var(--text-secondary);
  margin-bottom: 16px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--border-light);
}

.rule-desc {
  font-size: 12px;
  color: var(--text-muted);
  margin-left: 8px;
}

/* 编排自检报告 */
.verify-list {
  margin: 14px 0 6px;
  max-height: 320px;
  overflow-y: auto;
}
.verify-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--tint-danger);
  margin-bottom: 8px;
  font-size: 13px;
  line-height: 1.5;
}
.verify-msg {
  color: #f56c6c;
}
.verify-meta {
  font-size: 12px;
  color: var(--text-muted);
  margin-top: 4px;
}

/* 滚动条美化 */
.right-panel::-webkit-scrollbar,
.left-panel::-webkit-scrollbar {
  width: 6px;
}
.right-panel::-webkit-scrollbar-thumb,
.left-panel::-webkit-scrollbar-thumb {
  background: #c0c4cc;
  border-radius: 3px;
}

/* Mobile responsive */
.mobile-project-btn { display: none; }
@media (max-width: 768px) {
  .arrange-page {
    flex-direction: column;
    height: auto;
    min-height: calc(100vh - 96px);
  }
  .left-panel { display: none !important; }
  .mobile-project-btn { display: inline-flex !important; }
  .toolbar-content { flex-direction: column; align-items: flex-start !important; }
  .toolbar-right { width: 100%; }
  .toolbar-right .el-button-group { display: flex; flex-wrap: wrap; }
  .toolbar-right .el-button-group .el-button { flex: 1; min-width: 0; }
}

/* 预赛淘汰面板 */
.prelim-card {
  border-radius: 12px;
  border-top: 3px solid #e6a23c;
}
.prelim-header {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: #b88230;
}
.prelim-body { display: flex; flex-direction: column; gap: 12px; }
.prelim-filters { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.prelim-advance-label { font-size: 13px; color: var(--text-secondary); margin-left: 4px; }
.prelim-times { display: flex; flex-direction: column; gap: 10px; }
.prelim-heat-row { border: 1px solid var(--border-light); border-radius: 8px; padding: 6px 8px; }
.prelim-heat-label { font-size: 13px; font-weight: 600; color: var(--text-primary); margin: 2px 0 6px; }
.prelim-qualifiers {
  border: 1px solid #67c23a;
  background: var(--tint-success);
  border-radius: 8px;
  padding: 10px 12px;
}
.prelim-qualifiers-title { font-size: 13px; font-weight: 600; color: #67c23a; margin-bottom: 8px; }
.qualifier-tag { margin: 0 6px 6px 0; }

/* 裁判调整对话框 */
.referee-adjust { display: flex; flex-direction: column; gap: 12px; }
.ref-adjust-tip {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--text-secondary);
  background: var(--tint-primary);
  border: 1px solid #d0e4f7;
  border-radius: 8px;
  padding: 10px 12px;
}
.ref-adjust-tip .el-icon { color: #1d6fc4; margin-top: 2px; flex-shrink: 0; }
.ref-adjust-tip b { color: #1d6fc4; }
</style>

