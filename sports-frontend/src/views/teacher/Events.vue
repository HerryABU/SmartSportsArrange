<template>
  <div class="events-container">
    <!-- 页面标题（表格2 项目字典 · 工作流①导入） -->
    <div class="pg-head rise-in" style="margin-bottom:14px">
      <div class="pg-titles">
        <span class="pg-ico">🏆</span>
        <div>
          <h3 class="pg-title">比赛项目（表格2）</h3>
          <p class="pg-desc">A代码 | B项目 | C是否田径 | D道次（田赛=0）… 报名表 F 列通过「代码/名称」软链本表；径赛可开预赛淘汰并设置晋级人数</p>
        </div>
      </div>
      <div class="pg-actions">
        <span class="chip" style="background:var(--tint-primary);color:#2563eb">① 导入报名</span>
        <el-button plain @click="downloadTemplate" :icon="Download">表格2模板</el-button>
        <el-button plain @click="downloadEventSimpleTemplate" :icon="Download">运动项目表模板</el-button>
        <el-button plain @click="handleExport" :icon="Download">导出Excel</el-button>
        <el-button plain @click="downloadJsonTemplate" :icon="DocumentCopy">JSON模板</el-button>
        <el-button plain @click="handleExportJson" :icon="Download">导出JSON</el-button>
      </div>
    </div>

    <!-- 操作栏 -->
     <div class="toolbar">
      <div class="toolbar-left">
        <el-button type="primary" data-guide="events-template" @click="openTemplateDialog">
          <el-icon><DocumentCopy /></el-icon>
          预设模板
        </el-button>
        <el-button type="success" @click="openAddDialog">
          <el-icon><Plus /></el-icon>
          新增项目
        </el-button>
        <el-button type="success" plain @click="openBatchAdd">
          <el-icon><Plus /></el-icon>
          批量新增
        </el-button>
        <el-upload :with-credentials="true"
          :action="importUrl"
          :headers="uploadHeaders"
          :show-file-list="false"
          accept=".xlsx,.xls,.csv"
          :on-success="onImportSuccess"
          :on-error="onImportError"
          style="display:inline-block;margin-left:8px"
        >
          <el-button type="warning"><el-icon><Upload /></el-icon> 导入Excel/CSV</el-button>
        </el-upload>
        <el-upload :with-credentials="true"
          :action="importJsonUrl"
          :headers="uploadHeaders"
          :show-file-list="false"
          accept=".json"
          :on-success="onImportJsonSuccess"
          :on-error="onImportError"
          style="display:inline-block;margin-left:8px"
        >
          <el-button type="warning" plain><el-icon><Upload /></el-icon> 导入JSON</el-button>
        </el-upload>
        <el-upload :with-credentials="true"
          :action="apiBase() + '/excel/import-with-mapping'"
          :data="eventSimpleUploadData"
          :headers="uploadHeaders"
          :show-file-list="false"
          accept=".xlsx,.xls,.csv"
          :on-success="onEventSimpleImportSuccess"
          :on-error="onImportError"
          style="display:inline-block;margin-left:8px"
        >
          <el-button type="primary" plain><el-icon><Upload /></el-icon> 导入运动项目表</el-button>
        </el-upload>
      </div>
      <div class="toolbar-right">
        <el-select
          v-model="filters.grade"
          placeholder="年级筛选"
          clearable
          filterable
          style="width: 130px"
          @change="handleFilterChange"
        >
          <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
        </el-select>
        <el-select
          v-model="filters.gender"
          placeholder="性别筛选"
          clearable
          style="width: 120px"
          @change="handleFilterChange"
        >
          <el-option label="男子组" value="男子组" />
          <el-option label="女子组" value="女子组" />
          <el-option label="混合组" value="混合组" />
        </el-select>
        <el-select
          v-model="filters.eventType"
          placeholder="项目类型"
          clearable
          style="width: 120px"
          @change="handleFilterChange"
        >
          <el-option label="径赛" value="径赛" />
          <el-option label="田赛" value="田赛" />
        </el-select>
        <!-- 「筛选后百分比 ↔ 人数」双向折算的基数：实际 = 最大则两种一样；
             实际 < 最大报名人数时两种基数算出的名额不同，所以由用户选，并把所用基数显示在表里。 -->
        <el-select
          v-model="qualifyBaseMode"
          style="width: 210px"
          title="筛选后百分比折算时用的分母"
        >
          <el-option label="折算基数：最大报名人数" value="max" />
          <el-option label="折算基数：实际报名人数" value="actual" />
        </el-select>
      </div>
    </div>

    <!-- 批量操作条（勾选后出现） -->
    <transition name="el-fade-in">
      <div v-if="multipleSelection.length" class="batch-bar">
        <el-icon class="bb-ico"><CircleCheck /></el-icon>
        <span class="bb-info">已选 <b>{{ multipleSelection.length }}</b> 个项目</span>
        <el-button size="small" type="primary" @click="openBatchEdit">批量修改</el-button>
        <el-button size="small" type="success" plain @click="batchSetStatus(true)">批量启用</el-button>
        <el-button size="small" type="warning" plain @click="batchSetStatus(false)">批量禁用</el-button>
        <el-button size="small" type="danger" plain @click="confirmBatchDelete">批量删除</el-button>
        <el-button size="small" link type="info" @click="clearSelection">取消选择</el-button>
      </div>
    </transition>

    <!-- 数据表格 -->
    <el-table
      v-loading="loading"
      :data="tableData"
      border
      stripe
      row-key="id"
      ref="tableRef"
      style="width: 100%"
      :header-cell-style="{ background: 'var(--bg-subtle)', color: 'var(--text-primary)' }"
      @selection-change="onSelectionChange"
    >
      <el-table-column type="selection" width="46" align="center" />
      <el-table-column prop="name" label="项目名称" min-width="150" />
      <el-table-column prop="eventType" label="项目类型" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="row.eventType === '径赛' ? 'danger' : 'warning'" effect="light">
            {{ row.eventType }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="性别" width="100" align="center">
        <template #default="{ row }">
          <span v-if="row.gender && String(row.gender).trim()">{{ row.gender }}</span>
          <span v-else style="color: var(--el-text-color-secondary)">不限</span>
        </template>
      </el-table-column>
      <el-table-column label="年级组" width="170" align="center">
        <template #default="{ row }">
          <template v-if="row.gradeGroup && String(row.gradeGroup).trim().toLowerCase() !== 'all'">
            <el-tag
              v-for="g in String(row.gradeGroup).split(',').filter(Boolean)"
              :key="g"
              size="small"
              type="info"
              effect="plain"
              style="margin: 1px"
            >{{ g }}</el-tag>
          </template>
          <el-tag v-else size="small" type="success" effect="plain">全年级</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="最大报名人数" width="120" align="center">
        <template #default="{ row }">
          <span v-if="row.maxParticipants && Number(row.maxParticipants) > 0">{{ row.maxParticipants }}</span>
          <span v-else style="color: var(--el-text-color-secondary)">不限</span>
        </template>
      </el-table-column>
      <!-- 筛选链字段：只影响「预赛淘汰晋级 / 组内名次」，与编排、赛程无关 -->
      <el-table-column label="排名顺序" width="120" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="row.rankOrder === 1 ? 'warning' : 'info'" effect="plain">
            {{ row.rankOrder === 1 ? '从大到小' : '从小到大' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="筛选后人数" width="110" align="center">
        <template #default="{ row }">
          <span v-if="row.advanceCount">{{ row.advanceCount }}</span>
          <span v-else style="color: var(--el-text-color-secondary)">—</span>
        </template>
      </el-table-column>
      <el-table-column label="筛选后百分比" width="150" align="center">
        <template #default="{ row }">
          <template v-if="row.advancePercent">
            <span>{{ row.advancePercent }}%</span>
            <!-- 把「折算用的分母」摆在表象里：实际报名 < 最大报名时两种基数结果不同，
                 不显示基数就没法解释「表里算出的名额」和「筛选时真正用的名额」为何不一致。 -->
            <div :title="resolveQualifyBase(row).label"
                 style="font-size: 11px; color: var(--el-text-color-secondary)">
              基数 {{ resolveQualifyBase(row).base || '—' }} 人<template
                v-if="row.approvedCount > 0 && row.maxParticipants > 0 && row.approvedCount < row.maxParticipants"> ⚠️</template>
            </div>
          </template>
          <span v-else style="color: var(--el-text-color-secondary)">—</span>
        </template>
      </el-table-column>
      <el-table-column label="场地" min-width="170">
        <template #default="{ row }">
          <template v-if="row.defaultVenue || row.defaultVenueCode">
            <span>{{ row.defaultVenue || '—' }}</span>
            <span v-if="row.defaultVenueCode" style="color: var(--el-color-primary); margin-left: 4px; font-size: 12px;">（{{ row.defaultVenueCode }}）</span>
          </template>
          <span v-else style="color: var(--el-text-color-secondary);">—</span>
        </template>
      </el-table-column>
      <el-table-column label="调度标记" width="180" align="center">
        <template #default="{ row }">
          <span v-if="!row.funSports && !row.cooperative && !row.occupiesTrack" class="txt-muted">—</span>
          <template v-else>
            <el-tag v-if="row.funSports" size="small" effect="plain" type="success">趣味</el-tag>
            <el-tag v-if="row.cooperative" size="small" effect="plain" type="primary">合作</el-tag>
            <el-tag v-if="row.occupiesTrack" size="small" effect="plain" type="warning">占道</el-tag>
          </template>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }">
          <el-switch
            :model-value="row.enabled"
            :active-value="true"
            :inactive-value="false"
            active-text="启用"
            inactive-text="禁用"
            inline-prompt
            @change="(val: boolean) => handleToggleStatus(row, val)"
          />
        </template>
      </el-table-column>
      <el-table-column label="操作" width="180" align="center" fixed="right">
        <template #default="{ row }">
          <el-button type="primary" link size="small" @click="openEditDialog(row)">
            编辑
          </el-button>
          <el-button type="danger" link size="small" @click="handleDelete(row)">
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <div class="pagination-wrapper">
      <el-pagination
        v-model:current-page="pagination.page"
        v-model:page-size="pagination.size"
        :page-sizes="[10, 20, 50, 100]"
        :total="pagination.total"
        layout="total, sizes, prev, pager, next, jumper"
        @size-change="handleSizeChange"
        @current-change="handlePageChange"
      />
    </div>

    <!-- 预设模板对话框 -->
    <el-dialog
      v-model="templateDialogVisible"
      title="预设模板"
      width="700px"
      :close-on-click-modal="false"
    >
      <!-- 命名模板方案：多套可切换 / 另存为 / 覆盖更新 / 删除 / 恢复（内置方案不可改删） -->
      <div style="display:flex;align-items:center;gap:8px;margin-bottom:12px;flex-wrap:wrap">
        <span style="font-size:13px;color:#606266">模板方案：</span>
        <el-select v-model="activePresetId" style="width:200px" @change="onPresetChange"
                   placeholder="选择模板方案">
          <el-option v-for="p in templatePresets" :key="p.id"
                     :label="p.name + (p.deleted ? '（已删除）' : (p.builtin ? '（内置）' : ''))"
                     :value="p.id" />
        </el-select>
        <el-button size="small" type="success" plain @click="saveCurrentAsPreset">另存为</el-button>
        <el-button size="small" type="primary" plain
                   :disabled="!activePreset || activePreset.builtin || activePreset.deleted"
                   @click="updateCurrentPreset">覆盖更新</el-button>
        <el-button v-if="activePreset?.deleted" size="small" type="warning" plain
                   @click="restoreCurrentPreset">恢复</el-button>
        <el-button v-else size="small" type="danger" plain
                   :disabled="!activePreset || activePreset.builtin"
                   @click="deleteCurrentPreset">删除</el-button>
        <span class="hint" style="margin-left:auto">
          点下方任一项目即可套用；内置方案不可改，可「另存为」后自定义
        </span>
      </div>
      <!-- 自定义方案可增删模板项；改动先落在本地列表，点「覆盖更新」才写回后端 -->
      <div v-if="editablePreset"
           style="display:flex;align-items:center;gap:8px;margin-bottom:10px;flex-wrap:wrap">
        <el-input v-model="newTemplate.name" size="small" placeholder="项目名称（如 3000米）"
                  style="width:160px" clearable />
        <el-select v-model="newTemplate.eventType" size="small" style="width:100px">
          <el-option label="径赛" value="径赛" />
          <el-option label="田赛" value="田赛" />
        </el-select>
        <el-select v-model="newTemplate.gender" size="small" style="width:110px">
          <el-option label="男子组" value="男子组" />
          <el-option label="女子组" value="女子组" />
          <el-option label="混合组" value="混合组" />
        </el-select>
        <el-select v-model="newTemplate.category" size="small" style="width:110px">
          <el-option v-for="c in ['跑步类', '跳跃类', '投掷类', '接力类']" :key="c" :label="c" :value="c" />
        </el-select>
        <el-button size="small" type="primary" plain :icon="Plus" @click="addTemplateItem">添加</el-button>
        <span class="hint">增删后需点「覆盖更新」才会保存到方案</span>
      </div>
      <el-tabs v-model="templateCategory" type="border-card">
        <el-tab-pane label="跑步类" name="跑步类">
          <div class="template-list">
            <div
              v-for="tpl in runningTemplates"
              :key="tpl.name + '_' + tpl.gender"
              class="template-item"
              @click="selectTemplate(tpl)"
            >
              <span class="template-name">{{ tpl.name }}</span>
              <span class="template-info">{{ tpl.gender }} · {{ tpl.eventType }}</span>
              <el-icon :size="18" color="#67c23a"><CircleCheck /></el-icon>
              <el-button v-if="editablePreset" link type="danger" size="small" title="从本方案中移除"
                         @click.stop="removeTemplateItem(tpl)">移除</el-button>
            </div>
          </div>
        </el-tab-pane>
        <el-tab-pane label="跳跃类" name="跳跃类">
          <div class="template-list">
            <div
              v-for="tpl in jumpingTemplates"
              :key="tpl.name + '_' + tpl.gender"
              class="template-item"
              @click="selectTemplate(tpl)"
            >
              <span class="template-name">{{ tpl.name }}</span>
              <span class="template-info">{{ tpl.gender }} · {{ tpl.eventType }}</span>
              <el-icon :size="18" color="#67c23a"><CircleCheck /></el-icon>
              <el-button v-if="editablePreset" link type="danger" size="small" title="从本方案中移除"
                         @click.stop="removeTemplateItem(tpl)">移除</el-button>
            </div>
          </div>
        </el-tab-pane>
        <el-tab-pane label="投掷类" name="投掷类">
          <div class="template-list">
            <div
              v-for="tpl in throwingTemplates"
              :key="tpl.name + '_' + tpl.gender"
              class="template-item"
              @click="selectTemplate(tpl)"
            >
              <span class="template-name">{{ tpl.name }}</span>
              <span class="template-info">{{ tpl.gender }} · {{ tpl.eventType }}</span>
              <el-icon :size="18" color="#67c23a"><CircleCheck /></el-icon>
              <el-button v-if="editablePreset" link type="danger" size="small" title="从本方案中移除"
                         @click.stop="removeTemplateItem(tpl)">移除</el-button>
            </div>
          </div>
        </el-tab-pane>
        <el-tab-pane label="接力类" name="接力类">
          <div class="template-list">
            <div
              v-for="tpl in relayTemplates"
              :key="tpl.name + '_' + tpl.gender"
              class="template-item"
              @click="selectTemplate(tpl)"
            >
              <span class="template-name">{{ tpl.name }}</span>
              <span class="template-info">{{ tpl.gender }} · {{ tpl.eventType }}</span>
              <el-icon :size="18" color="#67c23a"><CircleCheck /></el-icon>
              <el-button v-if="editablePreset" link type="danger" size="small" title="从本方案中移除"
                         @click.stop="removeTemplateItem(tpl)">移除</el-button>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
      <template #footer>
        <el-button @click="templateDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>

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

    <!-- ===== 批量修改（留空 = 不修改） ===== -->
    <el-dialog v-model="batchEditVisible" title="批量修改比赛项目" width="620px" :close-on-click-modal="false"
      @closed="resetBatchEdit">
      <el-alert type="warning" show-icon :closable="false" style="margin-bottom:12px"
        title="以下字段留空表示「不修改」该属性；已选项目将全部应用填写项。" />
      <div class="be-names">
        已选：<el-tag v-for="r in multipleSelection" :key="r.id" size="small" effect="plain" style="margin:2px">{{ r.name }}</el-tag>
      </div>
      <el-form label-width="100px" style="margin-top:10px">
        <el-form-item label="项目类型">
          <el-select v-model="batchPatch.eventType" placeholder="不修改" clearable style="width: 100%">
            <el-option label="径赛（田径/竞速）" value="径赛" />
            <el-option label="田赛（跳跃/投掷）" value="田赛" />
          </el-select>
          <div class="form-tip">改为田赛会自动置道次 0 并关闭预赛；改为径赛保持原预赛设置</div>
        </el-form-item>
        <el-form-item label="性别组">
          <el-select v-model="batchPatch.gender" placeholder="不修改" clearable style="width: 100%">
            <el-option label="男子组" value="男子组" />
            <el-option label="女子组" value="女子组" />
            <el-option label="混合组" value="混合组" />
          </el-select>
        </el-form-item>
        <!-- 筛选链字段（只影响预赛淘汰晋级与组内名次，不影响编排与赛程） -->
        <el-form-item label="排名顺序">
          <el-select v-model="batchPatch.rankOrder" placeholder="不修改" clearable style="width: 100%">
            <el-option label="从小到大（成绩越小越靠前 · 径赛时间）" :value="0" />
            <el-option label="从大到小（成绩越大越靠前 · 田赛距离/高度）" :value="1" />
          </el-select>
          <div class="form-tip">筛选链口径。田赛项目批量改成「从大到小」，否则晋级会取到成绩最差的</div>
        </el-form-item>
        <el-form-item label="筛选后人数">
          <el-input-number v-model="batchPatch.advanceCount" :min="1" :max="99" :clearable="true"
            value-on-clear="null" placeholder="不修改（按人数）" style="width: 100%" />
          <div class="form-tip">按人数筛选：取前 N 名晋级</div>
        </el-form-item>
        <el-form-item label="筛选后百分比">
          <el-input-number v-model="batchPatch.advancePercent" :min="0.1" :max="100" :step="0.1" :clearable="true"
            value-on-clear="null" placeholder="不修改（按百分比）" style="width: 100%" />
          <div class="form-tip">按百分比筛选：取前 P%。<b>只填一个即可</b>——另一个由后端按每行自己的基数逐行算出
            （各项目报名数不同，所以不能在界面上算一个通用值）。两个都填时以你填的为准</div>
        </el-form-item>
        <el-form-item label="年级组">
            <el-select v-model="batchPatch.gradeGroup" placeholder="不修改（多选覆盖）" clearable filterable multiple collapse-tags collapse-tags-tooltip style="width: 100%">
              <el-option v-for="g in gradeOptions" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="道次">
          <el-input-number v-model="batchPatch.laneCount" :min="0" :max="12" :clearable="true"
            value-on-clear="null" placeholder="不修改" style="width: 100%" />
          <div class="form-tip">田赛填 0；径赛为跑道数（默认 8）</div>
        </el-form-item>
        <el-form-item label="团体人数">
          <el-input-number v-model="batchPatch.teamSize" :min="0" :max="99" :clearable="true"
            value-on-clear="null" placeholder="0=个人" style="width: 100%" />
        </el-form-item>
        <el-form-item label="项目内并发">
          <el-input-number v-model="batchPatch.concurrency" :min="1" :max="60" value-on-clear="null"
            placeholder="不修改" style="width: 100%" />
        </el-form-item>
        <el-form-item label="并行捆绑组">
          <el-input v-model="batchPatch.bundleGroup" placeholder="不修改（如 A/B/C，同字母同批并行）" maxlength="10" style="width:100%" />
        </el-form-item>
        <el-form-item label="组次裁判数量">
          <el-input-number v-model="batchPatch.refereesPerGroup" :min="0" :max="20" value-on-clear="null"
            placeholder="不修改" style="width:100%" />
        </el-form-item>
        <el-form-item label="抽签（随机道次）">
          <el-switch v-model="batchPatch.drawLots" />
        </el-form-item>
        <el-form-item label="每组次几人">
          <el-input-number v-model="batchPatch.groupSize" :min="1" :max="200" value-on-clear="null"
            placeholder="不修改（单组人数）" style="width:100%" />
        </el-form-item>
        <el-form-item label="默认场地">
          <el-input v-model="batchPatch.defaultVenue" placeholder="不修改（留空）" maxlength="50" style="width:100%" />
        </el-form-item>
        <el-form-item label="场地编码">
          <el-input v-model="batchPatch.defaultVenueCode" placeholder="不修改（留空，如 TRACK/FIELD_A/SWIM）" maxlength="20" style="width:100%" />
        </el-form-item>
        <el-form-item label="启用状态">
          <el-select v-model="batchPatch.enabled" placeholder="不修改" clearable style="width: 100%">
            <el-option label="启用" :value="true" />
            <el-option label="禁用" :value="false" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="batchEditVisible = false">取消</el-button>
        <el-button type="primary" :loading="batchEditSubmitting" @click="submitBatchEdit">
          应用到 {{ multipleSelection.length }} 个项目
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { DocumentCopy, Plus, CircleCheck, Upload, Download } from '@element-plus/icons-vue'
import type { FormInstance, FormRules } from 'element-plus'
import request from '@/utils/request'
import { apiBase } from '@/utils/base'
import { downloadApi } from '@/utils/download'

// ==================== 类型定义 ====================
interface EventItem {
  id?: number
  name: string
  eventType: string
  gender: string
  gradeGroup: string | string[]
  maxParticipants: number
  description: string
  sortOrder: number
  enabled: boolean
  // 表格2 / 调度字段
  code?: string
  isTrack?: boolean
  laneCount?: number
  isTeam?: boolean
  teamSize?: number
  scheduleMode?: string
  /** 项目内并发人数（田赛工位数 / 径赛每组人数）；空 = 径赛按道次、田赛 1 人 */
  concurrency?: number
  /** 每组次人数（田赛单组同时进行人数 / 径赛单组人数）；空 = 按道次或 1 人 */
  groupSize?: number
  /** 田赛并行捆绑组（同字母同批并行）；空=自动编排 */
  bundleGroup?: string
  defaultVenue?: string
  defaultVenueCode?: string
  maxDurationMinutes?: number
  intervalMinutes?: number
  // 预赛淘汰字段（径赛 needHeats=true 时先预赛后晋级决赛）
  needHeats?: boolean
  advanceCount?: number
  /** 排名顺序（筛选链专用）：1=从大到小，0=从小到大；不进编排 */
  rankOrder?: number
  /** 筛选后剩下的百分比（与 advanceCount 二选一，百分比优先）；不进编排 */
  advancePercent?: number
  /** 已审核报名人数（后端回填的派生值，不入库）——双向折算选基数时要用 */
  approvedCount?: number
  maxPerHeat?: number
  /** 组次裁判数量：每个组次(heat/组/轮)需安排的裁判人数；0/空 = 不安排裁判 */
  refereesPerGroup?: number
  /** 抽签（随机道次）：开启后组内道次随机分配 */
  drawLots?: boolean
}

interface TemplateItem {
  name: string
  eventType: string
  gender: string
  category?: string
}

// ==================== 预设模板数据（来自后端命名方案，失败时回退内置） ====================
const FALLBACK_TEMPLATES: TemplateItem[] = [
  { name: '100米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '100米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '200米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '200米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '400米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '400米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '800米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '800米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '1500米', eventType: '径赛', gender: '男子组', category: '跑步类' },
  { name: '1500米', eventType: '径赛', gender: '女子组', category: '跑步类' },
  { name: '跳高', eventType: '田赛', gender: '男子组', category: '跳跃类' },
  { name: '跳高', eventType: '田赛', gender: '女子组', category: '跳跃类' },
  { name: '跳远', eventType: '田赛', gender: '男子组', category: '跳跃类' },
  { name: '跳远', eventType: '田赛', gender: '女子组', category: '跳跃类' },
  { name: '铅球', eventType: '田赛', gender: '男子组', category: '投掷类' },
  { name: '铅球', eventType: '田赛', gender: '女子组', category: '投掷类' },
  { name: '实心球', eventType: '田赛', gender: '男子组', category: '投掷类' },
  { name: '实心球', eventType: '田赛', gender: '女子组', category: '投掷类' },
  { name: '4×100米接力', eventType: '径赛', gender: '男子组', category: '接力类' },
  { name: '4×100米接力', eventType: '径赛', gender: '女子组', category: '接力类' },
  { name: '4×100米接力', eventType: '径赛', gender: '混合组', category: '接力类' },
]

interface TemplatePreset {
  id: number
  name: string
  note?: string
  templates: TemplateItem[]
  builtin?: boolean
  deleted?: boolean
}
const templatePresets = ref<TemplatePreset[]>([])
const activePresetId = ref<number | null>(null)
const activePreset = computed(() => templatePresets.value.find(p => p.id === activePresetId.value) || null)
// 当前方案的项目，按分类投影给四个 Tab；分类缺失的按项目类型兜底归入跑步/跳跃类
const activeTemplates = computed<TemplateItem[]>(() =>
  activePreset.value?.templates || FALLBACK_TEMPLATES)
const runningTemplates = computed(() => activeTemplates.value.filter(t =>
  (t.category || (t.eventType === '径赛' ? '跑步类' : '跳跃类')) === '跑步类'))
const jumpingTemplates = computed(() => activeTemplates.value.filter(t =>
  (t.category || '') === '跳跃类'))
const throwingTemplates = computed(() => activeTemplates.value.filter(t =>
  (t.category || '') === '投掷类'))
const relayTemplates = computed(() => activeTemplates.value.filter(t =>
  (t.category || '') === '接力类' || (t.name || '').includes('接力')))
// 仅「自定义 + 未删除」方案允许增删模板项与覆盖更新；内置/已删方案只读
const editablePreset = computed(() =>
  !!activePreset.value && !activePreset.value.builtin && !activePreset.value.deleted)
const newTemplate = reactive({ name: '', eventType: '径赛', gender: '男子组', category: '跑步类' })

async function loadTemplatePresets() {
  try {
    const res: any = await request.get('/system/template-presets')
    const list = Array.isArray(res?.data) ? res.data : (Array.isArray(res) ? res : [])
    templatePresets.value = list
    // 列表含软删方案（供恢复），默认选中第一个「未删除」的方案
    if (!activePresetId.value || !list.some((p: TemplatePreset) => p.id === activePresetId.value && !p.deleted)) {
      const first = list.find((p: TemplatePreset) => !p.deleted)
      activePresetId.value = first ? first.id : (list.length ? list[0].id : null)
    }
  } catch {
    templatePresets.value = []
    activePresetId.value = null
  }
}

function onPresetChange() { /* activeTemplates 是 computed，切换 id 自动重算 */ }

async function saveCurrentAsPreset() {
  try {
    const { value: name } = await ElMessageBox.prompt('给这套模板起个名字', '另存为模板方案', {
      confirmButtonText: '保存', cancelButtonText: '取消', inputPattern: /\S+/,
      inputErrorMessage: '方案名不能为空'
    })
    await request.post('/system/template-presets', {
      name, note: '自定义模板方案', templates: activeTemplates.value.map(t => ({
        name: t.name, eventType: t.eventType, gender: t.gender, category: t.category || ''
      }))
    })
    ElMessage.success('模板方案已保存')
    await loadTemplatePresets()
  } catch (e: any) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '保存失败')
  }
}

