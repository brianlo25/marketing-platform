package com.example.marketing.audience.domain.port;

/**
 * Distributed lock keys of audience jobs (implemented next to the other Redis keys).
 */
public interface AudienceLockKeys {

    String SNAPSHOT_SCAN_JOB = "snapshot-scan-job";
    String USER_SYNC_JOB = "user-sync-job";
    String SNAPSHOT_CLEANUP_JOB = "snapshot-cleanup-job";

    String job(String jobName);

    String snapshot(long snapshotId);
}
