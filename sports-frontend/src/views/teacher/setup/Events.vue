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
        <el-button type="primary" data-guide="events-template" @click="showTemplateDialog = true">
          <el-icon><DocumentCopy /></el-icon>
          预设模板
        </el-button>
        <el-button type="success" @click="openAddDialog">
          <el-icon><Plus /></el-icon>
          新增项目
        </el-button>
        <el-button type="success" plain @click="showBatchAdd = true">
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
        <el-button size="small" type="primary" @click="showBatchEdit = true">批量修改</el-button>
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

    <!-- 预设模板 / 新增编辑 / 批量新增 / 批量修改 对话框（各自的逻辑在 composables/events/） -->
    <EventTemplateDialog v-if="showTemplateDialog" v-model="showTemplateDialog" @select="onSelectTemplate" />
    <EventFormDialog v-if="showFormDialog" v-model="showFormDialog"
      :edit-row="formEditRow" :template="formTemplate" :grade-options="gradeOptions"
      :qualify-base-mode="qualifyBaseMode" @saved="fetchData" />
    <EventBatchAddDialog v-if="showBatchAdd" v-model="showBatchAdd"
      :grade-options="gradeOptions" :total-count="pagination.total"
      :qualify-base-mode="qualifyBaseMode" @saved="fetchData" />
    <EventBatchEditDialog v-if="showBatchEdit" v-model="showBatchEdit"
      :grade-options="gradeOptions" :selected-rows="multipleSelection"
      :qualify-base-mode="qualifyBaseMode" @saved="fetchData" @clear-selection="clearSelection" />

  </div>
</template>

<script setup lang="ts">
/**
 * 比赛项目字典（表格2）视图装配页。
 *
 * <p>列表/筛选/行操作、勾选与批量启停、导入导出、折算基数分别位于 composables/events/，
 * 四个对话框拆分在 components/ 且各自调用对应的领域 composable。</p>
 */
import { ref } from 'vue'
import { DocumentCopy, Upload, Download, CircleCheck } from '@element-plus/icons-vue'
import { apiBase } from '@/utils/base'
import { useEventList } from '@/composables/events/core/useEventList'
import { useEventSelection } from '@/composables/events/core/useEventSelection'
import { useEventImportExport } from '@/composables/events/core/useEventImportExport'
import { useQualifyBase } from '@/composables/events/core/useQualifyBase'
import EventTemplateDialog from './components/EventTemplateDialog.vue'
import EventFormDialog from './components/EventFormDialog.vue'
import EventBatchAddDialog from './components/EventBatchAddDialog.vue'
import EventBatchEditDialog from './components/EventBatchEditDialog.vue'
import type { EventItem, TemplateItem } from '@/types/event'

const {
  loading, tableData, gradeOptions, filters, pagination,
  fetchData, handleFilterChange, handlePageChange, handleSizeChange,
  handleToggleStatus, handleDelete
} = useEventList()

const {
  tableRef, multipleSelection, onSelectionChange, clearSelection,
  batchSetStatus, confirmBatchDelete
} = useEventSelection({ tableData, pagination, fetchData })

const {
  importUrl, importJsonUrl, uploadHeaders, eventSimpleUploadData,
  onImportSuccess, onImportError, downloadTemplate, handleExport,
  onImportJsonSuccess, handleExportJson, downloadJsonTemplate,
  downloadEventSimpleTemplate, onEventSimpleImportSuccess
} = useEventImportExport({ onSaved: fetchData })

const { qualifyBaseMode, resolveQualifyBase } = useQualifyBase()

// 对话框开关与入口参数：由父协调「模板选择 → 打开新增表单」的跨对话框流转
const showTemplateDialog = ref(false)
const showFormDialog = ref(false)
const showBatchAdd = ref(false)
const showBatchEdit = ref(false)
const formEditRow = ref<EventItem | null>(null)
const formTemplate = ref<TemplateItem | null>(null)

function openAddDialog() {
  formEditRow.value = null
  formTemplate.value = null
  showFormDialog.value = true
}

function openEditDialog(row: EventItem) {
  formEditRow.value = row
  formTemplate.value = null
  showFormDialog.value = true
}

function onSelectTemplate(tpl: TemplateItem) {
  showTemplateDialog.value = false
  formEditRow.value = null
  formTemplate.value = tpl
  showFormDialog.value = true
}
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
@media(max-width:768px) {
  .events-container { padding: 8px; }
  .toolbar { flex-direction: column; align-items: flex-start; }
  .toolbar-left, .toolbar-right { flex-wrap: wrap; }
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
</style>
