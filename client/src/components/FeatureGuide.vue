<script setup>
import { onMounted, ref } from 'vue'

const heading = ref(null)
onMounted(() => heading.value.focus({ preventScroll: true }))
</script>

<template>
  <main class="feature-guide">
    <h1 ref="heading" tabindex="-1">FrameIsle 能做什么？</h1>
    <p class="lead">把长视频整理成带时间戳的笔记，方便你回看原片、核对细节、继续提问。</p>

    <div class="guide-sheet">
      <ol>
        <li>
          <h2>导入视频</h2>
          <p>
            登录后，拖入本地视频，或粘贴 B 站、YouTube
            等平台的视频链接。导入后可以在资料库里搜索视频、下载音频。
          </p>
        </li>
        <li>
          <h2>提取内容</h2>
          <p>
            语音转写把对话变成文字。分析时，系统还会识别关键帧里的课件、字幕和代码，把画面文字与讲解按时间对齐。
          </p>
        </li>
        <li>
          <h2>按目标分析</h2>
          <p>
            选择学习笔记、会议纪要或操作手册，也可以自己写要求。让 AI
            自动选择模式，或手动选择通用、学习、审查、创作。
          </p>
        </li>
        <li>
          <h2>回看与追问</h2>
          <p>
            输入关键词查找片段，点击时间戳回看可播放的原片。还可以继续追问，复制分析结果或导出
            Markdown 笔记。
          </p>
        </li>
      </ol>

      <aside>
        <div>
          <h2>看看一节课是怎么整理的</h2>
          <p>
            在示例中，<time datetime="PT2M5S">02:05</time> 的讲解和
            <time datetime="PT2M8S">02:08</time> 的课件共同说明了二叉树的前序遍历顺序。
          </p>
        </div>
        <a href="?demo" target="_blank" rel="noopener" title="在新标签页打开分析示例">
          查看分析示例
          <svg
            width="16"
            height="16"
            viewBox="0 0 24 24"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
            fill="none"
            aria-hidden="true"
          >
            <path d="M5 19 19 5M6 5h13v13" />
          </svg>
        </a>
      </aside>
    </div>
  </main>
</template>

<style scoped>
.feature-guide {
  width: min(812px, 90%);
  padding: clamp(46px, 7vh, 80px) 0 64px;
  margin: auto;
}
h1 {
  outline: none;
  text-align: center;
  font:
    bold clamp(32px, 3.25vw, 44px)/1.35 Georgia,
    var(--serif);
}
.lead {
  margin: 14px 0 34px;
  font-size: 16px;
  text-align: center;
  text-wrap: balance;
  color: var(--soft);
}
.guide-sheet {
  overflow: hidden;
  background: rgb(255 255 255 / 94%);
  border: 1px solid var(--line);
  border-radius: 20px;
  box-shadow: 0 14px 52px rgb(36 70 56 / 6%);
}
ol {
  margin: 0;
  padding: 6px 36px;
  list-style: none;
  counter-reset: step;
}
li {
  display: grid;
  grid-template-columns: 42px 124px 1fr;
  padding: 22px 0;
}
li + li {
  border-top: 1px solid var(--line);
}
li::before {
  counter-increment: step;
  content: counter(step, decimal-leading-zero);
  font:
    italic 21px/1.3 Georgia,
    serif;
  color: var(--jade);
}
h2 {
  font: bold 19px/1.5 var(--serif);
}
p {
  color: var(--soft);
  font-size: 15px;
  line-height: 1.85;
}
aside {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 36px;
  padding: 24px 36px;
  background: #eff6f2;
}
aside p {
  margin-top: 5px;
  font-size: 14px;
}
time {
  color: var(--jade);
  font-variant-numeric: tabular-nums;
}
a {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 10px 18px;
  border-radius: 9px;
  white-space: nowrap;
  background: var(--jade);
  color: white;
}
a:hover {
  background: var(--hover);
}
@media (max-width: 710px) {
  .feature-guide {
    width: calc(100% - 32px);
    padding: 38px 0;
  }
  h1 {
    font-size: clamp(26px, 7.5vw, 32px);
  }
  .lead {
    font-size: 14px;
    margin: 10px auto 24px;
  }
  ol {
    padding: 0 20px;
  }
  li {
    grid-template-columns: 36px 1fr;
    padding: 18px 0;
  }
  li p {
    grid-column: 1 / -1;
    font-size: 14px;
    margin-top: 6px;
  }
  aside {
    display: block;
    padding: 20px;
  }
  a {
    margin-top: 16px;
  }
}
</style>
