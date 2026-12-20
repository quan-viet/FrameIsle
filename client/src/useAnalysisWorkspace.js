import { computed, ref } from 'vue'
import { API_BASE, apiRequest, captureAuthSession } from './api.js'
const NOTE_GOAL = '生成结构化学习笔记，按章节提炼知识点，引用关键时间戳，并给出复习建议'
const STAGE_LABELS = {
  VIDEO_CONTEXT: '解析语音与画面',
  RETRIEVAL: '检索相关证据',
  PLANNER: '拆解分析任务',
  EXECUTOR: '生成结构化结果',
  CRITIC: '核验结论与证据',
}

// 课程问答和笔记各自持有一个实例。两者独立恢复，任务进度不会切换学生正在看的内容。
function initialReport() {
  return {
    mediaId: null,
    goal: '',
    content: '',
    loading: false,
    statusMessage: '',
    error: '',
    plan: null,
    trace: null,
    evaluation: null,
    editingPlan: false,
    planDraft: [],
    followUpLoading: false,
  }
}

export function useAnalysisWorkspace({ taskStreams, showMessage, notes = false }) {
  const mode = notes ? 'LEARNING' : 'GENERAL'
  const report = ref(initialReport())
  const traceStages = computed(() =>
    Object.entries(report.value.trace?.stageDurationMs || {}).map(([stage, duration]) => [
      STAGE_LABELS[stage] || stage,
      formatDuration(duration),
    ]),
  )
  let generation = 0,
    metaVersion = 0
  const capture = () => {
    const version = generation,
      session = captureAuthSession()
    return () => session() && version === generation
  }
  const params = () =>
    new URLSearchParams({ id: report.value.mediaId, goal: report.value.goal, mode })
  async function refreshMeta(includeEvaluation) {
    const valid = capture(),
      version = ++metaVersion
    const requests = ['agent-plan', 'agent-trace']
    if (includeEvaluation) requests.push('agent-evaluation')
    const query = params()
    const settled = await Promise.allSettled(
      requests.map((path) => apiRequest(`/analysis/${path}?${query}`)),
    )
    const [plan, trace, evaluation] = await Promise.all(settled.map(readSettledJson))
    if (!valid() || version !== metaVersion) return
    const r = report.value
    if (plan && !r.editingPlan) r.plan = plan
    if (trace) r.trace = trace
    if (evaluation) r.evaluation = evaluation
  }
  function update(status) {
    const r = report.value
    r.loading = ['QUEUED', 'PROCESSING'].includes(status.state)
    r.statusMessage = r.loading ? status.message || '正在整理课程内容…' : ''
    r.error = status.state === 'FAILED' ? status.message || '分析未完成，请重试' : ''
    if (status.result) r.content = status.result
    if (status.stage === 'PLAN_COMPLETED' || (!r.loading && r.content)) void refreshMeta(!r.loading)
  }
  function listen(runId) {
    const r = report.value,
      valid = capture()
    const query = params()
    if (runId) query.set('runId', runId)
    taskStreams.start(
      r.mediaId,
      'ai',
      mode + ':' + r.goal,
      `/analysis/analysis-events?${query}`,
      (status) => {
        if (valid()) update(status)
      },
      (error, attempt, terminal) => {
        if (!valid()) return
        if (terminal) update({ state: 'FAILED', message: error.message || '进度连接已断开' })
        else r.statusMessage = `连接断开，正在重连（第 ${attempt} 次）`
      },
    )
  }
  async function openAgent(item) {
    generation++
    const valid = capture()
    const legacyMode = loadDraft('mode', item.id, 'GENERAL')
    const oldGoal = loadDraft('goal', item.id, '')
    // 旧目标必须与同一模式配对。图片题干不属于可恢复的普通问答。
    const goal = notes
      ? loadDraft('notes', item.id, legacyMode === 'LEARNING' && oldGoal ? oldGoal : NOTE_GOAL)
      : legacyMode === 'GENERAL'
        ? oldGoal
        : ''
    report.value = { ...initialReport(), mediaId: item.id, goal }
    if (!goal) return
    try {
      const res = await apiRequest(`/analysis/analysis-status?${params()}`)
      if (!res.ok) throw new Error(await res.text())
      const status = await res.json()
      if (!valid()) return
      update(status)
      if (report.value.loading) listen(status.runId)
    } catch (error) {
      if (valid()) report.value.error = error.message || '上次分析状态加载失败'
    }
  }
  async function submitAgent(input, tasks = null) {
    const r = report.value
    const goal = (input || r.goal).trim()
    if (!goal || r.loading) return
    generation++
    const valid = capture()
    if (!tasks) {
      const previous = goal === r.goal ? r.content : ''
      Object.assign(r, initialReport(), { mediaId: r.mediaId, goal, content: previous })
      saveGoal(r.mediaId, goal, mode)
    }
    r.followUpLoading = false
    r.loading = true
    r.error = ''
    r.statusMessage = '正在提交…'
    try {
      const res = tasks
        ? await apiRequest(`/analysis/agent-revise?mode=${mode}`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ mediaId: r.mediaId, goal, correctedTasks: tasks }),
          })
        : await apiRequest(`/analysis/ai?${params()}`, { method: 'POST' })
      if (!res.ok && (tasks || res.status !== 409)) throw new Error(await res.text())
      if (!valid()) return
      if (tasks) {
        r.plan = { ...r.plan, tasks }
        r.trace = r.evaluation = null
        cancelPlanEdit()
      }
      r.statusMessage = '正在分析课程…'
      listen(res.headers?.get?.('X-Analysis-Run'))
    } catch (error) {
      if (valid()) update({ state: 'FAILED', message: error.message || '提交失败，请重试' })
    }
  }
  async function submitFollowUp(input) {
    const r = report.value
    const question = input.trim()
    if (!question || !r.content || r.followUpLoading || r.loading) return false
    const valid = capture()
    r.followUpLoading = true
    try {
      const answer = await askQuestion({ id: r.mediaId, question, goal: r.goal, mode })
      if (!valid()) return false
      r.content += `\n\n## 追问\n${question}\n\n${answer}`
      return true
    } catch (error) {
      if (valid()) showMessage(error.message, true)
      return false
    } finally {
      if (valid()) r.followUpLoading = false
    }
  }

  const startPlanEdit = () => {
    report.value.planDraft = [...(report.value.plan?.tasks || [])]
    report.value.editingPlan = true
  }
  const cancelPlanEdit = () => {
    report.value.planDraft = []
    report.value.editingPlan = false
  }
  function rerunWithPlan() {
    const tasks = report.value.planDraft.map((task) => task.trim()).filter(Boolean)
    if (!tasks.length || tasks.length > 5) {
      showMessage('请保留一至五个有效任务', true)
      return
    }
    return submitAgent(report.value.goal, tasks)
  }
  function resetWorkspace() {
    generation++
    report.value = initialReport()
  }
  return {
    report,
    traceStages,
    openAgent,
    submitAgent,
    submitFollowUp,
    startPlanEdit,
    cancelPlanEdit,
    rerunWithPlan,
    resetWorkspace,
  }
}
export async function askQuestion(body, signal) {
  const response = await apiRequest('/analysis/follow-up', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    timeoutMs: 130000,
    signal,
  })
  const answer = await response.text()
  if (!response.ok) throw new Error(answer || '提问失败，请重试')
  return answer
}
async function readSettledJson(result) {
  if (result.status !== 'fulfilled' || !result.value.ok) return null
  try {
    return await result.value.json()
  } catch (error) {
    console.warn('Agent metadata response is invalid', error)
    return null
  }
}
function formatDuration(value) {
  const milliseconds = Number(value) || 0
  if (milliseconds < 1000) return `${Math.round(milliseconds)} 毫秒`
  return `${(milliseconds / 1000).toFixed(milliseconds < 10_000 ? 1 : 0)} 秒`
}

