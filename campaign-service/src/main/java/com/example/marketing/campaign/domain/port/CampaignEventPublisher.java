package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.model.StatusChange;

/**
 * Publishes campaign events. Implementations write to the outbox, so calls must be inside the DB transaction that
 * persists the change (ADR-0001).
 */
public interface CampaignEventPublisher {

    void statusChanged(StatusChange change);
}
