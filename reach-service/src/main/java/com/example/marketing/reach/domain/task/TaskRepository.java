package com.example.marketing.reach.domain.task;

import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Task persistence; every state change is a conditional update on {@code version}.
 */
public interface TaskRepository {

    void insert(ReachTask task);

    /**
     * @return {@code false} on a version conflict
     */
    boolean update(ReachTask task, int expectedVersion);

    boolean markDeleted(long id, int expectedVersion, Instant now);

    Optional<ReachTask> findById(long id);

    /** Current status without loading the task (checked by dispatch consumers between messages). */
    Optional<TaskStatus> findStatus(long id);

    PageResult<ReachTask> search(TaskType type, TaskStatus status, Channel channel, PageQuery page);

    /** SCHEDULED tasks with {@code schedule_at <= now}, oldest first. */
    List<ReachTask> findDue(Instant now, int limit);

    /** Whether an in-progress task (SCHEDULED, RUNNING, PAUSED, ACTIVE) uses the template. */
    boolean templateInUse(long templateId);

    /** ACTIVE event tasks of a trigger. */
    List<ReachTask> findActiveEvents(TriggerType triggerType);

    /** SCHEDULED / RUNNING / ACTIVE tasks whose goal is the campaign (PRD RCH-021). */
    List<ReachTask> findByGoalCampaign(long campaignId);
}
