package com.example.server.controller;

import com.example.server.common.Result;
import com.example.server.dto.AnalysisMode;
import com.example.server.dto.TaskEvent;
import com.example.server.dto.TaskStage;
import com.example.server.dto.TaskStatus;
import com.example.server.entity.MediaFile;
import com.example.server.service.AgentCheckpointService;
import com.example.server.service.AudioExportService;
import com.example.server.service.AuthService;
import com.example.server.service.MediaService;
import com.example.server.service.TaskEventService;
import com.example.server.service.TranscriptionTaskService;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/analysis")
public class MediaProcessingController {

  private static final Logger log = LoggerFactory.getLogger(MediaProcessingController.class);

  private final AgentCheckpointService checkpoints;
  private final AudioExportService audioExportService;
  private final MediaService mediaService;
  private final TranscriptionTaskService transcriptionTaskService;
  private final TaskEventService taskEventService;

  public MediaProcessingController(
      AgentCheckpointService checkpoints,
      AudioExportService audioExportService,
      MediaService mediaService,
      TranscriptionTaskService transcriptionTaskService,
      TaskEventService taskEventService) {
    this.checkpoints = checkpoints;
    this.audioExportService = audioExportService;
    this.mediaService = mediaService;
    this.transcriptionTaskService = transcriptionTaskService;
    this.taskEventService = taskEventService;
  }

  @PostMapping("/transcribe")
  public ResponseEntity<Result<Void>> transcribe(
      @RequestParam Long id, @RequestAttribute(AuthService.REQUEST_USER_ID) Long userId) {
    mediaService.requireOwnedMedia(id, userId);
    var context = checkpoints.loadContext(id);
    if (checkpoints.courseReady(id, context) && !context.coverage().degraded())
      return ResponseEntity.ok(Result.ok());
    transcriptionTaskService.queue(id);
    // 异步受理：202 Accepted，结果由 transcription-status / SSE 获取。
    return ResponseEntity.accepted().body(Result.ok());
  }

  public record Paragraph(long startMs, long endMs, String transcript) {}

  public record Transcript(boolean ready, String warning, java.util.List<Paragraph> segments) {}

  @GetMapping("/transcript-segments")
  public Result<Transcript> transcript(
      @RequestParam Long id, @RequestAttribute(AuthService.REQUEST_USER_ID) Long userId) {
    mediaService.requireOwnedMetadata(id, userId);
    var context = checkpoints.loadContext(id);
    if (context == null || context.segments().isEmpty())
      return Result.ok(new Transcript(false, "", java.util.List.of()));
    var lines =
        context.segments().stream()
            .filter(s -> !s.transcript().isBlank())
            .sorted(
                java.util.Comparator.comparingLong(
                    com.example.server.dto.VideoContext.VideoSegment::startMs))
            .map(s -> new Paragraph(s.startMs(), s.endMs(), s.transcript()))
            .toList();
    return Result.ok(
        new Transcript(checkpoints.courseReady(id, context), context.coverage().warning(), lines));
  }

  @GetMapping("/transcription-status")
  public Result<TaskStatus> transcriptionStatus(
      @RequestParam Long id, @RequestAttribute(AuthService.REQUEST_USER_ID) Long userId) {
    MediaFile mediaFile = mediaService.requireOwnedMedia(id, userId);
    return Result.ok(transcriptionTaskService.status(mediaFile));
  }

  @GetMapping(value = "/transcription-events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter transcriptionEvents(
      @RequestParam Long id, @RequestAttribute(AuthService.REQUEST_USER_ID) Long userId) {
    mediaService.requireOwnedMedia(id, userId);
    return taskEventService.subscribe(
        id,
        TaskEventService.TRANSCRIPTION,
        "",
        AnalysisMode.GENERAL,
        () ->
            TaskEvent.of(
                transcriptionTaskService.status(mediaService.requireOwnedMedia(id, userId)),
                TaskStage.TRANSCRIPTION));
  }

  @GetMapping("/download")
  public ResponseEntity<StreamingResponseBody> download(
      @RequestParam Long id, @RequestAttribute(AuthService.REQUEST_USER_ID) Long userId) {
    MediaFile mediaFile = mediaService.requireOwnedMedia(id, userId);

    StreamingResponseBody body =
        output -> {
          Path outputPath = audioExportService.exportMp3(mediaFile);
          try {
            Files.copy(outputPath, output);
          } finally {
            Files.deleteIfExists(outputPath);
          }
        };
    String filename =
        mediaFile.getFilename() == null
            ? "audio.mp3"
            : mediaFile.getFilename().replaceAll("\\.[^.]+$", "") + ".mp3";
    String encodedName = URLEncoder.encode(filename, StandardCharsets.UTF_8);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("audio/mpeg"))
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encodedName)
        .body(body);
  }
}
