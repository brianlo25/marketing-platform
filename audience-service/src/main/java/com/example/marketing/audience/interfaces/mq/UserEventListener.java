package com.example.marketing.audience.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.user.OrderPaidEvent;
import com.example.marketing.api.user.UserBehaviorEvent;
import com.example.marketing.api.user.UserEventTypes;
import com.example.marketing.api.user.UserProfileEvent;
import com.example.marketing.audience.application.BehaviorService;
import com.example.marketing.audience.application.UserProfileSyncService;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_AUDIENCE_USER_EVENT} (docs/design/04-mq.md section 3): profile events update the profile copy
 * (idempotent by {@code source_updated_at}); behaviour events are aggregated per day (idempotent by eventId);
 * {@code ORDER_PAID} also counts the user's paid orders.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.USER_EVENT, consumerGroup = ConsumerGroups.AUDIENCE_USER_EVENT,
        maxReconsumeTimes = 8)
public class UserEventListener extends EnvelopeListener<JsonNode> {

    private final UserProfileSyncService profiles;
    private final BehaviorService behavior;
    private final ObjectMapper objectMapper;

    public UserEventListener(MqConsumerSupport support, UserProfileSyncService profiles, BehaviorService behavior,
                             ObjectMapper objectMapper) {
        super(JsonNode.class, support);
        this.profiles = profiles;
        this.behavior = behavior;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void handle(MqEnvelope<JsonNode> envelope, MessageExt message) {
        String type = envelope.eventType() == null ? "" : envelope.eventType();
        switch (type) {
            case UserEventTypes.USER_REGISTERED -> profiles.registered(profile(envelope), envelope.occurredAt());
            case UserEventTypes.USER_PROFILE_UPDATED -> profiles.updated(profile(envelope), envelope.occurredAt());
            case UserEventTypes.ORDER_PAID -> {
                OrderPaidEvent order = read(envelope, OrderPaidEvent.class);
                if (order.userId() == null || order.amount() == null || order.amount().signum() < 0) {
                    throw new NonRetryableMessageException("ORDER_PAID without userId or with a bad amount");
                }
                Instant paidAt = order.paidAt() != null ? order.paidAt() : occurredAt(envelope);
                behavior.record(consumerGroup(), key(envelope), order.userId(), BehaviorEventType.ORDER_PAID, paidAt,
                        order.amount());
            }
            case UserEventTypes.LOGIN, UserEventTypes.PAGE_VIEW, UserEventTypes.CART_ADD -> {
                UserBehaviorEvent event = read(envelope, UserBehaviorEvent.class);
                if (event.userId() == null) {
                    throw new NonRetryableMessageException(type + " without userId");
                }
                behavior.record(consumerGroup(), key(envelope), event.userId(),
                        BehaviorEventType.valueOf(type), occurredAt(envelope), BigDecimal.ZERO);
            }
            default -> {
                // other event types are not used by audience-service
            }
        }
    }

    private static String key(MqEnvelope<JsonNode> envelope) {
        if (envelope.eventId() == null) {
            throw new NonRetryableMessageException("Behaviour event without eventId");
        }
        return envelope.eventId().toString();
    }

    private static Instant occurredAt(MqEnvelope<JsonNode> envelope) {
        if (envelope.occurredAt() == null) {
            throw new NonRetryableMessageException("Behaviour event without occurredAt");
        }
        return envelope.occurredAt();
    }

    private UserProfileEvent profile(MqEnvelope<JsonNode> envelope) {
        UserProfileEvent event = read(envelope, UserProfileEvent.class);
        if (event.userId() == null) {
            throw new NonRetryableMessageException("Profile event without userId");
        }
        return event;
    }

    private <T> T read(MqEnvelope<JsonNode> envelope, Class<T> type) {
        try {
            return objectMapper.treeToValue(envelope.payload(), type);
        } catch (JsonProcessingException e) {
            throw new NonRetryableMessageException("Unreadable " + envelope.eventType() + " payload", e);
        }
    }
}
