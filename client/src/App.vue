<template>
  <div class="app-stage" :class="{ signed: !!currentUser }">
    <header class="navbar">
      <div class="nav-content">
        <div class="brand">
          <img src="/mark.svg" width="38" height="38" alt="" />
          FrameIsle
        </div>
        <a v-if="guideOpen" class="demo-link" href="#">
          <svg
            width="18"
            height="18"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M20 12H4m7-7-7 7 7 7" />
          </svg>
          返回工作台
        </a>
        <div v-else class="nav-controls">
          <div
            class="status-pill"
            :class="{ 'is-active': uploading || activeTasks.length, offline: isOffline }"
            role="status"
            aria-live="polite"
          >
            <span class="status-dot"></span>
            <span>{{ systemStatusText }}</span>
          </div>
          <a v-if="DEMO_MODE" class="demo-link" href="./">返回工作台</a>
          <a v-else-if="!currentUser" class="demo-link" href="?demo">
            <svg
              width="17"
              height="17"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.6"
              aria-hidden="true"
            >
              <circle cx="12" cy="12" r="9.25" />
              <path fill="currentColor" stroke="none" d="M10 7.8v8.4l6.5-4.2z" /></svg
            >查看示例
          </a>
          <button v-if="!currentUser" class="auth-btn" @click="openAuthModal">
            <span class="btn-icon">
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
              >
                <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"></path>
                <circle cx="12" cy="7" r="4"></circle>
              </svg>
            </span>
            登录 / 注册
          </button>

          <div v-else class="user-profile">
            <span class="user-name">{{ currentUser.nickname }}</span>
            <button class="logout-btn" @click="logout" title="退出登录" aria-label="退出登录">
              <svg
                width="16"
                height="16"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
              >
                <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"></path>
                <polyline points="16 17 21 12 16 7"></polyline>
                <line x1="21" y1="12" x2="9" y2="12"></line>
              </svg>
            </button>
          </div>
        </div>
      </div>
    </header>
    <FeatureGuide v-if="guideOpen" />
    <main v-show="!guideOpen" class="main-container">
      <section class="hero-section">
        <h1 class="slogan-main">
          <a ref="guideLink" href="#features" title="查看 FrameIsle 的功能介绍">
            <strong>帧</strong>是视频每一帧<svg
              width="24"
              height="24"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M5 19 19 5M6 5h13v13" />
            </svg>
          </a>
        </h1>
        <UploadPanel
          v-model="videoUrl"
          :uploading="uploading"
          :upload-progress="uploadProgress"
          :cancellable="!!uploadAbort"
          :resume-hint="resumeHint"
          @select="startUpload"
          @import-url="handleUrlUpload"
          @cancel="cancelUpload"
          @resume="resumeUpload"
          @discard="discardResumableUpload"
        />
        <transition name="toast-pop">
          <div
            v-if="message"
            class="notification-bar"
            :class="{ error: messageIsError }"
            :role="messageIsError ? 'alert' : 'status'"
            :aria-live="messageIsError ? 'assertive' : 'polite'"
            :title="messageIsError ? '点击关闭这条提示' : null"
            @click="dismissMessage"
          >
            {{ message }}
          </div>
        </transition>
      </section>

      <button v-if="audioDownload" class="cyber-btn" @click="audioDownload.abort()">
        取消音频下载 {{ audioBytes ? formatBytes(audioBytes) : '' }}
      </button>
      <section v-if="list.length > 0 || searchQuery" class="workspace-section">
        <div class="section-header">
          <div class="library-title">
            <h3>视频资料库</h3>
            <div class="count-chip">已加载 {{ list.length }} 个视频</div>
          </div>
          <label class="library-search">
            <svg
              width="17"
              height="17"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
            >
              <circle cx="11" cy="11" r="8"></circle>
              <line x1="21" y1="21" x2="16.65" y2="16.65"></line>
            </svg>
            <input
              v-model="searchQuery"
              type="search"
              placeholder="搜索视频名称"
              aria-label="搜索视频名称"
            />
          </label>
        </div>
        <div class="card-grid">
          <MediaCard
            v-for="item in visibleList"
            :key="item.id"
            :item="item"
            :task="activeTaskByMedia.get(String(item.id))"
            :deleting="deletingId === item.id"
            @delete="deleteItem"
            @download="downloadAudio"
            @transcribe="transcribe"
            @analyze="openAgent"
          />
        </div>
        <button
          v-if="hasMore"
          class="cyber-btn"
          type="button"
          :disabled="listLoading"
          @click="fetchList({ more: true })"
        >
          加载更多
        </button>
        <div v-if="visibleList.length === 0" class="library-empty">
          <p>没有找到“{{ searchQuery }}”</p>
          <button type="button" @click="searchQuery = ''">清除搜索</button>
        </div>
      </section>

      <div
        v-if="currentUser && (listError || (!list.length && !searchQuery))"
        class="library-empty empty-first"
        role="status"
      >
        <p>
          {{
            listLoading
              ? '正在加载视频资料库…'
              : listError || '还没有视频，上传本地文件或粘贴视频链接即可开始分析。'
          }}
        </p>
        <button
          v-if="listError"
          type="button"
          :disabled="listLoading"
          @click="fetchList({ notify: true })"
        >
          重新加载
        </button>
      </div>

      <div class="sidebar-backdrop" v-if="sidebar.visible" @click="closeSidebar"></div>
      <div
        ref="sidebarPanel"
        class="sidebar-panel"
        :class="{ 'is-open': sidebar.visible }"
        :inert="!sidebar.visible"
        role="dialog"
        aria-modal="true"
        tabindex="-1"
        :aria-label="sidebar.title || '任务详情'"
        @keydown="trapPanelFocus($event, sidebarPanel)"
      >
        <div class="sidebar-header">
          <div class="sidebar-title" :title="sidebar.title">
            <img v-if="sidebar.type === 'ai'" width="32" height="32" alt="" src="/mark.svg" />
            <span v-else class="text-icon" aria-hidden="true">
              <svg
                width="21"
                height="21"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.6"
                stroke-linecap="round"
                stroke-linejoin="round"
              >
                <rect x="4" y="2" width="16" height="20" rx="3" />
                <path d="M8 8h8M8 12h8m-8 4h5" />
              </svg>
            </span>
            <span class="panel-filename">{{ sidebar.title }}</span>
          </div>
          <button class="close-btn" @click="closeSidebar" aria-label="关闭分析面板">×</button>
        </div>
        <div ref="sidebarBody" class="sidebar-body">
          <div v-if="sidebar.type === 'ai'" class="video-evidence">
            <video
              v-if="sidebar.playbackUrl"
              ref="videoPlayer"
              :src="sidebar.playbackUrl"
              controls
              playsinline
              preload="metadata"
              @error="handlePlaybackError"
            ></video>
            <div v-else-if="sidebar.playbackLoading" class="video-evidence-loading">
              正在载入原视频...
            </div>
            <div v-else-if="sidebar.playbackError" class="video-evidence-error" role="alert">
              <span>{{ sidebar.playbackError }}</span>
              <button type="button" @click="retryPlayback">重新加载</button>
            </div>
            <p v-if="sidebar.playbackUrl">点击分析结果中的时间戳，可跳转到对应画面</p>
          </div>
          <div v-if="sidebar.type === 'ai' && sidebar.mode === 'compose'" class="agent-composer">
            <h2 class="agent-caption">分析模式</h2>
            <div class="goal-presets agent-mode-row">
              <button
                v-for="m in analysisModes"
                :aria-pressed="sidebar.analysisMode === m.value"
                :key="m.value"
                :class="{ active: sidebar.analysisMode === m.value }"
                @click="sidebar.analysisMode = m.value"
              >
                <strong>{{ m.title }}</strong>
                <span>{{ m.description }}</span>
              </button>
            </div>
            <h2 class="agent-caption">分析目标</h2>
            <p v-if="sidebar.error" class="inline-error" role="alert">{{ sidebar.error }}</p>
            <textarea
              v-model="sidebar.goal"
              aria-label="分析目标"
              maxlength="500"
              placeholder="例如：梳理核心观点，给出带时间戳的证据和可执行建议（Ctrl / ⌘ + Enter 提交）"
              @keydown.ctrl.enter.prevent="submitAgent"
              @keydown.meta.enter.prevent="submitAgent"
            ></textarea>
            <p v-if="sidebar.goal.length > 400" class="field-counter">
              已输入 {{ sidebar.goal.length }} / 500 字
            </p>
            <div class="goal-presets">
              <button
                v-for="preset in goalPresets"
                :aria-pressed="sidebar.goal === preset.prompt"
                :key="preset.title"
                :class="{ active: sidebar.goal === preset.prompt }"
                @click="sidebar.goal = preset.prompt"
              >
                <strong>{{ preset.title }}</strong>
                <span>{{ preset.description }}</span>
              </button>
            </div>
            <button class="agent-run-btn" :disabled="!sidebar.goal.trim()" @click="submitAgent">
              {{ sidebar.error ? '重新分析' : '开始分析' }}
            </button>
          </div>

          <div v-else-if="sidebar.loading" class="agent-running">
            <div class="loading-state">
              <div class="quantum-loader small"></div>
              <p aria-live="polite">{{ loadingHeadline }}</p>
              <p v-if="sidebar.streamOffline" class="stream-offline" role="status">
                连接中断，正在自动重连（第 {{ sidebar.streamRetry }} 次）· 任务仍在服务端继续
              </p>
              <p class="loading-hint">可以关闭本面板，任务会在后台继续，完成后会通知你</p>
            </div>
            <div v-if="sidebar.plan?.tasks?.length" class="agent-meta-block">
              <span class="meta-label">任务计划</span>
              <ol>
                <li v-for="task in sidebar.plan.tasks" :key="task">{{ task }}</li>
              </ol>
            </div>
            <AgentDiagnostics title="已完成阶段" :trace-stages="traceStages" />
          </div>

          <div v-else>
            <div v-if="sidebar.type === 'ai'">
              <p v-if="sidebar.error" class="inline-error" role="alert">{{ sidebar.error }}</p>
              <div class="result-actions">
                <button type="button" @click="startNewAnalysis">
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M3 11a9 9 0 1 1 3 8M3 4v7h7" /></svg
                  >更换目标
                </button>
                <button type="button" :disabled="!sidebar.content" @click="copyResult">
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <rect x="8" y="8" width="13" height="13" rx="2" />
                    <path d="M5 16H4a2 2 0 0 1-2-2V5a3 3 0 0 1 3-3h9a2 2 0 0 1 2 2v1" /></svg
                  >复制结果
                </button>
                <button type="button" :disabled="!sidebar.content" @click="downloadResult">
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M4 16v5h16v-5M12 3v13m-5-5 5 5 5-5" /></svg
                  >导出 Markdown
                </button>
              </div>
              <div class="evidence-search">
                <div class="evidence-search-form">
                  <input
                    v-model="sidebar.evidenceQuery"
                    aria-label="视频证据检索"
                    maxlength="500"
                    placeholder="定位 PPT、字幕、代码或某段讲解"
                    @keyup.enter="searchEvidence"
                  />
                  <button
                    type="button"
                    :disabled="sidebar.evidenceLoading || !sidebar.evidenceQuery.trim()"
                    @click="searchEvidence"
                  >
                    {{ sidebar.evidenceLoading ? '检索中' : '定位证据' }}
                  </button>
                </div>
                <p v-if="sidebar.evidenceError" class="evidence-search-error" aria-live="polite">
                  {{ sidebar.evidenceError }}
                </p>
                <div
                  v-if="sidebar.evidenceResults.length"
                  class="evidence-search-results"
                  aria-live="polite"
                >
                  <button
                    v-for="hit in sidebar.evidenceResults"
                    :key="`${hit.startMs}-${hit.endMs}`"
                    type="button"
                    :title="hit.snippet || '该时间段暂无可展示文本'"
                    @click="focusEvidence(hit)"
                  >
                    <strong>{{ formatEvidenceTime(hit.startMs) }}</strong>
                    <small>{{ hit.source || '视频证据' }}</small>
                    <span>{{ hit.snippet || '该时间段暂无可展示文本' }}</span>
                    <span v-if="hit.expanded" class="evidence-full">{{ hit.expanded }}</span>
                  </button>
                </div>
              </div>
              <MarkdownContent :content="sidebar.content" @click="seekEvidence" />
              <details
                v-if="sidebar.plan?.tasks?.length || traceStages.length"
                class="agent-inspector"
              >
                <summary>分析详情</summary>
                <div class="agent-inspector-content">
                  <div v-if="sidebar.plan?.tasks?.length" class="agent-meta-block">
                    <span class="meta-label">分析计划</span>
                    <div v-if="sidebar.editingPlan" class="plan-editor">
                      <div
                        v-for="(_, index) in sidebar.planDraft"
                        :key="index"
                        class="plan-editor-row"
                      >
                        <input
                          v-model="sidebar.planDraft[index]"
                          maxlength="500"
                          :aria-label="`任务 ${index + 1}`"
                        />
                        <button type="button" title="删除任务" @click="removePlanTask(index)">
                          ×
                        </button>
                      </div>
                      <button
                        v-if="sidebar.planDraft.length < 5"
                        type="button"
                        @click="addPlanTask"
                      >
                        添加任务
                      </button>
                      <div class="plan-editor-actions">
                        <button type="button" @click="cancelPlanEdit">取消</button>
                        <button
                          type="button"
                          :disabled="sidebar.rerunLoading"
                          @click="rerunWithPlan"
                        >
                          {{ sidebar.rerunLoading ? '提交中' : '按新计划重跑' }}
                        </button>
                      </div>
                    </div>
                    <template v-else>
                      <ol>
                        <li v-for="task in sidebar.plan.tasks" :key="task">{{ task }}</li>
                      </ol>
                      <button type="button" class="plan-edit-trigger" @click="startPlanEdit">
                        调整计划
                      </button>
                    </template>
                  </div>
                  <AgentDiagnostics :trace-stages="traceStages" :evaluation="sidebar.evaluation" />
                </div>
              </details>
              <div class="follow-up-box">
                <textarea
                  v-model="sidebar.followUp"
                  aria-label="基于视频继续追问"
                  maxlength="500"
                  placeholder="继续提问，深入了解视频内容（Ctrl / ⌘ + Enter 发送）"
                  @keydown.ctrl.enter.prevent="submitFollowUp"
                  @keydown.meta.enter.prevent="submitFollowUp"
                ></textarea>
                <button
                  :disabled="sidebar.followUpLoading || !sidebar.followUp.trim()"
                  @click="submitFollowUp"
                >
                  {{ sidebar.followUpLoading ? '分析中' : '追问' }}
                </button>
              </div>
              <div class="feedback-row">
                <span>这个结果有帮助吗？</span>
                <button
                  :disabled="sidebar.feedbackLoading"
                  :class="{ active: sidebar.feedback === 1 }"
                  :aria-pressed="sidebar.feedback === 1"
                  @click="sendFeedback(1)"
                  title="有帮助"
                >
                  赞
                </button>
                <button
                  :disabled="sidebar.feedbackLoading"
                  :class="{ active: sidebar.feedback === -1 }"
                  :aria-pressed="sidebar.feedback === -1"
                  @click="sendFeedback(-1)"
                  title="需改进"
                >
                  踩
                </button>
              </div>
            </div>
            <div v-else class="text-content">
              <p v-if="sidebar.error" class="inline-error" role="alert">{{ sidebar.error }}</p>
              <template v-if="sidebar.content">
                <div class="result-actions">
                  <button type="button" @click="copyResult">复制全文</button>
                  <button type="button" @click="downloadResult">导出文本</button>
                </div>
                <p class="text-meta">{{ transcriptMeta }}</p>
                <pre>{{ sidebar.content }}</pre>
              </template>
              <p v-else-if="!sidebar.error" class="text-meta">这个视频还没有可展示的转写文本。</p>
            </div>
          </div>
        </div>
      </div>

      <AuthDialog
        v-if="showAuthModal"
        v-model="authForm"
        :auth-mode="authMode"
        :auth-error="authError"
        :auth-message="authMessage"
        :auth-loading="authLoading"
        :trap-panel-focus="trapPanelFocus"
        @close="closeAuthModal"
        @submit="handleAuth"
        @switch="switchAuthMode()"
      />
    </main>
  </div>
