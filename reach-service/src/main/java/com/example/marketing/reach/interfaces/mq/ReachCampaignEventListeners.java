package com.example.marketing.reach.interfaces.mq;

import com.example.marketing.api.campaign.CampaignStatusChangedEvent;
import com.example.marketing.api.campaign.CouponExpiringEvent;
import com.example.marketing.api.campaign.ParticipationEvent;
import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.example.marketing.reach.application.ConversionService;
import com.example.marketing.reach.application.EventTriggerService;
import com.example.marketing.reach.application.TaskService;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * reach-service consumers of campaign events (docs/design/04-mq.md section 3); one consumer group per topic.
 */
public final class ReachCampaignEventListeners {

    private ReachCampaignEventListeners() {
    }

    /**
     * {@code GID_REACH_PARTICIPATION}: a participation (WIN or MISS) converts the latest clicked message of a task
     * whose goal is the campaign (PRD 6.17, design README C3).
     */
    @Component
    @RocketMQMessageListener(topic = MqTopics.CAMPAIGN_PARTICIPATED,
            consumerGroup = ConsumerGroups.REACH_PARTICIPATION, consumeThreadNumber = 2, maxReconsumeTimes = 5)
    public static class ParticipationListener extends EnvelopeListener<ParticipationEvent> {

        private final ConversionService conversions;

        public ParticipationListener(MqConsumerSupport support, ConversionService conversions) {
            super(ParticipationEvent.class, support);
            this.conversions = conversions;
        }

        @Override
        protected void handle(MqEnvelope<ParticipationEvent> envelope, MessageExt message) {
            ParticipationEvent event = envelope.payload();
            if (event.participationId() == null || event.userId() == null || event.campaignId() == null) {
                throw new NonRetryableMessageException("Participation without id, user or campaign");
            }
            conversions.participated(event.userId(), event.participationId(), event.campaignId(),
                    event.participatedAt() != null ? event.participatedAt() : envelope.occurredAt());
        }
    }

    /**
     * {@code GID_REACH_CAMPAIGN_STATUS}: a campaign taken offline pauses the tasks aiming at it (PRD RCH-021).
     */
    @Component
    @RocketMQMessageListener(topic = MqTopics.CAMPAIGN_STATUS_CHANGED,
            consumerGroup = ConsumerGroups.REACH_CAMPAIGN_STATUS,
            consumeThreadNumber = 1, selectorExpression = "OFFLINE",
            maxReconsumeTimes = 5)
    public static class CampaignStatusListener extends EnvelopeListener<CampaignStatusChangedEvent> {

        private final TaskService tasks;

        public CampaignStatusListener(MqConsumerSupport support, TaskService tasks) {
            super(CampaignStatusChangedEvent.class, support);
            this.tasks = tasks;
        }

        @Override
        protected void handle(MqEnvelope<CampaignStatusChangedEvent> envelope, MessageExt message) {
            CampaignStatusChangedEvent event = envelope.payload();
            if (event.campaignId() == null) {
                throw new NonRetryableMessageException("Status change without campaignId");
            }
            if ("OFFLINE".equals(event.toStatus())) {
                tasks.pauseForCampaign(event.campaignId());
            }
        }
    }

    /**
     * {@code GID_REACH_COUPON_EXPIRING}: coupon reminders (PRD RCH-015, 6.16); one message per coupon.
     */
    @Component
    @RocketMQMessageListener(topic = MqTopics.COUPON_EXPIRING, consumerGroup = ConsumerGroups.REACH_COUPON_EXPIRING,
            consumeThreadNumber = 2,
            maxReconsumeTimes = 5)
    public static class CouponExpiringListener extends EnvelopeListener<CouponExpiringEvent> {

        private final EventTriggerService triggers;

        public CouponExpiringListener(MqConsumerSupport support, EventTriggerService triggers) {
            super(CouponExpiringEvent.class, support);
            this.triggers = triggers;
        }

        @Override
        protected void handle(MqEnvelope<CouponExpiringEvent> envelope, MessageExt message) {
            CouponExpiringEvent event = envelope.payload();
            if (event.userCouponId() == null || event.userId() == null || event.campaignId() == null
                    || event.expireAt() == null) {
                throw new NonRetryableMessageException("Coupon event without coupon, user, campaign or end");
            }
            triggers.couponExpiring(event.userCouponId(), event.userId(), event.campaignId(), event.couponName(),
                    event.expireAt());
        }
    }
}
