<template>
  <div class="stage" :class="{ studying: selectedCourse, signed: currentUser }">
    <header class="topbar">
      <div class="brand"><img src="/mark.svg" width="36" height="36" alt="" />FrameIsle</div>
      <div class="nav-actions">
        <span role="status" v-if="systemStatusText" :class="{ error: isOffline }">{{
          systemStatusText
        }}</span>
        <button v-if="audioDownload" @click="audioDownload.abort()">
          取消音频下载 {{ audioBytes ? formatBytes(audioBytes) : '' }}
        </button>
        <template v-if="currentUser">
          <span class="username">{{ currentUser.nickname || currentUser.username }}</span>
          <button class="icon" title="退出登录" aria-label="退出登录" @click="logout">
            <svg viewBox="0 0 24 24"><path d="M9 4H4v16h5m6-13 5 5-5 5m5-5H9" /></svg>
          </button>
        </template>
        <button v-else class="primary" @click="openAuthModal">登录 / 注册</button>
      </div>
    </header>
    <StudyWorkspace
      v-if="selectedCourse"
      :key="selectedCourse.id"
      :course="selectedCourse"
      :task-streams="taskStreams"
      :show-message="showMsg"
      @back="leaveCourse"
    />
    <main v-show="!selectedCourse" class="library">
      <section class="hero">
        <h1><strong>帧</strong>是视频每一帧</h1>
        <p>导入一节课，拍下题目或笔记，找到老师讲过的那一刻。</p>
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
      </section>
      <section v-if="currentUser" class="collection" aria-label="我的课程">
        <div class="row">
          <h2>我的课程</h2>
          <label class="search">
            <svg viewBox="0 0 24 24">
              <circle cx="10.5" cy="10.5" r="7.2" />
              <path d="m16 16 5 5" />
            </svg>
            <input
              type="search"
              placeholder="搜索课程"
              aria-label="按名称搜索课程"
              v-model="searchQuery"
            />
          </label>
        </div>
        <MediaCard
          v-for="item in visibleList"
          :key="item.id"
          :item="item"
          :task="activeTaskByMedia.get(String(item.id))"
          :deleting="deletingId === item.id"
          @open="enterCourse"
          @download="downloadAudio"
          @delete="deleteItem"
        />
        <p v-if="listError" class="empty error" role="alert">
          {{ listError }} <button @click="fetchList()">重试</button>
        </p>
        <p v-else-if="listLoading" class="empty" role="status">正在加载课程…</p>
        <div v-else-if="!visibleList.length" class="empty">
          <template v-if="searchQuery"
            >没有符合条件的课程 <button @click="searchQuery = ''">清空搜索</button></template
          >
          <template v-else>还没有课程，上传视频或粘贴链接即可添加。</template>
        </div>
        <button class="load-more" v-else-if="hasMore" @click="fetchList({ more: true })">
          加载更多
        </button>
      </section>
    </main>
    <div
      v-if="message"
      class="notice"
      :class="{ error: messageIsError }"
      :role="messageIsError ? 'alert' : 'status'"
    >
      {{ message
      }}<button
        v-if="messageIsError"
        class="close-btn"
        @click="dismissMessage"
        aria-label="关闭提示"
      >
        ×
      </button>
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
  </div>
</template>

<script setup>
import { useAudioDownload } from './useAudioDownload.js'
import { formatBytes } from './chunkUpload.js'
import UploadPanel from './components/UploadPanel.vue'
import { useVideoUpload } from './useVideoUpload.js'
import AuthDialog from './components/AuthDialog.vue'
import { computed, nextTick, ref, watch, onMounted, onUnmounted } from 'vue'
import { apiRequest, captureAuthSession, clearAuthToken, hasAuthToken, setAuthToken } from './api'
import { createTaskStreams } from './taskEvents'
import MediaCard from './components/MediaCard.vue'
import StudyWorkspace from './components/StudyWorkspace.vue'
import { clearAnalysisDrafts } from './useAnalysisWorkspace.js'
const selectedCourse = ref(null)
let courseTrigger,
  libraryScroll = 0
