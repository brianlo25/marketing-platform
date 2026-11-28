package com.example.marketing.reach.application;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.lock.JobLock;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.execution.Execution;
import com.example.marketing.reach.domain.execution.ExecutionRepository;
import com.example.marketing.reach.domain.execution.ExecutionStatus;
import com.example.marketing.reach.domain.execution.Shard;
import com.example.marketing.reach.domain.execution.ShardStatus;
import com.example.marketing.reach.domain.port.AudienceGateway;
import com.example.marketing.reach.domain.port.AudienceGateway.MemberPage;
import com.example.marketing.reach.domain.port.AudienceGateway.SnapshotState;
import com.example.marketing.reach.domain.port.ReachLockKeys;
import com.example.marketing.reach.domain.port.ReachOutbox;
import com.example.marketing.reach.domain.task.ReachTask;
import com.example.marketing.reach.domain.task.TaskRepository;
import com.example.marketing.reach.domain.task.TaskStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scheduled batch tasks (docs/design/01-architecture.md section 3.6, ADR-0003). One round, under the
 * {@code task-scheduler} lock:
 * <ol>
 *   <li>start due SCHEDULED tasks: one execution per task ({@code uk_task}) and the task RUNNING, one transaction;</li>
 *   <li>prepare: a one-off snapshot for DYNAMIC audiences, wait until it is COMPLETED;</li>
 *   <li>dispatch: read the snapshot members 500 at a time from the stored cursor; each page is a shard row plus its
 *       {@code MKT_REACH_DISPATCH} outbox event and the new cursor, in one transaction (a crash resumes from the
 *       cursor);</li>
 *   <li>resume: SUSPENDED shards of tasks running again are rebuilt from the snapshot and dispatched again;</li>
 *   <li>complete: executions whose shards are all done complete the task and release the audience.</li>
 * </ol>
 * Remote calls never run inside a transaction.
 */
// explicit name: "taskScheduler" is Spring Boot's scheduler bean
@Service("reachTaskScheduler")
public class TaskScheduler {

    static final int BATCH = 20;
    static final Duration DISPATCH_BUDGET = Duration.ofSeconds(30);
    private static final Logger log = LoggerFactory.getLogger(TaskScheduler.class);

    private final TaskRepository tasks;
    private final ExecutionRepository executions;
    private final AudienceGateway audience;
    private final ReachOutbox outbox;
    private final JobLock jobLock;
    private final ReachLockKeys lockKeys;
    private final IdGenerator idGenerator;
    private final TransactionTemplate tx;
    private final Clock clock;

