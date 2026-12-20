import { ref, shallowRef } from 'vue'
import { apiRequest, captureAuthSession } from './api.js'
import { askQuestion } from './useAnalysisWorkspace.js'

export function useLessonSearch(id) {
  const image = shallowRef(null),
    preview = ref(''),
    questionContext = ref('')
  const hits = ref([]),
    message = ref(''),
    error = ref(''),
    answer = ref(''),
    pending = ref('')
  let request
  function reset() {
    request?.abort()
    request = null
    if (preview.value) URL.revokeObjectURL(preview.value)
    image.value = null
    questionContext.value =
      preview.value =
      answer.value =
      message.value =
      error.value =
      pending.value =
        ''
    hits.value = []
  }
  function attach(files) {
    reset()
    const file = files[0]
    if (files.length !== 1) error.value = '一次只能使用一张图片'
    else if (!['image/jpeg', 'image/png'].includes(file.type) || !file.size)
      error.value = '请使用 PNG 或 JPEG 图片'
    else if (file.size > 10 * 1024 * 1024) error.value = '图片不能超过 10 MB'
    else {
      image.value = file
      preview.value = URL.createObjectURL(file)
    }
  }
  async function run(label, action) {
    if (pending.value) return false
    const valid = captureAuthSession()
    const controller = new AbortController()
    request = controller
    pending.value = label
    error.value = ''
    try {
      const apply = await action(controller.signal)
      if (!valid() || request !== controller) return false
      apply()
      return true
    } catch (err) {
      if (valid() && request === controller) error.value = err.message || '请求未完成，请重试'
      return false
    } finally {
      if (request === controller) pending.value = ''
    }
  }
  function locate(input) {
    const query = input.trim(),
      file = image.value
    if (pending.value || (!file && !query)) return false
    hits.value = []
    answer.value = message.value = questionContext.value = ''
    return run(file ? '正在识别图片并查找讲解…' : '正在查找原文…', async (signal) => {
      let path = '/analysis/image-search'
      const options = { signal, timeoutMs: 120000 }
      if (file) {
        const body = new FormData()
        body.set('mediaId', id)
        body.set('image', file)
        body.set('instruction', query)
        Object.assign(options, { method: 'POST', body })
      } else path = '/analysis/evidence-search?' + new URLSearchParams({ id, query })
      const res = await apiRequest(path, options)
      if (!res.ok) throw new Error(await res.text())
      const data = await res.json()
      return () => {
        if (!file) {
          hits.value = data
          if (!data.length) message.value = '本节课的现有片段里没有找到相关原文。'
        } else {
          hits.value = data.results
          message.value = data.message
          questionContext.value = data.questionContext || ''
        }
      }
    })
  }
  function followUp(input) {
    const question = input.trim()
    if (!question || !questionContext.value) return false
    return run('正在结合题目回答…', async (signal) => {
      const result = await askQuestion(
        { id, question, questionContext: questionContext.value },
        signal,
      )
      return () => {
        answer.value += `\n\n## ${question}\n\n${result}`
      }
    })
  }
  async function expand(hit) {
    if (hit.quote || hit.expanded || hit.fetching) return
    hit.fetching = true
    const current = captureAuthSession()
    try {
      const res = await apiRequest(
        '/analysis/evidence-detail?' + new URLSearchParams({ id, startMs: hit.startMs }),
      )
      if (!res.ok) return
      const detail = await res.json()
      if (current() && hits.value.includes(hit))
        hit.expanded = [detail.transcript, ...(detail.ocrTexts || [])].filter(Boolean).join('\n')
    } catch {
      /* 原始摘要仍可使用 */
    } finally {
      hit.fetching = false
    }
  }
  return {
    preview,
    image,
    hits,
    message,
    error,
    answer,
    questionContext,
    pending,
    attach,
    reset,
    locate,
    followUp,
    expand,
  }
}