</template>

<script setup>
import { useAudioDownload } from './useAudioDownload.js'
import { formatBytes } from './chunkUpload.js'
import FeatureGuide from './components/FeatureGuide.vue'
import UploadPanel from './components/UploadPanel.vue'
import AgentDiagnostics from './components/AgentDiagnostics.vue'
import { useVideoUpload } from './useVideoUpload.js'
import AuthDialog from './components/AuthDialog.vue'
import { computed, nextTick, ref, watch, onMounted, onUnmounted } from 'vue'
import { apiRequest, captureAuthSession, clearAuthToken, hasAuthToken, setAuthToken } from './api'
import { DEMO_ITEM } from './demoData'
import MarkdownContent from './components/MarkdownContent.vue'
import { createTaskStreams } from './taskEvents'
import { useAnalysisWorkspace } from './useAnalysisWorkspace'
import MediaCard from './components/MediaCard.vue'

// 同页切换功能介绍，保留工作台里的输入、上传进度和分析任务。
const workspaceTitle = document.title
const guideLink = ref(null)
const guideOpen = ref(window.location.hash === '#features')
const syncGuide = () => {
  guideOpen.value = window.location.hash === '#features'
}
watch(
  guideOpen,
  async (open, previous) => {
    document.title = open ? '功能介绍 · FrameIsle' : workspaceTitle
    if (previous === undefined) return
    await nextTick()
    if (open) window.scrollTo(0, 0)
    else if (sidebar.value.visible) sidebarPanel.value?.focus()
    else if (!showAuthModal.value) guideLink.value?.focus({ preventScroll: true })
  },
  { immediate: true },
)

