package com.example.marketing.audience.domain.reference;

import java.time.Instant;

/**
 * A campaign or reach task bound to an audience version (DYNAMIC) or snapshot (STATIC) (PRD 6.9.4 rule 3;
 * docs/design/02-erd.md section 2.9).
 *
 * @param refType {@code CAMPAIGN} or {@code REACH_TASK}
 * @param active  {@code false} once the referencing object released it
 */
public record AudienceReference(Long id, long audienceId, String refType, long refId, Integer versionNo,
                                Long snapshotId, boolean active, Instant createdAt, Instant updatedAt) {

    public static final String CAMPAIGN = "CAMPAIGN";
    public static final String REACH_TASK = "REACH_TASK";

    public static boolean isValidRefType(String refType) {
        return CAMPAIGN.equals(refType) || REACH_TASK.equals(refType);
    }
}
