package com.example.marketing.audience.domain.reference;

import java.time.Instant;
import java.util.List;

/**
 * Persistence of audience references.
 */
public interface ReferenceRepository {

    /**
     * Inserts, or re-points the existing reference of {@code (refType, refId)} and marks it active.
     */
    void upsert(AudienceReference reference);

    /**
     * @return {@code false} when there was no active reference to release
     */
    boolean release(long audienceId, String refType, long refId, Instant now);

    int countActive(long audienceId);

    List<AudienceReference> listByAudience(long audienceId);

    boolean isSnapshotReferenced(long snapshotId);
}
