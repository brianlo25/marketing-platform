package com.example.marketing.reach.application;

import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.execution.Execution;
import com.example.marketing.reach.domain.execution.ExecutionRepository;
import com.example.marketing.reach.domain.execution.ExecutionStatus;
import com.example.marketing.reach.domain.execution.ShardStatus;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.port.AudienceGateway;
import com.example.marketing.reach.domain.port.CampaignGateway;
import com.example.marketing.reach.domain.port.ReachOutbox;
import com.example.marketing.reach.domain.task.AudienceLock;
import com.example.marketing.reach.domain.task.ReachTask;
import com.example.marketing.reach.domain.task.TaskDraft;
import com.example.marketing.reach.domain.task.TaskRepository;
import com.example.marketing.reach.domain.task.TaskStatus;
import com.example.marketing.reach.domain.task.TaskType;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.domain.template.MessageTemplate;
import com.example.marketing.reach.domain.template.TemplateRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reach task commands and queries (PRD RCH-004, RCH-013, 6.10). Remote calls (goal campaign check, audience lock
 * and release) run outside DB transactions (CLAUDE.md section 7).
 */
@Service
public class TaskService {

    static final String RESOURCE_TYPE = "REACH_TASK";
    static final int CANCEL_BATCH = 500;

    private final TaskRepository tasks;
    private final TemplateRepository templates;
    private final ExecutionRepository executions;
    private final MessageRepository messages;
    private final AudienceGateway audience;
    private final CampaignGateway campaigns;
    private final ReachOutbox outbox;
    private final EventTriggerService events;
    private final IdGenerator idGenerator;
    private final AuditLogWriter auditLog;
    private final TransactionTemplate tx;
    private final Clock clock;

    public TaskService(TaskRepository tasks, TemplateRepository templates, ExecutionRepository executions,
                       MessageRepository messages, AudienceGateway audience, CampaignGateway campaigns,
                       ReachOutbox outbox, @org.springframework.context.annotation.Lazy EventTriggerService events,
                       IdGenerator idGenerator, AuditLogWriter auditLog, TransactionTemplate tx, Clock clock) {
        this.events = events;
        this.tasks = tasks;
        this.templates = templates;
        this.executions = executions;
        this.messages = messages;
        this.audience = audience;
        this.campaigns = campaigns;
        this.outbox = outbox;
        this.idGenerator = idGenerator;
        this.auditLog = auditLog;
        this.tx = tx;
        this.clock = clock;
    }

    public ReachTask create(AdminPrincipal admin, TaskDraft draft) {
        ReachTask task = ReachTask.draft(idGenerator.nextId(), draft, admin.adminId(), now());
        checkReferences(task);
        tx.executeWithoutResult(s -> {
            tasks.insert(task);
            auditLog.write(admin, "REACH_TASK_CREATE", RESOURCE_TYPE, task.getId().toString(),
                    Map.of("channel", task.getChannel().name()));
        });
        return get(task.getId());
    }

    public ReachTask update(AdminPrincipal admin, long id, int expectedVersion, TaskDraft draft) {
        ReachTask current = get(id);
        requireVersion(current, expectedVersion);
        ReachTask changed = current.change(draft, now());
        checkReferences(changed);
        save(admin, current, changed, "REACH_TASK_UPDATE");
        return get(id);
    }

    public void delete(AdminPrincipal admin, long id) {
        ReachTask current = get(id);
        current.requireDeletable();
        tx.executeWithoutResult(s -> {
            if (!tasks.markDeleted(id, current.getVersion(), now())) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            auditLog.write(admin, "REACH_TASK_DELETE", RESOURCE_TYPE, Long.toString(id), Map.of());
        });
    }

    /**
     * DRAFT → SCHEDULED: locks the audience (version or snapshot) through audience-service first.
     */
    public ReachTask schedule(AdminPrincipal admin, long id) {
        ReachTask current = get(id);
        if (current.event() || current.getStatus() != TaskStatus.DRAFT) {
            // fail before locking the audience remotely
            throw new BizException(ReachErrorCode.TASK_STATUS_INVALID,
                    "Cannot schedule a task in status " + current.getStatus());
        }
        requireTemplate(current);
        AudienceLock lock = audience.lock(current.getAudienceId(), id);
        ReachTask scheduled = current.schedule(lock, now());
        save(admin, current, scheduled, "REACH_TASK_SCHEDULE");
        return get(id);
    }

    /**
     * Event task: DRAFT → ACTIVE, locking the audience filter if the task has one (PRD RCH-015).
     */
    public ReachTask activate(AdminPrincipal admin, long id) {
        ReachTask current = get(id);
        if (!current.event() || current.getStatus() != TaskStatus.DRAFT) {
            throw new BizException(ReachErrorCode.TASK_STATUS_INVALID, "Only event drafts can be activated");
        }
        requireTemplate(current);
        AudienceLock lock = current.getAudienceId() == null ? null : audience.lock(current.getAudienceId(), id);
        save(admin, current, current.activate(lock, now()), "REACH_TASK_ACTIVATE");
        events.evictActiveTasks();
        return get(id);
    }

