package com.example.server.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** 只接受本人修订的计划，不接收或统计用户评分。 */
public record AgentFeedback(
    @NotNull Long mediaId,
    @NotBlank @Size(max = 500) String goal,
    String mode,
    @Size(max = 500) String correctedGoal,
    @NotNull @Size(min = 1, max = 5) List<@NotBlank @Size(max = 500) String> correctedTasks,
    Instant createdAt) {
  public AgentFeedback normalized() {
    return normalized(AnalysisMode.fromNullable(mode));
  }

  public AgentFeedback normalized(AnalysisMode analysisMode) {
    return new AgentFeedback(
        mediaId,
        goal.trim(),
        analysisMode.name(),
        correctedGoal == null ? null : correctedGoal.trim(),
        correctedTasks.stream().map(String::trim).toList(),
        Instant.now());
  }
}
