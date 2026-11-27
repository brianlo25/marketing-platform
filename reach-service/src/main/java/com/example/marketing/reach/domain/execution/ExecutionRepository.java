package com.example.marketing.reach.domain.execution;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Executions and their shards.
 */
public interface ExecutionRepository {

    /**
     * @return {@code false} if the task already has an execution ({@code uk_task})
     */
    boolean insert(Execution execution);

    boolean update(Execution execution, int expectedVersion);

    Optional<Execution> findById(long id);

    Optional<Execution> findByTaskId(long taskId);

    List<Execution> findByStatus(ExecutionStatus status, int limit);

    /** RUNNING executions whose shards are all created and processed. */
    List<Execution> findCompletable(int limit);

    /** Executions with SUSPENDED shards whose task is RUNNING again. */
    List<Long> findResumable(int limit);

    void insertShard(Shard shard);

    Optional<Shard> findShard(long executionId, int shardNo);

    List<Shard> findShards(long executionId, ShardStatus status, int limit);

    Map<ShardStatus, Integer> countShards(long executionId);

    /**
     * PENDING → DONE, and counts it in the execution's {@code shard_done}. Must run in a transaction.
     *
     * @return {@code false} if the shard was not PENDING (already processed or suspended)
     */
    boolean completeShard(long executionId, int shardNo, Instant now);

    /** PENDING → SUSPENDED. */
    boolean suspendShard(long executionId, int shardNo, Instant now);

    /** SUSPENDED → PENDING. */
    boolean resumeShard(long shardId, Instant now);
}
