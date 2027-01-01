import { ElMessage } from 'element-plus'
import { apiBase } from '@/utils/base'
import { downloadApi } from '@/utils/download'

/**
 * 项目导入导出：表格2 Excel/CSV、JSON 全字段往返、运动项目表（eventsimple）模板与导入。
 * 三种导入成功后统一通过 deps.onSaved() 通知父组件刷新列表。
 */
export function useEventImportExport (deps: { onSaved: () => void }) {
// ==================== 导入/导出 ====================
const importUrl = apiBase() + '/events/import'
const uploadHeaders = { 'X-Requested-With': 'XMLHttpRequest' }
function onImportSuccess(res: any) {
  ElMessage.success(`导入完成：成功 ${res?.success || res?.data?.success || 0} 条`)
  deps.onSaved()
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
  deps.onSaved()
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
  deps.onSaved()
}

  return {
    importUrl, importJsonUrl, uploadHeaders, eventSimpleUploadData,
    onImportSuccess, onImportError, downloadTemplate, handleExport,
    onImportJsonSuccess, handleExportJson, downloadJsonTemplate,
    downloadEventSimpleTemplate, onEventSimpleImportSuccess
  }
}
