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
import pkg from '../../package.json'

/**
 * 全局页脚：版本号唯一来源 = sports-frontend/package.json。
 * 与 pom.xml / README / start 脚本同版本号，构建时随前端一起打进 jar，
 * 因此部署后看页面底部即可确认实际运行的是哪个版本（无需登录、无需翻设置页）。
 */
const version = pkg.version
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
