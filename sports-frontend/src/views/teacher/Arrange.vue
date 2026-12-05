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
import { ref, reactive, computed, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Trophy, MagicStick, View, Download, Delete, Grid, Setting, Switch, RefreshLeft, Timer, Medal, CircleCheck } from '@element-plus/icons-vue'
import request from '@/utils/request'
import { apiBase } from '@/utils/base'
import { downloadApi } from '@/utils/download'
import HeatGrid from './components/HeatGrid.vue'

// 年级列表：动态来自 系统设置·年级管理（严禁硬编码）
const gradeOptions = ref([])
const searchKeyword = ref('')
const eventTree = ref([])
const treeRef = ref(null)
const treeRefMobile = ref(null)
const selectedEvent = ref(null)
const arranged = ref(false)

// 编排自检（对抗式校验）
const verifyDialogVisible = ref(false)
const verifyResult = ref(null)
const verifying = ref(false)
const selfCheck = async () => {
  if (!selectedEvent.value) { ElMessage.warning('请先选择项目'); return }
  verifying.value = true
  try {
    const r = await request.get('/arrange/events/' + selectedEvent.value.id + '/verify')
    verifyResult.value = r
    verifyDialogVisible.value = true
    if (r.valid) ElMessage.success('自检通过：编排满足全部硬约束')
    else ElMessage.warning('自检发现 ' + (r.violationCount || 0) + ' 处问题')
  } catch (e) {
    ElMessage.error('自检失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  } finally {
    verifying.value = false
  }
}

// 模拟空位（项目级编排预留）与两阶段「重排全部决赛」
const reservationDialogVisible = ref(false)
const reservations = ref([])
const resvSubmitting = ref(false)
const rebuildingFinals = ref(false)
const resvForm = reactive({ grade: '', gender: '', round: 'final', heat: 1, count: 1, scheduledTime: null, note: '' })

const loadReservations = async () => {
  if (!selectedEvent.value) return
  try {
    reservations.value = (await request.get('/arrange/events/' + selectedEvent.value.id + '/reservations')) || []
  } catch (e) {
    reservations.value = []
  }
}
const openReservationDialog = async () => {
  if (!selectedEvent.value) { ElMessage.warning('请先选择项目'); return }
  if (!resvForm.grade) resvForm.grade = arrangeConfig.grade || gradeOptions.value[0] || ''
  reservationDialogVisible.value = true
  await loadReservations()
}
const submitReservation = async () => {
  if (!resvForm.grade) { ElMessage.warning('请选择年级'); return }
  resvSubmitting.value = true
  try {
    await request.post('/arrange/events/' + selectedEvent.value.id + '/reservations/reserve', {
      grade: resvForm.grade,
      gender: resvForm.gender || null,
      round: resvForm.round,
      heat: resvForm.heat,
      count: resvForm.count,
      scheduledTime: resvForm.scheduledTime || null,
      note: resvForm.note || null
    })
    ElMessage.success('已预留模拟空位')
    await loadReservations()
    await refreshArrangement()
  } catch (e) {
    ElMessage.error(e.response?.data?.message || e.message || '预留失败')
  } finally {
    resvSubmitting.value = false
  }
}
const removeReservation = async (row) => {
  try {
    await request.delete('/arrange/reservations/' + row.id)
    ElMessage.success('已删除')
    await loadReservations()
    await refreshArrangement()
  } catch (e) {
    ElMessage.error(e?.message || '删除失败')
  }
}
const rebuildAllFinals = async () => {
  try {
    await ElMessageBox.confirm('将对全部已录入预赛成绩的项目重新计算晋级并重排决赛，是否继续？', '重排全部决赛', { type: 'warning' })
  } catch {
    return
  }
  rebuildingFinals.value = true
  try {
    const r = await request.post('/arrange/finals/rebuild-all')
    ElMessage.success('决赛重排完成：重排 ' + (r?.rebuiltSlices || 0) + ' 个年级×性别切片')
    await refreshArrangement()
  } catch (e) {
    ElMessage.error(e.response?.data?.message || e.message || '重排失败')
  } finally {
    rebuildingFinals.value = false
  }
}
const heats = ref([])
const statistics = ref(null)
const dialogVisible = ref(false)
const arranging = ref(false)
const previewData = ref(null)
const mobileDrawer = ref(false)

// ===== 裁判分配（查看 + 手工调整） =====
const refereeAssignments = ref(null)   // { items:[{grade,gender,round,heat,referees:[{id,name}]}], refereesPerGroup }
const allReferees = ref([])             // 裁判池（/system/referees）
const refereeArrangeEnabled = ref(true) // 全局「裁判编排」开关（设置 → 编排规则）
const refereeDialogVisible = ref(false)
const refereeAdjusting = ref(false)
const refereeEditItems = ref([])        // 可编辑副本
// 是否需要裁判：项目设置了组次裁判数量 > 0
const needReferees = computed(() =>
  refereeAssignments.value && refereeAssignments.value.refereesPerGroup > 0
)

// 是否田赛：田赛不占道次，网格徽标改显示「出场顺序」（position）而非道次
const isFieldEvent = computed(() => !!selectedEvent.value && selectedEvent.value.isTrack === false)

// ===== 预赛淘汰 =====
const roundsData = ref([])
const activeRound = ref('final')
const prelimGrade = ref('')
const prelimGender = ref('M')
const prelimWorking = ref(false)
const autoOrderBook = ref(false)
const prelimAdvance = ref(8)
const qualifiers = ref([])
const prelimTimeMap = reactive({})
const prelimEnabled = computed(() =>
  selectedEvent.value && selectedEvent.value.isTrack !== false && selectedEvent.value.needHeats !== false
)
const prelimHeats = computed(() => {
  const r = roundsData.value.find(x => x.round === 'preliminary')
  return (r && r.heats) || []
})

const applyActiveRound = () => {
  const r = roundsData.value.find(x => x.round === activeRound.value)
  if (r) {
    heats.value = r.heats || []
    statistics.value = r.statistics || null
  }
}

/** 拉取编排结果并解析 rounds（兼容旧数据：单一赛次无 rounds） */
const refreshArrangement = async () => {
  try {
    const result = await request.get('/arrange/events/' + selectedEvent.value.id)
    roundsData.value = result.rounds || []
    if (result.rounds && result.rounds.length) {
      // 默认展示决赛
      const def = result.rounds.find(r => r.round === 'final') || result.rounds[result.rounds.length - 1]
      activeRound.value = def.round
      heats.value = def.heats || []
      statistics.value = def.statistics || null
      arranged.value = heats.value.length > 0
    } else if (result.heats && result.heats.length) {
      roundsData.value = [{ round: 'final', heats: result.heats, statistics: result.statistics || null }]
      heats.value = result.heats
      statistics.value = result.statistics || null
      arranged.value = true
    } else {
      roundsData.value = []
      heats.value = []
      statistics.value = null
      arranged.value = false
    }
  } catch (e) {
    roundsData.value = []
    heats.value = []
    statistics.value = null
    arranged.value = false
  }
}

/**
 * U12/B18：锁定 / 解锁单条编排。
 * 锁定后 isManual=true，后续自动编排会「为锁定项占位/让道」而不是覆盖它，
 * 二次编排重建决赛时也会保留被锁定的道次。
 */
const toggleLock = async (lane) => {
  if (!lane || !lane.arrangementId) return
  const next = !lane.locked
  try {
    await request.put(`/arrange/${lane.arrangementId}/lock`, null, { params: { locked: next } })
    ElMessage.success(next
      ? '已锁定：后续自动编排不再覆盖此项'
      : '已解锁：此项将重新参与自动编排')
    await refreshArrangement()
  } catch (e) {
    console.error(e)
  }
}

const arrangeConfig = reactive({
  grade: '',
  gender: 'M',
  lanes: 8,
  // 对抗重排次数：自检不通过时换随机种子重排的最大轮数（后端默认 5，可在 application.yml 调整）
  adversarialRounds: 5,
  ruleConfig: {
    preferDiffHeat: true,
    preferDiffLane: true,
    banSameClassSameLane: true,
    // 「自定义规则」款型：class=班级均衡（默认）；snake=蛇形排布。可在「分组款型」下拉里选择。
    styleRule: 'class'
  }
})

// 分组款型目录（后端拉取，动态渲染可选项；后端新增款型无需改前端）
const styleRules = ref([])
const styleRuleDesc = computed(
  () => styleRules.value.find(r => r.id === arrangeConfig.ruleConfig.styleRule)?.description || ''
)
async function loadArrangeStyles() {
  try {
    const rs = await request.get('/arrange/styles')
    styleRules.value = Array.isArray(rs) ? rs : (rs?.records || [])
    // 仅在目录非空且不含当前款型时回退默认（目录未就绪时不覆盖，避免冲掉服务端已保存的款型）
    if (styleRules.value.length && !styleRules.value.some(r => r.id === arrangeConfig.ruleConfig.styleRule)) {
      arrangeConfig.ruleConfig.styleRule = 'class'
    }
  } catch (e) {
    // 拉取失败时保底两款，避免下拉空白
    styleRules.value = [
      { id: 'class', label: '班级均衡', description: '同组不同班，组内按班级错开道次（默认）' },
      { id: 'snake', label: '蛇形排布', description: '按年级→班级排序后 S 形分散到各组' }
    ]
  }
}

// ---- AI 模式（道次编排）：切到「AI 派遣」款型，并如实告知模型是否就绪 ----
// 只换「谁先派」（模型给出的派遣优先级），分组/分道的既有规则不变，因此不会破坏硬约束校验。
const aiStyleReady = ref(false)
const aiStyleHint = computed(() => {
  if (arrangeConfig.ruleConfig.styleRule !== 'ai') return ''
  return aiStyleReady.value
    ? 'AI 派遣款型已生效：按模型输出的派遣优先级依次落位（模型不可用时自动回退成绩种子）'
    : 'AI 派遣款型已生效，但模型当前未就绪，本次编排将自动回退成绩种子'
})

async function refreshAiAvailability() {
  try {
    const st = (await request.get('/api/ai/status')) || {}
    const d = st?.data ?? st
    aiStyleReady.value = !!(d?.laneAdvisorAvailable || d?.models?.laneAdvisorAvailable || d?.models?.laneAdvisor?.loaded)
  } catch {
    aiStyleReady.value = false
  }
}

function useAiStyle() {
  arrangeConfig.ruleConfig.styleRule = 'ai'
  refreshAiAvailability()
  ElMessage.success('已切换为「AI 派遣」款型：点「开始编排」即按模型输出的派遣优先级排道')
}

/** 工具条「AI 模式」：切款型 + 打开既有编排弹窗（复用同一条编排链路，不另造流程） */
function useAiArrangeMode() {
  useAiStyle()
  showArrangeDialog()
}

// ----  款型持久化：记住上次选的款型 ----
// 已保存的编排规则快照（写回时合并，避免覆盖其它规则项——后端 saveArrangeRule 是整份替换）
let savedArrangeRule = null
async function persistArrangeStyle(id) {
  try {
    const base = savedArrangeRule || (await request.get('/system/arrange-rule')) || {}
    const body = { ...base, style_rule: id }
    await request.put('/system/arrange-rule', body)
    savedArrangeRule = body
  } catch (e) {
    console.error('保存  款型失败', e)
  }
}
watch(() => arrangeConfig.ruleConfig.styleRule, (id) => {
  if (!id) return
  if (savedArrangeRule && savedArrangeRule.style_rule === id) return // 与已保存一致，无需回写
  persistArrangeStyle(id)
})

// 搜索过滤
watch(searchKeyword, (val) => {
  treeRef.value?.filter(val)
})

onMounted(async () => {
  // 「自定义规则」款型目录
  loadArrangeStyles()
  // AI 派遣款型的就绪状态（进入页就探一次，用户在「AI 模式」按钮上点下去之前就知道模型在不在）
  refreshAiAvailability()
  // 年级列表：来自系统设置·年级管理（不硬编码），默认选第一个
  await loadAutoOrderBook()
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

  // 加载已保存的编排规则，作为默认编排参数（含  款型 style_rule —— 记住上次选的款型）
  try {
    const rule = await request.get('/system/arrange-rule')
    savedArrangeRule = rule || null
    if (rule && rule.soft_constraints) {
      const s = rule.soft_constraints
      if (s.prefer_diff_heat !== undefined) arrangeConfig.ruleConfig.preferDiffHeat = !!s.prefer_diff_heat
      if (s.prefer_diff_lane !== undefined) arrangeConfig.ruleConfig.preferDiffLane = !!s.prefer_diff_lane
      if (s.ban_same_class_same_lane !== undefined) arrangeConfig.ruleConfig.banSameClassSameLane = !!s.ban_same_class_same_lane
    }
    const savedStyle = rule.style_rule ?? rule.style_rule
    if (rule && savedStyle) arrangeConfig.ruleConfig.styleRule = String(savedStyle)
  } catch (e) {
    console.error('加载编排规则失败', e)
  }

  // 全局「裁判编排」开关（关闭时编排不分配裁判）
  try {
    const flag = await request.get('/arrange/referee-arrange-enabled')
    refereeArrangeEnabled.value = flag?.enabled !== false
  } catch (e) {
    refereeArrangeEnabled.value = true
  }
})

const filterNode = (value, data) => data.label.includes(value)

const onEventClick = async (data) => {
  if (!data.event) return
  selectedEvent.value = {
    id: data.event.id,
    name: data.event.name,
    gender: data.event.genderLimit,
    isTrack: data.event.isTrack !== false && data.event.category !== '田赛',
    needHeats: data.event.needHeats !== false,
    advanceCount: data.event.advanceCount ?? 8,
    drawLots: data.event.drawLots === true,
    refereesPerGroup: data.event.refereesPerGroup ?? 0
  }
  prelimAdvance.value = selectedEvent.value.advanceCount
  previewData.value = null
  qualifiers.value = []
  Object.keys(prelimTimeMap).forEach(k => delete prelimTimeMap[k])
  activeRound.value = 'final'
  await refreshArrangement()
  await loadRefereeAssignments()
}

/** 拉取某项目全部组次裁判分配（含裁判数量配置） */
const loadRefereeAssignments = async () => {
  if (!selectedEvent.value) return
  try {
    refereeAssignments.value = await request.get('/arrange/events/' + selectedEvent.value.id + '/referees')
  } catch (e) {
    refereeAssignments.value = null
  }
}

const showArrangeDialog = () => {
  if (!selectedEvent.value) {
    ElMessage.warning('请先选择项目')
    return
  }
  dialogVisible.value = true
}

const executeArrange = async () => {
  arranging.value = true
  try {
    const result = await request.post(
      '/arrange/events/' + selectedEvent.value.id,
      {
        grade: arrangeConfig.grade,
        gender: arrangeConfig.gender,
        lanes: arrangeConfig.lanes,
        adversarialRounds: arrangeConfig.adversarialRounds,
        ruleConfig: arrangeConfig.ruleConfig
      }
    )
    await refreshArrangement()
    await loadRefereeAssignments()
    previewData.value = null
    dialogVisible.value = false
    const timeInfo = result.executionTimeMs != null
      ? '，耗时 ' + result.executionTimeMs + 'ms'
      : ''
    ElMessage.success('编排完成！共 ' + (result.statistics?.totalHeats || 0) + ' 组' + timeInfo)
    // 规则注入（形态一）：把命中情况如实反馈（规则已作为动态约束参与编排）
    if (result.ruleInjection && result.ruleInjection.hitCount > 0) {
      const ri = result.ruleInjection
      const msg = `规则注入：命中 ${ri.hitCount} 条（hard=${ri.hard}，medium=${ri.medium}，`
        + `soft=${ri.soft}，否决=${ri.veto ? '是' : '否'}）`
      if (ri.veto || ri.hard > 0) ElMessage.warning(msg)
      else ElMessage.info(msg)
    }
    // 编排后对抗式自检：后端已在校验不通过时自动重排，此处仅把结果反馈给操作者
    if (result.selfCheck) {
      if (result.selfCheck.valid) {
        if (result.selfCheck.rearrangeCount > 0) {
          ElMessage.info('对抗式自检通过：自动重排 ' + result.selfCheck.rearrangeCount + ' 次后满足全部硬约束')
        }
      } else {
        ElMessage.warning('自检仍发现 ' + (result.selfCheck.violations?.length || 0)
          + ' 处硬约束违反，请点击「自检」查看详情并人工处理')
      }
    }
  } catch (e) {
    ElMessage.error('编排失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  } finally {
    arranging.value = false
  }
}

const previewArrange = async () => {
  if (!selectedEvent.value) {
    ElMessage.warning('请先选择项目')
    return
  }
  try {
    const result = await request.post('/arrange/preview', {
      eventId: selectedEvent.value.id,
      grade: arrangeConfig.grade,
      gender: arrangeConfig.gender,
      lanes: arrangeConfig.lanes
    })
    previewData.value = result
    ElMessage.success('预览生成成功（未保存）')
  } catch (e) {
    ElMessage.error('预览失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  }
}

const clearArrange = async () => {
  try {
    await ElMessageBox.confirm('确定要清除编排结果吗？此操作不可恢复。', '确认清除', { type: 'warning' })
    await request.delete('/arrange/events/' + selectedEvent.value.id)
    roundsData.value = []
    heats.value = []
    statistics.value = null
    arranged.value = false
    previewData.value = null
    qualifiers.value = []
    ElMessage.success('编排已清除')
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('清除失败')
  }
}

const rollbackArrange = async () => {
  try {
    await ElMessageBox.confirm('确定要回滚到上一版本的编排结果吗？', '确认回滚', { type: 'warning' })
    await request.post('/arrange/events/' + selectedEvent.value.id + '/rollback')
    ElMessage.success('回滚成功')
    await refreshArrangement()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('回滚失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  }
}

// ==================== 秩序册自动生成开关（自动编排设置） ====================
const loadAutoOrderBook = async () => {
  try {
    const r = await request.get('/excel/order-book/auto')
    autoOrderBook.value = !!(r && r.enabled)
  } catch (e) { /* 忽略：默认关闭 */ }
}
const saveAutoOrderBook = async (val) => {
  try {
    await request.post('/excel/order-book/auto', { enabled: !!val })
    ElMessage.success('已' + (val ? '开启' : '关闭') + '「生成预赛后自动生成秩序册」')
  } catch (e) {
    ElMessage.error('保存开关失败: ' + (e.response?.data?.message || e.message || ''))
    autoOrderBook.value = !val
  }
}

// ==================== 预赛淘汰动作 ====================
const generatePrelim = async () => {
  if (!selectedEvent.value) return
  prelimWorking.value = true
  try {
    await request.post('/arrange/events/' + selectedEvent.value.id + '/preliminary', {
      grade: prelimGrade.value,
      gender: prelimGender.value
    })
    await refreshArrangement()
    activeRound.value = 'preliminary'
    applyActiveRound()
    // 预赛成绩回填到输入框
    const items = []
    prelimHeats.value.forEach(h => (h.lanes || []).forEach(l => {
      if (l.athleteId && l.prelimTime) {
        items.push([l.athleteId, l.prelimTime])
      }
    }))
    Object.keys(prelimTimeMap).forEach(k => delete prelimTimeMap[k])
    items.forEach(([id, t]) => { prelimTimeMap[id] = t })
    qualifiers.value = []
    ElMessage.success('预赛编排完成，请在下方录入各组预赛成绩')
  } catch (e) {
    ElMessage.error('生成预赛失败: ' + (e.response?.data?.message || e.message || ''))
  } finally {
    prelimWorking.value = false
  }
}

const submitPrelimTimes = async () => {
  const items = []
  prelimHeats.value.forEach(h => (h.lanes || []).forEach(l => {
    const t = (prelimTimeMap[l.athleteId] || '').trim()
    if (l.athleteId && t) items.push({ athleteId: l.athleteId, time: t })
  }))
  if (!items.length) {
    ElMessage.warning('请先填写预赛成绩')
    return
  }
  prelimWorking.value = true
  try {
    await request.post('/arrange/events/' + selectedEvent.value.id + '/prelim-results', {
      grade: prelimGrade.value,
      gender: prelimGender.value,
      items
    })
    ElMessage.success(`已保存 ${items.length} 条预赛成绩，点击「③ 立即计算晋级」生成决赛`)
    await loadQualifiers(true)
  } catch (e) {
    ElMessage.error('保存预赛成绩失败: ' + (e.response?.data?.message || e.message || ''))
  } finally {
    prelimWorking.value = false
  }
}

const computeQualify = async () => {
  prelimWorking.value = true
  try {
    const res = await request.post('/arrange/events/' + selectedEvent.value.id + '/qualify', {
      grade: prelimGrade.value,
      gender: prelimGender.value,
      advanceCount: prelimAdvance.value
    })
    await refreshArrangement()
    qualifiers.value = res.qualifiers || []
    activeRound.value = 'final'
    applyActiveRound()
    const fs = res.finalSchedule
    const slotInfo = fs ? `，决赛已排入赛程表（第${fs.day}天 ${fs.timeSlot || ''} ${fs.startTime || ''}-${fs.endTime || ''} @${fs.venue || '-'}）` : ''
    ElMessage.success(`晋级计算完成：${res.participants || 0} 人参赛，前 ${res.qualifierCount || 0} 名晋级，决赛已自动排好${slotInfo}`, { duration: 6000 })
  } catch (e) {
    ElMessage.error('晋级计算失败: ' + (e.response?.data?.message || e.message || ''))
  } finally {
    prelimWorking.value = false
  }
}

const loadQualifiers = async (silent) => {
  try {
    const res = await request.get('/arrange/events/' + selectedEvent.value.id + '/qualifiers', {
      params: { grade: prelimGrade.value, gender: prelimGender.value }
    })
    qualifiers.value = Array.isArray(res) ? res : (res.records || [])
    if (!silent) ElMessage.success('晋级名单已加载')
  } catch (e) {
    qualifiers.value = []
  }
}

const exportSheet = async () => {
  if (!selectedEvent.value) { ElMessage.warning('请先选择项目'); return }
  try {
    await downloadApi('/arrange/events/' + selectedEvent.value.id + '/export', '编排道次.xlsx')
    ElMessage.success('导出成功')
  } catch (e) { ElMessage.error(e?.message || '导出失败，请重新登录后再试') }
}

// ==================== 裁判调整（手工覆盖智能编排的自动分配） ====================
/** 打开裁判调整对话框：拉取裁判池 + 当前分配，构建可编辑副本 */
const openRefereeDialog = async () => {
  if (!selectedEvent.value) { ElMessage.warning('请先选择项目'); return }
  refereeDialogVisible.value = true
  refereeAdjusting.value = false
  // 拉取裁判池（兼作专长提示）
  try {
    const list = await request.get('/system/referees')
    allReferees.value = Array.isArray(list) ? list : (list?.records || [])
  } catch (e) {
    allReferees.value = []
  }
  // 用当前分配初始化可编辑副本
  const items = (refereeAssignments.value && refereeAssignments.value.items) || []
  refereeEditItems.value = items.map(it => ({
    grade: it.grade,
    gender: it.gender,
    round: it.round,
    heat: it.heat,
    selectedIds: (it.referees || []).map(r => r.id)
  }))
}

/** 保存裁判调整：逐组次 PUT（仅在该项目下更新对应组次裁判） */
const saveRefereeAdjust = async () => {
  if (!selectedEvent.value) return
  refereeAdjusting.value = true
  try {
    let ok = 0
    for (const it of refereeEditItems.value) {
      await request.put('/arrange/events/' + selectedEvent.value.id + '/referees/heat', {
        grade: it.grade,
        gender: it.gender,
        round: it.round,
        heat: it.heat,
        refereeIds: it.selectedIds || []
      })
      ok++
    }
    ElMessage.success(`已更新 ${ok} 个组次的裁判安排`)
    refereeDialogVisible.value = false
    await loadRefereeAssignments()
    await refreshArrangement()
  } catch (e) {
    ElMessage.error('裁判调整失败: ' + (e.response?.data?.message || e.message || '未知错误'))
  } finally {
    refereeAdjusting.value = false
  }
}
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
