package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.execution.ExecutionStatus;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code reach_execution}.
 */
@Getter
@Setter
public class ExecutionPO {

    private Long id;
    private Long taskId;
    private ExecutionStatus status;
    private Long snapshotId;
    private int targetCount;
    private int shardTotal;
    private int shardDone;
    private Long dispatchCursor;
    private boolean dispatchFinished;
    private String errorMessage;
    private Instant startedAt;
    private Instant finishedAt;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
