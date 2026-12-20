import assert from 'node:assert/strict'
import test, { beforeEach } from 'node:test'
import { useLessonSearch } from './useLessonSearch.js'
import { useCourse } from './useCourse.js'
import { useAnalysisWorkspace, clearAnalysisDrafts } from './useAnalysisWorkspace.js'
import { clearAuthToken, setAuthToken } from './api.js'

const item = { id: 7, filename: 'sample.mp4' }
const json = (data) => Response.json({ code: 0, message: 'success', data })
const deferred = () => {
  let resolve
  const promise = new Promise((done) => {
    resolve = done
  })
  return { promise, resolve }
}

beforeEach(() => {
  const storage = new Map()
  globalThis.localStorage = {
    getItem: (key) => storage.get(key) ?? null,
    setItem: (key, value) => storage.set(key, value),
    removeItem: (key) => storage.delete(key),
  }
  setAuthToken('token')
})

function setup(notes = false) {
  const starts = []
  const taskStreams = { has: () => false, start: (...args) => starts.push(args) }
  const workspace = useAnalysisWorkspace({ notes, taskStreams, showMessage() {} })
  return { ...workspace, starts, taskStreams }
}

test('legacy drafts are scoped and a retired mode cannot start a new task', async () => {
  localStorage.setItem('user', JSON.stringify({ id: 41 }))
  localStorage.setItem('dovideo:goal::41:7', '我的草稿')
  localStorage.setItem('dovideo:goal::42:7', '另一位用户')
  localStorage.setItem('frameisle:mode::41:7', 'REVIEW')
  const workspace = setup()
  globalThis.fetch = async () => assert.fail('a retired mode should not be requested')
  await workspace.openAgent(item)
  assert.equal(workspace.report.value.goal, '')
  assert.equal(localStorage.getItem('frameisle:goal::41:7'), '我的草稿')
  assert.equal(localStorage.getItem('dovideo:goal::41:7'), null)
  clearAnalysisDrafts(item.id)
  assert.equal(localStorage.getItem('frameisle:goal::41:7'), null)
  assert.equal(localStorage.getItem('dovideo:goal::42:7'), '另一位用户')
})

test('late history cannot replace a new submission and old metadata is cleared', async () => {
  const history = deferred()
  globalThis.fetch = async (url) =>
    url.startsWith('/analysis/analysis-status') ? history.promise : json(null)
  const w = setup(true)
  const opening = w.openAgent(item)
  w.report.value.plan = { tasks: ['old plan'] }
  w.report.value.evaluation = { criticPassed: true }
  await w.submitAgent()
  history.resolve(json({ state: 'COMPLETED', result: 'old result' }))
  await opening
  assert.equal(w.report.value.loading, true)
  assert.equal(w.report.value.content, '')
  assert.equal(w.report.value.evaluation, null)
  assert.equal(w.report.value.plan, null)
  assert.equal(w.starts.length, 1)
})

test('logout during submission cannot restart task streams', async () => {
  const submission = deferred()
  globalThis.fetch = () => submission.promise
  const w = setup()
  await w.openAgent(item)
  const submitting = w.submitAgent('问题')
  clearAuthToken()
  w.resetWorkspace()
  submission.resolve(json(null))
  await submitting
  assert.equal(w.starts.length, 0)
  assert.equal(w.report.value.mediaId, null)
})

test('terminal event errors release the report for retries', async () => {
  globalThis.fetch = async () => json(null)
  const w = setup()
  await w.openAgent(item)
  await w.submitAgent('问题')
  w.starts[0][5](new Error('没有权限读取任务'), 1, true)
  assert.equal(w.report.value.loading, false)
  assert.equal(w.report.value.error, '没有权限读取任务')
})

test('notes and course questions can finish in either order', async () => {
  const qa = setup(),
    notes = setup(true)
  globalThis.fetch = async (url) =>
    url.includes('analysis-status') ? json({ state: 'NOT_STARTED' }) : json(null)
  await Promise.all([qa.openAgent(item), notes.openAgent(item)])
  await Promise.all([qa.submitAgent('问题'), notes.submitAgent()])
  assert.match(qa.starts[0][3], /mode=GENERAL/)
  assert.match(notes.starts[0][3], /mode=LEARNING/)
  notes.starts[0][4]({ state: 'COMPLETED', result: 'notes' })
  qa.starts[0][4]({ state: 'COMPLETED', result: 'answer' })
  assert.equal(notes.report.value.content, 'notes')
  assert.equal(qa.report.value.content, 'answer')
})

