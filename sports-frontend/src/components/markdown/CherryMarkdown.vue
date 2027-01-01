<template>
  <div ref="hostRef" class="cherry-host" :data-theme="isDark ? 'dark' : 'light'"></div>
</template>

<script setup>
/**
 * Cherry Markdown 只读渲染容器（腾讯开源 cherry-markdown + mermaid 代码块插件）。
 * - 懒加载：只有打开文档页面时才加载 Cherry / mermaid 的大体积分包，不拖慢主应用。
 * - 明暗主题：跟随 <html>.dark，主题切换后重建实例（mermaid 图重绘为对应主题）。
 * - 文档源为 Markdown（含 ```mermaid 代码块），改文档只改 .md 文件。
 */
import { ref, watch, onMounted, onBeforeUnmount } from 'vue'

const props = defineProps({
  /** Markdown 原文 */
  source: { type: String, default: '' }
})
const emit = defineEmits(['ready'])

const hostRef = ref(null)
const isDark = ref(false)

let libsPromise = null
let cherry = null
let themeObserver = null
let mountToken = 0
let uid = 0

/** 懒加载依赖：Cherry 核心构建 + mermaid + 仅渲染样式 */
function loadLibs () {
  if (!libsPromise) {
    libsPromise = Promise.all([
      import('cherry-markdown/dist/cherry-markdown.core.esm.js'),
      import('mermaid'),
      import('cherry-markdown/dist/cherry-markdown.markdown.css')
    ])
  }
  return libsPromise
}

function destroyInstance () {
  if (cherry) {
    try { cherry.destroy() } catch (e) { /* 实例已卸载时忽略 */ }
    cherry = null
  }
  if (hostRef.value) hostRef.value.innerHTML = ''
}

async function mountDoc () {
  const token = ++mountToken
  const host = hostRef.value
  if (!host) return
  let libs
  try {
    libs = await loadLibs()
  } catch (e) {
    console.error('[CherryMarkdown] 依赖加载失败', e)
    emit('ready', { ok: false, error: e })
    return
  }
  if (token !== mountToken) return
  const [{ default: Cherry, MermaidPlugin }, { default: mermaid }] = libs
  destroyInstance()
  const holder = document.createElement('div')
  holder.id = 'cherry-doc-' + (++uid)
  host.appendChild(holder)

  const dark = isDark.value
  const mermaidPlugin = new MermaidPlugin({
    mermaid,
    theme: dark ? 'dark' : 'default',
    fontFamily: 'inherit',
    themeCSS: '.label foreignObject { font-size: 92%; overflow: visible; } .label { font-family: inherit; }'
  })

  cherry = new Cherry({
    id: holder.id,
    value: props.source,
    editor: { defaultModel: 'previewOnly' },
    toolbars: { toolbar: [] },
    themeSettings: {
      mainTheme: dark ? 'dark' : 'default',
      codeBlockTheme: dark ? 'dark' : 'light'
    },
    engine: {
      syntax: {
        codeBlock: {
          copyCode: false,
          editCode: false,
          changeLang: false,
          expandCode: false,
          customRenderer: { mermaid: mermaidPlugin }
        }
      }
    },
    callback: {
      afterInit: () => { if (token === mountToken) emit('ready', { ok: true }) },
      afterAsyncRender: () => { if (token === mountToken) emit('ready', { ok: true }) }
    }
  })
}

function startThemeObserver () {
  isDark.value = document.documentElement.classList.contains('dark')
  themeObserver = new MutationObserver(() => {
    const dark = document.documentElement.classList.contains('dark')
    if (dark === isDark.value) return
    isDark.value = dark
    // 主题切换：重建实例，让 mermaid 图也换成对应主题
    mountDoc()
  })
  themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] })
}

onMounted(() => {
  startThemeObserver()
  mountDoc()
})

watch(() => props.source, () => { mountDoc() })

onBeforeUnmount(() => {
  mountToken++
  if (themeObserver) { themeObserver.disconnect(); themeObserver = null }
  destroyInstance()
})
</script>

<style scoped>
.cherry-host {
  min-height: 80px;
  color: var(--text-secondary);
  font-size: 13.5px;
  line-height: 1.85;
}