const enterCourse = (course) => {
  libraryScroll = window.scrollY
  courseTrigger = document.activeElement
  selectedCourse.value = course
  window.scrollTo(0, 0)
}
const leaveCourse = async () => {
  selectedCourse.value = null
  await nextTick()
  window.scrollTo(0, libraryScroll)
  courseTrigger?.focus({ preventScroll: true })
}
const MESSAGE_TIMEOUT_MS = 4000
const message = ref('')
const messageIsError = ref(false)
const list = ref([])
const listLoading = ref(false)
const listError = ref('')
let listRequestVersion = 0
let authRequestVersion = 0
const searchQuery = ref('')
const deletingId = ref(null)
const isOffline = ref(typeof navigator !== 'undefined' && navigator.onLine === false)
const activeTasks = ref([])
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
let focusBeforeAuth = null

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
  return ''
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
  showMsg: (...args) => showMsg(...args),
  fetchList: async (options) => {
    if (searchQuery.value) {
      searchQuery.value = ''
      await nextTick()
      clearTimeout(searchTimer)
    }
    return fetchList(options)
  },
  openAuthModal: () => openAuthModal(),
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
const deleteItem = async (item) => {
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
      taskStreams.stopMedia(item.id)
      clearAnalysisDrafts(item.id)
    } else {
      showMsg('' + text, true)
    }
  } catch (e) {
    if (!isCurrentSession()) return
    showMsg('删除请求失败', true)
  } finally {
    if (isCurrentSession()) deletingId.value = null
  }
}

const { audioBytes, audioDownload, downloadAudio } = useAudioDownload(showMsg)
const restoreFocus = (element) => {
  if (element?.isConnected && typeof element.focus === 'function') element.focus()
}

const openAuthModal = () => {
  if (showAuthModal.value) return
  focusBeforeAuth = document.activeElement
  showAuthModal.value = true
  authMessage.value = ''
  authMode.value = 'login'
  authForm.value = { username: '', password: '', nickname: '' }
}
const closeAuthModal = () => {
  authRequestVersion += 1
  authLoading.value = false
  showAuthModal.value = false
  restoreFocus(focusBeforeAuth)
  focusBeforeAuth = null
}
const handleKeydown = (event) => {
  if (showAuthModal.value && event.key === 'Escape') closeAuthModal()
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
      showMsg(`欢迎回来，${data.userInfo.nickname || data.userInfo.username}`)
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
  if (!['authToken', 'user', null].includes(event.key)) return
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
  selectedCourse.value = null
  hasMore.value = false
  message.value = ''
  audioDownload.value?.abort()
  resetUpload()
  listRequestVersion += 1
  authRequestVersion += 1
  authLoading.value = false
  deletingId.value = null
  listLoading.value = false
  listError.value = ''
  taskStreams.stopAll()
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
watch(showAuthModal, (open) => document.body.classList.toggle('overlay-open', open))
onMounted(() => {
  window.addEventListener('storage', onExternalSession)
  window.addEventListener('auth-expired', handleAuthExpired)
  window.addEventListener('keydown', handleKeydown)
  window.addEventListener('online', handleOnline)
  window.addEventListener('offline', handleOffline)
  window.addEventListener('beforeunload', handleBeforeUnload)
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
  resetUpload()
  listRequestVersion += 1
  authRequestVersion += 1
  window.removeEventListener('storage', onExternalSession)
  window.removeEventListener('auth-expired', handleAuthExpired)
  window.removeEventListener('keydown', handleKeydown)
  window.removeEventListener('online', handleOnline)
  window.removeEventListener('offline', handleOffline)
  window.removeEventListener('beforeunload', handleBeforeUnload)
  clearTimeout(messageTimer)
  document.body.classList.remove('overlay-open')
  taskStreams.stopAll()
})
</script>
