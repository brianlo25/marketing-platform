package com.example.marketing.api.audience;

/**
 * Body of {@code POST /internal/v1/snapshots}: a one-off snapshot of a DYNAMIC audience for a reach task run (PRD
 * 6.9.5 rule 2).
 *
 * @param purpose {@code TASK}
 */
public record SnapshotCreateRequest(Long audienceId, Integer versionNo, String purpose) {
}
