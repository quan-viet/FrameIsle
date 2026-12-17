<template>
  <div class="upload-wrapper">
    <input
      type="file"
      id="file-input"
      @change="handleFileChange"
      accept=".mp4,.mov,.mkv,.avi,.webm,.m4v"
      hidden
    />

    <div
      class="upload-magnet"
      :class="{ processing: uploading, 'is-dragover': isDragOver }"
      @dragenter.prevent="handleDragEnter"
      @dragover.prevent="isDragOver = true"
      @dragleave.prevent="handleDragLeave"
      @drop.prevent="handleDrop"
    >
      <div class="split-container" v-if="!uploading">
        <label
          role="button"
          tabindex="0"
          @keydown.enter.prevent="$event.currentTarget.click()"
          @keydown.space.prevent="$event.currentTarget.click()"
          for="file-input"
          class="pane-local"
        >
          <svg class="upload-art" viewBox="0 0 90 68" fill="none" aria-hidden="true">
            <path d="M4 55q41-4 82 0M21 61h22m8 0h12" stroke="#9bc5bc" stroke-linecap="round" />
            <path d="M19 48c-11-11-3-24 9-25 5-23 39-19 40 5 13 0 18 14 8 20Z" fill="#e1f0eb" />
            <path
              d="M32 49h-6a12.5 12.5 0 0 1 0-25 18.5 18.5 0 0 1 36.4 2.6 11.3 11.3 0 1 1 2 22.4H57"
              stroke="currentColor"
              stroke-width="2.8"
              stroke-linecap="round"
            />
            <path
              d="M44.5 47V27m-9 9 9-9 9 9"
              stroke="currentColor"
              stroke-width="3"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
          <span class="magnet-title" v-if="isDragOver">松开即可上传视频</span>
          <span class="magnet-title" v-else>拖放视频到这里，或<span>点击上传</span></span>
          <span class="magnet-desc">支持 MP4、MOV、MKV、AVI、WebM、M4V</span>
        </label>
        <div class="split-gap"><span>或</span></div>
        <div class="pane-url">
          <div class="url-input-box" @click.stop>
            <svg
              width="20"
              height="20"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.8"
              stroke-linecap="round"
              aria-hidden="true"
            >
              <path
                d="m10 13.8a5 5 0 0 0 7.3.2l3-3a5.15 5.15 0 0 0-7.3-7.3l-1.8 1.8M14 10.2a5 5 0 0 0-7.3-.2l-3 3a5.15 5.15 0 0 0 7.3 7.3l1.8-1.8"
              />
            </svg>
            <input
              v-model="videoUrl"
              type="text"
              inputmode="url"
              autocomplete="off"
              spellcheck="false"
              placeholder="粘贴视频链接"
              aria-describedby="link-guide"
              aria-label="视频链接"
              :disabled="uploading"
              @keyup.enter="$emit('import-url')"
            />
            <span id="link-guide">支持 B 站、YouTube、抖音等</span>
            <button
              class="url-go-btn"
              :disabled="uploading"
              @click="$emit('import-url')"
              aria-label="解析视频链接"
            >
              解析链接
              <svg
                width="17"
                height="17"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="M4 12h16m-7-7 7 7-7 7" />
              </svg>
            </button>
          </div>
        </div>
      </div>
      <div class="magnet-content busy" v-else>
        <div class="quantum-loader"></div>
        <span class="busy-text">{{ uploadProgress.label }}</span>
        <span v-if="uploadProgress.filename" class="busy-file">{{ uploadProgress.filename }}</span>
        <div
          v-if="uploadProgress.percent !== null"
          class="upload-progress"
          role="progressbar"
          aria-label="视频上传进度"
          aria-valuemin="0"
          aria-valuemax="100"
          :aria-valuenow="uploadProgress.percent"
        >
          <span :style="{ width: `${uploadProgress.percent}%` }"></span>
        </div>
        <span v-if="uploadProgress.detail" class="busy-stat" aria-live="polite">{{
          uploadProgress.detail
        }}</span>
        <span v-if="uploadProgress.warning" class="busy-warning" role="status">{{
          uploadProgress.warning
        }}</span>
        <div v-if="cancellable" class="busy-actions">
          <button type="button" @click="$emit('cancel')">取消上传</button>
        </div>
      </div>
    </div>

    <div v-if="resumeHint && !uploading" class="upload-resume" role="status">
      <span>{{ resumeHint }}</span>
      <button type="button" @click="$emit('resume')">继续上传</button>
      <button type="button" @click="$emit('discard')">重新开始</button>
    </div>
  </div>
</template>
<script setup>
import { ref } from 'vue'
const videoUrl = defineModel({ type: String, required: true })
defineProps({
  uploading: Boolean,
  uploadProgress: { type: Object, required: true },
  cancellable: Boolean,
  resumeHint: String,
})
const emit = defineEmits(['select', 'import-url', 'cancel', 'resume', 'discard'])
const isDragOver = ref(false)
let dragDepth = 0
const handleDragEnter = () => {
  dragDepth += 1
  isDragOver.value = true
}

// 拖过子元素也会触发 dragleave，用进出计数避免提示文案反复闪烁。
const handleDragLeave = () => {
  dragDepth = Math.max(0, dragDepth - 1)
  if (!dragDepth) isDragOver.value = false
}

const resetDragState = () => {
  dragDepth = 0
  isDragOver.value = false
}

function handleFileChange(event) {
  const files = Array.from(event.target.files || [])
  event.target.value = ''
  if (files.length) emit('select', files[0], files.length - 1)
}
function handleDrop(event) {
  resetDragState()
  const files = event.dataTransfer?.files
  if (files?.length) emit('select', files[0], files.length - 1)
}
</script>
