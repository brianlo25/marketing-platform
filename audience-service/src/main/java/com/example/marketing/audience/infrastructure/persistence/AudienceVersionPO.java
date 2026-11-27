package com.example.marketing.audience.infrastructure.persistence;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code audience_version}.
 */
@Getter
@Setter
public class AudienceVersionPO {

    private Long id;
    private Long audienceId;
    private int versionNo;
    /** JSON */
    private String ruleTree;
    private int leafCount;
    private int depth;
    private String createdBy;
    private Instant createdAt;
}
