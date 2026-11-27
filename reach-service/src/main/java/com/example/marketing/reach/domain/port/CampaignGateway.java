package com.example.marketing.reach.domain.port;

/**
 * campaign-service as seen by reach.
 */
public interface CampaignGateway {

    /**
     * @throws com.example.marketing.common.error.BizException {@code GOAL_CAMPAIGN_INVALID} when the campaign
     *         does not exist, {@code DEPENDENCY_UNAVAILABLE} when campaign-service cannot be reached
     */
    void requireExists(long campaignId);
}
