<template>
  <div class="help-page">
    <div class="pg-head">
      <div class="pg-titles">
        <div class="pg-ico"><el-icon size="22"><Reading /></el-icon></div>
        <div>
          <h2 class="pg-title">系统使用说明书 <el-tag size="small" effect="dark" round>v{{ appVersion }}</el-tag></h2>
          <p class="pg-desc">从首次部署到成绩出榜，全流程操作指引（管理员 / 体育老师版）</p>
        </div>
      </div>
      <div class="pg-actions">
        <el-button :icon="Guide" @click="guideVisible = true">重新查看新手引导</el-button>
        <el-button :icon="Printer" @click="printDoc">打印 / 存为 PDF</el-button>
        <el-button type="primary" :icon="Top" @click="scrollTop">回到顶部</el-button>
      </div>
    </div>

    <el-row :gutter="16">
      <!-- 左侧锚点导航（目录由 Markdown 的二级标题自动生成） -->
      <el-col :xs="24" :sm="8" :md="6">
        <div class="help-nav">
          <div class="nav-title">目录</div>
          <el-input
            v-model="kw"
            size="small"
            clearable
            placeholder="搜索小节关键词"
            :prefix-icon="Search"
            class="nav-search"
          />
          <el-button v-if="kw" size="small" text class="nav-clear" @click="kw = ''">清空搜索</el-button>
          <a
            v-for="s in filteredSections"
            :key="s.id"
            class="nav-item"
            :class="{ on: activeId === s.id }"
            @click="scrollTo(s.id)"
          >{{ s.no ? s.no + '. ' : '' }}{{ s.title }}</a>
          <div v-if="kw && !filteredSections.length" class="nav-empty">
            没有匹配「{{ kw }}」的小节，试试「编排」「兼项」「导出」「AI」
          </div>
        </div>
      </el-col>

      <!-- 右侧内容：Markdown 源文件经 Cherry Markdown 渲染（含 mermaid 图） -->
      <el-col :xs="24" :sm="16" :md="18">
        <div ref="contentRef" class="help-content">
          <el-alert
            v-if="kw"
            type="info"
            :closable="false"
            show-icon
            class="search-tip"
            :title="`已按「${kw}」筛出 ${filteredSections.length} 个小节`"
          />
          <div class="help-doc">
            <CherryMarkdown ref="docRef" :source="manual" @ready="onDocReady" />
          </div>
        </div>
      </el-col>
    </el-row>

    <OnboardingGuide v-model="guideVisible" />
  </div>
</template>

