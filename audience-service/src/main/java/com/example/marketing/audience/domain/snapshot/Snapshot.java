package com.example.marketing.audience.domain.snapshot;

import java.time.Duration;
import java.time.Instant;

/**
 * Audience snapshot (docs/design/02-erd.md section 2.7). The member list is fixed once {@code COMPLETED}.
 *
 * @param versionNo rule version used for the computation; {@code null} for imports
 * @param expireAt  {@code finishedAt} + {@link #RETENTION}; referenced snapshots are kept past it
 */
public record Snapshot(Long id, long audienceId, Integer versionNo, SnapshotPurpose purpose, SnapshotStatus status,
                       int totalCount, int scannedUsers, Instant heartbeatAt, String errorMessage, Instant startedAt,
                       Instant finishedAt, Instant expireAt, String createdBy, Instant createdAt, int version) {

    /** PRD 6.9.5 rule 4【假設】. */
    public static final Duration RETENTION = Duration.ofDays(30);
    /** A RUNNING snapshot without heartbeat for this long is considered interrupted (docs/design/01 §3.5). */
    public static final Duration STALE_AFTER = Duration.ofMinutes(5);

    public static Snapshot pending(long id, long audienceId, Integer versionNo, SnapshotPurpose purpose,
                                   String createdBy, Instant now) {
        return new Snapshot(id, audienceId, versionNo, purpose, SnapshotStatus.PENDING, 0, 0, null, null, null, null,
                null, createdBy, now, 0);
    }

    public boolean isCompleted() {
        return status == SnapshotStatus.COMPLETED;
    }

    public static Instant expireAt(Instant finishedAt) {
        return finishedAt.plus(RETENTION);
    }
}
