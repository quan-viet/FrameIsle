package com.example.server.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.server.config.TraceScope;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

class ResourcePolicyTest {
  @Test
  void preservesFreeSpaceAndReleasesExactlyOnce() {
    long mb = 1024L * 1024;
    var budget = new MediaWorkspaceBudget(1, 4);
    assertThrows(IllegalStateException.class, () -> budget.acquire(10000, mb));
    var a = budget.acquire(10000, 5 * mb);
    assertEquals(3, a.frames());
    assertThrows(IllegalStateException.class, () -> budget.acquire(10000, 5 * mb));
    a.close();
    a.close();
    try (var b = budget.acquire(10000, 5 * mb)) {
      assertEquals(3, b.frames());
      assertThrows(IllegalStateException.class, () -> budget.acquire(10000, 5 * mb));
    }
    try (var c = budget.acquire(60000, 100 * mb)) {
      assertEquals(4, c.frames());
    }
    assertThrows(IllegalArgumentException.class, () -> new MediaWorkspaceBudget(1, 5001));
  }

  @Test
  void accountsForProviderUsageFallbackAndRemainingTokens() {
    var redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
    var t = new AgentTelemetry(redis, new ObjectMapper().findAndRegisterModules(), null);
    t.start(1L, "goal");
    try {
      t.modelCall("A", "a", "b", System.nanoTime(), new TokenUsage(40, 20));
      assertEquals(60, t.currentUsage().estimatedTokens());

      t.modelCall("B", "abcd", "总结", System.nanoTime(), null);
      assertEquals(63, t.currentUsage().estimatedTokens());
      assertEquals(6, t.outputLimit("abcd", 70));
      assertThrows(AgentLoopService.BudgetExceededException.class, () -> t.outputLimit("abcd", 64));
    } finally {
      t.clear();
    }
    assertEquals(0, t.currentUsage().estimatedTokens());
  }

  @Test
  void propagatesOnlyValidTraceIdsAndRestoresPoolThread() {
    String parent = "00-" + "1".repeat(32) + "-" + "2".repeat(16) + "-00";
    Runnable captured;
    try (var root = new TraceScope(parent, "root")) {
      String current = TraceScope.current();
      assertTrue(current.endsWith("-00"));
      assertNotEquals(parent, current);
      captured =
          TraceScope.wrap(
              () -> {
                assertEquals("1".repeat(32), TraceScope.traceId());
                assertNotEquals(current, TraceScope.current());
                throw new IllegalStateException();
              });
    }
    assertNull(TraceScope.current());
    try (var nested = new TraceScope(parent.replace("1", "0"), "next")) {
      String prior = TraceScope.current();
      assertNotEquals("0".repeat(32), TraceScope.traceId());
      assertThrows(IllegalStateException.class, captured::run);
      assertEquals(prior, TraceScope.current());
    }
    assertNull(TraceScope.current());
  }

  @Test
  void modelPreflightMustStopBeforeSubmittingOrWrappingTheFailure() {
    var executor = mock(org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor.class);
    var json = new ObjectMapper();
    var telemetry = new AgentTelemetry(null, json, null);
    var model =
        new com.example.server.utils.DeepSeekUtils(
            "fixture", "http://127.0.0.1:1/v1", "test", 1, 1, telemetry, json, executor);
    var context =
        new com.example.server.dto.VideoContext(
            "fixture",
            "goal",
            java.util.List.of(
                new com.example.server.dto.VideoContext.VideoSegment(
                    0, 1000, "fixture", null, null)));
    var exhausted =
        assertThrows(AgentLoopService.BudgetExceededException.class, () -> model.plan(context));
    verifyNoInteractions(executor);
    var loop = new AgentLoopService(model, null, null, telemetry, null, null, 1, 10000, 1);
    assertSame(
        exhausted,
        assertThrows(
            AgentLoopService.BudgetExceededException.class,
            () ->
                loop.executeWithinBudget(
                    () -> {
                      throw new IllegalStateException("wrapped", exhausted);
                    })));
  }
}
