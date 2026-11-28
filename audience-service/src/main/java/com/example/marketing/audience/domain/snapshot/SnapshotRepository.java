package com.example.marketing.audience.domain.snapshot;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Persistence of snapshots and their members. State changes are conditional updates, so two workers can never
 * both run one snapshot.
 */
public interface SnapshotRepository {

    void insert(Snapshot snapshot);

    Optional<Snapshot> findById(long id);

    List<Snapshot> listByAudience(long audienceId, int limit);

    /**
     * @return ids of PENDING snapshots, oldest first
     */
    List<Long> findPendingIds(int limit);

    /**
     * PENDING → RUNNING.
     *
     * @return {@code false} if another worker claimed it first
     */
    boolean claim(long id, Instant now);

    /**
     * Progress and heartbeat of a RUNNING snapshot.
     */
    void progress(long id, int scannedUsers, int totalCount, Instant now);

    /**
     * RUNNING → COMPLETED.
     *
     * @return {@code false} if the snapshot is no longer RUNNING (e.g. reset as stale)
     */
    boolean complete(long id, int totalCount, int scannedUsers, Instant now, Instant expireAt);

    /**
     * PENDING/RUNNING → FAILED.
     */
    void fail(long id, String errorMessage, Instant now, Instant expireAt);

    /**
     * RUNNING snapshots without heartbeat since {@code before} → PENDING (docs/design/01-architecture.md §3.5).
     *
     * @return number of snapshots reset
     */
    int resetStale(Instant before, Instant now);

    /**
     * Marks import snapshots without a heartbeat since {@code before} as FAILED (their request has died).
     *
     * @return snapshots failed
     */
    int failStaleImports(Instant before, Instant now, Instant expireAt);

    /**
     * Inserts members, ignoring users already in the snapshot.
     */
    void insertMembers(long snapshotId, Collection<Long> userIds);

    /**
     * Deletes up to {@code limit} members.
     *
     * @return number deleted
     */
    int deleteMembers(long snapshotId, int limit);

    /**
     * @return the given users that are members
     */
    Set<Long> findMembers(long snapshotId, Collection<Long> userIds);

    /**
     * Cursor page of member user ids in ascending order.
     */
    List<Long> members(long snapshotId, long afterUserId, int limit);

    /**
     * @return finished snapshots whose retention ended before {@code now}
     */
    List<Snapshot> findExpired(Instant now, int limit);

    void delete(long id);
}