    public ReachTask end(AdminPrincipal admin, long id) {
        ReachTask ended = transition(admin, id, t -> t.end(now()), "REACH_TASK_END");
        events.evictActiveTasks();
        if (ended.getAudienceType() != null) {
            audience.release(ended.getAudienceId(), id);
        }
        return ended;
    }

    public ReachTask pause(AdminPrincipal admin, long id) {
        ReachTask paused = transition(admin, id, t -> t.pause(now()), "REACH_TASK_PAUSE");
        events.evictActiveTasks();
        return paused;
    }

    public ReachTask resume(AdminPrincipal admin, long id) {
        boolean started = executions.findByTaskId(id).isPresent();
        ReachTask resumed = transition(admin, id, t -> t.resume(started, now()), "REACH_TASK_RESUME");
        events.evictActiveTasks();
        return resumed;
    }

    /**
     * The goal campaign went offline: pause its tasks that have not finished (PRD RCH-021). Repeatable: tasks
     * already paused are left alone.
     *
     * @return tasks paused
     */
    public int pauseForCampaign(long campaignId) {
        int paused = 0;
        for (ReachTask task : tasks.findByGoalCampaign(campaignId)) {
            if (tasks.update(task.pause(now()), task.getVersion())) {
                paused++;
            }
        }
        if (paused > 0) {
            events.evictActiveTasks();
        }
        return paused;
    }

    /**
     * Cancels the task and its execution; messages not sent yet become {@code SKIPPED(TASK_CANCELLED)} in batches,
     * each batch with its read-model notice (PRD RCH-013).
     */
    public ReachTask cancel(AdminPrincipal admin, long id) {
        ReachTask current = get(id);
        ReachTask cancelled = current.cancel(now());
        tx.executeWithoutResult(s -> {
            if (!tasks.update(cancelled, current.getVersion())) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            executions.findByTaskId(id).filter(e -> !e.finished()).ifPresent(e -> {
                if (!executions.update(e.finish(ExecutionStatus.CANCELLED, null, now()), e.getVersion())) {
                    throw new BizException(CommonErrorCode.VERSION_CONFLICT);
                }
            });
            auditLog.write(admin, "REACH_TASK_CANCEL", RESOURCE_TYPE, Long.toString(id),
                    Map.of("from", current.getStatus().name()));
        });
        skipOpenMessages(id);
        if (current.getAudienceType() != null) {
            audience.release(current.getAudienceId(), id);
        }
        return get(id);
    }

    void skipOpenMessages(long taskId) {
        while (true) {
            Integer changed = tx.execute(s -> {
                List<Long> ids = messages.openIds(taskId, CANCEL_BATCH);
                if (ids.isEmpty()) {
                    return 0;
                }
                messages.cancel(ids, now());
                outbox.recordsChanged(ids);
                return ids.size();
            });
            if (changed == null || changed == 0) {
                return;
            }
        }
    }

    public ReachTask get(long id) {
        return tasks.findById(id).orElseThrow(() -> new BizException(ReachErrorCode.TASK_NOT_FOUND));
    }

    public PageResult<ReachTask> search(TaskType type, TaskStatus status, Channel channel, PageQuery page) {
        return tasks.search(type, status, channel, page);
    }

    /**
     * Execution and shard progress (PRD RCH-005).
     */
    public Optional<Progress> progress(long id) {
        get(id);
        return executions.findByTaskId(id).map(e -> new Progress(e, executions.countShards(e.getId())));
    }

    private ReachTask transition(AdminPrincipal admin, long id, Function<ReachTask, ReachTask> change,
                                 String action) {
        ReachTask current = get(id);
        save(admin, current, change.apply(current), action);
        return get(id);
    }

    private void save(AdminPrincipal admin, ReachTask current, ReachTask changed, String action) {
        tx.executeWithoutResult(s -> {
            if (!tasks.update(changed, current.getVersion())) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("from", current.getStatus().name());
            detail.put("to", changed.getStatus().name());
            auditLog.write(admin, action, RESOURCE_TYPE, current.getId().toString(), detail);
        });
    }

    private void checkReferences(ReachTask task) {
        requireTemplate(task);
        if (task.getGoalCampaignId() != null) {
            campaigns.requireExists(task.getGoalCampaignId());
        }
    }

    private void requireTemplate(ReachTask task) {
        MessageTemplate template = templates.findById(task.getTemplateId())
                .orElseThrow(() -> new BizException(ReachErrorCode.TEMPLATE_NOT_FOUND));
        if (!template.active()) {
            throw new BizException(ReachErrorCode.TEMPLATE_INVALID, "Template is disabled");
        }
        if (template.getChannel() != task.getChannel()) {
            throw new BizException(ReachErrorCode.CHANNEL_TEMPLATE_MISMATCH);
        }
    }

    private static void requireVersion(ReachTask task, int expectedVersion) {
        if (task.getVersion() != expectedVersion) {
            throw new BizException(CommonErrorCode.VERSION_CONFLICT);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    public record Progress(Execution execution, Map<ShardStatus, Integer> shards) {
    }
}