/* Cherry 默认样式 → 应用主题变量（明暗通用） */
.cherry-host :deep(.cherry-markdown) {
  background: transparent;
  color: var(--text-secondary);
  font-family: inherit;
  font-size: 13.5px;
  line-height: 1.85;
  word-break: break-word;
}
.cherry-host :deep(.cherry-markdown h1),
.cherry-host :deep(.cherry-markdown h2),
.cherry-host :deep(.cherry-markdown h3),
.cherry-host :deep(.cherry-markdown h4) {
  color: var(--text-primary);
  border-bottom-color: var(--border-light);
  font-family: inherit;
}
.cherry-host :deep(.cherry-markdown h2) {
  margin: 4px 0 14px;
  padding-bottom: 8px;
  font-size: 19px;
  font-weight: 700;
  color: var(--text-primary);
  border-bottom: 1px solid var(--border-light);
  scroll-margin-top: 12px;
}
.cherry-host :deep(.cherry-markdown h3) {
  margin: 16px 0 8px;
  font-size: 15.5px;
}
.cherry-host :deep(.cherry-markdown p) { margin: 0 0 10px; }
.cherry-host :deep(.cherry-markdown ol),
.cherry-host :deep(.cherry-markdown ul) { padding-left: 22px; }
.cherry-host :deep(.cherry-markdown li) { margin-bottom: 5px; }
.cherry-host :deep(.cherry-markdown strong) { color: var(--text-primary); }
.cherry-host :deep(.cherry-markdown a) { color: var(--color-primary-dark); }
.cherry-host :deep(.cherry-markdown code) {
  background: rgba(59, 130, 246, .1);
  color: var(--color-primary-dark);
  border-radius: 5px;
  padding: 1px 6px;
  font-size: 12.5px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.cherry-host :deep(.cherry-markdown pre code),
.cherry-host :deep(.cherry-markdown .cherry-code-block) { font-size: 12.5px; }
.cherry-host :deep(.cherry-markdown blockquote) {
  border-left: 3px solid var(--color-info);
  background: var(--color-info-bg);
  color: var(--text-secondary);
  border-radius: 8px;
  padding: 8px 12px;
  margin: 10px 0;
}
.cherry-host :deep(.cherry-markdown blockquote p) { margin: 0 0 6px; }
.cherry-host :deep(.cherry-markdown blockquote p:last-child) { margin-bottom: 0; }
.cherry-host :deep(.cherry-markdown table) {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
  margin: 0 0 12px;
}
.cherry-host :deep(.cherry-markdown table th),
.cherry-host :deep(.cherry-markdown table td) {
  border: 1px solid var(--border-light);
  padding: 7px 10px;
  text-align: left;
  vertical-align: top;
  background: transparent;
  color: var(--text-secondary);
}
.cherry-host :deep(.cherry-markdown table th) {
  background: var(--bg-subtle);
  color: var(--text-primary);
  font-weight: 600;
}
.cherry-host :deep(.cherry-markdown tr:nth-child(2n)) { background: transparent; }

/* mermaid 图：自适应宽度、可横向滚动，不作为亮块破坏暗色模式 */
.cherry-host :deep(.cherry-markdown figure[data-type="mermaid"]),
.cherry-host :deep(.cherry-markdown .cherry-mermaid) {
  margin: 12px 0 16px;
  padding: 10px 6px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius-lg);
  background: var(--bg-card);
  overflow-x: auto;
  text-align: center;
  break-inside: avoid;
}
.cherry-host :deep(.cherry-markdown figure[data-type="mermaid"] svg) {
  max-width: 100%;
  height: auto;
}
/* 隐藏 Cherry 自带的 mermaid 源码/预览切换工具条（只读文档不需要） */
.cherry-host :deep(.cherry-mermaid-source-toolbar) { display: none !important; }

@media print {
  .cherry-host :deep(.cherry-markdown h2) { break-after: avoid; }
  .cherry-host :deep(.cherry-markdown figure[data-type="mermaid"]) { break-inside: avoid; }
}
</style>
