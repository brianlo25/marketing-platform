package com.example.marketing.audience.interfaces.mq;

import com.example.marketing.api.campaign.ParticipationEvent;
import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.audience.application.BehaviorService;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import java.math.BigDecimal;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_AUDIENCE_PARTICIPATION}: every committed participation (WIN or MISS, ADR-0002) counts as a
 * {@code CAMPAIGN_PARTICIPATED} behaviour on its participation day.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.CAMPAIGN_PARTICIPATED, consumerGroup = ConsumerGroups.AUDIENCE_PARTICIPATION,
        maxReconsumeTimes = 8)
public class ParticipationEventListener extends EnvelopeListener<ParticipationEvent> {

    private final BehaviorService behavior;

    public ParticipationEventListener(MqConsumerSupport support, BehaviorService behavior) {
        super(ParticipationEvent.class, support);
        this.behavior = behavior;
    }

    @Override
    protected void handle(MqEnvelope<ParticipationEvent> envelope, MessageExt message) {
        ParticipationEvent event = envelope.payload();
        if (event.participationId() == null || event.userId() == null || event.participatedAt() == null) {
            throw new NonRetryableMessageException("Participation event without id, user or time");
        }
        behavior.record(consumerGroup(), event.participationId().toString(), event.userId(),
                BehaviorEventType.CAMPAIGN_PARTICIPATED, event.participatedAt(), BigDecimal.ZERO);
    }
}
