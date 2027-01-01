<template>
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
              @click="$emit('select', tpl)"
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
              @click="$emit('select', tpl)"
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
              @click="$emit('select', tpl)"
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
              @click="$emit('select', tpl)"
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

</template>

<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { useEventTemplates } from '@/composables/events/dialogs/useEventTemplates'
import type { TemplateItem } from '@/types/event'
import '@/styles/events-dialogs.css'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; select: [TemplateItem] }>()

const {
  templatePresets, activePresetId, activePreset, activeTemplates,
  runningTemplates, jumpingTemplates, throwingTemplates, relayTemplates,
  editablePreset, templateCategory, newTemplate,
  onPresetChange, saveCurrentAsPreset, deleteCurrentPreset,
  updateCurrentPreset, restoreCurrentPreset, addTemplateItem, removeTemplateItem,
  openTemplateDialog
} = useEventTemplates()

const templateDialogVisible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
})

onMounted(openTemplateDialog)
</script>
