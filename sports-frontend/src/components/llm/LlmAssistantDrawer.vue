<template>
  <el-drawer v-model="visible" title="AI 助手 · 流式辅助" size="min(720px, 96vw)"
             append-to-body :destroy-on-close="false" class="llm-drawer">
    <div class="llm-body">
      <el-alert v-if="!status?.enabled" type="warning" show-icon :closable="false"
                title="AI 助手尚未启用：请先在「系统设置 → AI 助手」填写模型接口地址与模型名并开启" />

      <div class="llm-row">
        <el-select v-model="scene" size="default" style="width: 190px" :disabled="streaming">
          <el-option label="辅助编排" value="schedule-assist" />
          <el-option label="秩序册改写" value="brochure-edit" />
          <el-option label="通用问答" value="general" />
        </el-select>
        <el-upload :auto-upload="false" :limit="1" accept=".xlsx,.xls,.csv"
                   :show-file-list="false" :on-change="onFileChange" :disabled="streaming">
          <el-button :icon="Upload" :disabled="streaming">
            {{ excelFile ? excelFile.name : '上传 Excel 作为上下文' }}
          </el-button>
        </el-upload>
        <el-button v-if="excelFile" link type="danger" :disabled="streaming" @click="excelFile = null">移除</el-button>
      </div>

      <el-input v-model="question" type="textarea" :rows="3"
                placeholder="例如：当前报名规模下排不排得下？给出天数与场地调整建议。秩序册改写时输入修改要求，如「把竞赛须知改得更正式并加安全条款」。"
                :disabled="streaming" />

      <div class="llm-actions">
        <el-button type="primary" :icon="Promotion" :loading="streaming"
                   :disabled="!status?.enabled || !question.trim()" @click="run">
          {{ streaming ? '生成中…' : '开始流式生成' }}
        </el-button>
        <el-button v-if="streaming" :icon="CircleClose" @click="abort">停止</el-button>
        <el-button :disabled="!output" :icon="Document" @click="download">导出 Word</el-button>
        <el-button :disabled="!output" @click="copy">复制 Markdown</el-button>
        <el-button v-if="applyText && output" type="success" :icon="Check" @click="apply">应用到当前章节</el-button>
      </div>

      <el-alert v-if="error" type="error" show-icon :closable="false" :title="error" style="margin: 8px 0" />

      <div class="llm-output">
        <CherryMarkdown v-if="output" :source="output" />
        <el-empty v-else :description="streaming ? '正在接收模型输出…' : '输入问题并点击「开始流式生成」'" />
      </div>
    </div>
  </el-drawer>
</template>

<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Upload, Promotion, CircleClose, Document, Check } from '@element-plus/icons-vue'
import CherryMarkdown from '@/components/markdown/CherryMarkdown.vue'
import { useLlmAssistant } from '@/composables/llm/useLlmAssistant'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  initialScene: { type: String, default: 'schedule-assist' },
  extraContext: { type: String, default: '' },
  applyText: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'apply'])
const visible = ref(props.modelValue)
const scene = ref(props.initialScene)
const question = ref('')
const excelFile = ref(null)
const { status, output, streaming, error, loadStatus, stream, abort, downloadWord } = useLlmAssistant()

watch(() => props.modelValue, v => {
  visible.value = v
  if (v) loadStatus()
})
watch(visible, v => emit('update:modelValue', v))
watch(() => props.initialScene, v => { if (v) scene.value = v })

function onFileChange (file) {
  excelFile.value = file?.raw || null
}

async function run () {
  try {
    await stream({
      scene: scene.value,
      question: question.value,
      extraContext: props.extraContext,
      excel: excelFile.value
    })
  } catch (e) {
    if (e.name !== 'AbortError') ElMessage.error(e.message || '生成失败')
  }
}

async function download () {
  try {
    await downloadWord(output.value, scene.value === 'brochure-edit' ? '秩序册 AI 改写稿' : 'AI 辅助建议')
    ElMessage.success('Word 已开始下载')
  } catch (e) { ElMessage.error(e.message || '导出失败') }
}

async function copy () {
  try {
    await navigator.clipboard.writeText(output.value)
    ElMessage.success('已复制 Markdown')
  } catch (e) { ElMessage.error('复制失败') }
}

function apply () {
  emit('apply', output.value)
  visible.value = false
}
</script>

<style scoped>
.llm-body { display: flex; flex-direction: column; gap: 12px; }
.llm-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.llm-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.llm-output {
  min-height: 260px; max-height: 58vh; overflow: auto;
  border: 1px solid var(--border-color, #e4e7ed);
  border-radius: 8px; padding: 12px; background: var(--bg-elevated, #fff);
}
</style>
