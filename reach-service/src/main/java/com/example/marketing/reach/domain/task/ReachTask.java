package com.example.marketing.reach.domain.task;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.domain.template.TemplateText;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Builder;
import lombok.Getter;

/**
 * Reach task aggregate and its state machine (PRD 6.10). Scheduled tasks only in M4; event tasks come in M5.
 *
 * <pre>
 * DRAFT -schedule-&gt; SCHEDULED -due-&gt; RUNNING -all shards done-&gt; COMPLETED
 * SCHEDULED / RUNNING / PAUSED -cancel-&gt; CANCELLED;  RUNNING &lt;-pause / resume-&gt; PAUSED
 * RUNNING / PAUSED -audience snapshot failed-&gt; FAILED
 * </pre>
 */
@Getter
@Builder(toBuilder = true)
public class ReachTask {

    public static final int NAME_MAX = 100;
    public static final int DEFAULT_TTL_MINUTES = 1440;
    public static final int MAX_TTL_MINUTES = 7 * 1440;
    public static final int MAX_PARAMS = 50;
    public static final int PARAM_VALUE_MAX = 500;
    public static final Duration MIN_LEAD_TIME = Duration.ofMinutes(1);

    private final Long id;
    private final String name;
    private final TaskType taskType;
    private final Channel channel;
    private final Long templateId;
    private final Map<String, String> params;
    private final TaskStatus status;
    private final Long audienceId;
    private final String audienceType;
    private final Integer audienceVersion;
    private final Long audienceSnapshotId;
    private final boolean sendNow;
    private final Instant scheduleAt;
    private final QuietPolicy quietPolicy;
    private final int messageTtlMinutes;
    private final ConversionGoal conversionGoal;
    private final Long goalCampaignId;
    private final String createdBy;
    private final Instant finishedAt;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final int version;

    public static ReachTask draft(long id, TaskDraft draft, String createdBy, Instant now) {
        TaskDraft valid = validate(draft, now);
        return builder().id(id).createdBy(createdBy).createdAt(now).status(TaskStatus.DRAFT).version(0)
                .build().withDraft(valid, now);
    }

    /**
     * Replaces the draft fields (PRD 6.10: only before scheduling).
     */
    public ReachTask change(TaskDraft draft, Instant now) {
        requireStatus(Set.of(TaskStatus.DRAFT), "edit");
        if (draft.taskType() != null && draft.taskType() != taskType) {
            throw invalid("taskType", "cannot change");
        }
        return withDraft(validate(draft, now), now);
    }

    /**
     * DRAFT → SCHEDULED with the locked audience; a send-now task is due right away.
     */
    public ReachTask schedule(AudienceLock lock, Instant now) {
        requireStatus(Set.of(TaskStatus.DRAFT), "schedule");
        Instant at = sendNow ? now : scheduleAt;
        if (!sendNow) {
            requireLeadTime(at, now);
        }
        return toBuilder().status(TaskStatus.SCHEDULED).scheduleAt(at).audienceType(lock.audienceType())
                .audienceVersion(lock.versionNo()).audienceSnapshotId(lock.snapshotId()).updatedAt(now).build();
    }

    public ReachTask start(Instant now) {
        requireStatus(Set.of(TaskStatus.SCHEDULED), "start");
        return toBuilder().status(TaskStatus.RUNNING).updatedAt(now).build();
    }

    public ReachTask pause(Instant now) {
        requireStatus(Set.of(TaskStatus.RUNNING), "pause");
        return toBuilder().status(TaskStatus.PAUSED).updatedAt(now).build();
    }

    public ReachTask resume(Instant now) {
        requireStatus(Set.of(TaskStatus.PAUSED), "resume");
        return toBuilder().status(TaskStatus.RUNNING).updatedAt(now).build();
    }

    public ReachTask cancel(Instant now) {
        requireStatus(Set.of(TaskStatus.SCHEDULED, TaskStatus.RUNNING, TaskStatus.PAUSED), "cancel");
        return toBuilder().status(TaskStatus.CANCELLED).finishedAt(now).updatedAt(now).build();
    }

    public ReachTask complete(Instant now) {
        requireStatus(Set.of(TaskStatus.RUNNING), "complete");
        return toBuilder().status(TaskStatus.COMPLETED).finishedAt(now).updatedAt(now).build();
    }

    public ReachTask fail(Instant now) {
        requireStatus(Set.of(TaskStatus.RUNNING, TaskStatus.PAUSED), "fail");
        return toBuilder().status(TaskStatus.FAILED).finishedAt(now).updatedAt(now).build();
    }

    public void requireDeletable() {
        requireStatus(Set.of(TaskStatus.DRAFT), "delete");
    }

