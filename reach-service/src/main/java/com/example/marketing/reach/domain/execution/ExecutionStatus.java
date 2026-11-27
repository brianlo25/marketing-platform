package com.example.marketing.reach.domain.execution;

/**
 * Execution states (docs/design/02-erd.md section 3.3).
 */
public enum ExecutionStatus {
    /** Waiting for the one-off snapshot of a DYNAMIC audience. */
    PREPARING,
    /** Creating shards from the snapshot members. */
    DISPATCHING,
    /** All shards created; shards are being processed. */
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}
