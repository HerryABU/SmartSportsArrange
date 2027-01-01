<template>
  <footer class="app-footer">
    <span class="brand">SmartSportsArrange</span>
    <span class="sep">·</span>
    <span class="ver">v{{ version }}</span>
    <span class="sep lic-sep">·</span>
    <span class="lic">AGPL-3.0</span>
  </footer>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import pkg from '../../../package.json'
import { fetchAppVersion } from '@/utils/appVersion'

/**
 * 全局页脚：显示部署后**实际运行**的版本（后端 jar 清单版本）。
 * 先渲染构建时内联的 package.json，挂载后立刻用 /api/system/health 的真实版本覆盖，
 * 避免只升后端 pom 未重建前端时页脚停留在旧版本（3.0.3 踩过）。
 */
const version = ref(pkg.version)
onMounted(async () => { version.value = await fetchAppVersion() })
</script>

<style scoped>
.app-footer {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  height: 26px;
  font-size: 11.5px;
  line-height: 1;
  letter-spacing: .2px;
  color: var(--footer-text);
  background: var(--bg-page);
  border-top: 1px solid var(--border-light);
  user-select: none;
}
.app-footer .brand { font-weight: 600; }
.app-footer .ver { font-variant-numeric: tabular-nums; }
.app-footer .sep { opacity: .55; }

@media (max-width: 768px) {
  .app-footer { height: 24px; font-size: 11px; }
  /* 手机上只保留版本号，避免挤压内容区 */
  .app-footer .brand,
  .app-footer .lic,
  .app-footer .lic-sep { display: none; }
  .app-footer .sep { display: none; }
}
</style>