async function deleteCurrentPreset() {
  const p = activePreset.value
  if (!p || p.builtin) { ElMessage.warning('内置方案不可删除'); return }
  try {
    await ElMessageBox.confirm(`确定删除模板方案「${p.name}」？`, '提示', { type: 'warning' })
    await request.delete(`/system/template-presets/${p.id}`)
    ElMessage.success('已删除')
    activePresetId.value = null
    await loadTemplatePresets()
  } catch (e: any) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '删除失败')
  }
}

/** 覆盖更新：把当前（可能已增删过）的模板列表写回自定义方案 */
async function updateCurrentPreset() {
  const p = activePreset.value
  if (!p || !editablePreset.value) return
  try {
    await ElMessageBox.confirm(
      `用当前 ${activeTemplates.value.length} 条模板覆盖方案「${p.name}」？`, '覆盖更新',
      { type: 'warning' })
    await request.put(`/system/template-presets/${p.id}`, {
      note: p.note || '', templates: activeTemplates.value.map(t => ({
        name: t.name, eventType: t.eventType, gender: t.gender, category: t.category || ''
      }))
    })
    ElMessage.success('方案已更新')
    await loadTemplatePresets()
  } catch (e: any) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message || '更新失败')
  }
}

async function restoreCurrentPreset() {
  const p = activePreset.value
  if (!p || !p.deleted) return
  try {
    await request.post(`/system/template-presets/${p.id}/restore`)
    ElMessage.success('方案已恢复')
    await loadTemplatePresets()
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message || '恢复失败')
  }
}

