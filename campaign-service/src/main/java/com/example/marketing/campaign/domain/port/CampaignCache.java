package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import java.util.Map;

/**
 * Redis copy of a campaign used by the participation path (PRD CMP-008, docs/design/05-redis-keys.md).
 */
public interface CampaignCache {

    /**
     * Loads meta, stock and budget. Meta is overwritten; stock and budget are only written when absent, so a
     * repeated preheat never restores quantities that participation already consumed.
     */
    void preheat(Campaign campaign);

    /**
     * @return whether meta and every prize stock key exist
     */
    boolean isPreheated(Campaign campaign);

    /**
     * Updates {@code meta.status} if the meta key exists; never creates it.
     */
    void updateStatus(long campaignId, CampaignStatus status);

    /**
     * @return remaining stock per prize id; prizes without a stock key are absent
     */
    Map<Long, Long> remainingStock(Campaign campaign);
}
