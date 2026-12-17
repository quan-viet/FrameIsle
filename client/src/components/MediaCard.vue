<template>
  <div class="project-card">
    <button
      class="delete-btn"
      :disabled="deleting"
      :title="deleting ? '正在删除…' : '删除视频'"
      :aria-label="`删除 ${item.filename}`"
      @click.stop="emit('delete', item)"
    >
      <svg
        width="18"
        height="18"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
      >
        <polyline points="3 6 5 6 21 6"></polyline>
        <path d="M19 6l-1 14H6L5 6"></path>
        <path d="M8 6V4h8v2"></path>
      </svg>
    </button>
    <div class="card-meta">
      <div class="meta-icon">
        <svg
          width="24"
          height="24"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="1.5"
          stroke-linecap="round"
          stroke-linejoin="round"
        >
          <polygon points="23 7 16 12 23 17 23 7"></polygon>
          <rect x="1" y="5" width="15" height="14" rx="2" ry="2"></rect>
        </svg>
      </div>
      <div class="meta-info">
        <div class="filename-mask" :title="item.filename">{{ item.filename }}</div>
        <div class="meta-tags">
          <span class="time-tag">{{ formatTime(item.uploadTime) }}</span>
          <span class="status-indicator" :class="statusClass" :title="statusTitle">
            {{ statusLabel }}
          </span>
        </div>
      </div>
    </div>

    <div class="action-dock">
      <button
        class="dock-item"
        :disabled="item.status !== 'COMPLETED'"
        :title="actionTitle('下载音频')"
        @click="emit('download', item)"
      >
        <span class="item-icon">
          <svg
            width="20"
            height="20"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.5"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <path d="M9 18V5l12-2v13"></path>
            <circle cx="6" cy="18" r="3"></circle>
            <circle cx="18" cy="16" r="3"></circle>
          </svg>
        </span>
        <span class="item-label">下载音频</span>
      </button>

      <button
        class="dock-item"
        :disabled="item.status !== 'COMPLETED'"
        :title="actionTitle('提取文字')"
        @click="emit('transcribe', item.id)"
      >
        <span class="item-icon">
          <svg
            width="20"
            height="20"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.5"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"></path>
            <polyline points="14 2 14 8 20 8"></polyline>
            <line x1="16" y1="13" x2="8" y2="13"></line>
            <line x1="16" y1="17" x2="8" y2="17"></line>
            <polyline points="10 9 9 9 8 9"></polyline>
          </svg>
        </span>
        <span class="item-label">提取文字</span>
      </button>

      <button
        class="dock-item ai-core"
        :disabled="item.status !== 'COMPLETED'"
        :title="actionTitle('开始 AI 分析')"
        @click="emit('analyze', item)"
      >
        <span class="item-icon">
          <svg
            width="18"
            height="18"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.7"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M10 5c0 5-3 8-8 8 5 0 8 3 8 8 0-5 3-8 8-8-5 0-8-3-8-8ZM19 2v6m-3-3h6" />
          </svg>
        </span>
        <div class="label-group">
          <span class="item-label">AI 分析</span>
        </div>
      </button>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  item: { type: Object, required: true },
  task: { type: Object, default: null },
  deleting: { type: Boolean, default: false },
})
const emit = defineEmits(['delete', 'download', 'transcribe', 'analyze'])
const statusClass = computed(() =>
  props.task ? 'processing' : mediaStatusClass(props.item.status),
)
const statusLabel = computed(() =>
  props.task
    ? props.task.type === 'ai'
      ? 'ANALYZING'
      : 'TRANSCRIBING'
    : mediaStatusLabel(props.item.status),
)
const statusTitle = computed(() =>
  !props.task
    ? null
    : props.task.type === 'ai'
      ? 'AI 分析正在后台执行，完成后会提示你'
      : '文字提取正在后台执行，完成后会提示你',
)
const actionTitle = (label) =>
  props.item.status === 'COMPLETED' ? null : `视频尚未处理完成，暂时无法${label}`

const mediaStatusClass = (status) =>
  ['COMPLETED', 'PROCESSING', 'FAILED'].includes(status) ? status.toLowerCase() : 'unknown'
const mediaStatusLabel = (status) =>
  ({
    COMPLETED: 'READY',
    PROCESSING: 'PROCESSING',
    FAILED: 'FAILED',
  })[status] || 'PENDING'

const formatTime = (timeStr) => {
  if (!timeStr) return '--'
  const date = new Date(timeStr)
  if (Number.isNaN(date.getTime())) return '--'
  return `${date.getMonth() + 1}/${date.getDate()} ${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
}
</script>