/** 本地增删模板项：直接改响应式方案对象，computed 的四个分类会自动重算 */
function addTemplateItem() {
  const p = activePreset.value
  if (!p || !editablePreset.value) return
  const name = String(newTemplate.name || '').trim()
  if (!name) { ElMessage.warning('请填写项目名称'); return }
  if (!Array.isArray(p.templates)) p.templates = []
  if (p.templates.some(t => t.name === name && t.gender === newTemplate.gender)) {
    ElMessage.warning('同名同组别的项目已存在'); return
  }
  p.templates.push({
    name, eventType: newTemplate.eventType, gender: newTemplate.gender, category: newTemplate.category
  })
  newTemplate.name = ''
  ElMessage.success('已加入当前方案，点「覆盖更新」保存')
}

function removeTemplateItem(tpl: TemplateItem) {
  const p = activePreset.value
  if (!p || !editablePreset.value || !Array.isArray(p.templates)) return
  const i = p.templates.indexOf(tpl)
  if (i >= 0) p.templates.splice(i, 1)
}

// ==================== 状态 ====================
const loading = ref(false)
const submitLoading = ref(false)
const tableData = ref<EventItem[]>([])
const formRef = ref<FormInstance>()
// 年级下拉：动态来自 系统设置·年级管理（不硬编码）
const gradeOptions = ref<string[]>([])