// --- 变量定义 ---
const DEMO_MODE = new URLSearchParams(window.location.search).has('demo')
const MESSAGE_TIMEOUT_MS = 4000
const message = ref('')
const messageIsError = ref(false)
const list = ref([])
const listLoading = ref(false)
const listError = ref('')
let listRequestVersion = 0
let authRequestVersion = 0
const searchQuery = ref('')
const videoPlayer = ref(null)
const sidebarPanel = ref(null)
const sidebarBody = ref(null)

const deletingId = ref(null)
const isOffline = ref(typeof navigator !== 'undefined' && navigator.onLine === false)
const activeTasks = ref([])
const elapsedSeconds = ref(0)
const visibleList = computed(() => {
  const query = searchQuery.value.trim().toLocaleLowerCase()
  if (!query) return list.value
  return list.value.filter((item) => item.filename?.toLocaleLowerCase().includes(query))
})
const currentUser = ref(null)
const showAuthModal = ref(false)
const authMode = ref('login')
const authLoading = ref(false)
const authMessage = ref('')
const authError = ref(false)
const authForm = ref({ username: '', password: '', nickname: '' })
const taskStreams = createTaskStreams({
  onActiveChange: (tasks) => {
    activeTasks.value = tasks
  },
})
let messageTimer = null
let elapsedTimer = null
let focusBeforeAuth = null
let focusBeforeSidebar = null

