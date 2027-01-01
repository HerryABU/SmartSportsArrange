import { ref, reactive, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '@/utils/request'

/**
 * 号码簿规则：模板变量、年级编号映射、实时预览、规则保存与按名单顺序重排/补号。
 */
export function useNumberRule () {
  const saving = ref(false)

const numberVars = [
  { k: '{grade}', label: '年级编号' },
  { k: '{grade_name}', label: '年级名称' },
  { k: '{class}', label: '班级编号' },
  { k: '{class_name}', label: '班级名称' },
  { k: '{seq}', label: '序号' },
  { k: '{seq:02d}', label: '2位序号' },
  { k: '{seq:03d}', label: '3位序号' },
  { k: '{gender}', label: '性别代码' },
  { k: '{gender_ch}', label: '性别中文' },
  { k: '{year}', label: '年份后两位' },
  { k: '{school_code}', label: '学校代码' }
]
const numberRuleForm = reactive({
  template: '{grade}{class}{seq:02d}',
  school_code: '01',
  auto_pad_zero: true,
  auto_extract_class_number: true,
  unique_global: true,
  allow_manual_edit: true,
  gradeMapping: [],
  previewGrade: '高一年级',
  previewClass: '高一1班',
  previewSeq: 1
})
const numberPreview = ref('')

function addGradeMapping() {
  numberRuleForm.gradeMapping.push({ name: '', code: '' })
}
function removeGradeMapping(idx) {
  numberRuleForm.gradeMapping.splice(idx, 1)
  previewNumber()
}
function insertVar(k) {
  numberRuleForm.template += k
  previewNumber()
}
function previewNumber() {
  const tpl = numberRuleForm.template || ''
  const pad = numberRuleForm.auto_pad_zero
  const mapping = {}
  numberRuleForm.gradeMapping.forEach(g => { if (g.name) mapping[g.name] = g.code })
  const grade = numberRuleForm.previewGrade
  const gradeCode = mapping[grade] || '00'
  const classNum = (numberRuleForm.previewClass.match(/(\d+)/g) || []).pop() || '1'
  const seq = numberRuleForm.previewSeq
  const year = String(new Date().getFullYear() % 100)

  const raw = {
    grade: pad ? padNum(gradeCode) : String(gradeCode),
    grade_name: grade,
    class: pad ? padNum(classNum) : String(classNum),
    class_name: numberRuleForm.previewClass,
    seq: pad ? padNum(seq) : String(seq),
    gender: 'M', gender_ch: '男',
    year, school_code: numberRuleForm.school_code
  }
  const num = {
    grade: parseInt(gradeCode) || 0,
    class: parseInt(classNum) || 0,
    seq: parseInt(seq) || 0,
    year: parseInt(year) || 0,
    school_code: parseInt(numberRuleForm.school_code) || 0
  }
  numberPreview.value = tpl.replace(/\{([a-z_]+)(?::(\d+)d)?\}/g, (m, v, w) => {
    if (w && num[v] !== undefined) return String(num[v]).padStart(parseInt(w), '0')
    return raw[v] !== undefined ? raw[v] : ''
  })
}
function padNum(n) {
  return String(n).length < 2 ? '0' + String(n) : String(n)
}
async function fetchNumberRule() {
  try {
    const res = await request.get('/system/number-rule')
    if (res) {
      numberRuleForm.template = res.template || numberRuleForm.template
      numberRuleForm.school_code = res.school_code || '01'
      numberRuleForm.auto_pad_zero = res.auto_pad_zero !== false
      numberRuleForm.auto_extract_class_number = res.auto_extract_class_number !== false
      numberRuleForm.unique_global = res.unique_global !== false
      numberRuleForm.allow_manual_edit = res.allow_manual_edit !== false
      const gm = res.grade_mapping || {}
      const list = Object.entries(gm).map(([name, code]) => ({ name, code: String(code) }))
      numberRuleForm.gradeMapping = list.length ? list : defaultGradeMapping()
      if (!numberRuleForm.gradeMapping.some(g => g.name === numberRuleForm.previewGrade)) {
        numberRuleForm.previewGrade = numberRuleForm.gradeMapping[0]?.name || '高一年级'
      }
      previewNumber()
    }
  } catch (e) { console.error(e) }
}
function defaultGradeMapping() {
  return [['一年级','1'],['二年级','2'],['三年级','3'],['四年级','4'],['五年级','5'],['六年级','6'],
    ['初一年级','7'],['初二年级','8'],['初三年级','9'],['高一年级','10'],['高二年级','11'],['高三年级','12']]
    .map(([name, code]) => ({ name, code }))
}
async function saveNumberRule() {
  saving.value = true
  try {
    const grade_mapping = {}
    numberRuleForm.gradeMapping.forEach(g => { if (g.name) grade_mapping[g.name] = g.code })
    await request.put('/system/number-rule', {
      template: numberRuleForm.template,
      school_code: numberRuleForm.school_code,
      auto_pad_zero: numberRuleForm.auto_pad_zero,
      auto_extract_class_number: numberRuleForm.auto_extract_class_number,
      unique_global: numberRuleForm.unique_global,
      allow_manual_edit: numberRuleForm.allow_manual_edit,
      grade_mapping
    })
    ElMessage.success('号码簿规则保存成功')
  } catch (e) { console.error(e) }
  finally { saving.value = false }
}

// ---- 号码簿 · 按名单顺序重排 ----
const reassignGrade = ref('')
const reassigning = ref(false)
const generating = ref(false)
const reassignGradeOptions = computed(() => {
  const s = new Set()
  ;(numberRuleForm.gradeMapping || []).forEach(g => { if (g && g.name && g.name.trim()) s.add(g.name.trim()) })
  return [...s]
})
async function doReassignNumberBook() {
  try {
    await ElMessageBox.confirm(
      '将按「年级顺序 → 班级顺序 → 名单顺序」为范围内运动员重新生成号码簿并覆盖现有号码。是否继续？',
      '号码簿重排确认', { confirmButtonText: '开始重排', cancelButtonText: '取消', type: 'warning' })
  } catch { return }
  reassigning.value = true
  try {
    const res = await request.post('/system/number-rule/reassign', { grade: reassignGrade.value || '' })
    ElMessage.success(`号码簿重排完成：${res?.totalClasses ?? 0} 个班级、更新 ${res?.updated ?? 0} 人`)
    if (res?.sample && res.sample.length) {
      console.info('号码簿重排样例', res.sample)
    }
  } catch (e) { console.error(e) }
  finally { reassigning.value = false }
}

// ---- 号码簿 · 按名单顺序生成（仅补全空缺，不覆盖已有） ----
async function doGenerateNumberBook() {
  generating.value = true
  try {
    const res = await request.post('/system/number-rule/generate', { grade: reassignGrade.value || '' })
    const skipped = res?.skipped ?? 0
    ElMessage.success(`号码簿生成完成：${res?.totalClasses ?? 0} 个班级、新增 ${res?.generated ?? 0} 人（原有 ${res?.already ?? 0} 人保留）`
      + (skipped > 0 ? `，${skipped} 人因号码被占用而跳过` : ''))
    if (res?.sample && res.sample.length) {
      console.info('号码簿生成样例', res.sample)
    }
  } catch (e) { console.error(e); ElMessage.error('号码簿生成失败: ' + (e.response?.data?.message || e.message || '')) }
  finally { generating.value = false }
}

  return {
    saving, numberVars, numberRuleForm, numberPreview,
    reassignGrade, reassigning, generating, reassignGradeOptions,
    addGradeMapping, removeGradeMapping, insertVar, previewNumber, padNum,
    fetchNumberRule, defaultGradeMapping, saveNumberRule,
    doReassignNumberBook, doGenerateNumberBook
  }
}