const filters = reactive({
  grade: '',
  gender: '',
  eventType: '',
})

const pagination = reactive({
  page: 1,
  size: 10,
  total: 0,
})

const isEdit = ref(false)
const editingId = ref<number | null>(null)

const formDialogVisible = ref(false)
const templateDialogVisible = ref(false)
const templateCategory = ref('跑步类')
const formData = reactive<EventItem>({
  name: '',
  eventType: '',
  gender: '',
  gradeGroup: [] as string[],
  maxParticipants: 1,
  description: '',
  sortOrder: 0,
  enabled: true,
  code: '',
  isTrack: true,
  laneCount: 8,
  isTeam: false,
  teamSize: 0,
  concurrency: undefined,
  groupSize: undefined,
  bundleGroup: '',
  defaultVenue: '',
  defaultVenueCode: '',
  maxDurationMinutes: undefined,
  intervalMinutes: undefined,
  needHeats: true,
  advanceCount: 8,
  /** 排名顺序（筛选链专用）：1 = 从大到小（田赛距离/高度），0 = 从小到大（径赛时间）。
   *  ⚠️ 只影响「预赛淘汰晋级 / 组内名次」，不影响编排与赛程。 */
  rankOrder: 0,
  /** 筛选后剩下的百分比（与 advanceCount 二选一，百分比优先）；不进编排 */
  advancePercent: undefined,
  /** 已审核报名人数（服务端回填）——编辑态下按「实际报名人数」折算时的分母 */
  approvedCount: 0,
  maxPerHeat: 8,
  refereesPerGroup: undefined,
  drawLots: false,
  funSports: false,
  cooperative: false,
  occupiesTrack: false,
  maxPerClass: undefined,
  perBatchMinutes: undefined,
})

const formRules: FormRules = {
  name: [{ required: true, message: '请输入项目名称', trigger: 'blur' }],
  eventType: [{ required: true, message: '请选择项目类型', trigger: 'change' }],
  gender: [{ required: true, message: '请选择性别组', trigger: 'change' }],
  gradeGroup: [{ required: true, message: '请选择年级组', trigger: 'change' }],
  maxParticipants: [{ required: true, message: '请输入最大报名人数', trigger: 'blur' }],
}

