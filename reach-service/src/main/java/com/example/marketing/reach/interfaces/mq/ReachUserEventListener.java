package com.example.marketing.reach.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.user.OrderPaidEvent;
import com.example.marketing.api.user.UserBehaviorEvent;
import com.example.marketing.api.user.UserEventTypes;
import com.example.marketing.api.user.UserProfileEvent;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.example.marketing.reach.application.ConversionService;
import com.example.marketing.reach.application.EventTriggerService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_REACH_USER_EVENT} (docs/design/04-mq.md section 3): CART_ADD schedules cart checks, ORDER_PAID records
 * the last payment and is attributed to a clicked message, USER_REGISTERED sends the welcome message (P1).
 * Idempotent: cart checks by the pending marker, conversions by {@code uk_type_ref}, welcome by the dedup key.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.USER_EVENT, consumerGroup = ConsumerGroups.REACH_USER_EVENT,
        consumeThreadNumber = 4,
        selectorExpression = UserEventTypes.CART_ADD + " || " + UserEventTypes.ORDER_PAID + " || "
                + UserEventTypes.USER_REGISTERED, maxReconsumeTimes = 5)
public class ReachUserEventListener extends EnvelopeListener<JsonNode> {

    private final EventTriggerService triggers;
    private final ConversionService conversions;
    private final ObjectMapper objectMapper;

    public ReachUserEventListener(MqConsumerSupport support, EventTriggerService triggers,
                                  ConversionService conversions, ObjectMapper objectMapper) {
        super(JsonNode.class, support);
        this.triggers = triggers;
        this.conversions = conversions;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void handle(MqEnvelope<JsonNode> envelope, MessageExt message) {
        String type = envelope.eventType() == null ? "" : envelope.eventType();
        Instant at = envelope.occurredAt() == null ? Instant.now() : envelope.occurredAt();
        switch (type) {
            case UserEventTypes.CART_ADD -> {
                UserBehaviorEvent event = read(envelope, UserBehaviorEvent.class);
                if (event.userId() == null) {
                    throw new NonRetryableMessageException("CART_ADD without userId");
                }
                triggers.cartAdded(event.userId(), event.skuId(), at);
            }
            case UserEventTypes.ORDER_PAID -> {
                OrderPaidEvent order = read(envelope, OrderPaidEvent.class);
                if (order.userId() == null || order.orderId() == null) {
                    throw new NonRetryableMessageException("ORDER_PAID without userId or orderId");
                }
                Instant paidAt = order.paidAt() != null ? order.paidAt() : at;
                triggers.orderPaid(order.userId(), paidAt);
                conversions.orderPaid(order.userId(), order.orderId(), order.amount(), paidAt);
            }
            case UserEventTypes.USER_REGISTERED -> {
                UserProfileEvent user = read(envelope, UserProfileEvent.class);
                if (user.userId() == null) {
                    throw new NonRetryableMessageException("USER_REGISTERED without userId");
                }
                triggers.registered(user.userId(), at);
            }
            default -> {
                // other user events are not used by reach-service
            }
        }
    }

    private <T> T read(MqEnvelope<JsonNode> envelope, Class<T> type) {
        try {
            return objectMapper.treeToValue(envelope.payload(), type);
        } catch (JsonProcessingException e) {
            throw new NonRetryableMessageException("Unreadable " + envelope.eventType() + " payload", e);
        }
    }
}
