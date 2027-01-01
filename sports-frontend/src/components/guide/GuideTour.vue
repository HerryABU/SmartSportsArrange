<template>
  <Teleport to="body">
    <div v-if="visible" class="gt-layer" :class="{ 'gt-mobile': isMobile }">
      <!-- 四块遮罩围出高亮区域（高亮区本身可点击） -->
      <div class="gt-shade" :style="shade.top"></div>
      <div class="gt-shade" :style="shade.bottom"></div>
      <div class="gt-shade" :style="shade.left"></div>
      <div class="gt-shade" :style="shade.right"></div>
      <div class="gt-spot" :style="spot"></div>

      <div ref="tipRef" class="gt-tip" :style="tip">
        <div class="gt-head">
          <span class="gt-count">第 {{ index + 1 }} / {{ steps.length }} 步</span>
          <button class="gt-close" aria-label="关闭引导" @click="close">✕</button>
        </div>
        <div class="gt-title">{{ current.title }}</div>
        <div class="gt-desc">{{ current.desc }}</div>
        <div v-if="!found" class="gt-warn">当前页面未找到目标按钮，请确认已登录对应角色。</div>
        <div class="gt-foot">
          <button class="gt-btn gt-skip" @click="close">跳过</button>
          <span class="gt-grow"></span>
          <button v-if="index > 0" class="gt-btn" @click="prev">上一步</button>
          <button class="gt-btn gt-next" @click="next">{{ index === steps.length - 1 ? '完成' : '下一步 →' }}</button>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<script setup>
import { ref, computed, watch, nextTick, onBeforeUnmount } from 'vue'
import { useRouter, useRoute } from 'vue-router'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  steps: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:modelValue', 'finish'])

const router = useRouter()
const route = useRoute()
const visible = ref(props.modelValue)
const index = ref(0)
const found = ref(true)
const isMobile = ref(window.innerWidth <= 768)
const tipRef = ref(null)
const rect = ref({ left: 0, top: 0, width: 0, height: 0 })

const current = computed(() => props.steps[index.value] || { title: '', desc: '' })
const pad = 6

const shade = computed(() => {
  const r = rect.value
  const t = Math.max(0, r.top - pad)
  const b = Math.min(window.innerHeight, r.top + r.height + pad)
  const l = Math.max(0, r.left - pad)
  const rr = Math.min(window.innerWidth, r.left + r.width + pad)
  return {
    top: { left: '0px', top: '0px', width: '100%', height: `${t}px` },
    bottom: { left: '0px', top: `${b}px`, width: '100%', bottom: '0px' },
    left: { left: '0px', top: `${t}px`, width: `${l}px`, height: `${b - t}px` },
    right: { left: `${rr}px`, top: `${t}px`, right: '0px', height: `${b - t}px` }
  }
})
const spot = computed(() => {
  const r = rect.value
  return {
    left: `${Math.max(0, r.left - pad)}px`,
    top: `${Math.max(0, r.top - pad)}px`,
    width: `${Math.min(window.innerWidth, r.width + pad * 2)}px`,
    height: `${Math.min(window.innerHeight, r.height + pad * 2)}px`
  }
})
const tip = computed(() => {
  if (isMobile.value) return { left: '12px', right: '12px', bottom: '12px', top: 'auto', width: 'auto' }
  const r = rect.value
  const w = 420
  const h = tipRef.value?.offsetHeight || 210
  const left = Math.max(12, Math.min(window.innerWidth - w - 12, r.left + r.width / 2 - w / 2))
  const below = r.top + r.height + 14 + h < window.innerHeight
  const top = below ? r.top + r.height + 14 : Math.max(12, r.top - h - 14)
  return { left: `${left}px`, top: `${top}px`, width: `${w}px` }
})

watch(() => props.modelValue, (v) => {
  visible.value = v
  if (v) { index.value = 0; activate() }
})
watch(visible, (v) => { if (v !== props.modelValue) emit('update:modelValue', v) })
watch(index, () => activate())
window.addEventListener('resize', onResize)
window.addEventListener('scroll', measure, true)
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  window.removeEventListener('scroll', measure, true)
  document.body.classList.remove('gt-body-lock')
})

function onResize () {
  isMobile.value = window.innerWidth <= 768
  measure()
}

