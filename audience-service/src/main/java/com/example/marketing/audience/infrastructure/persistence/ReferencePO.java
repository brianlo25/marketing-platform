package com.example.marketing.audience.infrastructure.persistence;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code audience_reference}.
 */
@Getter
@Setter
public class ReferencePO {

    private Long id;
    private Long audienceId;
    private String refType;
    private Long refId;
    private Integer versionNo;
    private Long snapshotId;
    private boolean active;
    private Instant createdAt;
    private Instant updatedAt;
}
