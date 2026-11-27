package com.example.marketing.common.es;

import java.time.Instant;
import java.util.Optional;

/**
 * Persistence of rebuild jobs; MyBatis by default ({@link EsRebuildJobMapper}).
 */
public interface EsRebuildJobStore {

    void insert(EsRebuildJob job);

    Optional<EsRebuildJob> findById(long id);

    /** A RUNNING job of the alias with a heartbeat after {@code aliveAfter}. */
    Optional<EsRebuildJob> findAlive(String alias, Instant aliveAfter);

    void target(long id, String targetIndex, Instant now);

    void progress(long id, long processed, Instant now);

    void complete(long id, long processed, Instant now);

    void fail(long id, String error, Instant now);

    /** Marks the other RUNNING jobs of the alias FAILED (interrupted). */
    int failOthers(String alias, long currentId, Instant now);
}