// --- 状态展示 ---
const activeTaskByMedia = computed(() => {
  const tasks = new Map()
  for (const task of activeTasks.value) {
    const key = String(task.id)
    if (!tasks.has(key)) tasks.set(key, task)
  }
  return tasks
})

const systemStatusText = computed(() => {
  if (isOffline.value) return '网络已断开'
  if (uploading.value) {
    return uploadProgress.value.percent !== null
      ? `上传 ${uploadProgress.value.percent}%`
      : '处理中'
  }
  if (activeTasks.value.length) return `后台任务 ${activeTasks.value.length}`
  return '系统就绪'
})

const elapsedLabel = computed(() => {
  const total = elapsedSeconds.value
  if (total < 1) return ''
  const minutes = String(Math.floor(total / 60)).padStart(2, '0')
  return `${minutes}:${String(total % 60).padStart(2, '0')}`
})

const loadingHeadline = computed(() => {
  const fallback = sidebar.value.type === 'ai' ? 'Agent 正在分析视频证据' : '正在识别视频语音'
  const headline = sidebar.value.statusMessage || fallback
  // 用“已等待”而不是“已运行”：接管历史任务时计时是从打开面板算起的。
  return elapsedLabel.value ? `${headline} · 已等待 ${elapsedLabel.value}` : headline
})

