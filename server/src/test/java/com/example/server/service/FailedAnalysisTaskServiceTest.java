package com.example.server.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.server.dto.*;
import com.example.server.entity.FailedAnalysisTask;
import com.example.server.mapper.FailedAnalysisTaskMapper;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FailedAnalysisTaskServiceTest {
  @Test
  void cyclicExceptionCausesCannotHangTheWorkerWhileRecordingFailure() {
    var mapper = mock(FailedAnalysisTaskMapper.class);
    var service = new FailedAnalysisTaskService(mapper, mock(AnalysisRuns.class));
    RuntimeException first = new RuntimeException("first");
    RuntimeException second = new RuntimeException("second", first);
    first.initCause(second);
    assertTimeoutPreemptively(
        Duration.ofSeconds(1),
        () ->
            service.record(
                new AnalysisTaskMsg(7L, AnalysisTaskMsg.START_ANALYSIS, "hash", "goal"), 3, first));
    var task = ArgumentCaptor.forClass(FailedAnalysisTask.class);
    verify(mapper).insert(task.capture());
    assertEquals("RuntimeException", task.getValue().getErrorType());
    assertTrue(List.of("first", "second").contains(task.getValue().getErrorMessage()));
  }
}