<script setup>
import { ref, computed, watch, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { Reading, Top, Guide, Search, Printer } from '@element-plus/icons-vue'
import OnboardingGuide from '@/components/guide/OnboardingGuide.vue'
import CherryMarkdown from '@/components/markdown/CherryMarkdown.vue'
import pkg from '../../../../package.json'
import { fetchAppVersion } from '@/utils/appVersion'
import manual from '@/help/manual.md?raw'

/** 版本号与 AppFooter 同源：先内联版本，随后由后端运行版本覆盖 */
const appVersion = ref(pkg.version)
fetchAppVersion().then(v => { appVersion.value = v })

const guideVisible = ref(false)
const activeId = ref('')
const kw = ref('')
const contentRef = ref(null)
const docRef = ref(null)

/** 从 Markdown 源解析二级标题，生成目录与搜索索引（无需手工维护目录） */
function parseSections (md) {
  const list = []
  let cur = null
  for (const line of md.split(/\r?\n/)) {
    const m = /^##\s+(.+?)\s*$/.exec(line)
    if (m) {
      const raw = m[1].trim()
      const nm = /^(\d+)\.\s*(.+)$/.exec(raw)
      cur = {
        id: 'help-sec-' + list.length,
        no: nm ? nm[1] : '',
        title: nm ? nm[2] : raw,
        lines: [line]
      }
      list.push(cur)
    } else if (cur) {
      cur.lines.push(line)
    }
  }
  return list.map(s => ({
    id: s.id,
    no: s.no,
    title: s.title,
    text: (s.title + ' ' + s.lines.join('\n')).toLowerCase()
  }))
}
const sections = computed(() => parseSections(manual))

const filteredSections = computed(() => {
  const q = (kw.value || '').trim().toLowerCase()
  if (!q) return sections.value
  return sections.value.filter(s => s.text.includes(q))
})

/** 根据搜索词显隐各小节（按渲染后 DOM 的 h2 分组） */
function applyFilter () {
  const root = docRoot()
  if (!root) return
  const q = (kw.value || '').trim().toLowerCase()
  const matched = new Set(filteredSections.value.map(s => s.id))
  const children = Array.from(root.children)
  let idx = -1
  for (const el of children) {
    if (el.tagName === 'H2') idx++
    if (idx < 0) continue // 首个二级标题前的导语始终显示
    const sec = sections.value[idx]
    el.style.display = (!q || !sec || matched.has(sec.id)) ? '' : 'none'
  }
}

/** Cherry 渲染根节点（预览区域） */
function docRoot () {
  const host = contentRef.value
  if (!host) return null
  return host.querySelector('.cherry-markdown')
}

/** 渲染完成：给 h2 补锚点 id、建立滚动高亮观察器、应用当前搜索过滤 */
let observer = null
function onDocReady ({ ok } = {}) {
  if (!ok) return
  nextTick(() => {
    const root = docRoot()
    if (!root) return
    const h2s = Array.from(root.querySelectorAll('h2'))
    h2s.forEach((h, i) => { if (sections.value[i]) h.id = sections.value[i].id })
    if (!activeId.value && sections.value.length) activeId.value = sections.value[0].id
    applyFilter()
    observeSections(root)
  })
}

function observeSections (root) {
  if (observer) { observer.disconnect(); observer = null }
  if (typeof IntersectionObserver === 'undefined') return
  const h2s = Array.from(root.querySelectorAll('h2'))
  if (!h2s.length) return
  observer = new IntersectionObserver((entries) => {
    for (const e of entries) {
      if (e.isIntersecting && e.target.id) activeId.value = e.target.id
    }
  }, { rootMargin: '-10% 0px -75% 0px', threshold: 0 })
  h2s.forEach(el => observer.observe(el))
}

watch(kw, async () => {
  await nextTick()
  applyFilter()
  const q = (kw.value || '').trim()
  if (q && filteredSections.value.length) {
    activeId.value = filteredSections.value[0].id
  }
})

function scrollTo (id) {
  activeId.value = id
  const el = document.getElementById(id)
  if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' })
}
function scrollTop () {
  const c = contentRef.value
  if (c) c.scrollIntoView({ behavior: 'smooth', block: 'start' })
  window.scrollTo({ top: 0, behavior: 'smooth' })
}
function printDoc () {
  window.print()
}

onBeforeUnmount(() => { if (observer) { observer.disconnect(); observer = null } })
</script>

<style scoped>
.help-page { padding-bottom: 40px; }
.help-nav {
  position: sticky; top: 12px;
  background: var(--bg-card); border: 1px solid var(--border-light);
  border-radius: var(--radius-lg); padding: 12px 10px; max-height: calc(100vh - 100px); overflow-y: auto;
}
.nav-title { font-size: 12px; color: var(--text-muted); padding: 4px 10px 8px; letter-spacing: .5px; }
.nav-search { margin: 0 8px 6px; }
.nav-clear { padding: 0 8px 6px; }
.nav-empty { padding: 8px 12px; font-size: 12px; color: var(--text-muted); }
.search-tip { margin-bottom: 14px; }
.nav-item {
  display: block; padding: 8px 12px; border-radius: 8px; font-size: 13px;
  color: var(--text-secondary); cursor: pointer; transition: all .15s; text-decoration: none;
}
.nav-item:hover { background: rgba(59,130,246,.08); color: var(--text-primary); }
.nav-item.on { background: linear-gradient(135deg, rgba(59,130,246,.15), rgba(99,102,241,.12)); color: var(--color-primary-dark); font-weight: 600; }
.help-content { min-width: 0; }
.help-doc {
  background: var(--bg-card);
  border: 1px solid var(--border-light);
  border-radius: var(--radius-lg);
  padding: 18px 22px;
}

/* 打印 / 存 PDF：只留正文，导航与按钮全部隐藏 */
@media print {
  .help-nav, .pg-head .pg-actions, .search-tip { display: none !important; }
  .help-doc { border: none; padding: 0; background: transparent; }
}
</style>