const transcriptMeta = computed(() => {
  const length = sidebar.value.content?.length || 0
  if (!length) return ''
  return `共 ${length.toLocaleString('zh-CN')} 字`
})

const {
  videoUrl,
  uploading,
  uploadProgress,
  resumeHint,
  uploadAbort,
  startUpload,
  cancelUpload,
  resumeUpload,
  discardResumableUpload,
  handleUrlUpload,
  resetUpload,
} = useVideoUpload({
  currentUser,
  demo: DEMO_MODE,
  showMsg: (...args) => showMsg(...args),
  fetchList: (options) => fetchList(options),
  openAuthModal: () => openAuthModal(),
  openAgent: (media) => openAgent(media),
})

/** 成功提示自动消失；错误提示保留到用户点掉，避免关键失败原因 4 秒后就没了。 */
const showMsg = (msg, isError = false) => {
  clearTimeout(messageTimer)
  messageTimer = null
  message.value = msg
  messageIsError.value = isError
  if (isError) return
  messageTimer = setTimeout(() => {
    if (message.value !== msg) return
    message.value = ''
    messageIsError.value = false
  }, MESSAGE_TIMEOUT_MS)
}

const dismissMessage = () => {
  if (!messageIsError.value) return
  clearTimeout(messageTimer)
  messageTimer = null
  message.value = ''
  messageIsError.value = false
}

const hasMore = ref(false)
let searchTimer
watch(searchQuery, () => {
  clearTimeout(searchTimer)
  listRequestVersion++
  searchTimer = setTimeout(() => fetchList(), 250)
})
const fetchList = async ({ notify = false, more = false } = {}) => {
  const requestVersion = ++listRequestVersion
  const isCurrentSession = captureAuthSession()
  const isCurrentRequest = () => requestVersion === listRequestVersion && isCurrentSession()
  if (DEMO_MODE) return list.value
  if (!currentUser.value) {
    list.value = []
    return list.value
  }
  listLoading.value = true
  listError.value = ''
  try {
    // 带时间戳绕开浏览器缓存，避免删除/新增之后列表还是旧的。
    const params = new URLSearchParams({ limit: '24', query: searchQuery.value.trim() })
    if (more && list.value.length) params.set('before', String(list.value.at(-1).id))
    const res = await apiRequest(`/media/list?${params}&_t=${Date.now()}`)
    if (res.status === 401) return null
    if (!res.ok) throw new Error('加载视频列表失败')
    const media = await res.json()
    if (!isCurrentRequest()) return null
    hasMore.value = media.length === 24
    list.value = more ? [...list.value, ...media] : media
  } catch (error) {
    if (!isCurrentRequest()) return null
    console.error(error)
    listError.value = '视频资料库加载失败，请稍后重试'
    if (notify) showMsg('视频资料库加载失败，请稍后刷新', true)
    return null
  } finally {
    if (isCurrentRequest()) listLoading.value = false
  }
  return list.value
}

