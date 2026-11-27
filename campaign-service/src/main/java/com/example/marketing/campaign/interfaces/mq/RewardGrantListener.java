package com.example.marketing.campaign.interfaces.mq;

import com.example.marketing.api.campaign.RewardGrantEvent;
import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.campaign.application.participation.RewardGrantService;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_CAMPAIGN_REWARD}: issues coupons; after 5 retries the message goes to the DLQ table (PRD CMP-304).
 */
@Component
@RocketMQMessageListener(topic = MqTopics.REWARD_GRANT, consumerGroup = ConsumerGroups.CAMPAIGN_REWARD,
        maxReconsumeTimes = 5)
public class RewardGrantListener extends EnvelopeListener<RewardGrantEvent> {

    private final RewardGrantService rewards;

    public RewardGrantListener(MqConsumerSupport support, RewardGrantService rewards) {
        super(RewardGrantEvent.class, support);
        this.rewards = rewards;
    }

    @Override
    protected void handle(MqEnvelope<RewardGrantEvent> envelope, MessageExt message) {
        rewards.grant(envelope.payload().participationId());
    }
}
