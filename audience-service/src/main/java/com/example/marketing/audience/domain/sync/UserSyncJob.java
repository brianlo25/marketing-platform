package com.example.marketing.audience.domain.sync;

import java.time.Instant;

/**
 * Full copy of the member system's users (PRD AUD-002 full part; docs/design/02-erd.md section 2.10). Runs
 * page by page from {@code cursorId}, so an interrupted job resumes where it stopped.
 *
 * @param status {@code PENDING}, {@code RUNNING}, {@code COMPLETED} or {@code FAILED}
 */
public record UserSyncJob(Long id, String status, long cursorId, int syncedCount, Instant heartbeatAt,
                          String errorMessage, Instant startedAt, Instant finishedAt, String createdBy,
                          Instant createdAt) {

    public static final String PENDING = "PENDING";
    public static final String RUNNING = "RUNNING";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";
}