const {
  sidebar,
  goalPresets,
  analysisModes,
  traceStages,
  transcribe,
  closeSidebar,
  openAgent,
  submitAgent,
  startNewAnalysis,
  showDemoResult,
  startPlanEdit,
  cancelPlanEdit,
  addPlanTask,
  removePlanTask,
  rerunWithPlan,
  submitFollowUp,
  searchEvidence,
  sendFeedback,
  retryPlayback,
  handlePlaybackError,
  resetWorkspace,
  discardMediaWorkspace,
} = useAnalysisWorkspace({
  demoMode: DEMO_MODE,
  taskStreams,
  showMessage: showMsg,
  refreshMediaList: fetchList,
  findMediaItem: (id) => list.value.find((item) => item.id === id),
  onAnswerAppended: () => scrollToLatestAnswer(),
})

/** 追问的答案追加在长文末尾，主动滚过去，否则用户会以为“点了没反应”。 */
const scrollToLatestAnswer = async () => {
  await nextTick()
  const container = sidebarBody.value?.querySelector('.markdown-content')
  if (!container) return
  const headings = container.querySelectorAll('h2, h3')
  const anchor = headings.length ? headings[headings.length - 1] : container.lastElementChild
  anchor?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

let pendingSeek
const seekVideo = (seconds) => {
  pendingSeek?.abort()
  if (!Number.isFinite(seconds)) return
  const player = videoPlayer.value
  if (!player) {
    if (sidebar.value.playbackError) {
      showMsg('原视频加载失败，无法跳转，可先点“重新加载”', true)
    } else if (sidebar.value.playbackLoading) {
      showMsg('原视频还在载入，稍等一下再点这个时间戳')
    } else {
      showMsg('这个视频暂时没有可播放的原片，无法跳转', true)
    }
    return
  }
  if (player.readyState === 0) {
    pendingSeek = new AbortController()
    const mediaId = sidebar.value.mediaId
    player.addEventListener(
      'loadedmetadata',
      () => {
        if (player === videoPlayer.value && mediaId === sidebar.value.mediaId) seekVideo(seconds)
      },
      { once: true, signal: pendingSeek.signal },
    )
    return
  }
  const duration = player.duration
  const maxTime = Number.isFinite(duration) ? Math.max(0, duration - 0.1) : Number.MAX_SAFE_INTEGER
  player.currentTime = Math.min(Math.max(0, seconds), maxTime)
  player.play().catch(() => {})
  player.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
}

const seekEvidence = (event) => {
  const link = event.target.closest('a[href^="#video-t="]')
  if (!link) return
  event.preventDefault()
  seekVideo(Number(link.getAttribute('href').split('=')[1]))
}

const focusEvidence = async (hit) => {
  seekToEvidence(hit.startMs)
  if (hit.expanded || hit.fetching) return
  const id = sidebar.value.mediaId
  hit.fetching = true
  try {
    let detail = hit
    if (!DEMO_MODE) {
      const response = await apiRequest(
        '/analysis/evidence-detail?' + new URLSearchParams({ id, startMs: hit.startMs }),
      )
      if (!response.ok) return
      detail = await response.json()
    }
    if (id === sidebar.value.mediaId && sidebar.value.evidenceResults.includes(hit))
      hit.expanded = [detail.transcript, ...(detail.ocrTexts || [])].filter(Boolean).join('\n')
  } catch {
    /* The original snippet remains available offline. */
  } finally {
    hit.fetching = false
  }
}
const seekToEvidence = (timestampMs) => seekVideo(Number(timestampMs) / 1000)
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

const copyResult = async () => {
  const content = sidebar.value.content
  if (!content) {
    showMsg('还没有可复制的内容', true)
    return
  }
  const label = sidebar.value.type === 'ai' ? '分析结果' : '转写全文'
  if (await copyToClipboard(content)) showMsg(`${label}已复制`)
  else showMsg('复制失败，请手动选中内容后复制', true)
}

const resultFileBaseName = () => {
  const title = sidebar.value.title || ''
  const raw = title.split(' · ').slice(1).join(' · ') || title
  const cleaned = raw
    .replace(/\.[^/.]+$/, '')
    .replace(/[\\/:*?"<>|]/g, '_')
    .trim()
  return cleaned || (sidebar.value.type === 'ai' ? 'analysis' : 'transcript')
}

const downloadResult = () => {
  const content = sidebar.value.content
  if (!content) {
    showMsg('还没有可导出的内容', true)
    return
  }
  const isMarkdown = sidebar.value.type === 'ai'
  const blob = new Blob([content], {
    type: isMarkdown ? 'text/markdown;charset=utf-8' : 'text/plain;charset=utf-8',
  })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `${resultFileBaseName()}.${isMarkdown ? 'md' : 'txt'}`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  // 立刻 revoke 在部分浏览器会导致下载拿不到内容，延后一拍更稳。
  setTimeout(() => URL.revokeObjectURL(url), 0)
  showMsg(`已导出 ${link.download}`)
}

const deleteItem = async (item) => {
  if (DEMO_MODE) {
    list.value = list.value.filter((i) => i.id !== item.id)
    discardMediaWorkspace(item.id)
    showMsg('演示任务已移除')
    return
  }
  if (deletingId.value) return
  const runningTask = activeTaskByMedia.value.get(String(item.id))
  const warning = runningTask
    ? '\n\n注意：该视频还有任务正在后台执行，删除后这次的结果会丢失。'
    : ''
  if (!confirm(`确认要永久删除 "${item.filename}" 吗？${warning}`)) return
  deletingId.value = item.id
  const isCurrentSession = captureAuthSession()
  try {
    const res = await apiRequest(`/media/delete?id=${item.id}`, { method: 'DELETE' })
    const text = await res.text()
    if (!isCurrentSession()) return
    if (res.ok) {
      listRequestVersion += 1
      listLoading.value = false
      showMsg(`已删除 ${item.filename}`)
      list.value = list.value.filter((i) => i.id !== item.id)
      discardMediaWorkspace(item.id)
    } else {
      showMsg('❌ ' + text, true)
    }
  } catch (e) {
    if (!isCurrentSession()) return
    showMsg('❌ 删除请求失败', true)
  } finally {
    if (isCurrentSession()) deletingId.value = null
  }
}

const { audioBytes, audioDownload, downloadAudio } = useAudioDownload(showMsg, DEMO_MODE)
const restoreFocus = (element) => {
  if (element?.isConnected && typeof element.focus === 'function') element.focus()
}

const openAuthModal = () => {
  if (showAuthModal.value) return
  focusBeforeAuth = document.activeElement
  showAuthModal.value = true
  authMessage.value = ''
  authForm.value = { username: '', password: '', nickname: '' }
}
const closeAuthModal = () => {
  authRequestVersion += 1
  authLoading.value = false
  showAuthModal.value = false
  restoreFocus(focusBeforeAuth)
  focusBeforeAuth = null
}
const closeActiveOverlay = () => {
  if (showAuthModal.value) closeAuthModal()
  else if (sidebar.value.visible) closeSidebar()
}
const handleKeydown = (event) => {
  if (!guideOpen.value && event.key === 'Escape') closeActiveOverlay()
}

/** 弹窗内循环 Tab，键盘用户不会一路跳到被遮住的背景里。 */
const trapPanelFocus = (event, panel) => {
  if (event.key !== 'Tab' || !panel) return
  const focusable = [
    ...panel.querySelectorAll(
      'button, input, textarea, select, a[href], summary, [tabindex]:not([tabindex="-1"])',
    ),
  ].filter((element) => !element.disabled && element.offsetParent !== null)
  if (!focusable.length) return
  const first = focusable[0]
  const last = focusable[focusable.length - 1]
  const active = document.activeElement
  if (event.shiftKey && (active === first || active === panel || !panel.contains(active))) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && active === last) {
    event.preventDefault()
    first.focus()
  }
}

const switchAuthMode = ({ keepMessage = false } = {}) => {
  authMode.value = authMode.value === 'login' ? 'register' : 'login'
  if (!keepMessage) authMessage.value = ''
}
const handleAuth = async () => {
  if (authLoading.value) return
  if (!authForm.value.username || !authForm.value.password) {
    authMessage.value = '请输入完整的账号和密码'
    authError.value = true
    return
  }
  authLoading.value = true
  authMessage.value = ''
  const requestVersion = ++authRequestVersion
  const mode = authMode.value
  const endpoint = mode === 'login' ? '/user/login' : '/user/register'
  try {
    const res = await apiRequest(endpoint, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(authForm.value),
    })
    if (requestVersion !== authRequestVersion) return
    if (!res.ok) {
      const message = await res.text()
      if (requestVersion !== authRequestVersion) return
      authMessage.value = message || `请求失败（HTTP ${res.status}）`
      authError.value = true
      return
    }
    const data = await res.json().catch(() => null)
    if (requestVersion !== authRequestVersion) return
    if (!data?.userInfo) {
      authMessage.value = '服务端返回异常，请稍后重试'
      authError.value = true
      return
    }
    if (mode === 'login') {
      setAuthToken(data.token)
      currentUser.value = data.userInfo
      localStorage.setItem('user', JSON.stringify(data.userInfo))
      closeAuthModal()
      showMsg(`欢迎回来，${data.userInfo.nickname}`)
      fetchList({ notify: true })
    } else {
      authMessage.value = '注册成功，账号密码已保留，直接点“立即登录”即可'
      authError.value = false
      switchAuthMode({ keepMessage: true })
    }
  } catch (e) {
    if (requestVersion !== authRequestVersion) return
    console.error(e)
    authMessage.value = e?.message || '网络连接错误'
    authError.value = true
  } finally {
    if (requestVersion === authRequestVersion) authLoading.value = false
  }
}
/** 退出与登录失效走同一套清理，避免两处漏掉不同的字段。 */
const onExternalSession = (event) => {
  if (!['authToken', 'user', null].includes(event.key) || DEMO_MODE) return
  resetSessionState(false)
  const saved = localStorage.getItem('user')
  if (saved && hasAuthToken()) {
    try {
      currentUser.value = JSON.parse(saved)
      closeAuthModal()
      void fetchList()
    } catch {}
  }
}
const resetSessionState = (removeUser = true) => {
  pendingSeek?.abort()
  audioDownload.value?.abort()
  resetUpload()
  listRequestVersion += 1
  authRequestVersion += 1
  authLoading.value = false
  deletingId.value = null
  listLoading.value = false
  listError.value = ''
  taskStreams.stopAll()
  resetWorkspace()
  currentUser.value = null
  list.value = []
  searchQuery.value = ''
  if (removeUser) localStorage.removeItem('user')
}

const logout = () => {
  if (hasAuthToken()) {
    apiRequest('/user/logout', { method: 'POST' }).catch(() => {})
  }
  resetSessionState()
  clearAuthToken()
  showMsg('已退出系统')
}

const handleAuthExpired = () => {
  resetSessionState()
  showMsg('登录状态已失效，请重新登录', true)
  openAuthModal()
}

const handleOnline = () => {
  isOffline.value = false
  showMsg('网络已恢复，正在同步最新状态')
  if (currentUser.value) fetchList()
}

const handleOffline = () => {
  isOffline.value = true
  showMsg('网络已断开：上传会自动重试，后台任务会在恢复后继续', true)
}

// 上传中误关标签页会白丢已传分片，这里让浏览器先问一句。
const handleBeforeUnload = (event) => {
  if (!uploading.value) return
  event.preventDefault()
  event.returnValue = ''
}

// 打开弹层时挂上标记类，锁背景滚动的规则只在窄屏生效（见样式里的说明）。
const overlayOpen = computed(
  () => !guideOpen.value && (sidebar.value.visible || showAuthModal.value),
)
watch(overlayOpen, (open) => {
  document.body.classList.toggle('overlay-open', open)
})

watch(
  () => sidebar.value.visible,
  async (visible) => {
    if (visible) {
      focusBeforeSidebar = document.activeElement
      await nextTick()
      sidebarPanel.value?.focus()
      return
    }
    restoreFocus(focusBeforeSidebar)
    focusBeforeSidebar = null
  },
)

// 长任务给一个时间锚点，用户才不会怀疑是不是卡死了。
watch(
  () => sidebar.value.loading,
  (loading) => {
    clearInterval(elapsedTimer)
    elapsedTimer = null
    elapsedSeconds.value = 0
    if (!loading) return
    const startedAt = Date.now()
    elapsedTimer = setInterval(() => {
      elapsedSeconds.value = Math.floor((Date.now() - startedAt) / 1000)
    }, 1000)
  },
)

onMounted(() => {
  window.addEventListener('hashchange', syncGuide)
  window.addEventListener('storage', onExternalSession)
  window.addEventListener('auth-expired', handleAuthExpired)
  window.addEventListener('keydown', handleKeydown)
  window.addEventListener('online', handleOnline)
  window.addEventListener('offline', handleOffline)
  window.addEventListener('beforeunload', handleBeforeUnload)
  if (DEMO_MODE) {
    currentUser.value = { id: 1, nickname: '示例用户' }
    list.value = [DEMO_ITEM]
    openAgent(DEMO_ITEM)
    showDemoResult()
    return
  }
  const savedUser = localStorage.getItem('user')
  if (savedUser && hasAuthToken()) {
    try {
      currentUser.value = JSON.parse(savedUser)
    } catch (e) {}
  }
  fetchList({ notify: Boolean(currentUser.value) })
})
onUnmounted(() => {
  clearTimeout(searchTimer)
  audioDownload.value?.abort()
  pendingSeek?.abort()
  resetUpload()
  listRequestVersion += 1
  authRequestVersion += 1
  resetWorkspace()
  window.removeEventListener('hashchange', syncGuide)
  window.removeEventListener('storage', onExternalSession)
  window.removeEventListener('auth-expired', handleAuthExpired)
  window.removeEventListener('keydown', handleKeydown)
  window.removeEventListener('online', handleOnline)
  window.removeEventListener('offline', handleOffline)
  window.removeEventListener('beforeunload', handleBeforeUnload)
  clearTimeout(messageTimer)
  clearInterval(elapsedTimer)
  document.body.classList.remove('overlay-open')
  taskStreams.stopAll()
})
</script>
