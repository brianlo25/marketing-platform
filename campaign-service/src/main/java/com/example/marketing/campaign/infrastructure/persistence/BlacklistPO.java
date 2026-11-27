package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code blacklist}.
 */
@Getter
@Setter
public class BlacklistPO {

    private Long id;
    private BlacklistType type;
    private String value;
    private String reason;
    private Instant expireAt;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
