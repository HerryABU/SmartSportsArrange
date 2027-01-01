<template>
  <div class="saas-tabs">
    <div v-for="e in entries" :key="e.key"
         class="saas-tab" :class="{ on: modelValue === e.key }"
         @click="$emit('update:modelValue', e.key)">
      <span class="tab-ico">{{ e.icon }}</span>
      <span class="tab-label">{{ e.label }}</span>
      <span class="tab-desc">{{ e.desc }}</span>
    </div>
  </div>
</template>

<script setup>
defineProps({ modelValue: { type: String, default: 'SERVER' } })
defineEmits(['update:modelValue'])

const entries = [
  { key: 'SERVER', icon: '🖥️', label: '服务器管理员', desc: '平台总览 · 租户审核' },
  { key: 'REGION', icon: '🌍', label: '地区管理员', desc: '下属单位 · 地区联赛' },
  { key: 'UNIT_ADMIN', icon: '🏫', label: '单位管理员', desc: '本单位运动会管理' },
  { key: 'MEMBER', icon: '👨‍🏫', label: '单位成员', desc: '老师 / 个人编排' }
]
</script>

<style scoped>
.saas-tabs { display: grid; grid-template-columns: repeat(2, 1fr); gap: 10px; margin-bottom: 22px; }
.saas-tab {
  display: flex; flex-direction: column; align-items: flex-start; gap: 2px;
  padding: 11px 12px; border-radius: 14px; border: 2px solid #e2e8f0;
  background: var(--bg-subtle); cursor: pointer; transition: all .2s;
}
.saas-tab:hover { border-color: #93c5fd; background: var(--tint-primary); }
.saas-tab.on {
  border-color: #3b82f6; background: var(--tint-primary);
  box-shadow: 0 2px 12px rgba(59,130,246,.18);
}
.tab-ico { font-size: 19px; line-height: 1.2; }
.tab-label { font-size: 13px; font-weight: 700; color: var(--text-primary); }
.tab-desc { font-size: 11px; color: var(--text-muted); }
@media (max-width: 480px) {
  .saas-tabs { gap: 8px; }
  .saas-tab { padding: 9px 10px; }
}
</style>
