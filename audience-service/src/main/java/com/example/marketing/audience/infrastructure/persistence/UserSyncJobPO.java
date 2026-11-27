package com.example.marketing.audience.infrastructure.persistence;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code user_sync_job}.
 */
@Getter
@Setter
public class UserSyncJobPO {

    private Long id;
    private String status;
    private long cursorId;
    private int syncedCount;
    private Instant heartbeatAt;
    private String errorMessage;
    private Instant startedAt;
    private Instant finishedAt;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
}