function onFormCountChange() {
  syncQualifyPair(formData, 'count', () => resolveQualifyBase(formData).base)
}
function onFormPercentChange() {
  syncQualifyPair(formData, 'percent', () => resolveQualifyBase(formData).base)
}
function formQualifyBaseLabel() {
  return resolveQualifyBase(formData).label
}

// ==================== 筛选口径：百分比 ↔ 人数 双向折算 ====================
// 分母（基数）有两种：最大报名人数（配置上限，表内可得）与实际报名人数。
// 用户口径：「实际 = 最大则一样；实际 < 最大报名人数时，让用户选择」——所以基数可切换，
// 且在所选基数不可用时如实退回另一个（并把用到的基数显示出来，绝不静默换分母）。
// 取整规则必须与后端 QualifyPolicy.convert 一致：人数向上取整并夹在 [1, 基数]，百分比保留 1 位小数。
const qualifyBaseMode = ref<'max' | 'actual'>('max')

/** 解析某行的折算基数；返回基数与一句可显示给用户的说明。 */
function resolveQualifyBase(row: { maxParticipants?: number | null; approvedCount?: number | null }) {
  const max = Number(row.maxParticipants) > 0 ? Number(row.maxParticipants) : 0
  const actual = Number(row.approvedCount) > 0 ? Number(row.approvedCount) : 0
  if (qualifyBaseMode.value === 'actual' && actual > 0) {
    return { base: actual, label: `实际报名 ${actual} 人` }
  }
  if (max > 0) {
    const extra = actual > 0 && actual < max ? `（实际仅 ${actual} 人报名，按实际折算结果会不同）` : ''
    return { base: max, label: `最大报名 ${max} 人${extra}` }
  }
  if (actual > 0) {
    return { base: actual, label: `实际报名 ${actual} 人` }
  }
  return { base: 0, label: '无可用基数（未设最大报名人数、也没有已审核报名）' }
}

/** 人数 → 百分比（保留 1 位小数，夹在 [0.1, 100]）。base<=0 返回 null = 无法折算。 */
function countToPercent(count: number | null | undefined, base: number): number | null {
  if (!base || base <= 0) return null
  const c = Number(count)
  if (!c || c <= 0) return null
  const capped = Math.min(c, base)
  return Math.min(100, Math.max(0.1, Math.round((capped * 1000) / base) / 10))
}

/** 百分比 → 人数（向上取整，夹在 [1, base]）。与后端同一套规则。 */
function percentToCount(percent: number | null | undefined, base: number): number | null {
  if (!base || base <= 0) return null
  const p = Number(percent)
  if (!p || p <= 0) return null
  return Math.max(1, Math.min(base, Math.ceil((base * p) / 100)))
}

/**
 * 双向联动：改了其中一个输入框，另一个立即算出。
 * @param target 承载 advanceCount / advancePercent 的对象（表单或批量新增表单）
 * @param edited 'count' | 'percent' —— 用户刚编辑的是哪一个
 * @param baseProvider 取当前基数（表单用表单自己的最大报名人数；批量修改用所选行的最大值）
 */
function syncQualifyPair(
  target: { advanceCount?: number | null; advancePercent?: number | null },
  edited: 'count' | 'percent',
  baseProvider: () => number,
) {
  const base = baseProvider()
  if (edited === 'count') {
    target.advancePercent = countToPercent(target.advanceCount, base)
  } else {
    target.advanceCount = percentToCount(target.advancePercent, base)
  }
}

// ==================== 导入/导出 ====================
const importUrl = apiBase() + '/events/import'
const uploadHeaders = { 'X-Requested-With': 'XMLHttpRequest' }
function onImportSuccess(res: any) {
  ElMessage.success(`导入完成：成功 ${res?.success || res?.data?.success || 0} 条`)
  fetchData()
}
function onImportError() { ElMessage.error('导入失败，请检查文件格式') }

function downloadTemplate() {
  // 表格2 折中布局（与后端 parseTable2Row/exportEvents/模板完全对齐）：
  // A代码/B项目/C是否田径/D道次(田赛0)/E顺序号/F每组次几人/G捆绑字母/H并行数(=项目内并发)/
  // I场地编码/J性别/K年级组/L是否团体/M团体人数/N场地/O最大用时/P间隔
  const csv =
    '代码,项目,是否田径(是/否),道次(田赛写0),顺序号,每组次几人,捆绑字母(同字母同批并行),并行数(项目内并发人),场地编码,性别,年级组,是否团体(是/否),团体人数,场地,最大用时(分),间隔(分),组次裁判数量,抽签(是/否),最大报名人数\n' +
    '100M,100米,是,8,1,8,,8,TRACK,男子组,高一年级,否,0,田径场,20,10,2,否,\n' +
    '100F,100米(女子),是,8,2,8,,8,TRACK,女子组,高一年级,否,0,田径场,20,10,2,否,\n' +
    '4X100M,4×100米接力,是,8,3,4,,8,TRACK,男子组,高一年级,是,4,田径场,30,15,3,否,\n' +
    'TY_F,跳远(女子),否,0,4,1,A,1,FIELD_A,女子组,高一年级,否,0,田赛A区,90,10,5,否,\n' +
    'SWIM_M,50米蛙泳(男子),是,8,5,4,,4,SWIM,男子组,高一年级,否,0,游泳馆,25,10,2,是,\n'
  const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url; a.download = '项目表模板_表格2.csv'; a.click()
  URL.revokeObjectURL(url)
}

async function handleExport() {
  try {
    await downloadApi('/events/export', '比赛项目导出.xlsx')
    ElMessage.success('导出成功')
  } catch (e) {
    ElMessage.error(e?.message || '导出失败，请重新登录后再试')
  }
}

// ---- JSON 导入/导出（全字段往返） ----
const importJsonUrl = apiBase() + '/events/import/json'

// ---- 运动项目表（9列精简模板）：复用 /excel/import-with-mapping，固定列映射 ----
// 列序与服务端 getTemplate("eventsimple") 完全一致：0项目代码/1项目名称/2每组人数/
// 3每批组数/4项目类型/5场地号/6每批所需时间(分)/7性别/8最大报名人数；
// 第 2 列「每组人数」必须落 maxPerHeat（决定组数/道数），后端在未显式给 teamMembers 时自动回退到它判团体
const eventSimpleUploadData = {
  type: 'eventsimple',
  columnMap: JSON.stringify({
    0: 'eventCode', 1: 'eventName', 2: 'maxPerHeat', 3: 'concurrency',
    4: 'category', 5: 'defaultVenueCode', 6: 'perBatchMinutes',
    7: 'gender', 8: 'maxParticipants',
  }),
}

function onImportJsonSuccess(res: any) {
  const d = res?.data || res || {}
  const created = d.created ?? 0
  const updated = d.updated ?? 0
  const failed = d.failed ?? 0
  if (failed > 0) {
    ElMessage.warning(`JSON 导入完成：新增 ${created}，更新 ${updated}，失败 ${failed}`)
  } else {
    ElMessage.success(`JSON 导入完成：新增 ${created}，更新 ${updated}`)
  }
  fetchData()
}

async function handleExportJson() {
  try {
    await downloadApi('/events/export/json', '比赛项目.json')
    ElMessage.success('已导出 JSON（含全部字段与默认值）')
  } catch (e) {
    ElMessage.error(e?.message || '导出 JSON 失败，请重新登录后再试')
  }
}

async function downloadJsonTemplate() {
  try {
    await downloadApi('/events/template/json', '比赛项目模板.json')
    ElMessage.success('已下载 JSON 模板')
  } catch (e) {
    ElMessage.error(e?.message || '下载 JSON 模板失败')
  }
}

// ---- 运动项目表（7列）模板下载 + 导入（eventsimple） ----
async function downloadEventSimpleTemplate() {
  try {
    await downloadApi('/excel/template/eventsimple', '运动项目表导入模板.xlsx')
    ElMessage.success('已下载运动项目表模板（7列精简版）')
  } catch (e) {
    ElMessage.error(e?.message || '下载运动项目表模板失败')
  }
}

function onEventSimpleImportSuccess(res: any) {
  const d = res?.data || res || {}
  const success = d.success || 0
  const failed = d.failed || 0
  if (failed > 0) {
    ElMessage.warning(`运动项目表导入完成：成功 ${success} 条，失败 ${failed} 条（详见服务日志）`)
  } else {
    ElMessage.success(`运动项目表导入完成：成功 ${success} 条`)
  }
  fetchData()
}

