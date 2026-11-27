package com.example.marketing.reach.domain.port;

import java.util.Collection;
import java.util.List;

/**
 * Events that must commit with a DB change (ADR-0001, ADR-0008). Must be called inside the transaction.
 */
public interface ReachOutbox {

    /** {@code MKT_REACH_DISPATCH:SHARD} for a new (or resumed) shard. */
    void shard(long taskId, long executionId, int shardNo, List<Long> userIds);

    /** {@code MKT_REACH_RECORD_CHANGED} for messages whose state changed (read model). */
    void recordsChanged(Collection<Long> messageIds);
}
