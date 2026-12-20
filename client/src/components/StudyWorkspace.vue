<script setup>
import { ref, computed, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { useAnalysisWorkspace } from '../useAnalysisWorkspace.js'
import { useCourse } from '../useCourse.js'
import { useLessonSearch } from '../useLessonSearch.js'
import MarkdownContent from './MarkdownContent.vue'
import AgentDiagnostics from './AgentDiagnostics.vue'

const props = defineProps({
  course: { type: Object, required: true },
  taskStreams: { type: Object, required: true },
  showMessage: { type: Function, required: true },
})
defineEmits(['back'])
const { course, taskStreams, showMessage } = props
const player = ref(null),
  back = ref(null),
  imagePicker = ref(null),
  composer = ref(null),
  output = ref(null)
const lesson = useCourse(course.id, taskStreams)
const { playback, playbackError, ready, segments, warning, progress, failure } = lesson
const search = useLessonSearch(course.id)
const { image, preview, hits, message, error, answer, questionContext, pending } = search
const qa = useAnalysisWorkspace({ taskStreams, showMessage })
const notes = useAnalysisWorkspace({ taskStreams, showMessage, notes: true })
const view = ref('find')
const drafts = ref({ find: '', qa: '', notes: '' })
const input = computed({
  get: () => drafts.value[view.value],
  set: (value) => (drafts.value[view.value] = value),
})
const finding = computed(() => view.value === 'find')
const reportSession = computed(() => (view.value === 'notes' ? notes : qa))
const report = computed(() => reportSession.value.report.value)
const hasReport = (r) => !!(r.content || r.loading || r.error || r.followUpLoading)
const hasSearch = computed(
  () => !!(image.value || hits.value.length || error.value || message.value || pending.value),
)
const canFollow = computed(() => !finding.value && !!report.value.content)
const withImage = computed(() => finding.value && !!image.value)
const canLocate = computed(
  () => ready.value && !pending.value && (withImage.value || input.value.trim()),
)
const canAsk = computed(
  () =>
    ready.value &&
    input.value.trim() &&
    (withImage.value
      ? questionContext.value && !pending.value
      : !report.value.loading && !report.value.followUpLoading),
)
const hint = computed(() =>
  withImage.value
    ? questionContext.value
      ? '可追问这道题，或补充条件重新定位'
      : '题目可直接查找。笔记可写「老师在哪讲过第 2 条？」'
    : canFollow.value
      ? '继续追问，或输入新的问题'
      : '粘贴题图或笔记，也可以直接输入问题…',
)
const transcript = computed(() => segments.value.map((s) => s.transcript).join('\n\n'))
const exportMenu = ref(null)
const lastInstruction = ref('')
let pendingSeek
function seekVideo(seconds) {
  pendingSeek?.abort()
  const video = player.value
  if (!video || !Number.isFinite(seconds)) {
    showMessage('视频还未载入，请稍后再试')
    return
  }
  if (video.readyState === 0) {
    pendingSeek = new AbortController()
    video.addEventListener('loadedmetadata', () => seekVideo(seconds), {
      once: true,
      signal: pendingSeek.signal,
    })
    return
  }
  const end = Number.isFinite(video.duration) ? Math.max(0, video.duration - 0.1) : Infinity
  video.currentTime = Math.min(Math.max(0, seconds), end)
  video.play().catch(() => {})
  video.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
}
const seekEvidence = (event) => {
  const link = event.target.closest('a[href^="#video-t="]')
  if (!link) return
  event.preventDefault()
  seekVideo(Number(link.getAttribute('href').split('=')[1]))
}
function playHit(hit) {
  seekVideo(hit.startMs / 1000)
  void search.expand(hit)
}
const formatEvidenceTime = (timestampMs) => {
  const seconds = Math.max(0, Math.floor(Number(timestampMs) / 1000))
  const hours = Math.floor(seconds / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  const time = `${String(minutes).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`
  return hours ? `${String(hours).padStart(2, '0')}:${time}` : time
}

/** Clipboard API 在非 HTTPS 环境不可用，这里保留一条降级路径，避免“复制失败”变成死路。 */
const copyToClipboard = async (text) => {
  try {
    await navigator.clipboard.writeText(text)
    return true
  } catch {
    // 继续走下面的降级方案。
  }
  try {
    const scratch = document.createElement('textarea')
    scratch.value = text
    scratch.setAttribute('readonly', '')
    scratch.style.position = 'fixed'
    scratch.style.top = '0'
    scratch.style.opacity = '0'
    document.body.appendChild(scratch)
    scratch.select()
    const copied = document.execCommand('copy')
    document.body.removeChild(scratch)
    return copied
  } catch {
    return false
  }
}
async function copy(content) {
  if (await copyToClipboard(content)) showMessage('已复制')
  else showMessage('复制失败，请手动选中内容复制', true)
}
function download(content, suffix, ext) {
  exportMenu.value.open = false
  const link = document.createElement('a')
  link.download =
    course.filename.replace(/\.[^/.]+$/, '').replace(/[\\/:*?"<>|]/g, '_') +
    '-' +
    suffix +
    '.' +
    ext
  link.href = URL.createObjectURL(
    new Blob([content], {
      type: ext === 'md' ? 'text/markdown;charset=utf-8' : 'text/plain;charset=utf-8',
    }),
  )
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 0)
}
function switchView(target) {
  view.value = target
  if (output.value) output.value.scrollTop = 0
}
function attach(files) {
  if (!files?.length) return
  if (image.value || questionContext.value) drafts.value.find = ''
  else if (!finding.value) drafts.value.find = input.value
  switchView('find')
  lastInstruction.value = ''
  search.attach(files)
  composer.value?.focus()
}
function selectImage(event) {
  attach(event.target.files)
  event.target.value = ''
}
function paste(event) {
  if (event.clipboardData?.files?.length) {
    event.preventDefault()
    attach(event.clipboardData.files)
  }
}
function removeImage() {
  lastInstruction.value = ''
  search.reset()
  drafts.value.find = ''
  composer.value?.focus()
}
async function locate() {
  if (!canLocate.value) return
  const query =
    withImage.value && questionContext.value && !input.value.trim()
      ? lastInstruction.value
      : input.value
  if (!finding.value) {
    search.reset()
    drafts.value.find = query
  }
  switchView('find')
  const ok = await search.locate(query)
  if (ok && questionContext.value) {
    lastInstruction.value = query
    if (drafts.value.find === query) drafts.value.find = ''
  }
}
async function ask(newTopic = false) {
  if (!canAsk.value) return
  const text = input.value,
    source = view.value
  let ok = false
  if (withImage.value) {
    ok = await search.followUp(text)
  } else if (canFollow.value && !newTopic) {
    ok = await reportSession.value.submitFollowUp(text)
  } else {
    switchView('qa')
    await qa.submitAgent(text)
    ok = !qa.report.value.error
  }
  if (ok && drafts.value[source] === text) drafts.value[source] = ''
  if (ok && view.value === source) {
    await nextTick()
    const headings = output.value?.querySelectorAll('.markdown-content h2')
    if (headings?.length) headings[headings.length - 1].scrollIntoView({ block: 'nearest' })
  }
}
function openNotes() {
  switchView('notes')
  if (!hasReport(notes.report.value) && ready.value) void notes.submitAgent()
}
function submitShortcut() {
  if (withImage.value && !questionContext.value) void locate()
  else void ask()
}
onMounted(() => {
  back.value.focus({ preventScroll: true })
  void lesson.loadPlayback()
  void lesson.prepare()
  void qa.openAgent(course)
  void notes.openAgent(course)
  window.addEventListener('paste', paste)
})
onBeforeUnmount(() => {
  window.removeEventListener('paste', paste)
  pendingSeek?.abort()
  lesson.dispose()
  search.reset()
  qa.resetWorkspace()
  notes.resetWorkspace()
})
</script>
<template>
  <main class="study">
    <div class="course-title">
      <button ref="back" @click="$emit('back')">
        <svg viewBox="0 0 24 24"><path d="M20 12H4l7-7M4 12l7 7" /></svg>资料库
      </button>
      <h1 :title="course.filename">{{ course.filename }}</h1>
      <span v-if="progress" class="progress" role="status">{{ progress }}</span>
      <details
        ref="exportMenu"
        class="exports"
        v-if="transcript || qa.report.value.content || notes.report.value.content"
        @keydown.esc="exportMenu.open = false"
        @focusout="
          !$event.currentTarget.contains($event.relatedTarget) && (exportMenu.open = false)
        "
      >
        <summary>
          更多 <svg viewBox="0 0 24 24"><path d="m6 9 6 6 6-6" /></svg>
        </summary>
        <div>
          <button v-if="transcript" @click="download(transcript, '课程文字', 'txt')">
            课程文字 · TXT
          </button>
          <button
            v-if="qa.report.value.content"
            @click="download(qa.report.value.content, '课程问答', 'md')"
          >
            课程问答 · Markdown
          </button>
          <button
            v-if="notes.report.value.content"
            @click="download(notes.report.value.content, '学习笔记', 'md')"
          >
            学习笔记 · Markdown
          </button>
        </div>
      </details>
    </div>
    <div class="panes">
      <div class="screen">
        <video
          ref="player"
          v-if="playback"
          :src="playback"
          controls
          playsinline
          preload="metadata"
          @error="lesson.playbackFailed"
        ></video>
        <p v-else-if="playbackError" role="alert">
          {{ playbackError }} <button @click="lesson.loadPlayback">重新加载</button>
        </p>
        <span v-else>正在加载视频…</span>
      </div>
      <section
        class="desk"
        @dragover.prevent
        @drop.prevent="attach($event.dataTransfer.files)"
        aria-label="课程学习"
      >
        <div class="row">
          <h2>课内学习</h2>
          <button
            v-if="!hasReport(notes.report.value)"
            class="soft"
            :disabled="!ready"
            @click="openNotes"
          >
            <svg viewBox="0 0 24 24"><path d="M5 4h14v16H5zM9 4v16m3-11h4m-4 4h3" /></svg>
            生成学习笔记
          </button>
        </div>
        <div v-if="failure || warning" class="warning" :role="failure ? 'alert' : 'status'">
          {{ failure || warning }}
          <button v-if="!progress" @click="lesson.prepare(true)">重新解析</button>
        </div>
        <div class="composer">
          <div class="attachment" v-if="withImage">
            <img :src="preview" alt="待查找的图片" />
            <span>{{ image.name }}</span>
            <button class="close-btn" @click="removeImage" aria-label="移除图片和题目">×</button>
          </div>
          <textarea
            v-model="input"
            ref="composer"
            :placeholder="hint"
            aria-label="课程问题或图片说明"
            rows="3"
            maxlength="500"
            @keydown.ctrl.enter.prevent="submitShortcut"
            @keydown.meta.enter.prevent="submitShortcut"
          ></textarea>
          <div class="tools">
            <input
              hidden
              ref="imagePicker"
              type="file"
              accept="image/png,image/jpeg"
              @change="selectImage"
            />
            <button
              class="pick"
              @click="imagePicker.click()"
              title="选择、粘贴或拖入单张 PNG、JPEG 图片（最大 10 MB）"
            >
              <svg viewBox="0 0 24 24">
                <rect x="3" y="4" width="18" height="16" rx="3" />
                <circle cx="8.5" cy="9" r="1.5" />
                <path d="m4 18 4-4 3 3 5-6 5 6" />
              </svg>
              {{ withImage ? '换图' : '加图片' }}
            </button>
            <button
              v-if="canFollow"
              :disabled="!canAsk || qa.report.value.loading || qa.report.value.followUpLoading"
              @click="ask(true)"
            >
              新问题
            </button>
            <button
              :class="withImage && !questionContext ? 'primary' : 'soft'"
              :disabled="!canLocate"
              @click="locate"
            >
              {{ withImage ? (questionContext ? '重新定位' : '找讲解') : '找原文' }}
            </button>
            <button
              v-if="!withImage || questionContext"
              class="primary"
              :disabled="!canAsk"
              @click="ask()"
            >
              {{ withImage || canFollow ? '追问' : '提问' }}
            </button>
          </div>
        </div>
        <nav
          v-if="hasSearch || hasReport(qa.report.value) || hasReport(notes.report.value)"
          class="switcher"
          aria-label="本课结果"
        >
          <button :aria-pressed="finding" @click="switchView('find')">
            {{ hasSearch ? '定位结果' : '找讲解' }}
          </button>
          <button
            v-if="hasReport(qa.report.value)"
            :aria-pressed="view === 'qa'"
            @click="switchView('qa')"
          >
            {{ qa.report.value.loading ? '正在回答…' : '课程问答' }}
          </button>
          <button
            v-if="hasReport(notes.report.value)"
            :aria-pressed="view === 'notes'"
            @click="switchView('notes')"
          >
            {{ notes.report.value.loading ? '生成笔记中…' : '学习笔记' }}
          </button>
        </nav>
        <div class="output" ref="output" @click="seekEvidence">
          <template v-if="finding">
            <p v-if="pending" class="progress" role="status">{{ pending }}</p>
            <p v-if="error" class="error" role="alert">{{ error }}</p>
            <p v-if="message" role="status">{{ message }}</p>
            <div v-if="hits.length" class="hits">
              <button class="hit" v-for="hit in hits" :key="hit.startMs" @click="playHit(hit)">
                <span class="timecode">
                  <svg viewBox="0 0 24 24"><path d="M7 4v16l13-8z" fill="currentColor" /></svg>
                  {{ formatEvidenceTime(hit.startMs) }} – {{ formatEvidenceTime(hit.endMs) }}
                </span>
                <strong v-if="hit.reason">{{ hit.reason }}</strong>
                <span class="quote">{{ hit.quote || hit.expanded || hit.snippet }}</span>
                <span class="origin"
                  >{{
                    hit.source === 'OCR'
                      ? '课件原文'
                      : hit.source === 'ASR'
                        ? '课堂转写'
                        : '课堂转写与课件'
                  }}
                  · {{ course.filename }}</span
                >
              </button>
            </div>
            <MarkdownContent v-if="answer" :content="answer" />
            <div v-if="!hasSearch" class="drop-hint">
              <svg viewBox="0 0 64 56">
                <rect
                  x="8"
                  y="9"
                  width="40"
                  height="32"
                  rx="4"
                  transform="rotate(-10 28 25)"
                  fill="#e6f2ec"
                />
                <rect x="13" y="12" width="44" height="35" rx="4" fill="white" />
                <path d="m14 41 11-12 7 7 10-12 14 15" />
                <circle cx="25" cy="22" r="3" />
              </svg>
              <strong>哪一步没听懂？</strong>
              <p>拖入或粘贴题目、笔记，查找这节课里的讲解。</p>
            </div>
          </template>
          <template v-else>
            <div class="row result-head">
              <strong>{{ view === 'notes' ? '学习笔记' : report.goal }}</strong>
              <button v-if="report.content" @click="copy(report.content)">复制结果</button>
            </div>
            <p v-if="report.loading || report.followUpLoading" class="progress" role="status">
              {{ report.statusMessage || '正在回答…' }}
            </p>
            <div v-if="report.error" class="error" role="alert">
              {{ report.error }}
              <button
                v-if="report.goal && !report.content"
                :disabled="!ready"
                @click="reportSession.submitAgent()"
              >
                重试
              </button>
            </div>
            <p v-if="(report.error || report.loading) && report.content" class="warning">
              下方是上一次成功生成的报告。
            </p>
            <MarkdownContent v-if="report.content" :content="report.content" />
            <details
              :key="view"
              v-if="report.plan?.tasks?.length || report.trace || report.evaluation"
              class="inspect"
            >
              <summary>分析详情</summary>
              <div v-if="report.plan?.tasks?.length">
                <form v-if="report.editingPlan" @submit.prevent="reportSession.rerunWithPlan">
                  <div class="plan-line" v-for="(_, index) in report.planDraft" :key="index">
                    <input
                      v-model="report.planDraft[index]"
                      :aria-label="'任务 ' + (index + 1)"
                      maxlength="500"
                    />
                    <button
                      type="button"
                      v-if="report.planDraft.length > 1"
                      aria-label="删除任务"
                      @click="report.planDraft.splice(index, 1)"
                    >
                      ×
                    </button>
                  </div>
                  <button
                    v-if="report.planDraft.length < 5"
                    type="button"
                    @click="report.planDraft.push('')"
                  >
                    添加任务
                  </button>
                  <button type="button" @click="reportSession.cancelPlanEdit">取消</button>
                  <button
                    class="soft"
                    :disabled="report.loading || report.followUpLoading || !ready"
                  >
                    按新计划重跑
                  </button>
                </form>
                <template v-else>
                  <ol>
                    <li v-for="(task, i) in report.plan.tasks" :key="i">{{ task }}</li>
                  </ol>
                  <button
                    :disabled="report.loading || report.followUpLoading || !ready"
                    @click="reportSession.startPlanEdit"
                  >
                    调整计划
                  </button>
                </template>
              </div>
              <AgentDiagnostics
                :trace-stages="reportSession.traceStages.value"
                :evaluation="report.evaluation"
              />
              <div v-if="report.trace?.counters" class="stage-list muted">
                <span v-if="report.trace.counters.retrievalChunks"
                  >检索分块 {{ report.trace.counters.retrievalChunks }}</span
                >
                <span v-if="report.trace.counters.modelCalls"
                  >模型调用 {{ report.trace.counters.modelCalls }} 次</span
                >
                <span v-if="report.trace.counters.budgetTokens"
                  >{{ report.trace.counters.budgetTokens }} Token</span
                >
              </div>
            </details>
          </template>
        </div>
      </section>
      <section class="transcript">
        <div class="row">
          <h2>课程文字</h2>
          <button v-if="transcript" @click="copy(transcript)">复制全文</button>
        </div>
        <div class="lines">
          <div class="line" v-for="s in segments" :key="s.startMs">
            <button class="timecode" @click="seekVideo(s.startMs / 1000)">
              {{ formatEvidenceTime(s.startMs) }}
            </button>
            <p>{{ s.transcript }}</p>
          </div>
          <p v-if="!segments.length" class="muted">
            {{
              ready
                ? '本课没有可用的语音文字。'
                : failure
                  ? '解析未完成。'
                  : '解析完成后，这里会显示课程原文。'
            }}
          </p>
        </div>
      </section>
    </div>
  </main>
</template>
