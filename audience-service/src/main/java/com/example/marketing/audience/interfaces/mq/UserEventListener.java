package com.example.marketing.audience.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.user.UserEventTypes;
import com.example.marketing.api.user.UserProfileEvent;
import com.example.marketing.audience.application.UserProfileSyncService;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_AUDIENCE_USER_EVENT} (docs/design/04-mq.md section 3): profile events update the profile copy.
 * Behaviour aggregation of the other event types arrives with the audience rules (M3).
 */
@Component
@RocketMQMessageListener(topic = MqTopics.USER_EVENT, consumerGroup = ConsumerGroups.AUDIENCE_USER_EVENT,
        maxReconsumeTimes = 8)
public class UserEventListener extends EnvelopeListener<JsonNode> {

    private final UserProfileSyncService profiles;
    private final ObjectMapper objectMapper;

    public UserEventListener(MqConsumerSupport support, UserProfileSyncService profiles, ObjectMapper objectMapper) {
        super(JsonNode.class, support);
        this.profiles = profiles;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void handle(MqEnvelope<JsonNode> envelope, MessageExt message) {
        switch (envelope.eventType() == null ? "" : envelope.eventType()) {
            case UserEventTypes.USER_REGISTERED -> profiles.registered(profile(envelope), envelope.occurredAt());
            case UserEventTypes.USER_PROFILE_UPDATED -> profiles.updated(profile(envelope), envelope.occurredAt());
            default -> {
                // not used by audience-service yet
            }
        }
    }

    private UserProfileEvent profile(MqEnvelope<JsonNode> envelope) {
        try {
            UserProfileEvent event = objectMapper.treeToValue(envelope.payload(), UserProfileEvent.class);
            if (event.userId() == null) {
                throw new NonRetryableMessageException("Profile event without userId");
            }
            return event;
        } catch (JsonProcessingException e) {
            throw new NonRetryableMessageException("Unreadable profile event", e);
        }
    }
}