// ==================== 方法 ====================

// 加载数据
async function fetchData() {
  loading.value = true
  try {
    const params: Record<string, string | number> = {
      page: pagination.page,
      size: pagination.size,
    }
    if (filters.grade) params.grade = filters.grade
    if (filters.gender) params.gender = filters.gender
    if (filters.eventType) params.eventType = filters.eventType

    const res = await request.get('/events', { params })
    // 拦截器已解包 res.data，可能是 { records, total } 或直接是数组
    if (Array.isArray(res)) {
      tableData.value = res
      pagination.total = res.length
    } else if (res && res.records) {
      tableData.value = res.records
      pagination.total = res.total ?? 0
    } else if (res && res.total !== undefined) {
      tableData.value = res.records ?? []
      pagination.total = res.total
    } else {
      tableData.value = (res as any) ?? []
      pagination.total = tableData.value.length
    }
  } catch {
    // 错误由拦截器统一处理
  } finally {
    loading.value = false
  }
}

// 筛选变化
function handleFilterChange() {
  pagination.page = 1
  fetchData()
}

// 分页
function handlePageChange(page: number) {
  pagination.page = page
  fetchData()
}

function handleSizeChange(size: number) {
  pagination.size = size
  pagination.page = 1
  fetchData()
}

// 打开预设模板对话框
function openTemplateDialog() {
  templateCategory.value = '跑步类'
  templateDialogVisible.value = true
  // 每次打开都重新拉取命名方案，保证多端/其他会话的改动即时可见
  loadTemplatePresets()
}

// 选择模板
function selectTemplate(tpl: TemplateItem) {
  templateDialogVisible.value = false

  // 填充表单并打开编辑对话框
  resetFormData()
  formData.name = tpl.name
  formData.eventType = tpl.eventType
  formData.gender = tpl.gender
  formData.gradeGroup = []
  formData.maxParticipants = 1
  formData.description = ''
  formData.sortOrder = 0
  formData.enabled = true
  onEventTypeChange(tpl.eventType)

  isEdit.value = false
  editingId.value = null
  formDialogVisible.value = true
}

// 新增
function openAddDialog() {
  isEdit.value = false
  editingId.value = null
  resetFormData()
  formDialogVisible.value = true
}

// 编辑
function openEditDialog(row: EventItem) {
  isEdit.value = true
  editingId.value = row.id ?? null
  fillFormFromRow(row)
  formDialogVisible.value = true
}

// 重置表单数据
function resetFormData() {
  formData.name = ''
  formData.eventType = ''
  formData.gender = ''
  formData.gradeGroup = []
  formData.maxParticipants = 1
  formData.description = ''
  formData.sortOrder = 0
  formData.enabled = true
  formData.code = ''
  formData.isTrack = true
  formData.laneCount = 8
  formData.isTeam = false
  formData.teamSize = 0
  formData.concurrency = undefined
  formData.groupSize = undefined
  formData.bundleGroup = ''
  formData.defaultVenue = ''
  formData.defaultVenueCode = ''
  formData.maxDurationMinutes = undefined
  formData.intervalMinutes = undefined
  formData.needHeats = true
  formData.advanceCount = 8
  formData.rankOrder = 0
  formData.advancePercent = undefined
  formData.approvedCount = 0
  formData.maxPerHeat = 8
  formData.refereesPerGroup = undefined
  formData.drawLots = false
  formData.funSports = false
  formData.cooperative = false
  formData.occupiesTrack = false
  formData.maxPerClass = undefined
  formData.perBatchMinutes = undefined
}

// 组装提交体：径赛/田赛 自动联动 道次
function buildPayload() {
  const isTrack = formData.eventType !== '田赛'
  return {
    ...formData,
    isTrack,
    laneCount: isTrack ? (formData.laneCount ?? 8) : 0,
    teamSize: formData.teamSize ?? 0,
    needHeats: isTrack ? (formData.needHeats ?? true) : false,
    advanceCount: isTrack ? (formData.advanceCount ?? 8) : null,
    // 筛选链：排名顺序对径赛/田赛都生效（田赛不预赛，但组内名次与成绩排名仍要方向）；
    // 百分比与人数同属预赛淘汰口径，非径赛一并置空。
    rankOrder: formData.rankOrder === 1 ? 1 : 0,
    advancePercent: isTrack ? (formData.advancePercent ?? null) : null,
    maxPerHeat: isTrack ? (formData.maxPerHeat ?? formData.laneCount ?? 8) : 1,
    refereesPerGroup: formData.refereesPerGroup ?? 0,
    drawLots: formData.drawLots === true,
    gradeGroup: Array.isArray(formData.gradeGroup)
      ? (formData.gradeGroup as string[]).join(',')
      : (formData.gradeGroup || ''),
  }
}

// 把服务端行数据填回表单（含表格2/调度字段兼容）
function fillFormFromRow(row: EventItem) {
  const isTrack = row.eventType !== '田赛'
  formData.name = row.name
  formData.eventType = row.eventType
  formData.gender = row.gender
  formData.gradeGroup = row.gradeGroup ? String(row.gradeGroup).split(',').map((s: string) => s.trim()).filter(Boolean) : []
  formData.maxParticipants = row.maxParticipants
  formData.description = row.description ?? ''
  formData.sortOrder = row.sortOrder ?? 0
  formData.enabled = row.enabled
  formData.code = row.code ?? ''
  formData.isTrack = row.isTrack ?? isTrack
  formData.laneCount = isTrack ? (row.laneCount ?? 8) : 0
  formData.isTeam = !!row.isTeam
  formData.teamSize = row.teamSize ?? 0
  // 项目内并发：服务端值优先；缺省时展示实际口径（径赛=道次数、田赛=1 人）
  formData.concurrency = row.concurrency ?? (isTrack ? (row.laneCount ?? 8) : 1)
  formData.groupSize = row.groupSize ?? undefined
  formData.bundleGroup = row.bundleGroup ?? ''
  formData.defaultVenue = row.defaultVenue ?? ''
  formData.defaultVenueCode = row.defaultVenueCode ?? ''
  formData.maxDurationMinutes = row.maxDurationMinutes ?? undefined
  formData.intervalMinutes = row.intervalMinutes ?? undefined
  formData.needHeats = row.needHeats ?? true
  formData.advanceCount = row.advanceCount ?? 8
  // 筛选链字段：服务端没值时的兜底必须与后端一致（排名顺序缺省=从小到大；百分比缺省=不启用），
  // 否则表单会显示一个与真实生效值不同的默认，用户以为改了其实没改。
  formData.rankOrder = row.rankOrder === 1 ? 1 : 0
  formData.advancePercent = row.advancePercent ?? undefined
  formData.approvedCount = row.approvedCount ?? 0
  formData.maxPerHeat = row.maxPerHeat ?? (isTrack ? (row.laneCount ?? 8) : 1)
  formData.refereesPerGroup = row.refereesPerGroup ?? undefined
  formData.drawLots = row.drawLots === true
  formData.funSports = row.funSports === true
  formData.cooperative = row.cooperative === true
  formData.occupiesTrack = row.occupiesTrack === true
  formData.maxPerClass = row.maxPerClass ?? undefined
  formData.perBatchMinutes = row.perBatchMinutes ?? undefined
}

function onEventTypeChange(val: string) {
  formData.eventType = val
  if (val === '田赛') {
    formData.laneCount = 0
    if (!formData.concurrency || formData.concurrency < 1) formData.concurrency = 1
  } else {
    formData.laneCount = formData.laneCount && formData.laneCount > 0 ? formData.laneCount : 8
    formData.concurrency = formData.laneCount
  }
}

// 关闭对话框时重置表单
function resetForm() {
  formRef.value?.resetFields()
}

// 提交表单
async function handleSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  submitLoading.value = true
  try {
    const payload = buildPayload()
    if (isEdit.value && editingId.value !== null) {
      await request.put(`/events/${editingId.value}`, payload)
      ElMessage.success('项目更新成功')
    } else {
      await request.post('/events', payload)
      ElMessage.success('项目创建成功')
    }
    formDialogVisible.value = false
    fetchData()
  } catch {
    // 错误由拦截器统一处理
  } finally {
    submitLoading.value = false
  }
}

