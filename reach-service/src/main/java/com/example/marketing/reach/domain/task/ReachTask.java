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
 * Reach task aggregate and its state machines (PRD 6.10).
 *
 * <pre>
 * Scheduled: DRAFT -schedule-&gt; SCHEDULED -due-&gt; RUNNING -all shards done-&gt; COMPLETED
 *            SCHEDULED / RUNNING / PAUSED -cancel-&gt; CANCELLED;  SCHEDULED / RUNNING -pause-&gt; PAUSED -resume-&gt;
 *            back where it was;  RUNNING / PAUSED -audience snapshot failed-&gt; FAILED
 * Event:     DRAFT -activate-&gt; ACTIVE &lt;-pause / resume-&gt; PAUSED;  ACTIVE / PAUSED -end-&gt; ENDED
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
    public static final int DEFAULT_DELAY_MINUTES = 30;
    public static final int MIN_DELAY_MINUTES = 10;
    public static final int MAX_DELAY_MINUTES = 1440;
    public static final int DEFAULT_COOLDOWN_HOURS = 24;
    public static final int MAX_COOLDOWN_HOURS = 168;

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
    private final TriggerType triggerType;
    private final Integer delayMinutes;
    private final Long triggerCampaignId;
    private final Integer cooldownHours;
    private final Instant activeFrom;
    private final Instant activeTo;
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

    public boolean event() {
        return taskType == TaskType.EVENT;
    }

    /**
     * Replaces the draft fields (PRD 6.10: only before scheduling or activation).
     */
    public ReachTask change(TaskDraft draft, Instant now) {
        requireStatus(Set.of(TaskStatus.DRAFT), "edit");
        if (draft.taskType() != null && draft.taskType() != taskType) {
            throw invalid("taskType", "cannot change");
        }
        return withDraft(validate(draft, now), now);
    }

    /**
     * Scheduled task: DRAFT → SCHEDULED with the locked audience; a send-now task is due right away.
     */
    public ReachTask schedule(AudienceLock lock, Instant now) {
        requireType(TaskType.SCHEDULED, "schedule");
        requireStatus(Set.of(TaskStatus.DRAFT), "schedule");
        Instant at = sendNow ? now : scheduleAt;
        if (!sendNow) {
            requireLeadTime(at, now);
        }
        return withLock(lock).status(TaskStatus.SCHEDULED).scheduleAt(at).updatedAt(now).build();
    }

    /**
     * Event task: DRAFT → ACTIVE; the audience filter (if any) is locked at activation (PRD 6.9.4 rule 3).
     *
     * @param lock {@code null} when the task has no audience filter
     */
    public ReachTask activate(AudienceLock lock, Instant now) {
        requireType(TaskType.EVENT, "activate");
        requireStatus(Set.of(TaskStatus.DRAFT), "activate");
        if (activeTo != null && !activeTo.isAfter(now)) {
            throw invalid("activeTo", "is already over");
        }
        ReachTaskBuilder builder = lock == null ? toBuilder() : withLock(lock);
        return builder.status(TaskStatus.ACTIVE).updatedAt(now).build();
    }

    public ReachTask start(Instant now) {
        requireStatus(Set.of(TaskStatus.SCHEDULED), "start");
        return toBuilder().status(TaskStatus.RUNNING).updatedAt(now).build();
    }

    /**
     * RUNNING / ACTIVE → PAUSED; SCHEDULED → PAUSED as well (P1, e.g. the goal campaign went offline).
     */
    public ReachTask pause(Instant now) {
        requireStatus(Set.of(TaskStatus.RUNNING, TaskStatus.ACTIVE, TaskStatus.SCHEDULED), "pause");
        return toBuilder().status(TaskStatus.PAUSED).updatedAt(now).build();
    }

    /**
     * PAUSED → ACTIVE (event), RUNNING (scheduled task that had started) or SCHEDULED (not started yet).
     */
    public ReachTask resume(boolean started, Instant now) {
        requireStatus(Set.of(TaskStatus.PAUSED), "resume");
        TaskStatus next = event() ? TaskStatus.ACTIVE : started ? TaskStatus.RUNNING : TaskStatus.SCHEDULED;
        return toBuilder().status(next).updatedAt(now).build();
    }

    public ReachTask cancel(Instant now) {
        requireType(TaskType.SCHEDULED, "cancel");
        requireStatus(Set.of(TaskStatus.SCHEDULED, TaskStatus.RUNNING, TaskStatus.PAUSED), "cancel");
        return toBuilder().status(TaskStatus.CANCELLED).finishedAt(now).updatedAt(now).build();
    }

    public ReachTask end(Instant now) {
        requireType(TaskType.EVENT, "end");
        requireStatus(Set.of(TaskStatus.ACTIVE, TaskStatus.PAUSED), "end");
        return toBuilder().status(TaskStatus.ENDED).finishedAt(now).updatedAt(now).build();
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
     * Event task accepting events that happened at {@code at} (ACTIVE and within the active period).
     */
    public boolean acceptsEventAt(Instant at) {
        return status == TaskStatus.ACTIVE && (activeFrom == null || !at.isBefore(activeFrom))
                && (activeTo == null || at.isBefore(activeTo));
    }

    /**
     * End of the validity period of a message planned at {@code planSendAt} (PRD 6.14 rule 3).
     */
    public Instant expireAt(Instant planSendAt) {
        return planSendAt.plus(Duration.ofMinutes(messageTtlMinutes));
    }

    public Duration cooldown() {
        return Duration.ofHours(cooldownHours == null ? DEFAULT_COOLDOWN_HOURS : cooldownHours);
    }

    private ReachTaskBuilder withLock(AudienceLock lock) {
        return toBuilder().audienceType(lock.audienceType()).audienceVersion(lock.versionNo())
                .audienceSnapshotId(lock.snapshotId());
    }

    private ReachTask withDraft(TaskDraft draft, Instant now) {
        boolean event = draft.taskType() == TaskType.EVENT;
        return toBuilder().name(draft.name().trim()).taskType(draft.taskType()).channel(draft.channel())
                .templateId(draft.templateId()).params(Map.copyOf(draft.params())).audienceId(draft.audienceId())
                .sendNow(!event && draft.sendNow()).scheduleAt(event || draft.sendNow() ? null : draft.scheduleAt())
                .quietPolicy(draft.quietPolicy()).messageTtlMinutes(draft.messageTtlMinutes())
                .conversionGoal(draft.conversionGoal()).goalCampaignId(draft.goalCampaignId())
                .triggerType(draft.triggerType()).delayMinutes(draft.delayMinutes())
                .triggerCampaignId(draft.triggerCampaignId()).cooldownHours(draft.cooldownHours())
                .activeFrom(draft.activeFrom()).activeTo(draft.activeTo()).updatedAt(now).build();
    }

    private void requireType(TaskType type, String action) {
        if (taskType != type) {
            throw new BizException(ReachErrorCode.TASK_STATUS_INVALID, "Cannot " + action + " a " + taskType
                    + " task");
        }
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
        if (draft.channel() == null) {
            throw invalid("channel", "must be APP_PUSH, SMS, EMAIL or IN_APP");
        }
        if (draft.templateId() == null) {
            throw invalid("templateId", "is required");
        }
        boolean event = draft.taskType() == TaskType.EVENT;
        Integer delay = null;
        Integer cooldown = null;
        if (event) {
            if (draft.triggerType() == null) {
                throw invalid("trigger.type", "is required for event tasks");
            }
            if (draft.triggerType() == TriggerType.CART_ABANDONED) {
                delay = draft.delayMinutes() == null ? DEFAULT_DELAY_MINUTES : draft.delayMinutes();
                if (delay < MIN_DELAY_MINUTES || delay > MAX_DELAY_MINUTES) {
                    throw invalid("trigger.delayMinutes", "must be " + MIN_DELAY_MINUTES + "-" + MAX_DELAY_MINUTES);
                }
            }
            cooldown = draft.cooldownHours() == null ? DEFAULT_COOLDOWN_HOURS : draft.cooldownHours();
            if (cooldown < 1 || cooldown > MAX_COOLDOWN_HOURS) {
                throw invalid("cooldownHours", "must be 1-" + MAX_COOLDOWN_HOURS);
            }
            if (draft.activeFrom() != null && draft.activeTo() != null
                    && !draft.activeTo().isAfter(draft.activeFrom())) {
                throw invalid("activeTo", "must be after activeFrom");
            }
        } else {
            if (draft.audienceId() == null) {
                throw invalid("audienceId", "is required for scheduled tasks");
            }
            if (!draft.sendNow()) {
                if (draft.scheduleAt() == null) {
                    throw invalid("scheduleAt", "is required unless sendNow is true");
                }
                requireLeadTime(draft.scheduleAt(), now);
            }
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
                draft.audienceId(), draft.scheduleAt(), draft.sendNow(), quiet, ttl, goal, draft.goalCampaignId(),
                event ? draft.triggerType() : null, delay,
                event && draft.triggerType() == TriggerType.COUPON_EXPIRING ? draft.triggerCampaignId() : null,
                cooldown, event ? draft.activeFrom() : null, event ? draft.activeTo() : null);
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
