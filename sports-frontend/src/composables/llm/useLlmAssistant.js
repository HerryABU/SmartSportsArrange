import { ref } from 'vue'
import { apiBase } from '@/utils/base'

/**
 * 大语言模型流式助手：SSE 增量渲染 + Excel 上传 + Markdown 转 Word。
 * JWT 仅走 HttpOnly Cookie，写请求必须带 X-Requested-With。
 */
export function useLlmAssistant () {
  const status = ref(null)
  const prompts = ref(null)
  const output = ref('')
  const streaming = ref(false)
  const error = ref('')
  let controller = null

  async function loadStatus () {
    try {
      const res = await fetch(apiBase() + '/llm/status', {
        credentials: 'include', headers: { 'X-Requested-With': 'XMLHttpRequest' }
      })
      if (res.ok) status.value = (await res.json())?.data || null
    } catch (e) { error.value = String(e) }
    return status.value
  }

  async function loadPrompts () {
    try {
      const res = await fetch(apiBase() + '/llm/prompts', {
        credentials: 'include', headers: { 'X-Requested-With': 'XMLHttpRequest' }
      })
      if (res.ok) prompts.value = (await res.json())?.data || null
    } catch (e) { error.value = String(e) }
    return prompts.value
  }

  async function saveConfig (body) {
    const res = await fetch(apiBase() + '/llm/config', {
      method: 'PUT', credentials: 'include',
      headers: { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest' },
      body: JSON.stringify(body)
    })
    const json = await res.json()
    if (!res.ok) throw new Error(json?.message || '保存失败')
    status.value = json.data
    return json.data
  }

  async function savePrompt (scene, prompt) {
    const res = await fetch(apiBase() + `/llm/prompts/${encodeURIComponent(scene)}`, {
      method: 'PUT', credentials: 'include',
      headers: { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest' },
      body: JSON.stringify({ prompt })
    })
    const json = await res.json()
    if (!res.ok) throw new Error(json?.message || '保存失败')
    await loadPrompts()
    return json.data
  }

  function abort () {
    if (controller) controller.abort()
    controller = null
    streaming.value = false
  }

  /** 流式请求；onDelta 可选，用于逐块渲染 */
  async function stream ({ scene = 'general', question, extraContext = '', excel = null }, onDelta) {
    abort()
    output.value = ''
    error.value = ''
    streaming.value = true
    controller = new AbortController()
    const form = new FormData()
    form.append('scene', scene)
    form.append('question', question || '')
    if (extraContext) form.append('extraContext', extraContext)
    if (excel) form.append('excel', excel)
    try {
      const res = await fetch(apiBase() + '/llm/assist', {
        method: 'POST', credentials: 'include', signal: controller.signal,
        headers: { 'X-Requested-With': 'XMLHttpRequest' }, body: form
      })
      if (!res.ok || !res.body) {
        let msg = '模型请求失败（HTTP ' + res.status + '）'
        try { msg = (await res.json())?.message || msg } catch (e) { /* 忽略 */ }
        throw new Error(msg)
      }
      const reader = res.body.getReader()
      const decoder = new TextDecoder('utf-8')
      let buffer = ''
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        const parts = buffer.split('\n\n')
        buffer = parts.pop() || ''
        for (const part of parts) {
          const line = part.split('\n').find(l => l.startsWith('data:'))
          if (!line) continue
          let payload
          try { payload = JSON.parse(line.slice(5).trim()) } catch (e) { continue }
          if (payload.event === 'error') throw new Error(payload.message || '模型输出异常')
          if (payload.delta) {
            output.value += payload.delta
            if (onDelta) onDelta(payload.delta)
          }
        }
      }
      if (!output.value) throw new Error('模型未返回内容，请检查模型服务是否可用')
      return output.value
    } catch (e) {
      if (e.name !== 'AbortError') error.value = e.message || String(e)
      throw e
    } finally {
      streaming.value = false
      controller = null
    }
  }

  /** Markdown 转 Word 下载 */
  async function downloadWord (markdown, title) {
    const res = await fetch(apiBase() + '/llm/markdown-to-word', {
      method: 'POST', credentials: 'include',
      headers: { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest' },
      body: JSON.stringify({ markdown, title })
    })
    if (!res.ok) throw new Error('Word 导出失败（HTTP ' + res.status + '）')
    const blob = await res.blob()
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = (title || 'AI辅助文档') + '.docx'
    document.body.appendChild(a)
    a.click()
    a.remove()
    URL.revokeObjectURL(url)
  }

  return { status, prompts, output, streaming, error, loadStatus, loadPrompts, saveConfig, savePrompt, stream, abort, downloadWord }
}
