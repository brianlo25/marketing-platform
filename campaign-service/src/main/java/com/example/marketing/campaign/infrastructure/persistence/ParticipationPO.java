package com.example.marketing.campaign.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code participation}.
 */
@Getter
@Setter
public class ParticipationPO {

    private Long id;
    private Long campaignId;
    private Long userId;
    private int seq;
    private LocalDate bizDate;
    private String idempotencyKey;
    private String result;
    private Long prizeId;
    private BigDecimal cost;
    private String grantStatus;
    private String source;
    private String clientIp;
    private String deviceId;
    private Instant participatedAt;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