// 启用/禁用
async function handleToggleStatus(row: EventItem, val: boolean) {
  const action = val ? '启用' : '禁用'
  try {
    await ElMessageBox.confirm(
      `确定要${action}项目"${row.name}"吗？`,
      `${action}确认`,
      {
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        type: 'warning',
      }
    )
  } catch {
    // 用户取消，回滚 switch
    fetchData()
    return
  }

  try {
    await request.put(`/events/${row.id}/status`, { enabled: val })
    ElMessage.success(`项目已${action}`)
    fetchData()
  } catch {
    fetchData()
  }
}

// 删除
async function handleDelete(row: EventItem) {
  try {
    await ElMessageBox.confirm(
      `确定要删除项目"${row.name}"吗？删除后不可恢复。`,
      '删除确认',
      {
        confirmButtonText: '确定删除',
        cancelButtonText: '取消',
        type: 'warning',
      }
    )
  } catch {
    return
  }

  try {
    await request.delete(`/events/${row.id}`)
    ElMessage.success('项目已删除')
    // 如果当前页删空，回到上一页
    if (tableData.value.length === 1 && pagination.page > 1) {
      pagination.page--
    }
    fetchData()
  } catch {
    // 错误由拦截器统一处理
  }
}

// ==================== 批量操作 ====================
const tableRef = ref<any>()
const multipleSelection = ref<EventItem[]>([])
const batchAddVisible = ref(false)
const batchEditVisible = ref(false)
const batchAddSubmitting = ref(false)
const batchEditSubmitting = ref(false)
const batchAddNames = ref('')
const batchItems = ref<{ name: string; code?: string }[]>([])

const batchAddForm = reactive({
  eventType: '径赛',
  gender: '男子组',
  gradeGroup: [] as string[],
  teamSize: 0,
  needHeats: true,
  advanceCount: 8,
  /** 筛选链：排名顺序（1=从大到小 / 0=从小到大）与筛选后百分比；两者都只进筛选链 */
  rankOrder: 0,
  advancePercent: null as number | null,
  maxParticipants: 1,
  defaultVenue: '',
  defaultVenueCode: '',
})

/** 批量修改的空白载荷：留空(null/undefined) = 不修改该属性。集中一处，避免「打开时重置」与
 *  「关闭时重置」两份清单各写一遍、改一处漏一处（此前 `@closed` 挂的 resetBatchEdit 根本没定义）。 */
function emptyBatchPatch(): Record<string, any> {
  return {
    eventType: undefined, gender: undefined, gradeGroup: [] as string[],
    laneCount: null, teamSize: null, concurrency: undefined, groupSize: undefined, bundleGroup: undefined,
    refereesPerGroup: undefined, drawLots: undefined,
    rankOrder: null, advanceCount: null, advancePercent: null,
    defaultVenue: undefined, defaultVenueCode: undefined, enabled: undefined,
  }
}

const batchPatch = reactive<Record<string, any>>(emptyBatchPatch())

function onSelectionChange(rows: EventItem[]) {
  multipleSelection.value = rows
}
function clearSelection() {
  tableRef.value?.clearSelection()
}

// 批量新增名称行解析（watch 文本域 → 重建可编辑列表）
watch(batchAddNames, () => {
  const arr: { name: string; code?: string }[] = []
  batchAddNames.value.split('\n').forEach(line => {
    const s = line.trim()
    if (!s) return
    const parts = s.split(/[,，]/).map(x => x.trim())
    const name = parts[0] || ''
    if (!name) return
    arr.push({ name, code: parts.length > 1 && parts[1] ? parts[1] : undefined })
  })
  batchItems.value = arr
})
function removePreviewItem(i: number) {
  batchItems.value.splice(i, 1)
  batchAddNames.value = batchItems.value.map(x => (x.code ? `${x.name},${x.code}` : x.name)).join('\n')
}

function onBatchAddCountChange() {
  syncQualifyPair(batchAddForm, 'count', () => Number(batchAddForm.maxParticipants) || 0)
}
function onBatchAddPercentChange() {
  syncQualifyPair(batchAddForm, 'percent', () => Number(batchAddForm.maxParticipants) || 0)
}

/** 批量新增表单的复位：与 openBatchAdd 共用一份清单（原先 `@closed` 挂的 resetBatchAdd 根本没定义，
 *  靠 openBatchAdd 里的 Object.assign 兜住，改动时极易漏一处）。 */
function resetBatchAdd() {
  Object.assign(batchAddForm, {
    eventType: '径赛', gender: '男子组', gradeGroup: [] as string[], teamSize: 0,
    needHeats: true, advanceCount: 8, rankOrder: 0, advancePercent: null,
    maxParticipants: 1, defaultVenue: '', defaultVenueCode: '',
  })
  batchAddNames.value = ''
}

function openBatchAdd() {
  resetBatchAdd()
  batchAddVisible.value = true
}

function buildBatchItem(it: { name: string; code?: string }, idx: number) {
  const isTrack = batchAddForm.eventType !== '田赛'
  const needHeats = isTrack && batchAddForm.needHeats
  const item: Record<string, any> = {
    name: it.name,
    eventType: batchAddForm.eventType,
    gender: batchAddForm.gender,
    maxParticipants: batchAddForm.maxParticipants,
    isTrack,
    laneCount: isTrack ? 8 : 0,
    isTeam: batchAddForm.teamSize > 0,
    teamSize: batchAddForm.teamSize || 0,
    needHeats,
    advanceCount: needHeats ? batchAddForm.advanceCount : null,
    // 筛选链：排名顺序对径赛/田赛都生效；百分比属预赛淘汰口径，非预赛项目置空。
    rankOrder: batchAddForm.rankOrder === 1 ? 1 : 0,
    advancePercent: needHeats ? (batchAddForm.advancePercent ?? null) : null,
    maxPerHeat: isTrack ? 8 : 1,
    concurrency: isTrack ? 8 : 1,
    groupSize: isTrack ? 8 : 1,
    defaultVenue: batchAddForm.defaultVenue.trim() || undefined,
    defaultVenueCode: batchAddForm.defaultVenueCode.trim() || undefined,
    enabled: true,
    sortOrder: pagination.total + idx,
  }
  if (it.code) item.code = it.code
  if (batchAddForm.gradeGroup && Array.isArray(batchAddForm.gradeGroup) && batchAddForm.gradeGroup.length) item.gradeGroup = batchAddForm.gradeGroup.join(',')
  return item
}

async function submitBatchAdd() {
  if (!batchItems.value.length) return
  batchAddSubmitting.value = true
  try {
    const payload = batchItems.value.map((it, i) => buildBatchItem(it, i))
    const res: any = await request.post('/events/batch', payload)
    ElMessage.success(`批量创建完成：成功 ${res?.success || 0} 条，失败 ${res?.failed || 0} 条`)
    if (res?.failed) {
      const first = (res.errors || [])[0]
      if (first) ElMessage.warning(`失败示例：${first.name || first.message}`)
      console.warn(res.errors)
    }
    batchAddVisible.value = false
    fetchData()
  } catch {
    // 拦截器已提示
  } finally {
    batchAddSubmitting.value = false
  }
}

function resetBatchEdit() {
  Object.assign(batchPatch, emptyBatchPatch())
}

function openBatchEdit() {
  resetBatchEdit()
  batchEditVisible.value = true
}

