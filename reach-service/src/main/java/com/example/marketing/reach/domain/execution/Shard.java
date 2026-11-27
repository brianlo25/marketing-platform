package com.example.marketing.reach.domain.execution;

import java.time.Instant;

/**
 * A dispatch shard of at most {@link #SIZE} users. The user ids travel in the {@code MKT_REACH_DISPATCH}
 * message; the shard keeps the snapshot cursor it was read from ({@code startAfter}, exclusive) so it can be
 * rebuilt when a paused task resumes.
 */
public record Shard(Long id, Long executionId, int shardNo, Long startAfter, int userCount, ShardStatus status,
                    Instant processedAt, Instant createdAt) {

    public static final int SIZE = 500;
}
