package com.example.marketing.campaign.domain.model;

/**
 * Actions that change the campaign status; recorded in {@code campaign_status_log.action}.
 */
public enum CampaignAction {
    SUBMIT,
    APPROVE,
    REJECT,
    WITHDRAW,
    START,
    END,
    OFFLINE
}
