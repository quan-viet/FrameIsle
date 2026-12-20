package com.example.server.service;

import com.example.server.dto.AnalysisTaskMsg;
import com.example.server.entity.FailedAnalysisTask;
import com.example.server.mapper.FailedAnalysisTaskMapper;
import java.time.LocalDateTime;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class FailedAnalysisTaskService {

  private static final String STATUS_FAILED = "FAILED";

  /** 毒消息可能连 mediaId 都没有，用哨兵值占位，保证失败台账可写。 */
  private static final long UNKNOWN_MEDIA_ID = -1L;

  private static final Pattern BEARER_SECRET =
      Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{8,}");
  private static final Pattern NAMED_SECRET =
      Pattern.compile("(?i)((?:api[-_ ]?key|token|secret)\\s*[=:]\\s*)[^\\s,;]{8,}");
  private static final Pattern PREFIXED_SECRET = Pattern.compile("(?i)sk-[A-Za-z0-9_-]{16,}");

  private final FailedAnalysisTaskMapper taskMapper;
  private final AnalysisRuns runs;

  public FailedAnalysisTaskService(FailedAnalysisTaskMapper mapper, AnalysisRuns runs) {
    this.taskMapper = mapper;
    this.runs = runs;
  }

  public void record(AnalysisTaskMsg message, long attempts, Throwable error) {
    Throwable root = rootCause(error);
    FailedAnalysisTask task = new FailedAnalysisTask();
    // 台账各列都是 NOT NULL，而毒消息恰恰可能缺字段、或 goal 超过列宽。
    // 这里补占位值并按列宽截断：写台账本身失败的话，失败任务就彻底没有排查抓手了。
    task.setMediaId(message.getMediaId() == null ? UNKNOWN_MEDIA_ID : message.getMediaId());
    task.setAction(column(message.getAction(), "UNKNOWN", 32));
    task.setMode(column(message.getMode(), "GENERAL", 32));
    task.setContentHash(column(message.getContentHash(), "unknown", 128));
    task.setUserGoal(column(message.getUserGoal(), "(消息缺少分析目标)", 500));
    task.setAttemptCount((int) attempts);
    task.setErrorType(column(root.getClass().getSimpleName(), "UnknownError", 128));
    task.setErrorMessage(sanitizeError(root.getMessage()));
    task.setStatus(STATUS_FAILED);
    task.setCreatedAt(LocalDateTime.now());
    task.setUpdatedAt(LocalDateTime.now());
    taskMapper.insert(task);
  }

  /** 补齐 NOT NULL 列并截断到列宽，避免台账写入因缺字段或超长而失败。 */
  private String column(String value, String fallback, int maxLength) {
    String text = value == null || value.isBlank() ? fallback : value;
    return text.length() <= maxLength ? text : text.substring(0, maxLength);
  }

  private Throwable rootCause(Throwable error) {
    Throwable current = error;
    for (int depth = 0;
        depth < 16 && current.getCause() != null && current.getCause() != current;
        depth++) {
      current = current.getCause();
    }
    return current;
  }

  private String truncate(String value, int maxLength) {
    if (value == null || value.length() <= maxLength) return value;
    return value.substring(0, maxLength);
  }

  private String sanitizeError(String value) {
    if (value == null) return null;
    String sanitized = BEARER_SECRET.matcher(value).replaceAll("$1****");
    sanitized = NAMED_SECRET.matcher(sanitized).replaceAll("$1****");
    sanitized = PREFIXED_SECRET.matcher(sanitized).replaceAll("****");
    return truncate(sanitized, 1_000);
  }

  // A failed insert rolls the delete back. Concurrent consumers cannot record the same run twice.
  @org.springframework.transaction.annotation.Transactional
  public boolean recordAndFinish(
      AnalysisTaskMsg message,
      long attempts,
      Throwable failure,
      boolean onlyUnclaimed,
      Runnable stage) {
    return runs.fail(
        message,
        attempts,
        onlyUnclaimed,
        () -> {
          record(message, attempts, failure);
          stage.run();
        });
  }
}
