package com.example.marketing.campaign.infrastructure.mq;

import com.example.marketing.api.campaign.CampaignStatusChangedEvent;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.campaign.domain.model.StatusChange;
import com.example.marketing.campaign.domain.port.CampaignEventPublisher;
import com.example.marketing.common.outbox.OutboxWriter;
import org.springframework.stereotype.Component;

/**
 * Publishes campaign events through the outbox (ADR-0001, docs/design/04-mq.md section 2).
 */
@Component
public class OutboxCampaignEventPublisher implements CampaignEventPublisher {

    private final OutboxWriter outboxWriter;

    public OutboxCampaignEventPublisher(OutboxWriter outboxWriter) {
        this.outboxWriter = outboxWriter;
    }

    @Override
    public void statusChanged(StatusChange change) {
        String toStatus = change.to().name();
        CampaignStatusChangedEvent event = new CampaignStatusChangedEvent(change.campaignId(),
                change.from().name(), toStatus, change.action().name(), change.reason(), change.at());
        outboxWriter.append(MqTopics.CAMPAIGN_STATUS_CHANGED, toStatus, change.campaignId() + ":" + toStatus,
                CampaignStatusChangedEvent.EVENT_TYPE, event);
    }
}
