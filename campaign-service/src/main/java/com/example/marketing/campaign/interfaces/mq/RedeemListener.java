package com.example.marketing.campaign.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.user.OrderPaidEvent;
import com.example.marketing.api.user.UserEventTypes;
import com.example.marketing.campaign.application.participation.RedemptionService;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_CAMPAIGN_REDEEM}: redeems the coupons of paid orders (PRD CMP-309); idempotent by
 * {@code coupon_redemption.uk_order}.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.USER_EVENT, consumerGroup = ConsumerGroups.CAMPAIGN_REDEEM,
        selectorExpression = UserEventTypes.ORDER_PAID, maxReconsumeTimes = 5)
public class RedeemListener extends EnvelopeListener<OrderPaidEvent> {

    private final RedemptionService redemptions;

    public RedeemListener(MqConsumerSupport support, RedemptionService redemptions) {
        super(OrderPaidEvent.class, support);
        this.redemptions = redemptions;
    }

    @Override
    protected void handle(MqEnvelope<OrderPaidEvent> envelope, MessageExt message) {
        OrderPaidEvent order = envelope.payload();
        if (order.orderId() == null || order.userId() == null || order.amount() == null) {
            throw new NonRetryableMessageException("ORDER_PAID without orderId, userId or amount");
        }
        redemptions.redeem(order.orderId(), order.userId(), order.amount(), order.couponIds(),
                order.paidAt() != null ? order.paidAt() : envelope.occurredAt());
    }
}
