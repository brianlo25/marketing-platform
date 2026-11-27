package com.example.marketing.campaign.domain.model;

import java.time.Instant;

/**
 * One status transition; persisted to {@code campaign_status_log} and published as
 * {@code MKT_CAMPAIGN_STATUS_CHANGED}.
 */
public record StatusChange(long campaignId, CampaignStatus from, CampaignStatus to, CampaignAction action,
                           OperatorType operatorType, String operatorId, String reason, Instant at) {
}
