package com.example.marketing.campaign.infrastructure.remote;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.model.AudienceLock;
import com.example.marketing.campaign.domain.port.AudienceReferencePort;
import com.example.marketing.common.error.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Placeholder until audience-service implements the reference API (M3). Campaigns with an audience threshold
 * cannot be submitted yet: submit fails with {@code AUDIENCE_REFERENCE_FAILED}. Campaigns without an audience
 * never call this port. Replaced by the Feign adapter in M3.
 */
@Component
public class UnavailableAudienceReferenceAdapter implements AudienceReferencePort {

    private static final Logger log = LoggerFactory.getLogger(UnavailableAudienceReferenceAdapter.class);

    @Override
    public AudienceLock lock(long audienceId, long campaignId) {
        throw new BizException(CampaignErrorCode.AUDIENCE_REFERENCE_FAILED,
                "Audience service is not available yet; remove the audience threshold or retry later");
    }

    @Override
    public void release(long audienceId, long campaignId) {
        log.debug("Audience reference release skipped (audience service not available): audience {}, campaign {}",
                audienceId, campaignId);
    }
}
