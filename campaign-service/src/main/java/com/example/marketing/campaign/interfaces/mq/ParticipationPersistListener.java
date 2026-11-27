package com.example.marketing.campaign.interfaces.mq;

import com.example.marketing.api.campaign.ParticipationEvent;
import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.campaign.application.participation.ParticipationPersister;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_CAMPAIGN_PERSIST}: persists committed participations (docs/design/04-mq.md section 3).
 */
@Component
@RocketMQMessageListener(topic = MqTopics.CAMPAIGN_PARTICIPATED, consumerGroup = ConsumerGroups.CAMPAIGN_PERSIST,
        maxReconsumeTimes = 16)
public class ParticipationPersistListener extends EnvelopeListener<ParticipationEvent> {

    private final ParticipationPersister persister;

    public ParticipationPersistListener(MqConsumerSupport support, ParticipationPersister persister) {
        super(ParticipationEvent.class, support);
        this.persister = persister;
    }

    @Override
    protected void handle(MqEnvelope<ParticipationEvent> envelope, MessageExt message) {
        ParticipationEvent event = envelope.payload();
        persister.persistFromJournal(event.campaignId(), event.participationId(), event.clientIp(),
                event.deviceId());
    }
}
