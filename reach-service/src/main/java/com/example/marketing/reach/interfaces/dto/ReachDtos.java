package com.example.marketing.reach.interfaces.dto;

import com.example.marketing.reach.domain.execution.ExecutionStatus;
import com.example.marketing.reach.domain.execution.ShardStatus;
import com.example.marketing.reach.domain.task.ConversionGoal;
import com.example.marketing.reach.domain.task.QuietPolicy;
import com.example.marketing.reach.domain.task.TaskStatus;
import com.example.marketing.reach.domain.task.TaskType;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.domain.template.TemplateStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Request and response bodies of the reach API (docs/design/03-api.md section 3).
 */
public final class ReachDtos {

    private ReachDtos() {
    }

    public record TemplateRequest(@NotBlank @Size(max = 100) String name, @NotNull Channel channel, String title,
                                  @NotBlank String content, String link) {
    }

    /**
     * Full replacement of the editable fields; the channel cannot change.
     */
    public record TemplateUpdateRequest(@NotNull Integer version, @NotBlank @Size(max = 100) String name,
                                        String title, @NotBlank String content, String link,
                                        TemplateStatus status) {
    }

    public record TemplateResponse(Long id, String name, Channel channel, String title, String content, String link,
                                   List<String> variables, TemplateStatus status, String createdBy,
                                   Instant createdAt, Instant updatedAt, int version) {
    }

    public record PreviewRequest(Map<String, String> variables) {
    }

    public record PreviewResponse(String title, String content, String link, Set<String> missingVariables) {
    }

    /**
     * @param campaignId required for {@code CAMPAIGN_PARTICIPATION}
     */
    public record GoalRequest(@NotNull ConversionGoal type, Long campaignId) {
    }

    public record TaskRequest(@NotBlank @Size(max = 100) String name, @NotNull TaskType taskType,
                              @NotNull Channel channel, @NotNull Long templateId, Map<String, String> params,
                              Long audienceId, Instant scheduleAt, boolean sendNow, QuietPolicy quietPolicy,
                              Integer messageTtlMinutes, @Valid GoalRequest conversionGoal) {
    }

    public record TaskUpdateRequest(@NotNull Integer version, @NotNull @Valid TaskRequest task) {
    }

    public record GoalResponse(ConversionGoal type, Long campaignId) {
    }

    public record TaskResponse(Long id, String name, TaskType taskType, Channel channel, Long templateId,
                               Map<String, String> params, TaskStatus status, Long audienceId, String audienceType,
                               Integer audienceVersion, Long audienceSnapshotId, boolean sendNow, Instant scheduleAt,
                               QuietPolicy quietPolicy, int messageTtlMinutes, GoalResponse conversionGoal,
                               String createdBy, Instant finishedAt, Instant createdAt, Instant updatedAt,
                               int version) {
    }

    public record ProgressResponse(Long executionId, ExecutionStatus status, Long snapshotId, int targetCount,
                                   int shardTotal, int shardDone, boolean dispatchFinished,
                                   Map<ShardStatus, Integer> shards, String errorMessage, Instant startedAt,
                                   Instant finishedAt) {
    }

    public record InboxItem(Long messageId, Long taskId, String title, String content, String link, boolean read,
                            Instant createdAt) {
    }
}
