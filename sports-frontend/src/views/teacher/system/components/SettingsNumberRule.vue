<template>
      <el-tab-pane label="号码簿规则" name="number">
        <el-card shadow="never">
          <template #header><span>号码簿生成规则（完全自定义）</span></template>
          <el-form label-width="140px" style="max-width: 760px">
            <el-form-item label="号码模板">
              <el-input v-model="numberRuleForm.template" placeholder="如 {grade}{class}{seq:02d}" style="max-width:380px" @input="previewNumber" />
            </el-form-item>
            <el-form-item label="可用变量">
              <div class="var-ref">
                <el-tag v-for="v in numberVars" :key="v.k" size="small" class="var-tag" type="info" @click="insertVar(v.k)">
                  {{ v.k }} · {{ v.label }}
                </el-tag>
              </div>
            </el-form-item>
            <el-form-item label="学校代码">
              <el-input v-model="numberRuleForm.school_code" style="width:120px" @input="previewNumber" />
            </el-form-item>
            <el-form-item label="自动补零">
              <el-switch v-model="numberRuleForm.auto_pad_zero" @change="previewNumber" />
            </el-form-item>
            <el-form-item label="自动提取班级序号">
              <el-switch v-model="numberRuleForm.auto_extract_class_number" @change="previewNumber" />
            </el-form-item>
            <el-form-item label="号码全局唯一">
              <el-switch v-model="numberRuleForm.unique_global" />
            </el-form-item>
            <el-form-item label="允许手动编辑">
              <el-switch v-model="numberRuleForm.allow_manual_edit" />
            </el-form-item>

            <el-divider content-position="left">年级编号映射</el-divider>
            <el-form-item label="年级映射">
              <div style="width:100%">
                <div v-for="(g, idx) in numberRuleForm.gradeMapping" :key="idx" class="mapping-row">
                  <el-input v-model="g.name" placeholder="年级名称" style="width:170px" @input="previewNumber" />
                  <span class="arrow">→</span>
                  <el-input v-model="g.code" placeholder="编号" style="width:110px" @input="previewNumber" />
                  <el-button link type="danger" :icon="Delete" @click="removeGradeMapping(idx)" />
                </div>
                <el-button size="small" :icon="Plus" @click="addGradeMapping">添加映射</el-button>
              </div>
            </el-form-item>

            <el-divider content-position="left">实时预览</el-divider>
            <el-form-item label="预览年级">
              <el-select v-model="numberRuleForm.previewGrade" style="width:170px" @change="previewNumber">
                <el-option v-for="g in numberRuleForm.gradeMapping" :key="g.name" :label="g.name" :value="g.name" />
              </el-select>
            </el-form-item>
            <el-form-item label="预览班级">
              <el-input v-model="numberRuleForm.previewClass" style="width:170px" @input="previewNumber" />
            </el-form-item>
            <el-form-item label="预览序号">
              <el-input-number v-model="numberRuleForm.previewSeq" :min="1" :max="999" @change="previewNumber" />
            </el-form-item>
            <el-form-item label="生成结果">
              <el-input :model-value="numberPreview" disabled style="max-width:260px" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="saveNumberRule">保存号码簿规则</el-button>
            </el-form-item>
          </el-form>
        </el-card>

        <el-card shadow="never" style="margin-top:12px">
          <template #header><span>号码簿 · 按名单顺序重排</span></template>
          <el-alert type="info" :closable="false" style="margin-bottom:12px"
            title="按「年级（系统设置顺序）→ 班级序号 → 名单（导入顺序）」为运动员重新编号；同一班级内序号从 1 连续递增，号码仍套用上方模板。" />
          <el-form label-width="140px" style="max-width: 760px">
            <el-form-item label="范围年级">
              <el-select v-model="reassignGrade" clearable placeholder="全部年级" style="width:220px">
                <el-option v-for="g in reassignGradeOptions" :key="g" :label="g" :value="g" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button type="warning" :loading="reassigning" @click="doReassignNumberBook">
                生成 / 重排号码簿
              </el-button>
              <el-button type="primary" :loading="generating" @click="doGenerateNumberBook">
                按名单顺序生成（补全空缺）
              </el-button>
              <span class="form-tip" style="margin-left:10px">「生成」仅给尚无号码的运动员按名单顺序补号（不覆盖已有）；「重排」则会整体按名单顺序覆盖重编</span>
            </el-form-item>
          </el-form>
        </el-card>
      </el-tab-pane>
</template>

<script setup>
import { onMounted } from 'vue'
import { Delete, Plus } from '@element-plus/icons-vue'
import { useNumberRule } from '@/composables/settings/useNumberRule'

const {
  numberVars, numberRuleForm, numberPreview,
  reassignGrade, reassigning, generating, reassignGradeOptions,
  addGradeMapping, removeGradeMapping, insertVar, previewNumber,
  fetchNumberRule, saveNumberRule, doReassignNumberBook, doGenerateNumberBook
} = useNumberRule()

onMounted(fetchNumberRule)
</script>

<style scoped>
.var-ref { display:flex; flex-wrap:wrap; gap:6px; }
.var-tag { cursor:pointer; }
.var-tag:hover { opacity:.8; }
.mapping-row { display:flex; align-items:center; gap:8px; margin-bottom:8px; }
.arrow { color: var(--text-muted); }
.form-tip { font-size:12px; color: var(--text-muted); }
</style>
