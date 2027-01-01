<template>
  <div class="llm-settings">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>🤖 大语言模型连接配置（OpenAI 兼容接口）</span>
          <el-tag :type="config?.enabled ? 'success' : 'info'" size="small">
            {{ config?.enabled ? '已启用' : '未启用' }}
          </el-tag>
        </div>
      </template>
      <el-form :model="form" label-width="130px" style="max-width: 720px">
        <el-form-item label="启用 AI 助手">
          <el-switch v-model="form.enabled" />
          <span class="rule-desc">关闭后所有流式辅助入口置灰，不影响原版编排</span>
        </el-form-item>
        <el-form-item label="接口地址">
          <el-input v-model="form.baseUrl" placeholder="http://127.0.0.1:11434/v1" />
          <span class="rule-desc">支持 DeepSeek / Qwen / OpenAI / Ollama / vLLM / One-API 等 /v1 端点</span>
        </el-form-item>
        <el-form-item label="模型名称">
          <el-input v-model="form.model" placeholder="qwen2.5:7b" />
        </el-form-item>
        <el-form-item label="API 密钥">
          <el-input v-model="form.apiKey" type="password" show-password
                    :placeholder="config?.apiKeySet ? '已保存（' + config.apiKeyMasked + '），留空表示沿用' : '本地模型可留空'" />
        </el-form-item>
        <el-form-item label="温度">
          <el-input-number v-model="form.temperature" :min="0" :max="2" :step="0.1" />
        </el-form-item>
        <el-form-item label="最大输出 Token">
          <el-input-number v-model="form.maxTokens" :min="256" :max="32768" :step="512" />
        </el-form-item>
        <el-form-item label="超时（秒）">
          <el-input-number v-model="form.timeoutSeconds" :min="10" :max="600" />
        </el-form-item>
        <el-form-item label="Excel 上下文行数">
          <el-input-number v-model="form.excelMaxRows" :min="10" :max="300" :step="10" />
          <span class="rule-desc">上传表格转为 Markdown 表格时最多读取的行数，防止上下文溢出</span>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="saving" @click="save">保存配置</el-button>
          <el-button @click="load">重新读取</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never" style="margin-top: 16px">
      <template #header>
        <div class="card-header">
          <span>📝 系统提示词（按场景维护，即时生效）</span>
          <el-button size="small" @click="loadPrompts">刷新</el-button>
        </div>
      </template>
      <el-alert type="info" :closable="false" show-icon
                title="提示词不写死在代码中：内置模板在后端 resources/prompts/*.md，此处留空或点「恢复内置」即回到模板原文。" />
      <el-tabs v-model="activeScene" style="margin-top: 12px">
        <el-tab-pane v-for="item in scenes" :key="item.key" :label="item.label" :name="item.key">
          <div class="prompt-meta">
            <el-tag :type="prompts?.[item.key]?.customized ? 'warning' : 'info'" size="small">
              {{ prompts?.[item.key]?.customized ? '自定义覆盖' : '内置模板' }}
            </el-tag>
            <el-button link type="primary" size="small" @click="resetPrompt(item.key)">恢复内置</el-button>
          </div>
          <el-input v-model="promptDraft" type="textarea" :rows="14" class="prompt-editor" />
          <div style="margin-top: 10px">
            <el-button type="primary" :loading="savingPrompt" @click="savePrompt(item.key)">保存提示词</el-button>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script setup>
import { ref, reactive, watch, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useLlmAssistant } from '@/composables/llm/useLlmAssistant'

const scenes = [
  { key: 'schedule-assist', label: '辅助编排' },
  { key: 'brochure-edit', label: '秩序册改写' },
  { key: 'general', label: '通用问答' }
]
const { status, prompts, loadStatus, loadPrompts, saveConfig, savePrompt: apiSavePrompt } = useLlmAssistant()
const config = ref(null)
const form = reactive({
  enabled: false, baseUrl: '', apiKey: '', model: '', temperature: 0.3,
  maxTokens: 4096, timeoutSeconds: 120, excelMaxRows: 80
})
const saving = ref(false)
const activeScene = ref('schedule-assist')
const promptDraft = ref('')
const savingPrompt = ref(false)

async function load () {
  config.value = await loadStatus()
  if (config.value) Object.assign(form, {
    enabled: !!config.value.enabled,
    baseUrl: config.value.baseUrl || '',
    apiKey: '',
    model: config.value.model || '',
    temperature: config.value.temperature ?? 0.3,
    maxTokens: config.value.maxTokens ?? 4096,
    timeoutSeconds: config.value.timeoutSeconds ?? 120,
    excelMaxRows: config.value.excelMaxRows ?? 80
  })
}

async function save () {
  saving.value = true
  try {
    const body = { ...form }
    if (!body.apiKey) delete body.apiKey
    config.value = await saveConfig(body)
    form.apiKey = ''
    ElMessage.success('AI 助手配置已保存')
  } catch (e) { ElMessage.error(e.message || '保存失败') } finally { saving.value = false }
}

function syncDraft () {
  promptDraft.value = prompts.value?.[activeScene.value]?.prompt || ''
}

async function savePrompt (scene) {
  savingPrompt.value = true
  try {
    await apiSavePrompt(scene, promptDraft.value)
    ElMessage.success('系统提示词已保存')
  } catch (e) { ElMessage.error(e.message || '保存失败') } finally { savingPrompt.value = false }
}

async function resetPrompt (scene) {
  try {
    await ElMessageBox.confirm('恢复该场景的内置提示词模板？当前自定义内容将被清空。', '确认恢复', { type: 'warning' })
    await apiSavePrompt(scene, '')
    ElMessage.success('已恢复内置模板')
  } catch (e) { if (e !== 'cancel') ElMessage.error(e.message || '恢复失败') }
}

watch(activeScene, syncDraft)
watch(prompts, syncDraft, { deep: true })
onMounted(async () => { await load(); await loadPrompts(); syncDraft() })
</script>

<style scoped>
.llm-settings .rule-desc { margin-left: 10px; color: var(--text-secondary, #909399); font-size: 12px; }
.prompt-meta { display: flex; align-items: center; gap: 10px; margin-bottom: 8px; }
.prompt-editor :deep(textarea) { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px; line-height: 1.6; }
</style>