    /**
     * End of the validity period of a message planned at {@code planSendAt} (PRD 6.14 rule 3).
     */
    public Instant expireAt(Instant planSendAt) {
        return planSendAt.plus(Duration.ofMinutes(messageTtlMinutes));
    }

    private ReachTask withDraft(TaskDraft draft, Instant now) {
        return toBuilder().name(draft.name().trim()).taskType(draft.taskType()).channel(draft.channel())
                .templateId(draft.templateId()).params(Map.copyOf(draft.params())).audienceId(draft.audienceId())
                .sendNow(draft.sendNow()).scheduleAt(draft.sendNow() ? null : draft.scheduleAt())
                .quietPolicy(draft.quietPolicy()).messageTtlMinutes(draft.messageTtlMinutes())
                .conversionGoal(draft.conversionGoal()).goalCampaignId(draft.goalCampaignId()).updatedAt(now)
                .build();
    }

    private void requireStatus(Set<TaskStatus> allowed, String action) {
        if (!allowed.contains(status)) {
            throw new BizException(ReachErrorCode.TASK_STATUS_INVALID,
                    "Cannot " + action + " a task in status " + status);
        }
    }

    private static TaskDraft validate(TaskDraft draft, Instant now) {
        if (draft.name() == null || draft.name().isBlank() || draft.name().trim().length() > NAME_MAX) {
            throw invalid("name", "is required, at most " + NAME_MAX + " characters");
        }
        if (draft.taskType() == null) {
            throw invalid("taskType", "must be SCHEDULED or EVENT");
        }
        if (draft.taskType() == TaskType.EVENT) {
            throw invalid("taskType", "event tasks are not available yet");
        }
        if (draft.channel() == null) {
            throw invalid("channel", "must be APP_PUSH, SMS, EMAIL or IN_APP");
        }
        if (draft.templateId() == null) {
            throw invalid("templateId", "is required");
        }
        if (draft.audienceId() == null) {
            throw invalid("audienceId", "is required for scheduled tasks");
        }
        if (!draft.sendNow()) {
            if (draft.scheduleAt() == null) {
                throw invalid("scheduleAt", "is required unless sendNow is true");
            }
            requireLeadTime(draft.scheduleAt(), now);
        }
        Map<String, String> params = draft.params() == null ? Map.of() : draft.params();
        if (params.size() > MAX_PARAMS) {
            throw invalid("params", "at most " + MAX_PARAMS + " entries");
        }
        Map<String, String> copy = new LinkedHashMap<>();
        params.forEach((key, value) -> {
            if (key == null || !TemplateText.NAME.matcher(key).matches()) {
                throw invalid("params", "invalid name " + key);
            }
            if (value == null || value.length() > PARAM_VALUE_MAX) {
                throw invalid("params." + key, "is required, at most " + PARAM_VALUE_MAX + " characters");
            }
            copy.put(key, value);
        });
        int ttl = draft.messageTtlMinutes() == null ? DEFAULT_TTL_MINUTES : draft.messageTtlMinutes();
        if (ttl < 1 || ttl > MAX_TTL_MINUTES) {
            throw invalid("messageTtlMinutes", "must be 1-" + MAX_TTL_MINUTES);
        }
        ConversionGoal goal = draft.conversionGoal() == null ? ConversionGoal.NONE : draft.conversionGoal();
        if (goal == ConversionGoal.CAMPAIGN_PARTICIPATION && draft.goalCampaignId() == null) {
            throw invalid("conversionGoal.campaignId", "is required for CAMPAIGN_PARTICIPATION");
        }
        if (goal == ConversionGoal.NONE && draft.goalCampaignId() != null) {
            throw invalid("conversionGoal.campaignId", "needs a conversion goal type");
        }
        QuietPolicy quiet = draft.quietPolicy() == null ? QuietPolicy.DEFER : draft.quietPolicy();
        return new TaskDraft(draft.name(), draft.taskType(), draft.channel(), draft.templateId(), copy,
                draft.audienceId(), draft.scheduleAt(), draft.sendNow(), quiet, ttl, goal, draft.goalCampaignId());
    }

    private static void requireLeadTime(Instant scheduleAt, Instant now) {
        if (scheduleAt.isBefore(now.plus(MIN_LEAD_TIME))) {
            throw new BizException(ReachErrorCode.SCHEDULE_TIME_INVALID, null,
                    List.of(new FieldViolation("scheduleAt", "must be at least 1 minute from now")));
        }
    }

    private static BizException invalid(String field, String message) {
        return new BizException(ReachErrorCode.TASK_CONFIG_INVALID, field + " " + message,
                List.of(new FieldViolation(field, message)));
    }
}
