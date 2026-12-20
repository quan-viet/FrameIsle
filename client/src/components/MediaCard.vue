<script setup>
import { computed } from 'vue'
const props = defineProps({
  item: { type: Object, required: true },
  task: Object,
  deleting: Boolean,
})
const emit = defineEmits(['open', 'download', 'delete'])
const disabled = computed(() => props.deleting || props.item.status !== 'COMPLETED')
const state = computed(() => {
  if (props.deleting) return '正在删除…'
  if (props.task) return props.task.type === 'ai' ? '分析中' : '解析中'
  return (
    { COMPLETED: '可播放', PROCESSING: '导入中', FAILED: '导入失败' }[props.item.status] ||
    '等待导入'
  )
})
const date = computed(() => {
  const value = new Date(props.item.uploadTime)
  return props.item.uploadTime && Number.isFinite(value.getTime())
    ? value.toLocaleDateString('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit' })
    : '--'
})
</script>
<template>
  <article class="course">
    <button class="course-main" :disabled="disabled" @click="emit('open', item)">
      <span class="art"
        ><svg viewBox="0 0 24 24"><path d="M8 5v14l11-7z" fill="currentColor" /></svg
      ></span>
      <span class="course-name">
        <strong :title="item.filename">{{ item.filename }}</strong>
        <span class="course-meta"
          ><time>{{ date }}</time
          ><span :class="{ error: item.status === 'FAILED' }">{{ state }}</span></span
        >
      </span>
    </button>
    <button
      class="audio"
      title="下载音频 MP3"
      :aria-label="'下载音频 ' + item.filename"
      :disabled="disabled"
      @click="emit('download', item)"
    >
      <svg viewBox="0 0 24 24">
        <path d="M3 16v-4a9 9 0 0 1 18 0v4M3 13h4v7H5q-2 0-2-2zm18 0h-4v7h2q2 0 2-2z" /></svg
      ><span>下载音频</span>
    </button>
    <button
      class="icon trash"
      title="删除课程"
      :aria-label="'删除 ' + item.filename"
      :disabled="deleting"
      @click="emit('delete', item)"
    >
      <svg viewBox="0 0 24 24"><path d="M3 6h18M6 6l1 15h10l1-15M9 6V3h6v3m-5 4v7m4-7v7" /></svg>
    </button>
  </article>
</template>