    public TaskScheduler(TaskRepository tasks, ExecutionRepository executions, AudienceGateway audience,
                         ReachOutbox outbox, JobLock jobLock, ReachLockKeys lockKeys, IdGenerator idGenerator,
                         TransactionTemplate tx, Clock clock) {
        this.tasks = tasks;
        this.executions = executions;
        this.audience = audience;
        this.outbox = outbox;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.idGenerator = idGenerator;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * @return {@code false} if another replica held the scheduler lock
     */
    public boolean runOnce() {
        return jobLock.runExclusive(lockKeys.taskScheduler(), () -> {
            startDue();
            executions.findByStatus(ExecutionStatus.PREPARING, BATCH).forEach(this::safely);
            for (Execution execution : executions.findByStatus(ExecutionStatus.DISPATCHING, BATCH)) {
                jobLock.runExclusive(lockKeys.execution(execution.getId()), () -> safely(execution));
            }
            executions.findResumable(BATCH).forEach(this::resume);
            executions.findCompletable(BATCH).forEach(this::complete);
        });
    }

    void startDue() {
        for (ReachTask task : tasks.findDue(now(), BATCH)) {
            try {
                tx.executeWithoutResult(s -> {
                    if (!executions.insert(Execution.start(idGenerator.nextId(), task.getId(),
                            task.getAudienceSnapshotId(), now()))) {
                        return;
                    }
                    if (!tasks.update(task.start(now()), task.getVersion())) {
                        s.setRollbackOnly();
                    }
                });
            } catch (RuntimeException e) {
                log.warn("Cannot start task {}: {}", task.getId(), e.toString());
            }
        }
    }

    private void safely(Execution execution) {
        try {
            if (execution.getStatus() == ExecutionStatus.PREPARING) {
                prepare(execution);
            } else {
                dispatch(reload(execution));
            }
        } catch (BizException e) {
            if (e.getErrorCode() == ReachErrorCode.DEPENDENCY_UNAVAILABLE) {
                log.warn("Execution {} waits for audience-service: {}", execution.getId(), e.getMessage());
            } else {
                fail(execution, e.getMessage());
            }
        } catch (RuntimeException e) {
            log.error("Execution {} round failed; retried next round", execution.getId(), e);
        }
    }

    private void prepare(Execution execution) {
        ReachTask task = tasks.findById(execution.getTaskId()).orElseThrow();
        if (stopped(execution, task)) {
            return;
        }
        Execution current = execution;
        if (current.getSnapshotId() == null) {
            long snapshotId = audience.createSnapshot(task.getAudienceId(), task.getAudienceVersion());
            Execution withSnapshot = current.withSnapshot(snapshotId, now());
            if (!executions.update(withSnapshot, current.getVersion())) {
                return;
            }
            current = reload(withSnapshot);
        }
        SnapshotState state = audience.snapshot(current.getSnapshotId());
        if (state.completed()) {
            executions.update(current.snapshotReady(state.totalCount(), now()), current.getVersion());
        } else if (state.failed()) {
            fail(current, "audience snapshot " + current.getSnapshotId() + " failed");
        }
    }

    private void dispatch(Execution execution) {
        Instant deadline = clock.instant().plus(DISPATCH_BUDGET);
        Execution current = execution;
        while (clock.instant().isBefore(deadline)) {
            ReachTask task = tasks.findById(current.getTaskId()).orElseThrow();
            if (stopped(current, task) || task.getStatus() == TaskStatus.PAUSED) {
                return;
            }
            MemberPage page = audience.members(current.getSnapshotId(), current.getDispatchCursor(), Shard.SIZE);
            Execution before = current;
            if (page.userIds().isEmpty()) {
                tx.executeWithoutResult(s -> requireUpdated(before.dispatchDone(now()), before));
                return;
            }
            long last = page.userIds().get(page.userIds().size() - 1);
            Execution after = before.shardAdded(last, now());
            tx.executeWithoutResult(s -> {
                int shardNo = after.getShardTotal();
                executions.insertShard(new Shard(idGenerator.nextId(), before.getId(), shardNo,
                        before.getDispatchCursor(), page.userIds().size(), ShardStatus.PENDING, null, now()));
                outbox.shard(task.getId(), before.getId(), shardNo, page.userIds());
                requireUpdated(after, before);
            });
            current = reload(after);
            if (page.nextCursor() == null) {
                Execution finished = current;
                tx.executeWithoutResult(s -> requireUpdated(finished.dispatchDone(now()), finished));
                return;
            }
        }
    }

    private void resume(long executionId) {
        Optional<Execution> execution = executions.findById(executionId);
        if (execution.isEmpty()) {
            return;
        }
        for (Shard shard : executions.findShards(executionId, ShardStatus.SUSPENDED, 100)) {
            try {
                MemberPage page = audience.members(execution.get().getSnapshotId(), shard.startAfter(),
                        shard.userCount());
                tx.executeWithoutResult(s -> {
                    if (executions.resumeShard(shard.id(), now())) {
                        outbox.shard(execution.get().getTaskId(), executionId, shard.shardNo(), page.userIds());
                    }
                });
            } catch (RuntimeException e) {
                log.warn("Cannot resume shard {}:{} yet: {}", executionId, shard.shardNo(), e.toString());
                return;
            }
        }
    }

    private void complete(Execution execution) {
        ReachTask task = tasks.findById(execution.getTaskId()).orElseThrow();
        if (task.getStatus() != TaskStatus.RUNNING) {
            return;
        }
        Boolean done = tx.execute(s -> {
            if (!executions.update(execution.finish(ExecutionStatus.COMPLETED, null, now()),
                    execution.getVersion())) {
                return false;
            }
            if (!tasks.update(task.complete(now()), task.getVersion())) {
                s.setRollbackOnly();
                return false;
            }
            return true;
        });
        if (Boolean.TRUE.equals(done)) {
            audience.release(task.getAudienceId(), task.getId());
            log.info("Task {} completed: {} shards, {} targets", task.getId(), execution.getShardTotal(),
                    execution.getTargetCount());
        }
    }

    /** Execution of a task that was cancelled meanwhile: stop it. */
    private boolean stopped(Execution execution, ReachTask task) {
        if (task.getStatus() == TaskStatus.CANCELLED || task.getStatus().finished()) {
            executions.update(execution.finish(ExecutionStatus.CANCELLED, null, now()), execution.getVersion());
            return true;
        }
        return false;
    }

    private void fail(Execution execution, String error) {
        Execution current = reload(execution);
        ReachTask task = tasks.findById(current.getTaskId()).orElseThrow();
        Boolean failed = tx.execute(s -> {
            if (!executions.update(current.finish(ExecutionStatus.FAILED, truncate(error), now()),
                    current.getVersion())) {
                return false;
            }
            if (task.getStatus() == TaskStatus.RUNNING || task.getStatus() == TaskStatus.PAUSED) {
                tasks.update(task.fail(now()), task.getVersion());
            }
            return true;
        });
        if (Boolean.TRUE.equals(failed)) {
            audience.release(task.getAudienceId(), task.getId());
            log.warn("Execution {} of task {} failed: {}", current.getId(), task.getId(), error);
        }
    }

    private void requireUpdated(Execution changed, Execution before) {
        if (!executions.update(changed, before.getVersion())) {
            throw new IllegalStateException("Execution " + before.getId() + " changed concurrently");
        }
    }

    private Execution reload(Execution execution) {
        return executions.findById(execution.getId()).orElseThrow();
    }

    private static String truncate(String error) {
        return error == null || error.length() <= 1000 ? error : error.substring(0, 1000);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