function measure () {
  if (!visible.value) return
  const step = current.value
  const el = step.target ? document.querySelector(step.target) : null
  if (!el) return
  const r = el.getBoundingClientRect()
  rect.value = { left: r.left, top: r.top, width: r.width, height: r.height }
}

async function activate () {
  if (!visible.value) return
  const step = current.value
  document.body.classList.add('gt-body-lock')
  if (step.to && route.fullPath !== step.to) {
    try { await router.push(step.to) } catch (e) { console.warn('引导跳转失败', e) }
  }
  await nextTick()
  let el = step.target ? document.querySelector(step.target) : null
  for (let i = 0; i < 40 && !el; i++) {
    await new Promise(resolve => setTimeout(resolve, 50))
    el = step.target ? document.querySelector(step.target) : null
  }
  found.value = !!el
  if (el) {
    try { el.scrollIntoView({ block: 'center', behavior: 'smooth' }) } catch (e) {}
    await new Promise(resolve => setTimeout(resolve, 220))
    measure()
  } else {
    rect.value = { left: window.innerWidth / 2 - 100, top: window.innerHeight / 2 - 30, width: 200, height: 60 }
  }
  await nextTick()
  measure()
}

function prev () { if (index.value > 0) index.value-- }
function next () {
  if (index.value >= props.steps.length - 1) { close(); emit('finish'); return }
  index.value++
}
function close () {
  visible.value = false
  document.body.classList.remove('gt-body-lock')
}
</script>

<style scoped>
.gt-layer { position: fixed; inset: 0; z-index: 100000; font-family: inherit; }
.gt-shade { position: fixed; background: rgba(8, 15, 30, .68); transition: all .18s ease; }
.gt-spot {
  position: fixed; border-radius: 10px; pointer-events: none; transition: all .18s ease;
  box-shadow: 0 0 0 2px #60a5fa, 0 0 0 9px rgba(59, 130, 246, .26), 0 8px 30px rgba(0, 0, 0, .35);
  background: rgba(96, 165, 250, .08);
}
.gt-tip {
  position: fixed; z-index: 100001; box-sizing: border-box;
  padding: 16px 18px 14px; border-radius: 14px;
  background: var(--bg-card, #fff); color: var(--text-primary, #1e293b);
  border: 1px solid var(--border-light, #e2e8f0);
  box-shadow: 0 18px 60px rgba(2, 6, 23, .38);
  transition: top .18s ease, left .18s ease;
}
.gt-head { display: flex; align-items: center; justify-content: space-between; }
.gt-count {
  font-size: 12px; font-weight: 700; letter-spacing: .3px;
  color: var(--accent-blue-text, #2563eb);
}
.gt-close {
  border: 0; background: transparent; cursor: pointer; font-size: 15px;
  color: var(--text-muted, #94a3b8); padding: 2px 4px;
}
.gt-close:hover { color: var(--text-primary, #1e293b); }
.gt-title { font-size: 16px; font-weight: 700; margin-top: 8px; line-height: 1.4; }
.gt-desc { font-size: 12.5px; color: var(--text-secondary, #64748b); line-height: 1.7; margin-top: 6px; }
.gt-warn {
  margin-top: 8px; font-size: 12px; color: #b45309;
  background: var(--tint-warning, #fef3c7); border-radius: 6px; padding: 5px 8px;
}
.gt-foot { display: flex; align-items: center; gap: 8px; margin-top: 14px; }
.gt-grow { flex: 1; }
.gt-btn {
  border: 1px solid var(--border-strong, #cbd5e1); background: var(--bg-elevated, #fff);
  color: var(--text-primary, #1e293b); border-radius: 7px; padding: 6px 12px;
  font-size: 12.5px; cursor: pointer; line-height: 1.4;
}
.gt-btn:hover { border-color: #60a5fa; }
.gt-skip { color: var(--text-muted, #94a3b8); border-color: transparent; background: transparent; }
.gt-next {
  border-color: transparent; color: #fff; font-weight: 600;
  background: linear-gradient(135deg, #3b82f6, #4f46e5);
}
.gt-next:hover { filter: brightness(1.08); }
.gt-mobile .gt-tip { padding: 12px 14px; }
.gt-mobile .gt-title { font-size: 15px; }
</style>

<style>
body.gt-body-lock { overflow: hidden; }
</style>