test('leaving releases the search and drops late results', async () => {
  const evidence = deferred()
  globalThis.fetch = () => evidence.promise
  const search = useLessonSearch(item.id)
  const searching = search.locate('queue')
  search.reset()
  assert.equal(search.pending.value, '')
  evidence.resolve(json([{ snippet: 'late result' }]))
  await searching
  assert.deepEqual(search.hits.value, [])
})

test('an auth session change discards old evidence even without a workspace reset', async () => {
  const evidence = deferred()
  globalThis.fetch = () => evidence.promise
  const search = useLessonSearch(item.id)
  const searching = search.locate('queue')
  setAuthToken('new-session')
  search.hits.value = [{ snippet: 'new session result' }]
  evidence.resolve(json([{ snippet: 'old session result' }]))
  await searching
  assert.deepEqual(search.hits.value, [{ snippet: 'new session result' }])
})

test('switching courses while transcription is submitted keeps its background stream', async () => {
  const submission = deferred(),
    started = deferred()
  globalThis.fetch = async (url) => {
    if (url.startsWith('/analysis/transcribe?')) {
      started.resolve()
      return submission.promise
    }
    return json({ state: 'NOT_STARTED', ready: false })
  }
  const { taskStreams, starts } = setup()
  const course = useCourse(item.id, taskStreams)
  const task = course.prepare()
  await started.promise
  course.dispose()
  submission.resolve(new Response('', { status: 202 }))
  await task
  assert.equal(starts.length, 1)
  assert.equal(starts[0][0], 7)
  assert.equal(starts[0][1], 'text')
})
test('a restored course reads segments without triggering preparation', async () => {
  const calls = []
  globalThis.fetch = async (url) => {
    calls.push(url)
    return json({ ready: true, segments: [], warning: '' })
  }
  const lesson = useCourse(item.id, setup().taskStreams)
  await lesson.prepare()
  assert.deepEqual(calls, ['/analysis/transcript-segments?id=7'])
  assert.equal(lesson.ready.value, true)
})
test('late follow-up cannot overwrite a revision and failure retains the previous report', async () => {
  const answer = deferred()
  globalThis.fetch = async (url) => {
    if (url.startsWith('/analysis/follow-up')) return answer.promise
    if (url.startsWith('/analysis/analysis-status'))
      return json({ state: 'COMPLETED', result: 'old report' })
    return json(null)
  }
  const w = setup(true)
  await w.openAgent(item)
  const asking = w.submitFollowUp('old plan question')
  w.report.value.planDraft = ['new task']
  await w.rerunWithPlan()
  answer.resolve(json('late old answer'))
  await asking
  assert.equal(w.report.value.content, 'old report')
  assert.equal(w.report.value.loading, true)
  assert.equal(w.report.value.followUpLoading, false)
  w.starts[0][4]({ state: 'FAILED', message: '重跑失败', result: 'old report' })
  assert.equal(w.report.value.error, '重跑失败')
  assert.equal(w.report.value.content, 'old report')
})

test('image input accepts only a single file and switching questions clears transient context', async () => {
  const image = new File(['pixels'], 'note.png', { type: 'image/png' })
  const search = useLessonSearch(item.id)
  search.attach([image, image])
  assert.match(search.error.value, /一张/)
  assert.equal(search.image.value, null)
  search.attach([image])
  const calls = []
  globalThis.fetch = async (url, opts) => {
    calls.push([url, opts.body])
    if (url.includes('image-search'))
      return json({ status: 'MATCHED', results: [{ startMs: 5000 }], questionContext: '本次题干' })
    return json('本次答复')
  }
  await search.locate('第二条')
  assert.equal(calls[0][1].get('mediaId'), '7')
  assert.equal(calls[0][1].get('instruction'), '第二条')
  assert.equal(calls[0][1].getAll('image').length, 1)
  await search.expand({ ...search.hits.value[0], quote: '逐字证据' })
  await search.followUp('帮我解这道题')
  assert.equal(calls.length, 2)
  assert.equal(calls[1][0], '/analysis/follow-up')
  assert.equal(JSON.parse(calls[1][1]).questionContext, '本次题干')
  assert.match(search.answer.value, /本次答复/)
  search.attach([image])
  assert.equal(search.answer.value, '')
  assert.equal(search.questionContext.value, '')
  assert.deepEqual(search.hits.value, [])
  search.reset()
})
test('replacing an image while waiting discards its late reply', async () => {
  const pending = deferred()
  const search = useLessonSearch(item.id)
  const image = new File(['pixels'], 'note.png', { type: 'image/png' })
  globalThis.fetch = () => pending.promise
  search.attach([image])
  const locating = search.locate('')
  search.attach([image])
  pending.resolve(json({ results: [{}], questionContext: 'expired' }))
  await locating
  assert.equal(search.questionContext.value, '')
  assert.deepEqual(search.hits.value, [])
  search.reset()
})
