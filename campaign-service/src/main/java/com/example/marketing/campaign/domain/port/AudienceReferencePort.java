package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.model.AudienceLock;

/**
 * Locks / releases the audience referenced by a campaign in audience-service (docs/design/03-api.md section 2.4).
 * Called outside DB transactions.
 */
public interface AudienceReferencePort {

    /**
     * Locks the current version (DYNAMIC) or latest completed snapshot (STATIC); repeated calls upsert.
     *
     * @throws com.example.marketing.common.error.BizException when the audience cannot be locked
     */
    AudienceLock lock(long audienceId, long campaignId);

    /**
     * Releases the reference once the campaign is finished. Best effort.
     */
    void release(long audienceId, long campaignId);
}
