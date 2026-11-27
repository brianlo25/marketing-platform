package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.snapshot.SnapshotPurpose;
import com.example.marketing.audience.domain.snapshot.SnapshotStatus;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code audience_snapshot}.
 */
@Getter
@Setter
public class SnapshotPO {

    private Long id;
    private Long audienceId;
    private Integer versionNo;
    private SnapshotPurpose purpose;
    private SnapshotStatus status;
    private int totalCount;
    private int scannedUsers;
    private Instant heartbeatAt;
    private String errorMessage;
    private Instant startedAt;
    private Instant finishedAt;
    private Instant expireAt;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