function buildPatchPayload(): Record<string, any> {
  const p: Record<string, any> = {}
  if (batchPatch.eventType) {
    p.eventType = batchPatch.eventType
    const isTrack = batchPatch.eventType !== '田赛'
    p.isTrack = isTrack
    if (!isTrack) { p.laneCount = 0; p.needHeats = false }
  }
  if (batchPatch.gender) p.gender = batchPatch.gender
  if (batchPatch.gradeGroup && Array.isArray(batchPatch.gradeGroup) && batchPatch.gradeGroup.length) p.gradeGroup = batchPatch.gradeGroup.join(',')
  if (batchPatch.laneCount !== undefined && batchPatch.laneCount !== null) p.laneCount = batchPatch.laneCount
  if (batchPatch.teamSize !== undefined && batchPatch.teamSize !== null) {
    p.teamSize = batchPatch.teamSize
    p.isTeam = batchPatch.teamSize > 0
  }
  if (batchPatch.concurrency !== undefined && batchPatch.concurrency !== null) {
    p.concurrency = batchPatch.concurrency
  }
  if (batchPatch.groupSize !== undefined && batchPatch.groupSize !== null) {
    p.groupSize = batchPatch.groupSize
  }
  if (batchPatch.bundleGroup !== undefined && batchPatch.bundleGroup !== null
      && String(batchPatch.bundleGroup).trim() !== '') {
    p.bundleGroup = String(batchPatch.bundleGroup).trim().toUpperCase()
  }
  if (batchPatch.refereesPerGroup !== undefined && batchPatch.refereesPerGroup !== null) {
    p.refereesPerGroup = batchPatch.refereesPerGroup
  }
  if (batchPatch.drawLots !== undefined && batchPatch.drawLots !== null) {
    p.drawLots = batchPatch.drawLots === true
  }
  // 筛选链字段（只影响预赛淘汰晋级与组内名次，不影响编排与赛程）
  if (batchPatch.rankOrder !== undefined && batchPatch.rankOrder !== null) {
    p.rankOrder = batchPatch.rankOrder === 1 ? 1 : 0
  }
  const hasCount = batchPatch.advanceCount !== undefined && batchPatch.advanceCount !== null
  const hasPercent = batchPatch.advancePercent !== undefined && batchPatch.advancePercent !== null
  if (hasCount) p.advanceCount = batchPatch.advanceCount
  if (hasPercent) p.advancePercent = batchPatch.advancePercent
  // 只填一个时，把「基数」一并交给后端，由它按【每行自己的】基数算出另一个：
  // 各项目的报名数与最大报名人数都不同，前端算不出一个能套用全部行的通用值。
  if (hasCount !== hasPercent) {
    p.qualifyBaseMode = qualifyBaseMode.value
  }
  if (batchPatch.defaultVenue && String(batchPatch.defaultVenue).trim()) {
    p.defaultVenue = String(batchPatch.defaultVenue).trim()
  }
  if (batchPatch.defaultVenueCode && String(batchPatch.defaultVenueCode).trim()) {
    p.defaultVenueCode = String(batchPatch.defaultVenueCode).trim().toUpperCase()
  }
  if (batchPatch.enabled !== undefined && batchPatch.enabled !== null) p.enabled = batchPatch.enabled
  return p
}

async function submitBatchEdit() {
  const ids = multipleSelection.value.map(r => r.id).filter(Boolean) as number[]
  if (!ids.length) { ElMessage.info('请先勾选要修改的项目'); return }
  const patch = buildPatchPayload()
  if (!Object.keys(patch).length) { ElMessage.info('请至少填写一个要修改的属性'); return }
  batchEditSubmitting.value = true
  try {
    const res: any = await request.put('/events/batch', { ids, patch })
    ElMessage.success(`批量更新完成：成功 ${res?.success || 0} 条，失败 ${res?.failed || 0} 条`)
    if (res?.failed) console.warn(res.errors)
    batchEditVisible.value = false
    clearSelection()
    fetchData()
  } catch {
    // 拦截器已提示
  } finally {
    batchEditSubmitting.value = false
  }
}

async function batchSetStatus(enabled: boolean) {
  const ids = multipleSelection.value.map(r => r.id).filter(Boolean) as number[]
  if (!ids.length) return
  const action = enabled ? '启用' : '禁用'
  try {
    await ElMessageBox.confirm(`确定要${action}已选的 ${ids.length} 个项目吗？`, `${action}确认`, { type: 'warning' })
  } catch {
    return
  }
  try {
    const res: any = await request.post('/events/batch-status', { ids, enabled })
    ElMessage.success(`批量${action}完成：成功 ${res?.success || 0} 条，失败 ${res?.failed || 0} 条`)
    clearSelection()
    fetchData()
  } catch {
    // 拦截器已提示
  }
}

async function confirmBatchDelete() {
  const rows = multipleSelection.value
  const ids = rows.map(r => r.id).filter(Boolean) as number[]
  if (!ids.length) return
  const names = rows.slice(0, 5).map(r => r.name).join('、') + (rows.length > 5 ? ` 等 ${rows.length} 个` : '')
  try {
    await ElMessageBox.confirm(
      `确定删除已选 ${ids.length} 个项目（${names}）吗？删除后不可恢复。`,
      '批量删除确认',
      { confirmButtonText: '确定删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    const res: any = await request.post('/events/batch-delete', { ids })
    ElMessage.success(`批量删除完成：成功 ${res?.success || 0} 条，失败 ${res?.failed || 0} 条`)
    if (tableData.value.length === ids.length && pagination.page > 1) pagination.page--
    clearSelection()
    fetchData()
  } catch {
    // 拦截器已提示
  }
}

// ==================== 生命周期 ====================
async function loadGradeOptions() {
  try {
    const res = await request.get('/system/grades')
    const list = Array.isArray(res) ? res : (res?.records || [])
    gradeOptions.value = list.map((g: any) => (g && g.name) || '').filter(Boolean)
  } catch {
    gradeOptions.value = []
  }
}

onMounted(() => {
  fetchData()
  loadGradeOptions()
})
</script>

<style scoped>
.events-container {
  padding: 20px;
  background: var(--bg-elevated);
  border-radius: 8px;
  min-height: calc(100vh - 100px);
}

.page-header {
  margin-bottom: 20px;
}

.page-title {
  margin: 0 0 6px 0;
  font-size: 20px;
  font-weight: 600;
  color: var(--text-primary);
}

.page-desc {
  margin: 0;
  font-size: 13px;
  color: var(--text-muted);
}

.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
  flex-wrap: wrap;
  gap: 10px;
}

.toolbar-left {
  display: flex;
  gap: 10px;
}

.toolbar-right {
  display: flex;
  gap: 10px;
}

.pagination-wrapper {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

/* 模板列表 */
.template-list {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
  padding: 8px 0;
}

.template-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 14px;
  border: 1px solid var(--border-light);
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.2s;
}

.template-item:hover {
  border-color: #67c23a;
  background: var(--tint-success);
}

.template-item .template-name {
  font-size: 14px;
  font-weight: 500;
  color: var(--text-primary);
}

.template-item .template-info {
  flex: 1;
  font-size: 12px;
  color: var(--text-muted);
}
@media(max-width:768px) {
  .events-container { padding: 8px; }
  .toolbar { flex-direction: column; align-items: flex-start; }
  .toolbar-left, .toolbar-right { flex-wrap: wrap; }
}

.form-tip {
  width: 100%;
  font-size: 12px;
  color: var(--text-muted);
  line-height: 1.4;
  margin-top: 2px;
}

.txt-muted { color: var(--text-muted); }

/* ===== 批量操作条 ===== */
.batch-bar {
  display: flex; align-items: center; gap: 8px; flex-wrap: wrap;
  margin-bottom: 12px; padding: 8px 14px;
  background: linear-gradient(120deg, #eff6ff, #eef2ff);
  border: 1px solid #bfdbfe; border-radius: 12px;
}
.bb-ico { color: var(--accent-blue-text); font-size: 16px; }
.bb-info { font-size: 13px; color: #1e3a8a; margin-right: 4px; }
.bb-info b { font-size: 15px; }

/* ===== 批量新增 ===== */
.batch-common { background: var(--bg-subtle); border-radius: 12px; padding: 12px 14px 2px; margin-bottom: 12px; }
.bc-grid {
  display: grid; grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  column-gap: 16px; row-gap: 2px;
}
.batch-names-head { display: flex; align-items: baseline; gap: 10px; margin-bottom: 6px; flex-wrap: wrap; }
.batch-label2 { font-size: 13px; font-weight: 700; color: var(--text-primary); }
.batch-hint { font-size: 12px; color: #94a3b8; }
.batch-hint code { background: #f1f5f9; padding: 0 4px; border-radius: 4px; }
.batch-preview { margin-top: 10px; }
.bp-title { font-size: 12.5px; color: var(--text-secondary); }
.bp-tiles { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; max-height: 150px; overflow-y: auto; }
.bp-code { margin-left: 4px; font-size: 11px; color: #94a3b8; font-weight: 400; }

/* ===== 批量修改 ===== */
.be-names { font-size: 13px; color: var(--text-secondary); line-height: 1.8; }
</style>