function draftOwner() {
  try {
    return (
      encodeURIComponent(API_BASE) +
      ':' +
      (JSON.parse(localStorage.getItem('user') || '{}')?.id || 'guest')
    )
  } catch {
    return 'guest'
  }
}

function draftKey(kind, mediaId) {
  return `frameisle:${kind}:${draftOwner()}:${mediaId}`
}

// Read existing drafts once when upgrading, scoped to the same API, user and media.
function legacyDraftKey(kind, mediaId) {
  return `dovideo:${kind}:${draftOwner()}:${mediaId}`
}

function loadDraft(kind, mediaId, fallback) {
  let value
  try {
    const key = draftKey(kind, mediaId)
    value = localStorage.getItem(key)
    if (value === null) {
      const previous = legacyDraftKey(kind, mediaId)
      value = localStorage.getItem(previous)
      if (value) {
        localStorage.setItem(key, value)
        localStorage.removeItem(previous)
      }
    }
  } catch {
    // A failed write should not prevent using the draft we just read.
  }
  return value || fallback
}
function saveGoal(id, goal, mode) {
  try {
    if (mode === 'LEARNING') {
      localStorage.setItem(draftKey('notes', id), goal)
      return
    }
    if (loadDraft('mode', id, '') === 'LEARNING') {
      const previous = loadDraft('goal', id, '')
      if (previous) localStorage.setItem(draftKey('notes', id), previous)
    }
    localStorage.setItem(draftKey('goal', id), goal)
    localStorage.setItem(draftKey('mode', id), mode)
  } catch {
    /* 隐私浏览仍可在当前页面使用 */
  }
}
export function clearAnalysisDrafts(id) {
  try {
    for (const key of ['goal', 'mode', 'notes']) {
      localStorage.removeItem(draftKey(key, id))
      localStorage.removeItem(legacyDraftKey(key, id))
    }
  } catch {}
}
