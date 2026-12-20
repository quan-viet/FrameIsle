<template>
  <div class="upload-wrapper">
    <input
      type="file"
      ref="chooser"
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
      <div class="import-line" v-if="!uploading">
        <svg viewBox="0 0 24 24">
          <path
            d="m10 13.8a5 5 0 0 0 7.3.2l3-3a5.15 5.15 0 0 0-7.3-7.3l-1.8 1.8M14 10.2a5 5 0 0 0-7.3-.2l-3 3a5.15 5.15 0 0 0 7.3 7.3l1.8-1.8"
          />
        </svg>
        <input
          type="url"
          v-model="videoUrl"
          placeholder="粘贴课程视频链接"
          aria-label="课程视频链接"
          autocomplete="off"
          spellcheck="false"
          @keyup.enter="$emit('import-url')"
        />
        <button :disabled="!videoUrl.trim()" @click="$emit('import-url')">导入链接</button>
        <i></i>
        <button class="primary" @click="chooser.click()" title="支持 MP4、MOV、MKV、AVI、WebM、M4V">
          <svg viewBox="0 0 24 24"><path d="M12 16V3m-5 5 5-5 5 5M4 14v6h16v-6" /></svg>
          上传视频
        </button>
        <div class="drop-cover" v-if="isDragOver">松开鼠标，上传课程视频</div>
      </div>
      <div class="busy" v-else>
        <span class="progress">{{ uploadProgress.label }}</span>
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
const chooser = ref(null)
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
