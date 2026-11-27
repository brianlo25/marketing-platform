package com.example.marketing.audience.domain.sync;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence of full sync jobs.
 */
public interface UserSyncJobRepository {

    void insert(UserSyncJob job);

    Optional<UserSyncJob> findById(long id);

    /**
     * @return PENDING or RUNNING jobs
     */
    List<UserSyncJob> findUnfinished();

    /**
     * PENDING → RUNNING, or takes over a RUNNING job whose heartbeat is older than {@code staleBefore}.
     *
     * @return {@code false} if the job is not claimable
     */
    boolean claim(long id, Instant staleBefore, Instant now);

    void progress(long id, long cursorId, int syncedCount, Instant now);

    void finish(long id, String status, String errorMessage, Instant now);
}
