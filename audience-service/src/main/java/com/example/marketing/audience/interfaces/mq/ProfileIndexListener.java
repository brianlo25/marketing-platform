package com.example.marketing.audience.interfaces.mq;

import com.example.marketing.api.audience.UserProfileChangedEvent;
import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.audience.domain.port.UserProfileIndex;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_AUDIENCE_ES_SYNC}: refreshes the {@code mkt_user_profile} documents of the changed users from MySQL
 * (ADR-0008). Idempotent and order-safe through external versioning; an Elasticsearch failure is retried by
 * RocketMQ.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.AUDIENCE_PROFILE_CHANGED, consumerGroup = ConsumerGroups.AUDIENCE_ES_SYNC,
        maxReconsumeTimes = 16)
public class ProfileIndexListener extends EnvelopeListener<UserProfileChangedEvent> {

    private final UserProfileIndex index;

    public ProfileIndexListener(MqConsumerSupport support, UserProfileIndex index) {
        super(UserProfileChangedEvent.class, support);
        this.index = index;
    }

    @Override
    protected void handle(MqEnvelope<UserProfileChangedEvent> envelope, MessageExt message) {
        if (envelope.payload().userIds() == null || envelope.payload().userIds().isEmpty()) {
            throw new NonRetryableMessageException("Profile change without user ids");
        }
        index.index(envelope.payload().userIds());
    }
}
