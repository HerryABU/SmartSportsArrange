<template>
  <div class="schedule-page" v-loading="loading">
    <ScheduleResultBar
      :arrange-mode="arrangeMode" :ai-available="aiAvailable" :items-length="items.length"
      :arrange-progress="arrangeProgress" :last-feasibility="lastFeasibility"
      :last-arrange-mode="lastArrangeMode" :last-ai-report="lastAiReport" :last-mode="lastMode"
      :last-rule-info="lastRuleInfo" :last-portfolio="lastPortfolio" :refine-chain-on="refineChainOn"
      :rule-decisions-open="ruleDecisionsOpen" @update:ruleDecisionsOpen="v => { ruleDecisionsOpen = v }"
      :conflict-kind-label="conflictKindLabel" :action-summary="actionSummary" :mode-label="modeLabel"
      @update:arrangeMode="v => { arrangeMode = v; onArrangeModeChange() }"
      @open-rule-params="showRuleParams = true" @open-meet-config="openMeetConfig"
      @open-protection="showProtection = true" @auto-schedule="doAutoSchedule"
      @export-sheet="exportSheet" @clear-all="clearAll" @open-algo-dialog="algoDialog = true" />

    <!-- 规划层预演结果：确定性启发 + 前向剪枝 + 局部回退，秒级给出方案与诊断 -->
    <el-dialog v-model="planDialog" title="规划预演（只读，不影响现有赛程）" width="860px">
      <!-- 规划器的可控参数：不是「越大约好」的旋钮，说明写在标签旁，避免误调 -->
      <el-form inline size="small" style="margin-bottom: 10px">
        <el-form-item label="回退上限">
          <el-input-number v-model="planOpts.maxBacktracks" :min="100" :max="200000" :step="1000" />
          <span class="plan-hint">病态实例的刹车；超限即停止并如实报未排</span>
        </el-form-item>
        <el-form-item label="重启次数">
          <el-input-number v-model="planOpts.maxRestarts" :min="1" :max="20" />
          <span class="plan-hint">换序重来的次数，带启发信息不纯随机</span>
        </el-form-item>
      </el-form>
      <template v-if="planResult">
        <el-alert :type="planResult.feasible ? 'success' : 'warning'" show-icon :closable="false"
                  style="margin-bottom: 12px">
          <template #title>
            {{ planResult.feasible
              ? `可行：${planResult.assignment?.length || 0} 个单元全部排下`
              : `未完全排下：${planResult.unplaced || 0} 个单元排不下（共 ${planResult.nUnits} 个）` }}
          </template>
          <template #default>
            <span v-if="planResult.reason">{{ planResult.reason }}</span>
            <span v-else>
              耗时 {{ planResult.elapsedMs }}ms · 单元 {{ planResult.nUnits }} · 时段 {{ planResult.nSlots }}
              · 代价 {{ planResult.cost }}
            </span>
          </template>
        </el-alert>

        <!-- 非法落位必须恒为 0：它是「方案本身错」的信号，与「排不下」是两回事 -->
        <el-alert v-if="(planResult.violations || []).length" type="error" show-icon :closable="false"
                  style="margin-bottom: 12px">
          <template #title>检测到 {{ planResult.violations.length }} 处非法落位（超容 / 兼项撞车）——请上报缺陷</template>
          <template #default>
            <div v-for="(v, i) in planResult.violations.slice(0, 5)" :key="i">· {{ v }}</div>
          </template>
        </el-alert>

        <el-descriptions :column="4" border size="small" style="margin-bottom: 12px">
          <el-descriptions-item label="节点扩展数">{{ planResult.diagnostics?.expansions }}</el-descriptions-item>
          <el-descriptions-item label="落位次数">{{ planResult.diagnostics?.continues }}</el-descriptions-item>
          <el-descriptions-item label="回退">{{ planResult.diagnostics?.backtracks }}</el-descriptions-item>
          <el-descriptions-item label="修复">{{ planResult.diagnostics?.repairs }}</el-descriptions-item>
          <el-descriptions-item label="重启">{{ planResult.diagnostics?.restarts }}</el-descriptions-item>
          <el-descriptions-item label="让位回滚">{{ planResult.diagnostics?.rollbacks }}</el-descriptions-item>
          <el-descriptions-item label="剪枝">{{ planResult.diagnostics?.pruned }}</el-descriptions-item>
          <el-descriptions-item label="剪后重试">{{ planResult.diagnostics?.prunedRetried }}</el-descriptions-item>
        </el-descriptions>

        <!-- 加权代价口径：四档在魔鬼档之外的未排数已贴近下界（1.0/1.33），
             只看未排数它们会全部「持平」—— 那是指标分辨率不够。
             把 兼项撞/道次撞/碎块/工期 一并计价，差异才看得见。 -->
        <el-descriptions v-if="planResult.weightedCost != null" :column="3" border size="small"
                         style="margin-bottom: 12px">
          <el-descriptions-item label="加权代价">
            <b>{{ planResult.weightedCost }}</b>
          </el-descriptions-item>
          <el-descriptions-item label="工期">
            {{ planResult.costComponents?.daysUsed }} 天
            {{ Number(planResult.costComponents?.daysLimit) > 0
              ? `（限 ${planResult.costComponents?.daysLimit} 天，超 ${planResult.costComponents?.daysOver} 天）`
              : '（未限天数）' }}
          </el-descriptions-item>
          <el-descriptions-item label="分项">
            未排 {{ planResult.costComponents?.unplaced }} ·
            兼项 {{ planResult.costComponents?.athleteClash }} ·
            超占 {{ planResult.costComponents?.capacityOverflow }} ·
            碎块 {{ planResult.costComponents?.fragBlocks }}
          </el-descriptions-item>
        </el-descriptions>

        <!-- 结构性断裂：容量布局问题，不是搜索问题 —— 给出「给哪天加多少」的可执行建议 -->
        <el-alert v-if="(planResult.groupBreaks || []).length" type="warning" show-icon :closable="false"
                  style="margin-bottom: 12px">
          <template #title>
            结构性断裂 {{ planResult.groupBreaks.length }} 处：同组跨天，且当天容量腾不出空间
          </template>
          <template #default>
            <div style="line-height: 1.9; font-size: 13px">
              <div v-for="(b, i) in planResult.groupBreaks.slice(0, 3)" :key="i">
                · 组 {{ b.groupKey }}：{{ b.offDayUnits }} 个单元不在第 {{ b.anchorDay + 1 }} 天
                <template v-if="b.shortfallMinutes > 0">
                  ，第 {{ b.anchorDay + 1 }} 天的「{{ b.venue }}」还差 <b>{{ b.shortfallMinutes }}</b> 分钟
                </template>
                <template v-else>（当天容量并非瓶颈，更可能是兼项 / 场地约束）</template>
              </div>
              <div v-if="Object.keys(planResult.extraMinutesByDay || {}).length" style="margin-top: 6px">
                <b>建议：</b>
                <el-button v-for="(mins, day) in planResult.extraMinutesByDay" :key="day"
                           size="small" type="primary" plain style="margin-right: 6px"
                           @click="applyExtraMinutes(day, mins)">
                  给第 {{ Number(day) + 1 }} 天 +{{ mins }} 分钟
                </el-button>
                <span class="hint">（填入日程配置，保存后重新预演即生效）</span>
              </div>
            </div>
          </template>
        </el-alert>

        <div v-if="(planResult.unplacedKeys || []).length" style="margin-bottom: 12px">
          <b style="color: #b88230">排不下的单元：</b>
          <el-tag v-for="k in planResult.unplacedKeys.slice(0, 12)" :key="k" size="small" type="warning"
                  effect="plain" style="margin: 2px">{{ k }}</el-tag>
          <span v-if="planResult.unplacedKeys.length > 12" style="font-size: 12px; color: #909399">
            等 {{ planResult.unplacedKeys.length }} 个
          </span>
        </div>

        <el-table v-if="(planResult.assignment || []).length" :data="planResult.assignment" size="small"
                  max-height="320" stripe>
          <el-table-column prop="day" label="天" width="60" />
          <el-table-column prop="slotName" label="时段" width="90" />
          <el-table-column prop="eventCode" label="项目编码" width="110" />
          <el-table-column prop="eventName" label="项目" min-width="130" />
          <el-table-column prop="grade" label="年级" width="90" />
          <el-table-column prop="venue" label="场地" min-width="110" />
        </el-table>
      </template>
      <template #footer>
        <el-button @click="planDialog = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- ===== 算法详情：本次编排「用了哪些算法、各自有没有改进、瓶颈在哪」 =====
         只读回显后端 algorithmPortfolio，不做任何推断 —— 数字对不上就是真对不上。 -->
    <el-dialog v-model="algoDialog" title="算法详情（本次编排）" width="820px" top="7vh">
      <template v-if="lastPortfolio">
        <el-descriptions :column="3" border size="small" style="margin-bottom: 12px">
          <el-descriptions-item label="编排模式">
            {{ modeLabel(lastPortfolio.mode || lastArrangeMode) }}
          </el-descriptions-item>
          <el-descriptions-item label="胜出策略">
            {{ fmtCell(lastPortfolio.winningStrategy) }}
          </el-descriptions-item>
          <el-descriptions-item label="放置趟数">
            {{ fmtCell(lastPortfolio.conflictAvoidancePasses) }}
          </el-descriptions-item>
          <el-descriptions-item label="时间目标">
            {{ lastPortfolio.unlimitedMode ? '无限轮（跑到收敛）' : '限定尝试次数' }}
          </el-descriptions-item>
          <el-descriptions-item label="收敛判定">
            {{ lastPortfolio.converged ? '已收敛（连续多趟无改进）' : '未触发收敛判据' }}
          </el-descriptions-item>
          <el-descriptions-item label="主 MoE 初始顺序">
            <span v-if="primaryMoe && primaryMoe.applied">
              已应用（{{ primaryMoe.units }} 个单元 · 建议下一步 {{ primaryMoe.style }}）
            </span>
            <span v-else>未应用<template v-if="primaryMoe && primaryMoe.reason">（{{ primaryMoe.reason }}）</template></span>
          </el-descriptions-item>
        </el-descriptions>

        <el-alert v-if="refineChainOn === 0" type="warning" show-icon :closable="false"
                  title="精修链五环都没有回执 —— 本次只用求解器 + 多趟放置出解"
                  style="margin-bottom: 12px">
          <div style="font-size: 12px; line-height: 1.8">
            若配置里已写入非 0 的轮数/步数，说明调参没有生效（后端会在启动日志打印实际生效值）。
            这不是「跑了但没改进」，而是「根本没跑」。
          </div>
        </el-alert>

        <div style="font-weight: 600; margin-bottom: 6px">
          精修链（在求解器结果上继续找改进，每环都只接受更优解）
        </div>
        <el-table :data="refineChain" size="small" border>
          <el-table-column prop="name" label="环节" width="110" />
          <el-table-column prop="desc" label="作用" min-width="220" />
          <el-table-column label="回执" min-width="280">
            <template #default="{ row }">
              <span v-if="row.text">{{ row.text }}</span>
              <el-tag v-else size="small" type="info" effect="plain">未启用</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="分数变化" width="180">
            <template #default="{ row }">{{ fmtCell(row.score) }}</template>
          </el-table-column>
        </el-table>

        <el-descriptions v-if="realRefine" :column="3" border size="small" style="margin-top: 12px">
          <el-descriptions-item label="真实冲突精修上限">{{ fmtCell(realRefine.cap) }} 趟</el-descriptions-item>
          <el-descriptions-item label="交付口径残余冲突">{{ fmtCell(realRefine.finalRealTotal) }} 处</el-descriptions-item>
          <el-descriptions-item label="其中严重">{{ fmtCell(realRefine.finalRealSevere) }} 处</el-descriptions-item>
        </el-descriptions>

        <el-collapse v-if="portfolioFeatures.length" style="margin-top: 12px">
          <el-collapse-item title="实例特征（算法组合据此选候选）">
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item v-for="f in portfolioFeatures" :key="f.key" :label="f.key">
                {{ fmtCell(f.value) }}
              </el-descriptions-item>
            </el-descriptions>
          </el-collapse-item>
          <el-collapse-item v-if="(lastPortfolio.candidates || []).length" title="候选算法（本次实例的规划）">
            <el-tag v-for="c in lastPortfolio.candidates" :key="c" size="small" effect="plain"
                    style="margin: 2px">{{ c }}</el-tag>
            <div v-if="lastPortfolio.basis" class="hint" style="margin-top: 6px">{{ lastPortfolio.basis }}</div>
          </el-collapse-item>
        </el-collapse>
      </template>
      <el-empty v-else description="本次会话还没有编排记录，先执行一次「一键编排赛程」" />
      <template #footer>
        <el-button @click="algoDialog = false">关闭</el-button>
      </template>
    </el-dialog>

    <ScheduleParamsDrawer
      v-model="showRuleParams" :rule-params="ruleParams"
      :last-arrange-mode="lastArrangeMode" :last-rule-info="lastRuleInfo"
      @run="doAutoSchedule" />

    <!-- 空态 -->
    <el-card v-if="!items.length" shadow="never" class="empty-card">
      <el-empty description="暂无赛程，先配置运动会日程，再点击「一键编排赛程」">
        <el-button type="primary" :icon="MagicStick" @click="doAutoSchedule">立即编排</el-button>
        <!-- 预演：秒级回答「排不排得下、卡在哪」，不落库不覆盖现有赛程 -->
        <el-button :icon="DataAnalysis" @click="doPlanPreview">规划预演</el-button>
      </el-empty>
    </el-card>

    <!-- 赛程展示（按天分组） -->
    <template v-else>
      <el-card v-for="(dayItems, day) in groupedByDay" :key="day" shadow="never" class="day-card">
        <template #header>
          <div class="day-header">
            <span class="day-title">🏅 第 {{ day }} 天</span>
            <el-tag type="info" effect="plain" round v-if="dayItems[0]?.scheduleDate">
              {{ dayItems[0].scheduleDate }}
            </el-tag>
            <el-tag type="info" effect="plain" round>{{ dayItems.length }} 个单元</el-tag>
          </div>
        </template>

        <!-- 按时段分组 -->
        <div v-for="(slotItems, slot) in groupBySlot(dayItems)" :key="slot" class="slot-block">
          <div class="slot-title">
            <el-tag :type="slotTag(slot)" effect="plain">{{ slot }}</el-tag>
            <span class="slot-time" v-if="slotItems[0]?.startTime">{{ slotItems[0].startTime }} 起</span>
          </div>
          <el-table :data="slotItems" size="small" border stripe>
            <el-table-column prop="grade" label="年级" width="110" align="center">
              <template #default="{ row }">
                <el-tag size="small" type="info" effect="plain">{{ row.grade || '不分年级' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="eventName" label="项目名称" min-width="170">
              <template #default="{ row }">
                <span v-if="row.isTeam" class="team-mark" title="团体赛">团</span>
                {{ row.eventName }}
              </template>
            </el-table-column>
            <el-table-column label="轮次" width="76" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.round === 'preliminary' ? 'warning' : 'primary'" effect="plain">
                  {{ row.round === 'preliminary' ? '预赛' : '决赛' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="startTime" label="开始" width="90" align="center" />
            <el-table-column prop="endTime" label="结束" width="90" align="center" />
            <el-table-column label="场地" min-width="150" align="center">
              <template #default="{ row }">
                <el-tag size="small" effect="plain">
                  {{ row.venue }}<template v-if="venueCode(row.venue)">（{{ venueCode(row.venue) }}）</template>
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="类别/道次" width="110" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.isTrack ? 'success' : 'warning'">
                  {{ row.isTrack ? '径赛' : '田赛' }}{{ row.isTrack ? ` ·${row.laneCount}道` : '' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="durationMinutes" label="用时" width="80" align="center">
              <template #default="{ row }">{{ row.durationMinutes }} 分</template>
            </el-table-column>
            <el-table-column label="备注" min-width="140">
              <template #default="{ row }">
                <span class="row-remark">{{ row.remark || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="205" align="center" fixed="right">
              <template #default="{ row }">
                <el-button type="primary" link size="small" :icon="EditPen" @click="openEdit(row)">调整</el-button>
                <!-- 已录入成绩的项目：查看成绩 / 再次排道 -->
                <template v-if="hasResult(row)">
                  <el-button type="success" link size="small" @click="openResults(row)">查看成绩</el-button>
                  <el-button type="warning" link size="small" @click="rearrangeRow(row)">再次排道</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-card>
    </template>

    <!-- 兼项自动统计：哪些运动员兼了项、兼了几项（编排前自动汇总，不需要点按钮） -->
    <el-card shadow="never" class="conflict-card">
      <template #header>
        <div class="conflict-header">
          <span>📊 兼项自动统计</span>
          <span class="hint">进入本页即自动汇总已审核报名里的兼项运动员；兼项越多越易撞车，据此设定「项目编排顺序」错峰</span>
          <div class="conflict-actions">
            <el-tag v-if="coSummary" size="small" effect="plain">
              兼项 {{ coSummary.multiEventAthletes }} 人（{{ coRatioText }}）· 最高兼 {{ coSummary.maxEvents }} 项
            </el-tag>
            <el-button size="small" type="primary" plain :icon="Refresh" :loading="coLoading" @click="loadCooccurrence(false)">
              刷新
            </el-button>
            <el-tooltip placement="top" effect="light">
              <template #content>导出「兼项运动员统计.xlsx」：姓名 / 号码布 / 班级 / 兼项数 / 涉及项目，方便现场排表与临时改项</template>
              <el-button size="small" type="success" plain :icon="Download"
                :disabled="!coAthletes.length" @click="exportMultiEvent">
                导出名单
              </el-button>
            </el-tooltip>
          </div>
        </div>
      </template>

      <!-- 概览：4 个关键数字 + 兼项项数分布 -->
      <div v-if="coSummary" class="co-overview">
        <div class="co-metric">
          <div class="co-metric-num">{{ coSummary.totalApproved }}</div>
          <div class="co-metric-label">已审核报名</div>
        </div>
        <div class="co-metric">
          <div class="co-metric-num">{{ coSummary.athleteCount }}</div>
          <div class="co-metric-label">参赛运动员</div>
        </div>
        <div class="co-metric is-hot">
          <div class="co-metric-num">{{ coSummary.multiEventAthletes }}</div>
          <div class="co-metric-label">兼项运动员</div>
        </div>
        <div class="co-metric is-hot">
          <div class="co-metric-num">{{ coSummary.maxEvents }}</div>
          <div class="co-metric-label">最高兼项数</div>
        </div>
        <div class="co-dist">
          <div class="co-dist-title">兼项项数分布</div>
          <div v-for="d in coSummary.distribution" :key="d.label" class="co-dist-row">
            <span class="co-dist-label">{{ d.label }}</span>
            <el-progress :percentage="distPercent(d)" :stroke-width="9" :show-text="false" color="#7c3aed" />
            <span class="co-dist-num">{{ d.count }} 人</span>
          </div>
        </div>
      </div>

      <el-empty
        v-if="!coSummary && !coLoading"
        description="暂无已审核报名 —— 报名审核通过后，兼项统计会自动出现在这里"
        :image-size="64" />

      <el-skeleton v-if="coLoading && !coSummary" animated :rows="3" />

      <el-tabs v-if="coSummary" v-model="coTab" class="co-tabs">
        <!-- 兼项运动员名单（自动统计的主角） -->
        <el-tab-pane name="athletes">
          <template #label>兼项运动员（{{ coAthletes.length }}）</template>
          <div class="co-toolbar">
            <el-input v-model="coKeyword" size="small" clearable style="width:240px"
              placeholder="搜索姓名 / 号码 / 班级 / 项目" :prefix-icon="Search" />
            <el-tag size="small" type="info">点击行可展开该运动员报名的全部项目</el-tag>
          </div>
          <el-table :data="coPaged" border stripe size="small" max-height="360" row-key="athleteId"
            @row-click="(r) => (r._open = !r._open)">
            <el-table-column label="#" width="46" align="center" type="index" />
            <el-table-column prop="name" label="运动员" width="96" />
            <el-table-column prop="number" label="号码布" width="92" />
            <el-table-column prop="className" label="班级" min-width="110" show-overflow-tooltip />
            <el-table-column prop="grade" label="年级" width="88" />
            <el-table-column label="兼项数" width="92" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.eventCount >= 5 ? 'danger' : (row.eventCount >= 3 ? 'warning' : 'primary')">
                  {{ row.eventCount }} 项
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="eventNamesText" label="报名项目" min-width="260" show-overflow-tooltip />
          </el-table>
          <el-pagination
            v-if="coFiltered.length > coPageSize"
            v-model:current-page="coPage"
            :page-size="coPageSize"
            :total="coFiltered.length"
            layout="total, prev, pager, next"
            style="margin-top:10px;justify-content:flex-end" />
        </el-tab-pane>

        <!-- 高频共现项目对：哪些项目常被同一批人同时报 -->
        <el-tab-pane name="pairs">
          <template #label>高频共现项目对（{{ coPairs.length }}）</template>
          <el-table v-if="coPairs.length" :data="coPairs" border stripe size="small" max-height="360">
            <el-table-column label="#" width="44" align="center" type="index" />
            <el-table-column label="项目A" min-width="130">
              <template #default="{ row }">{{ row.eventA?.name || '' }}</template>
            </el-table-column>
            <el-table-column label="项目B" min-width="130">
              <template #default="{ row }">{{ row.eventB?.name || '' }}</template>
            </el-table-column>
            <el-table-column label="共同报名人数" width="120" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.commonAthletes >= 5 ? 'danger' : 'warning'">{{ row.commonAthletes }} 人</el-tag>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-else description="暂无共现项目对" :image-size="60" />
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <!-- B06/U05：兼项冲突检测 —— 同一运动员在相近时间被排到不同项目 -->
    <el-card shadow="never" class="conflict-card">
      <template #header>
        <div class="conflict-header">
          <span>⚔️ 兼项冲突检测</span>
          <span class="hint">同一运动员的两个项目时间重叠（或间隔小于 15 分钟）时列出；径田兼项按「径赛优先、田赛后放」标记为可顺延，不计严重冲突</span>
          <div class="conflict-actions">
            <el-tag v-if="conflictSummary" size="small"
              :type="conflictSummary.blocker ? 'danger' : (conflictSummary.warn ? 'warning' : 'success')">
              共 {{ conflictSummary.total }} 处（严重 {{ conflictSummary.blocker }} / 一般 {{ conflictSummary.warn }} / 可顺延 {{ conflictSummary.sequenced || 0 }}），涉及 {{ conflictSummary.athleteCount }} 人
            </el-tag>
            <el-button size="small" type="primary" plain :icon="Search" :loading="conflictLoading" @click="loadConflicts">
              检测冲突
            </el-button>
            <el-button size="small" type="success" plain :icon="Download"
              :disabled="!conflictList.length" @click="exportConflicts">
              导出清单
            </el-button>
            <el-button size="small" type="warning" plain :icon="Remove"
              :disabled="!(conflictSummary && conflictSummary.blocker > 0)" @click="openCancelDialog">
              取消冲突项目
            </el-button>
            <el-tooltip placement="top" effect="light">
              <template #content>
                <div style="max-width: 300px; line-height: 1.7">
                  检测到兼项冲突后，点击此处触发「无限轮重排」：以真实冲突口径反复扰动重排，
                  直到冲突归零或收敛到当前配置下的最低值（上限 60 趟精修）。完成后自动刷新冲突清单。
                </div>
              </template>
              <el-button size="small" type="danger" plain :icon="MagicStick"
                :loading="resolveLoading"
                :disabled="!items.length || !(conflictSummary && conflictSummary.blocker > 0)"
                @click="resolveConflicts">
                一键消解
              </el-button>
            </el-tooltip>
          </div>
        </div>
      </template>

      <template v-if="conflictList.length">
        <el-table :data="conflictPaged" border stripe size="small" max-height="420">
          <el-table-column type="index" label="#" width="46" align="center" />
          <el-table-column prop="severity" label="严重度" width="80" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.severity === '严重' ? 'danger' : (row.sequenced ? 'info' : 'warning')">{{ row.severity }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="type" label="类型" width="112" />
          <el-table-column prop="marker" label="标记" width="220" show-overflow-tooltip>
            <template #default="{ row }">
              <span v-if="row.sequenced" style="color: #409eff">{{ row.marker }}</span>
              <span v-else style="color: #909399">—</span>
            </template>
          </el-table-column>
          <el-table-column prop="athleteName" label="运动员" width="88" />
          <el-table-column prop="athleteNumber" label="号码布" width="84" />
          <el-table-column prop="eventAName" label="项目A" min-width="110" show-overflow-tooltip />
          <el-table-column prop="windowA" label="A 时间/场地" min-width="160" show-overflow-tooltip />
          <el-table-column prop="eventBName" label="项目B" min-width="110" show-overflow-tooltip />
          <el-table-column prop="windowB" label="B 时间/场地" min-width="160" show-overflow-tooltip />
          <el-table-column prop="gapMinutes" label="间隔(分)" width="84" align="center" />
          <el-table-column prop="suggestion" label="调整建议" min-width="260" show-overflow-tooltip />
        </el-table>
        <el-pagination
          v-if="conflictList.length > conflictPageSize"
          v-model:current-page="conflictPage"
          :page-size="conflictPageSize"
          :total="conflictList.length"
          layout="total, prev, pager, next"
          style="margin-top:10px;justify-content:flex-end" />
      </template>

      <el-empty v-else
        :description="conflictSummary ? '未检测到兼项冲突' : '点击「检测冲突」检查是否存在兼项冲突'"
        :image-size="70" />
    </el-card>

    <!-- 运动会日程配置对话框（日期/时段/年级顺序/串行并行 全部可配置，不硬编码） -->
    <el-dialog v-model="showConfigDialog" title="运动会日程配置" width="860px" :close-on-click-modal="false"
      top="4vh">
      <el-form label-width="130px" label-position="left">
        <!-- 编排顺序命名方案：整份日程配置快照，多套保存/切换/应用/删除/恢复 -->
        <el-form-item label="编排顺序方案">
          <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;width:100%">
            <el-select v-model="activeOrderPresetId" style="width:220px" placeholder="选择命名方案">
              <el-option v-for="p in orderPresets" :key="p.id"
                         :label="p.name + (p.deleted ? '（已删除）' : '')" :value="p.id" />
            </el-select>
            <el-button size="small" type="success" plain @click="saveOrderPreset">另存为</el-button>
            <el-button size="small" type="primary" plain
                       :disabled="!activeOrderPreset || activeOrderPreset.deleted"
                       @click="updateOrderPreset">覆盖更新</el-button>
            <el-button v-if="activeOrderPreset?.deleted" size="small" type="warning" plain
                       @click="restoreOrderPreset">恢复</el-button>
            <el-button v-else size="small" type="danger" plain :disabled="!activeOrderPreset"
                       @click="deleteOrderPreset">删除</el-button>
            <el-button size="small" type="warning" plain
                       :disabled="!activeOrderPreset || activeOrderPreset.deleted"
                       @click="applyOrderPreset">应用此方案</el-button>
            <span class="hint" style="flex-basis:100%">
              方案保存整份日程配置（日期/时段/年级顺序/项目顺序/田赛分组/并数）；「应用」立即写回当前配置，重新编排后生效。
            </span>
          </div>
        </el-form-item>
        <el-form-item label="运动会名称">
          <el-input v-model="meetForm.meetName" maxlength="40" />
        </el-form-item>
        <el-form-item label="开始日期">
          <el-date-picker v-model="meetForm.startDate" type="date" value-format="YYYY-MM-DD"
            placeholder="选择第一天日期" style="width: 220px" @change="syncDates" />
          <span class="hint" style="margin-left:12px">共 {{ meetForm.days }} 天，每天具体日期自动顺延</span>
        </el-form-item>
        <el-form-item label="时间目标">
          <div style="display:flex;align-items:center;gap:12px;width:100%">
            <!-- 与球类 daysLimit 同一套契约：限定 x 天 / 0 不限 / -1 尽可能减少 -->
            <el-select v-model="meetForm.dayMode" style="width:140px">
              <el-option label="限定天数" value="fixed" />
              <el-option label="不限" value="unlimited" />
              <el-option label="尽可能减少" value="minimize" />
            </el-select>
            <el-input-number v-if="meetForm.dayMode === 'fixed'" v-model="meetForm.days"
                             :min="1" :max="10" @change="syncDays" />
            <span v-else class="hint">
              {{ meetForm.dayMode === 'unlimited'
                ? '不限制天数：按每天时段容量推算需要几天就排几天（输入 0）'
                : '不限天数但尽可能压缩工期：求解器会尽量把项目挤进同一时段、避免多占一天（输入 -1）' }}
            </span>
          </div>
        </el-form-item>
        <el-form-item label="兼项缓冲(分钟)">
          <div style="display:flex;align-items:center;gap:12px;width:100%">
            <el-input-number v-model="meetForm.conflictBufferMinutes" :min="0" :max="120" :step="5" />
            <span class="hint">同一运动员两个项目之间至少间隔多久；调大更保守、调小更紧凑</span>
          </div>
        </el-form-item>
        <el-form-item v-if="arrangeMode === 'ai'" label="AI 对抗轮数">
          <div style="display:flex;align-items:center;gap:12px;width:100%">
            <el-input-number v-model="meetForm.aiAdversarialRounds" :min="1" :max="10" />
            <span class="hint">仅 AI 模式生效：生成→精修→评判→择优的轮数，越多越优但越慢</span>
          </div>
        </el-form-item>
        <el-form-item label="年级出场顺序">
          <div style="width:100%">
            <el-switch v-model="useCustomOrder" inline-prompt active-text="自定义顺序" inactive-text="跟随年级设置"
              style="margin-bottom:8px" @change="onCustomOrderChange" />
            <template v-if="!useCustomOrder">
              <div>
                <el-tag v-for="g in meetForm.gradeOrder" :key="g" style="margin-right:6px" size="small">
                  {{ g }}
                </el-tag>
              </div>
              <span class="hint" style="display:block;margin-top:6px">
                出场顺序实时跟随「系统设置 → 年级管理」的 sortOrder；调整后重新点击「一键编排赛程」即生效。
              </span>
            </template>
            <template v-else>
              <div class="grade-order-edit">
                <div v-for="(g, gi) in meetForm.gradeOrder" :key="g" class="grade-order-row">
                  <span class="go-idx">{{ gi + 1 }}</span>
                  <span class="go-name">{{ g }}</span>
                  <el-button-group>
                    <el-button :icon="Top" size="small" :disabled="gi === 0" title="上移" @click="moveGrade(gi, -1)" />
                    <el-button :icon="Bottom" size="small" :disabled="gi === meetForm.gradeOrder.length - 1"
                      title="下移" @click="moveGrade(gi, 1)" />
                  </el-button-group>
                </div>
                <el-button link type="primary" @click="useCustomOrder = false">恢复跟随年级设置</el-button>
              </div>
              <span class="hint" style="display:block;margin-top:4px">
                已启用自定义出场顺序（保存后以本处顺序为准）。
              </span>
            </template>
          </div>
        </el-form-item>

        <!-- 每天时段（各自独立，可不同） -->
        <el-form-item label="每天时段">
          <div style="width:100%">
            <div v-for="dc in meetForm.dayConfigs" :key="dc.day" class="day-config-block">
              <div class="day-config-title">
                第 {{ dc.day }} 天
                <span v-if="dc.date" class="hint">{{ dc.date }}</span>
              </div>
              <div v-for="(sl, si) in dc.slots" :key="sl.key" class="slot-row">
                <el-select v-model="sl.name" style="width:100px">
                  <el-option label="上午" value="上午" />
                  <el-option label="下午" value="下午" />
                  <el-option label="晚上" value="晚上" />
                </el-select>
                <el-time-select v-model="sl.start" start="06:00" step="00:10" end="22:00" style="width:130px"
                  placeholder="开始" />
                <span style="color:#909399">至</span>
                <el-time-select v-model="sl.end" start="06:00" step="00:10" end="22:00" style="width:130px"
                  placeholder="结束" />
                <el-button link type="danger" :icon="Delete" @click="removeSlot(dc, si)" />
              </div>
              <el-button size="small" type="primary" plain :icon="Plus" @click="addSlot(dc)">添加时段</el-button>
              <!-- 给某天多配容量：把「结构性断裂」变成用户看得见、改得动的决策。
                   时段起止时间仍是现场真实时间（会打印到秩序册），额外容量只表示
                   「这天还留了余量」，所以单独一个旋钮，不去改时间。 -->
              <div class="day-extra-row">
                <span class="hint">额外容量</span>
                <el-input-number v-model="dc.extraMinutes" :min="0" :max="600" :step="15" size="small" />
                <span class="hint">分钟 · 加到该天每个时段；规划预演报「结构性断裂」时会给出建议值</span>
              </div>
            </div>
          </div>
        </el-form-item>

        <el-form-item label="并数">
          <div style="display:flex;gap:32px;align-items:flex-start;width:100%;flex-wrap:wrap">
            <div>
              <div class="hint" style="margin-bottom:4px">径赛（同时进行的项目数）</div>
              <el-input-number v-model="meetForm.trackSlots" :min="1" :max="venueCount" size="small" />
            </div>
            <div>
              <div class="hint" style="margin-bottom:4px">田赛（同时进行的项目数）</div>
              <el-input-number v-model="meetForm.fieldSlots" :min="1" :max="venueCount" size="small" />
            </div>
            <div class="hint" style="margin-top:20px;flex:1;min-width:280px">
              <b>并数</b>：1 = 该位次同一时刻只进行 1 个项目（串行）；n = 最多 n 个项目同时进行（并行）。<br />
              <b>上限取决于场地数量</b>（当前 {{ venueCount }} 个场地），场地不足时编排会自动复用并提示。
            </div>
          </div>
        </el-form-item>

        <el-form-item label="项目编排顺序">
          <div style="width:100%">
            <div class="hint" style="margin-bottom:6px">
              自定义项目的编排先后顺序（田赛 + 径赛混排，各自在所属并发池内生效）；未列入的项目按项目排序号排在后面。
            </div>
            <div class="order-list">
              <div class="hint" style="margin-bottom:4px">提示：可直接拖拽行（⠿ 手柄）调整项目顺序，松手后自动按新顺序重新编排并重新检测兼项冲突。</div>
              <div v-for="(item, idx) in eventOrderList" :key="item.id" class="order-row"
                   :class="{ 'dragging': dragIndex === idx }"
                   draggable="true"
                   @dragstart="onDragStart(idx, $event)"
                   @dragover.prevent="onDragOver(idx, $event)"
                   @drop="onDrop(idx)"
                   @dragend="onDragEnd">
                <span class="drag-handle" title="拖拽排序">⠿</span>
                <el-tag size="small" :type="item.isTrack ? 'primary' : 'warning'" effect="plain">
                  {{ item.isTrack ? '径' : '田' }}
                </el-tag>
                <span class="order-name">{{ item.name }}</span>
                <span class="hint">{{ item.gradeGroup || '不分年级' }}</span>
                <span style="flex:1"></span>
                <el-button link size="small" :disabled="idx === 0 || reordering" @click="moveEvent(idx, 0)">置顶</el-button>
                <el-button link size="small" :disabled="idx === 0 || reordering" @click="moveEvent(idx, -1)">上移</el-button>
                <el-button link size="small" :disabled="idx === eventOrderList.length - 1 || reordering"
                  @click="moveEvent(idx, 1)">下移</el-button>
                <el-button link size="small" :disabled="idx === eventOrderList.length - 1 || reordering"
                  @click="moveEvent(idx, 999)">置底</el-button>
              </div>
              <el-empty v-if="!eventOrderList.length" description="暂无启用项目" :image-size="48" />
            </div>
            <el-button size="small" plain @click="resetEventOrder">按项目排序号重置</el-button>
          </div>
        </el-form-item>

        <el-form-item label="田赛分组">
          <div style="width:100%">
            <div class="hint" style="margin-bottom:6px">
              同一组的田赛项目会安排在同一时段并行进行（组内项目数受「田赛并发位数」约束，超出时自动分波）。
            </div>
            <div v-for="(g, gi) in meetForm.fieldGroups" :key="gi" class="group-row">
              <el-input v-model="g.name" size="small" placeholder="组名（如 田赛A组）" style="width:150px" />
              <el-select v-model="g.eventIds" multiple collapse-tags size="small" placeholder="选择田赛项目"
                style="flex:1;min-width:220px">
                <el-option v-for="e in fieldEvents" :key="e.id"
                  :label="e.name + '（' + (e.gradeGroup || '不分年级') + '）'" :value="e.id" />
              </el-select>
              <el-button link type="danger" size="small" @click="meetForm.fieldGroups.splice(gi, 1)">删除</el-button>
            </div>
            <el-button size="small" type="primary" plain :icon="Plus" @click="addFieldGroup">添加分组</el-button>
          </div>
        </el-form-item>

        <el-form-item label="时长/间隔(分)">
          <div style="display:flex;gap:8px;align-items:center;width:100%">
            <span>项目上限</span>
            <el-input-number v-model="meetForm.defaultDurationMinutes" :min="5" :max="300" :step="5" />
            <span>间隔</span>
            <el-input-number v-model="meetForm.defaultIntervalMinutes" :min="0" :max="60" />
            <span>单组(径赛)</span>
            <el-input-number v-model="meetForm.heatMinutes" :min="1" :max="60" />
            <span>每人次(田赛)</span>
            <el-input-number v-model="meetForm.fieldPerAthleteMinutes" :min="1" :max="60" />
          </div>
          <div style="display:flex;gap:8px;align-items:center;width:100%;margin-top:8px">
            <span>间隔下限</span>
            <el-input-number v-model="meetForm.minIntervalMinutes" :min="1" :max="60" />
            <span>压缩告警阈值</span>
            <el-input-number v-model="meetForm.compressionWarnRatio" :min="1" :max="5" :step="0.1" :precision="1" />
            <span class="hint">（被压到预计用时 1/阈值 以下时告警，建议 1.5）</span>
          </div>
          <div style="display:flex;gap:8px;align-items:center;width:100%;margin-top:8px">
            <span>预赛-决赛最小间隔</span>
            <el-input-number v-model="meetForm.finalMinGapMinutes" :min="10" :max="180" :step="5" />
            <span class="hint">（B07/U06：预赛结束后至少间隔此时长再决赛，默认 45 分钟，建议 45~60）</span>
          </div>
        </el-form-item>

        <el-form-item label="场地">
          <div style="width:100%">
            <div class="hint" style="margin-bottom:6px">
              第 1 个场地为径赛主场地，其余供田赛并行使用；<b>并数上限取决于场地数量</b>，请先录全场地（名称 + 编码）。
            </div>
            <div v-for="(v, vi) in meetForm.venues" :key="vi" class="venue-row">
              <el-input v-model="v.name" size="small" placeholder="场地名称（如 田赛A区）" style="width:190px" />
              <el-input v-model="v.code" size="small" placeholder="编码（如 FIELD_A）" style="width:150px" />
              <el-tag v-if="vi === 0" size="small" type="primary" effect="plain">径赛主场地</el-tag>
              <span style="flex:1"></span>
              <el-button link type="danger" size="small" :disabled="meetForm.venues.length <= 1"
                @click="removeVenue(vi)">删除</el-button>
            </div>
            <el-button size="small" type="primary" plain :icon="Plus" @click="addVenue">添加场地</el-button>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showConfigDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingConfig" @click="saveMeetConfig">保存配置</el-button>
      </template>
    </el-dialog>

    <!-- 手动调整对话框 -->
    <el-dialog v-model="showEditDialog" title="调整项目安排" width="460px" :close-on-click-modal="false">
      <el-form :model="editForm" label-width="100px">
        <el-form-item label="项目">
          <span class="edit-event-name">{{ editForm.eventName }}</span>
        </el-form-item>
        <el-form-item label="天数">
          <el-input-number v-model="editForm.day" :min="1" :max="10" />
        </el-form-item>
        <el-form-item label="日期" v-if="editForm.scheduleDate">
          <span>{{ editForm.scheduleDate }}</span>
        </el-form-item>
        <el-form-item label="时段">
          <el-select v-model="editForm.timeSlot" style="width:100%">
            <el-option v-for="s in ['上午', '下午', '晚上']" :key="s" :label="s" :value="s" />
          </el-select>
        </el-form-item>
        <el-form-item label="开始时间">
          <el-time-select v-model="editForm.startTime" start="06:00" step="00:10" end="22:00" style="width:100%" />
        </el-form-item>
        <el-form-item label="结束时间">
          <el-time-select v-model="editForm.endTime" start="06:00" step="00:10" end="22:00" style="width:100%" />
        </el-form-item>
        <el-form-item label="场地">
          <el-input v-model="editForm.venue" placeholder="如 田径场" />
        </el-form-item>
        <el-form-item label="年级">
          <el-select v-model="editForm.grade" style="width:100%" clearable placeholder="不分年级">
            <el-option v-for="g in meetForm.gradeOrder" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showEditDialog = false">取消</el-button>
        <el-button type="primary" @click="saveEdit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 查看成绩：赛程行上对已录入成绩的项目弹窗展示（预赛/决赛轮次一并列出） -->
    <el-dialog v-model="resultsDialog.visible" :title="resultsDialogTitle" width="860px" top="6vh">
      <el-table :data="resultsDialog.rows" size="small" border stripe max-height="480" v-loading="resultsDialog.loading">
        <el-table-column label="轮次" width="76" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.round === 'preliminary' ? 'warning' : 'primary'" effect="plain">
              {{ row.round === 'preliminary' ? '预赛' : '决赛' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="组次/道次" width="100" align="center">
          <template #default="{ row }">
            {{ row.heat ? `第${row.heat}组` : '—' }}<template v-if="row.lane"> / {{ row.lane }}道</template>
          </template>
        </el-table-column>
        <el-table-column prop="number" label="号码布" width="90" align="center" />
        <el-table-column prop="athleteName" label="姓名" width="96" />
        <el-table-column prop="className" label="班级" min-width="110" show-overflow-tooltip />
        <el-table-column prop="grade" label="年级" width="96" show-overflow-tooltip />
        <el-table-column label="成绩" width="100" align="center">
          <template #default="{ row }">
            <span :class="{ 'result-dnf': isNonFinish(row.rawTime) }">{{ row.rawTime || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="组内名次" width="88" align="center">
          <template #default="{ row }">{{ row.heatRank || '—' }}</template>
        </el-table-column>
        <el-table-column label="总名次" width="80" align="center">
          <template #default="{ row }">{{ row.rank || '—' }}</template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
      </el-table>
      <div v-if="!resultsDialog.loading && !resultsDialog.rows.length" class="results-empty">
        该项目暂无已录入的成绩
      </div>
      <template #footer>
        <el-button @click="resultsDialog.visible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 取消冲突项目：统计互撞项目 → 批量取消某项目（退报名+移出编排+通知班主任） -->
    <el-dialog v-model="showCancelDialog" title="取消冲突项目（消解兼项冲突）" width="720px" top="6vh">
      <el-alert type="warning" :closable="false" show-icon style="margin-bottom:12px">
        取消会<b>退报名 + 移出编排</b>并通知该运动员的班主任。先看下方「互撞项目」统计，
        选择要取消的项目（项目A 或 项目B），系统会批量取消相关运动员在该项目的报名。
      </el-alert>
      <div style="margin-bottom:10px;display:flex;gap:8px;align-items:center">
        <el-button size="small" type="primary" plain :icon="Search" :loading="cancelStatLoading" @click="loadCancelStats">
          统计互撞项目
        </el-button>
        <el-button size="small" type="success" plain :icon="Download" :disabled="!cancelStats.length" @click="exportClassConflicts">
          导出统计表（转班主任）
        </el-button>
      </div>
      <el-table :data="cancelStats" size="small" border stripe max-height="360" v-loading="cancelStatLoading">
        <el-table-column label="项目A" min-width="120">
          <template #default="{ row }">{{ row.eventA?.name || '' }}</template>
        </el-table-column>
        <el-table-column label="项目B" min-width="120">
          <template #default="{ row }">{{ row.eventB?.name || '' }}</template>
        </el-table-column>
        <el-table-column label="冲突人数" width="90" align="center">
          <template #default="{ row }">{{ row.count }}</template>
        </el-table-column>
        <el-table-column label="操作" width="230" align="center">
          <template #default="{ row }">
            <el-button size="small" type="danger" plain :loading="cancelLoading" @click="cancelEvent(row, 'A')">
              取消项目A
            </el-button>
            <el-button size="small" type="warning" plain :loading="cancelLoading" @click="cancelEvent(row, 'B')">
              取消项目B
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!cancelStats.length && !cancelStatLoading" description="点击「统计互撞项目」查看哪些项目互撞" :image-size="60" />
    </el-dialog>

    <!-- 行政时间保护（规避时间） -->
    <ProtectionManage v-model:visible="showProtection" />
  </div>
</template>
<script setup>
/**
 * 赛程编排页：视图装配与赛程行手动调整 / 成绩查看。
 *
 * <p>业务域按职责拆分在 {@code composables/schedule/}：
 * 参数域（useScheduleParams）、执行域（useScheduleRun）、兼项冲突域（useScheduleConflicts）；
 * 结果条与规则参数抽屉拆分在 {@code components/}。
 */
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { MagicStick, DataAnalysis } from '@element-plus/icons-vue'
import request from '@/utils/request'
import { downloadApi } from '@/utils/download'
import ProtectionManage from '@/components/common/ProtectionManage.vue'
import ScheduleResultBar from './components/ScheduleResultBar.vue'
import ScheduleParamsDrawer from './components/ScheduleParamsDrawer.vue'
import { useScheduleParams } from '@/composables/schedule/useScheduleParams'
import { useScheduleRun } from '@/composables/schedule/useScheduleRun'
import { useScheduleConflicts } from '@/composables/schedule/useScheduleConflicts'

const loading = ref(false)
const items = ref([])

// 三个领域 composable 共享同一个依赖容器，按「参数 → 执行 → 冲突」顺序装配；
// composable 内部均在调用时才读取 deps.*，因此后续 Object.assign 完成双向回调注入，
// 无需模块间循环 import。
const scheduleDeps = { items, fetchList }
const params = useScheduleParams(scheduleDeps)
Object.assign(scheduleDeps, params)
const run = useScheduleRun(scheduleDeps)
Object.assign(scheduleDeps, run)
const conflicts = useScheduleConflicts(scheduleDeps)
Object.assign(scheduleDeps, conflicts)

const {
  showConfigDialog, savingConfig, useCustomOrder,
  meetForm, venueCount, venueCodeMap, loadVenueCodes, venueCode,
  addVenue, removeVenue,
  allEvents, eventOrderList, fieldEvents, buildEventOrder, moveEvent, resetEventOrder,
  dragIndex, reordering, buildMeetSchedulePayload,
  onDragStart, onDragOver, onDrop, onDragEnd, commitEventOrder,
  addFieldGroup, fetchEvents,
  orderPresets, activeOrderPresetId, activeOrderPreset, loadOrderPresets,
  currentOrderSnapshot, saveOrderPreset, updateOrderPreset, applyOrderPreset,
  deleteOrderPreset, restoreOrderPreset,
  blankSlots, openMeetConfig, onCustomOrderChange, moveGrade, defaultOrderSnapshot,
  syncDates, syncDays, onAutoDaysChange, addSlot, removeSlot, saveMeetConfig
} = params

const {
  arranging, arrangeProgress, lastFeasibility,
  arrangeMode, aiAvailable, loadAiAvailability, onArrangeModeChange,
  showRuleParams, ruleDecisionsOpen, ruleParams, arrangePayload,
  lastArrangeMode, lastAiReport, lastMode, modeLabel, lastRuleInfo,
  lastPortfolio, algoDialog, refineChain, refineChainOn,
  portfolioFeatures, realRefine, primaryMoe, fmtCell,
  conflictKindLabel, actionSummary,
  planDialog, planResult, planLoading, planOpts, doPlanPreview, applyExtraMinutes,
  doAutoSchedule, clearAll, stopProgressPolling
} = run

const {
  conflictList, conflictSummary, conflictLoading, resolveLoading,
  conflictPage, conflictPageSize, conflictPaged,
  applyConflicts, loadConflicts, exportConflicts, resolveConflicts,
  coPairs, coSummary, coAthletes, coTab, coKeyword, coPage, coPageSize, coLoading,
  coRatioText, coFiltered, coPaged, distPercent, loadCooccurrence, exportMultiEvent,
  showProtection, showCancelDialog, cancelStats, cancelLoading, cancelStatLoading,
  openCancelDialog, loadCancelStats, cancelEvent, exportClassConflicts
} = conflicts

// ==================== 赛程列表与手动调整 ====================
const showEditDialog = ref(false)
const editingId = ref(null)
const editForm = reactive({
  id: null, eventId: null, eventName: '', day: 1, scheduleDate: '', grade: '',
  timeSlot: '上午', startTime: '', endTime: '', venue: '田径场'
})

const groupedByDay = computed(() => {
  const groups = {}
  items.value.forEach(i => {
    const d = i.day || 1
    if (!groups[d]) groups[d] = []
    groups[d].push(i)
  })
  return Object.keys(groups).sort((a, b) => a - b).reduce((acc, k) => {
    acc[k] = groups[k].sort((a, b) => (a.startTime || '').localeCompare(b.startTime || ''))
    return acc
  }, {})
})

function groupBySlot(dayItems) {
  const groups = {}
  dayItems.forEach(i => {
    const s = i.timeSlot || '其他'
    if (!groups[s]) groups[s] = []
    groups[s].push(i)
  })
  return groups
}

function slotTag(slot) {
  if (slot === '上午') return 'primary'
  if (slot === '下午') return 'warning'
  if (slot === '晚上') return 'info'
  return ''
}

async function fetchList() {
  loading.value = true
  try {
    const res = await request.get('/schedule')
    items.value = res.items || []
  } catch (e) {
    items.value = []
  } finally {
    loading.value = false
  }
}

function openEdit(row) {
  editingId.value = row.id
  Object.assign(editForm, {
    id: row.id, eventId: row.eventId, eventName: row.eventName, day: row.day,
    scheduleDate: row.scheduleDate || '', grade: row.grade || '',
    timeSlot: row.timeSlot, startTime: row.startTime, endTime: row.endTime, venue: row.venue
  })
  showEditDialog.value = true
}

async function saveEdit() {
  try {
    const updated = items.value.map(i => i.id === editingId.value ? { ...i, ...editForm } : i)
    const res = await request.post('/schedule/save', updated)
    items.value = res.items || []
    showEditDialog.value = false
    ElMessage.success('调整已保存')
  } catch (e) {
    console.error(e)
  }
}

async function exportSheet() {
  try { await downloadApi('/schedule/export', '赛程总表.xlsx'); ElMessage.success('导出成功') }
  catch (e) { ElMessage.error(e?.message || '导出失败，请重新登录后再试') }
}

// ==================== 已录入成绩的项目：行上「查看成绩 / 再次排道」 ====================
const resultEventIds = ref(new Set())
const resultsDialog = reactive({ visible: false, loading: false, eventName: '', round: '', rows: [] })
const resultsDialogTitle = computed(() => {
  const r = resultsDialog.round === 'preliminary' ? '预赛' : '决赛'
  return `「${resultsDialog.eventName}」${r}成绩`
})

function hasResult(row) { return !!row?.eventId && resultEventIds.value.has(row.eventId) }

/** 进页面拉一次全量成绩，聚合出「已录入成绩的项目 id」集合（失败不阻塞编排页） */
async function loadResultEventIds() {
  try {
    const rows = await request.get('/results')
    resultEventIds.value = new Set((Array.isArray(rows) ? rows : []).map(r => r.eventId).filter(Boolean))
  } catch (e) { /* 静默：拉不到成绩清单时按钮不显示，不影响编排主流程 */ }
}

async function openResults(row) {
  resultsDialog.eventName = row.eventName
  resultsDialog.round = row.round
  resultsDialog.rows = []
  resultsDialog.visible = true
  resultsDialog.loading = true
  try {
    const rows = await request.get('/results', { params: { eventId: row.eventId } })
    const list = Array.isArray(rows) ? rows : []
    list.sort((a, b) =>
      ((a.round === row.round ? 0 : 1) - (b.round === row.round ? 0 : 1))
      || (a.heat || 0) - (b.heat || 0) || (a.lane || 0) - (b.lane || 0))
    resultsDialog.rows = list
  } catch (e) {
    ElMessage.error(e?.message || '成绩查询失败，请重新登录后再试')
  } finally {
    resultsDialog.loading = false
  }
}

/** 再次排道：按该行（项目×年级×轮次）重排道次。该年级各性别组按当前报名重排，人工锁定项保留；已录入的成绩记录挂运动员，不受影响 */
async function rearrangeRow(row) {
  try {
    await ElMessageBox.confirm(
      `将重新生成「${row.eventName}」（${row.grade || '不分年级'}）`
      + `${row.round === 'preliminary' ? '预赛' : '决赛'}的组次与道次：`
      + `该年级各性别组按当前报名重排，人工锁定的道次保留；已录入的成绩记录不受影响。继续？`,
      '再次排道', { type: 'warning', confirmButtonText: '重排', cancelButtonText: '取消' })
  } catch { return }
  try {
    const r = await request.post(`/arrange/events/${row.eventId}/rearrange`,
      { grade: row.grade, round: row.round, styleRule: arrangeMode.value === 'ai' ? 'ai' : undefined }) || {}
    if (r.failed > 0) {
      ElMessage.warning(`道次已重排 ${r.arranged} 组，失败 ${r.failed} 组：${(r.fails || []).join('；')}`)
    } else {
      ElMessage.success(`道次已重排完成（${(r.genders || []).length} 个性别组）`)
    }
  } catch (e) {
    ElMessage.error(e?.message || '再次排道失败')
  }
}

/** DNF/DNS/DSQ 等未完赛标记的展示样式 */
function isNonFinish(t) {
  return typeof t === 'string' && /^(DNF|DNS|DSQ|DQ)$/i.test(t.trim())
}

onMounted(() => {
  fetchList()
  fetchEvents()
  loadAiAvailability()
  loadVenueCodes()
  loadResultEventIds()
  loadCooccurrence(true)
})
</script>
<style scoped>
.plan-hint {
  margin-left: 6px;
  font-size: 12px;
  color: var(--text-muted);
}
.empty-card { border-radius: 12px; }
.day-card { border-radius: 12px; }
.day-header { display: flex; align-items: center; gap: 10px; }
.day-title { font-size: 16px; font-weight: 700; color: var(--text-primary); }
.slot-block { margin-bottom: 16px; }
.slot-title { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; }
.slot-time { font-size: 12px; color: var(--text-muted); }
.edit-event-name { font-weight: 600; color: var(--text-primary); }
.team-mark {
  display: inline-block;
  width: 18px; height: 18px; line-height: 18px;
  text-align: center; border-radius: 4px;
  background: #f56c6c; color: #fff; font-size: 11px;
  margin-right: 4px;
}
.row-remark { font-size: 12px; color: var(--text-muted); }
.result-dnf { color: #f56c6c; font-weight: 600; }
.results-empty { text-align: center; color: var(--text-muted); padding: 24px 0; font-size: 13px; }
.day-config-block {
  border: 1px solid var(--border-light);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}
.grade-order-edit { display: flex; flex-direction: column; gap: 6px; }
.grade-order-row {
  display: flex; align-items: center; gap: 10px;
  background: var(--bg-subtle); border: 1px solid var(--border-light); border-radius: 8px; padding: 4px 10px;
}
.grade-order-row .go-idx {
  width: 22px; height: 22px; border-radius: 50%;
  background: linear-gradient(135deg, #3b82f6, #6366f1); color: #fff;
  font-size: 12px; display: inline-flex; align-items: center; justify-content: center; font-weight: 600;
}
.grade-order-row .go-name { flex: 1; font-size: 14px; color: var(--text-primary); }
.day-config-title { font-weight: 600; margin-bottom: 8px; color: var(--text-primary); }
.slot-row { display: flex; gap: 8px; align-items: center; margin-bottom: 6px; flex-wrap: wrap; }
.day-extra-row {
  display: flex; gap: 8px; align-items: center; margin-top: 8px; padding-top: 8px;
  border-top: 1px dashed #e4e7ed; flex-wrap: wrap;
}
.order-list {
  display: flex; flex-direction: column; gap: 6px;
  max-height: 260px; overflow-y: auto; padding: 6px; margin-bottom: 8px;
  border: 1px solid var(--border-light); border-radius: 8px; background: var(--bg-subtle);
}
.order-row {
  display: flex; align-items: center; gap: 8px;
  background: var(--bg-elevated); border: 1px solid var(--border-light); border-radius: 8px; padding: 4px 10px;
}
.order-row .order-name { font-size: 14px; color: var(--text-primary); font-weight: 500; }
.order-row { cursor: default; }
.order-row.dragging { opacity: 0.4; }
.drag-handle { cursor: grab; color: var(--text-muted); user-select: none; font-size: 16px; line-height: 1; }
.order-row.dragging .drag-handle { cursor: grabbing; }
.group-row, .venue-row {
  display: flex; align-items: center; gap: 8px; margin-bottom: 6px; flex-wrap: wrap;
}
/* B06/U05 兼项冲突卡片 */
.conflict-card { margin-top: 14px; border-radius: 10px; }
.conflict-header { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.conflict-actions { margin-left: auto; display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }

/* ===== 兼项自动统计：概览指标 + 项数分布 ===== */
.co-overview {
  display: flex; align-items: stretch; gap: 12px; flex-wrap: wrap;
  padding: 12px 14px; margin-bottom: 12px;
  background: linear-gradient(135deg, rgba(124, 58, 237, .06), rgba(192, 38, 211, .04));
  border: 1px solid rgba(124, 58, 237, .16); border-radius: 10px;
}
.co-metric { min-width: 96px; text-align: center; }
.co-metric-num { font-size: 24px; font-weight: 700; line-height: 1.15; color: var(--text-primary); }
.co-metric.is-hot .co-metric-num { color: var(--accent-violet-text); }
.co-metric-label { font-size: 12px; color: var(--text-muted); margin-top: 2px; }
html.dark .co-metric-num { color: #e5e7eb; }
html.dark .co-metric-label { color: #9ca3af; }
.co-dist { margin-left: auto; min-width: 260px; flex: 1 1 260px; }
.co-dist-title { font-size: 12px; color: var(--text-muted); margin-bottom: 4px; }
.co-dist-row { display: flex; align-items: center; gap: 8px; margin-bottom: 3px; }
.co-dist-label { font-size: 12px; color: var(--text-secondary); width: 74px; flex-shrink: 0; }
.co-dist-row :deep(.el-progress) { flex: 1; margin: 0; }
.co-dist-num { font-size: 12px; color: var(--text-secondary); width: 46px; text-align: right; }
.co-toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 8px; flex-wrap: wrap; }
.co-tabs { margin-top: 2px; }
    @media (max-width: 768px) {
      .conflict-header { flex-direction: column; align-items: flex-start; }
      .conflict-actions { margin-left: 0; }
      .co-dist { margin-left: 0; }
    }
</style>
