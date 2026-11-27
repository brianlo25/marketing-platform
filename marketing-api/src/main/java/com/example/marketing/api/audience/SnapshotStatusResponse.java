package com.example.marketing.api.audience;

/**
 * Snapshot state for callers polling an asynchronous snapshot.
 *
 * @param status {@code PENDING}, {@code RUNNING}, {@code COMPLETED} or {@code FAILED}
 */
public record SnapshotStatusResponse(Long snapshotId, String status, int totalCount) {
}
