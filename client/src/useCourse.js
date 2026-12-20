import { ref } from 'vue'
import { apiRequest, captureAuthSession } from './api.js'

export function useCourse(id, streams) {
  const current = captureAuthSession()
  const playback = ref(''),
    playbackError = ref('')
  const ready = ref(false),
    segments = ref([]),
    warning = ref(''),
    progress = ref(''),
    failure = ref('')
  let disposed = false
  const active = () => !disposed && current()

  async function loadPlayback() {
    playbackError.value = ''
    try {
      const res = await apiRequest(`/media/playback?id=${id}`)
      const url = await res.text()
      if (!res.ok || !url) throw new Error(url || '视频暂时无法加载')
      if (active()) playback.value = url
    } catch (error) {
      if (active()) playbackError.value = error.message
    }
  }
  function playbackFailed() {
    playback.value = ''
    playbackError.value = '无法播放，请重新加载或检查视频编码。'
  }

  async function read(path) {
    const res = await apiRequest(`/analysis/${path}?id=${id}`)
    if (!res.ok) throw new Error(await res.text())
    return res.json()
  }
  function fail(message) {
    if (!active()) return
    progress.value = ''
    failure.value = message || '课程解析失败，请重试'
  }
  async function readTranscript() {
    const data = await read('transcript-segments')
    if (!active()) return false
    segments.value = data.segments
    warning.value = data.warning
    if (!data.ready) return false
    ready.value = true
    progress.value = ''
    return true
  }
  async function finish() {
    if (!active()) return
    try {
      if (!(await readTranscript())) fail('暂时没有可用的时间片段，请重试')
    } catch (error) {
      fail(error.message)
    }
  }
  function listen() {
    streams.start(
      id,
      'text',
      '',
      `/analysis/transcription-events?id=${id}`,
      async (status) => {
        if (!active()) return
        if (status.state === 'COMPLETED') return finish()
        if (status.state === 'FAILED') return fail(status.message)
        if (status.stage === 'RETRIEVAL') {
          progress.value = status.message
          await readTranscript().catch(() => {})
          return
        }
        progress.value = status.message || '正在准备课程…'
      },
      (error, attempt, terminal) => {
        if (!active()) return
        if (terminal) fail(error.message)
        else progress.value = `进度连接断开，正在重连（第 ${attempt} 次）`
      },
    )
  }
  async function prepare(retry = false) {
    if (progress.value || !active()) return
    progress.value = '正在读取课程…'
    failure.value = ''
    try {
      if (!retry && (await readTranscript())) return
      if (!active()) return
      const status = await read('transcription-status')
      if (!active()) return
      if (['QUEUED', 'PROCESSING'].includes(status.state)) {
        progress.value = status.message || '正在准备课程…'
        listen()
        return
      }
      if (status.state === 'FAILED' && !retry) return fail(status.message)
      progress.value = '正在准备课程…'
      const response = await apiRequest(`/analysis/transcribe?id=${id}`, { method: 'POST' })
      if (!response.ok) throw new Error(await response.text())
      if (!current()) return
      // 离开工作台不撤销已提交的解析。重新进入时以新页面的快照为准。
      if (response.status === 202) {
        if (active() || !streams.has(id, 'text')) listen()
      } else await finish()
    } catch (error) {
      fail(error.message)
    }
  }
  return {
    playback,
    playbackError,
    loadPlayback,
    playbackFailed,
    ready,
    segments,
    warning,
    progress,
    failure,
    prepare,
    dispose: () => {
      disposed = true
    },
  }
}
