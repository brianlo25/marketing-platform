package com.example.marketing.api.campaign;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Payload of {@code MKT_CAMPAIGN_PARTICIPATED} (transactional message, ADR-0002). Tag = {@code playType}, keys =
 * {@code participationId}. User property {@code campaignId} is used by the broker check-back.
 *
 * <p>The half message is sent before the atomic Redis deduction runs, so the payload describes the participation
 * request; a committed message always means the participation succeeded (WIN or MISS). The final outcome (seq,
 * prize after a lottery downgrade, cost) is recorded atomically in the campaign journal and persisted by
 * campaign-service; other services read it from campaign-service when needed.
 *
 * @param candidatePrizeId prize drawn before the deduction; {@code null} = drawn MISS
 */
public record ParticipationEvent(Long participationId, Long campaignId, Long userId, String playType,
                                 Long candidatePrizeId, LocalDate bizDate, String idempotencyKey, String clientIp,
                                 String deviceId, Instant participatedAt) {

    public static final String EVENT_TYPE = "CAMPAIGN_PARTICIPATED";
    public static final String PROPERTY_CAMPAIGN_ID = "campaignId";
}
