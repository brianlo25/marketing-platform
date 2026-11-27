package com.example.marketing.api.campaign;

import java.time.Instant;

/**
 * Payload of {@code MKT_CAMPAIGN_STATUS_CHANGED} (docs/design/04-mq.md section 4.2). Tag = {@code toStatus},
 * keys = {@code {campaignId}:{toStatus}}.
 *
 * @param action {@code SUBMIT}, {@code APPROVE}, {@code REJECT}, {@code WITHDRAW}, {@code START}, {@code END},
 *               {@code OFFLINE}
 */
public record CampaignStatusChangedEvent(Long campaignId, String fromStatus, String toStatus, String action,
                                         String reason, Instant changedAt) {

    public static final String EVENT_TYPE = "CAMPAIGN_STATUS_CHANGED";
}
