package com.example.server.service;

import com.example.server.dto.TaskStage;
import com.example.server.dto.TaskStatus;
import com.example.server.entity.MediaFile;
import com.example.server.mapper.MediaFileMapper;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class TranscriptionTaskService {

  private static final Logger log = LoggerFactory.getLogger(TranscriptionTaskService.class);
  private static final Duration ACTIVE_TTL = Duration.ofHours(2);

  @org.springframework.beans.factory.annotation.Value("${analysis.total-timeout-ms:4500000}")
  private long totalTimeoutMs = 4500000;

  private final MediaFileMapper mediaFileMapper;
  private final AiService aiService;
  private final MediaService mediaService;
  private final StringRedisTemplate redisTemplate;
  private final TaskEventService taskEventService;

  private final org.springframework.jdbc.core.JdbcTemplate db;
  private final org.redisson.api.RedissonClient locks;
  private final org.springframework.core.task.TaskExecutor worker;

  public TranscriptionTaskService(
      org.springframework.jdbc.core.JdbcTemplate db,
      org.redisson.api.RedissonClient locks,
      @org.springframework.beans.factory.annotation.Qualifier("aiTaskExecutor")
          org.springframework.core.task.TaskExecutor worker,
      MediaFileMapper mediaFileMapper,
      AiService aiService,
      MediaService mediaService,
      StringRedisTemplate redisTemplate,
      TaskEventService taskEventService) {
    this.db = db;
    this.locks = locks;
    this.worker = worker;
    this.mediaFileMapper = mediaFileMapper;
    this.aiService = aiService;
    this.mediaService = mediaService;
    this.redisTemplate = redisTemplate;
    this.taskEventService = taskEventService;
  }

  public boolean queue(Long mediaId) {
    try {
      if (db.update(
              "INSERT INTO transcription_jobs(media_id) SELECT id FROM media_files WHERE id=? FOR SHARE",
              mediaId)
          != 1) throw new java.util.NoSuchElementException("媒体已删除");
    } catch (org.springframework.dao.DuplicateKeyException duplicate) {
      return false;
    }
    setState(mediaId, TaskStatus.State.QUEUED, ACTIVE_TTL);
    taskEventService.publishTranscription(
        mediaId, TaskStatus.of(TaskStatus.State.QUEUED, "课程解析任务已排队"), TaskStage.QUEUED);
    return true;
  }

  private final java.util.Set<Long> submitted = java.util.concurrent.ConcurrentHashMap.newKeySet();

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 2000)
  public void recover() {
    for (Long id :
        db.queryForList(
            "SELECT media_id FROM transcription_jobs ORDER BY created_at LIMIT 20", Long.class)) {
      if (!submitted.add(id)) continue;
      try {
        worker.execute(
            () -> {
              try {
                var lock = locks.getLock("lock:transcription:" + id);
                if (!lock.tryLock()) return;
                try {
                  if (outstanding(id)) transcribe(id);
                } finally {
                  lock.unlock();
                }
              } finally {
                submitted.remove(id);
              }
            });
      } catch (org.springframework.core.task.TaskRejectedException busy) {
        submitted.remove(id);
        break;
      }
    }
  }

  private boolean outstanding(Long id) {
    return !db.queryForList("SELECT 1 FROM transcription_jobs WHERE media_id=?", Integer.class, id)
        .isEmpty();
  }

  public void transcribe(Long mediaId) {
    TaskStatus outcome;
    try (var ignored = AgentExecutionBudget.open(totalTimeoutMs)) {
      MediaFile mediaFile = mediaFileMapper.selectById(mediaId);
      if (mediaFile == null) return;
      setState(mediaId, TaskStatus.State.PROCESSING, ACTIVE_TTL);
      taskEventService.publishTranscription(
          mediaId, TaskStatus.of(TaskStatus.State.PROCESSING, "正在提取语音与课件文字"), TaskStage.ASR);
      String transcript = aiService.prepareCourse(mediaFile).transcriptText();
      MediaFile update = new MediaFile();
      update.setId(mediaId);
      update.setTranscriptText(transcript);
      // Analysis can finish while ASR is running. Update only the transcript so an older
      // MediaFile snapshot cannot overwrite the newly saved AI result or other fields.
      if (mediaFileMapper.updateById(update) == 0) return;
      mediaService.invalidateUserList(mediaFile.getUserId());
      setState(mediaId, TaskStatus.State.COMPLETED, Duration.ofDays(7));
      outcome = TaskStatus.completed(transcript);
      log.info("transcription_completed mediaId={}", mediaId);
    } catch (Exception e) {
      setState(mediaId, TaskStatus.State.FAILED, Duration.ofHours(1));
      String reason =
          e instanceof AgentExecutionBudget.DeadlineExceededException
              ? "本次分析超时"
              : e instanceof AgentLoopService.BudgetExceededException
                  ? e.getMessage()
                  : "视频未解析出有效语音或画面文字".equals(e.getMessage())
                      ? "课程中没有可识别的语音或画面文字"
                      : "ASR 和 OCR 分支均失败".equals(e.getMessage())
                          ? "语音和画面识别均失败，请检查转写服务与 OCR 模型"
                          : "课程解析失败，请稍后重试";
      outcome = TaskStatus.of(TaskStatus.State.FAILED, reason);
      log.error("transcription_failed mediaId={}", mediaId, e);
    } finally {
      db.update("DELETE FROM transcription_jobs WHERE media_id=?", mediaId);
      clearActive(mediaId);
    }
    // 释放队列记录后再发布终态，避免重连的快照仍显示正在解析。
    taskEventService.publishTranscription(
        mediaId,
        outcome,
        outcome.state() == TaskStatus.State.COMPLETED ? TaskStage.COMPLETED : TaskStage.FAILED);
  }

  public TaskStatus status(MediaFile mediaFile) {
    if (outstanding(mediaFile.getId())) {
      return TaskStatus.of(TaskStatus.State.PROCESSING, "课程解析已排队或执行中");
    }
    boolean hasTranscript =
        mediaFile.getTranscriptText() != null && !mediaFile.getTranscriptText().isBlank();
    String stateValue;
    try {
      stateValue = redisTemplate.opsForValue().get(stateKey(mediaFile.getId()));
      if ((TaskStatus.State.QUEUED.name().equals(stateValue)
              || TaskStatus.State.PROCESSING.name().equals(stateValue))
          && Boolean.TRUE.equals(redisTemplate.hasKey(activeKey(mediaFile.getId())))) {
        TaskStatus.State state = TaskStatus.State.valueOf(stateValue);
        return TaskStatus.of(state, state == TaskStatus.State.QUEUED ? "课程解析任务已排队" : "正在解析课程");
      }
    } catch (RuntimeException e) {
      // Runtime state is advisory when a durable transcript is already available.
      if (!hasTranscript) throw e;
      log.warn("transcription_state_read_failed_using_saved_text mediaId={}", mediaFile.getId(), e);
      return TaskStatus.completed(mediaFile.getTranscriptText());
    }
    if ("FAILED".equals(stateValue))
      return new TaskStatus(
          TaskStatus.State.FAILED,
          hasTranscript ? mediaFile.getTranscriptText() : null,
          hasTranscript ? "本次解析失败，已保留上次文字" : "课程解析失败，请稍后重试");
    if (hasTranscript) {
      return TaskStatus.completed(mediaFile.getTranscriptText());
    }
    if (stateValue == null) {
      boolean active = Boolean.TRUE.equals(redisTemplate.hasKey(activeKey(mediaFile.getId())));
      return active
          ? TaskStatus.of(TaskStatus.State.PROCESSING, "正在解析课程")
          : TaskStatus.of(TaskStatus.State.NOT_STARTED, "尚未提交课程解析任务");
    }
    try {
      return statusFor(TaskStatus.State.valueOf(stateValue), mediaFile);
    } catch (IllegalArgumentException e) {
      log.warn("invalid_transcription_state mediaId={} state={}", mediaFile.getId(), stateValue);
      return TaskStatus.of(TaskStatus.State.NOT_STARTED, "任务状态不可用");
    }
  }

  private TaskStatus statusFor(TaskStatus.State state, MediaFile mediaFile) {
    return switch (state) {
      case COMPLETED -> TaskStatus.completed(mediaFile.getTranscriptText());
      case FAILED -> TaskStatus.of(state, "课程解析失败，请稍后重试");
      case QUEUED, PROCESSING -> TaskStatus.of(TaskStatus.State.FAILED, "课程解析任务已中断，请重新提交");
      case NOT_STARTED -> TaskStatus.of(state, "尚未提交课程解析任务");
    };
  }

  private void setState(Long mediaId, TaskStatus.State state, Duration ttl) {
    try {
      redisTemplate.opsForValue().set(stateKey(mediaId), state.name(), ttl);
    } catch (RuntimeException e) {
      log.warn("transcription_state_write_failed mediaId={} state={}", mediaId, state, e);
    }
  }

  private void clearActive(Long mediaId) {
    try {
      redisTemplate.delete(activeKey(mediaId));
    } catch (RuntimeException e) {
      log.warn("transcription_active_cleanup_failed mediaId={}", mediaId, e);
    }
  }

  private String activeKey(Long mediaId) {
    return "transcription:active:" + mediaId;
  }

  private String stateKey(Long mediaId) {
    return "transcription:state:" + mediaId;
  }
}
