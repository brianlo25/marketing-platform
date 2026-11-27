package com.example.marketing.reach.domain.execution;

import java.time.Instant;
import lombok.Builder;
import lombok.Getter;

/**
 * One run of a scheduled task (one per task, {@code uk_task}). Shards are created page by page from the snapshot;
 * {@code dispatchCursor} lets a later round continue after a crash.
 */
@Getter
@Builder(toBuilder = true)
public class Execution {

    private final Long id;
    private final Long taskId;
    private final ExecutionStatus status;
    private final Long snapshotId;
    private final int targetCount;
    private final int shardTotal;
    private final int shardDone;
    private final Long dispatchCursor;
    private final boolean dispatchFinished;
    private final String errorMessage;
    private final Instant startedAt;
    private final Instant finishedAt;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final int version;

    /**
     * New execution, PREPARING until its snapshot is known to be complete. A STATIC audience brings the snapshot
     * locked on schedule; a DYNAMIC one gets a one-off snapshot first.
     */
    public static Execution start(long id, long taskId, Long lockedSnapshotId, Instant now) {
        return builder().id(id).taskId(taskId).status(ExecutionStatus.PREPARING).snapshotId(lockedSnapshotId)
                .startedAt(now).createdAt(now).updatedAt(now).version(0).build();
    }

    public Execution withSnapshot(long snapshotId, Instant now) {
        return toBuilder().snapshotId(snapshotId).updatedAt(now).build();
    }

    public Execution snapshotReady(int totalCount, Instant now) {
        return toBuilder().status(ExecutionStatus.DISPATCHING).targetCount(totalCount).updatedAt(now).build();
    }

    /**
     * One more shard, read up to {@code lastUserId}.
     */
    public Execution shardAdded(long lastUserId, Instant now) {
        return toBuilder().shardTotal(shardTotal + 1).dispatchCursor(lastUserId).updatedAt(now).build();
    }

    public Execution dispatchDone(Instant now) {
        return toBuilder().status(ExecutionStatus.RUNNING).dispatchFinished(true).updatedAt(now).build();
    }

    public boolean allShardsDone() {
        return dispatchFinished && shardDone >= shardTotal;
    }

    public Execution finish(ExecutionStatus finalStatus, String error, Instant now) {
        return toBuilder().status(finalStatus).errorMessage(error).finishedAt(now).updatedAt(now).build();
    }

    public boolean finished() {
        return status == ExecutionStatus.COMPLETED || status == ExecutionStatus.FAILED
                || status == ExecutionStatus.CANCELLED;
    }
}
