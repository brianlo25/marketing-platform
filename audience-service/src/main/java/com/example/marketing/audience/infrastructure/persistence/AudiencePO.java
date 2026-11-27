package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.audience.AudienceOrigin;
import com.example.marketing.audience.domain.audience.AudienceStatus;
import com.example.marketing.audience.domain.audience.AudienceType;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code audience}.
 */
@Getter
@Setter
public class AudiencePO {

    private Long id;
    private String name;
    private String description;
    private AudienceType type;
    private AudienceOrigin origin;
    private AudienceStatus status;
    private Integer currentVersion;
    private Long latestSnapshotId;
    private String createdBy;
    private boolean deleted;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
