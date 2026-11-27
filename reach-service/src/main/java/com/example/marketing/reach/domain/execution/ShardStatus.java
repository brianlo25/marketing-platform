package com.example.marketing.reach.domain.execution;

/**
 * Shard states; {@code SUSPENDED} shards are dispatched again when the task resumes (PRD RCH-013).
 */
public enum ShardStatus {
    PENDING,
    DONE,
    SUSPENDED
}
