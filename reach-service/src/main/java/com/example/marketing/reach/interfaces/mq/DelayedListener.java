package com.example.marketing.reach.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.reach.SendRetryEvent;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.example.marketing.reach.application.RetryService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_REACH_DELAYED}: timer messages (ADR-0003). M4 handles {@code SEND_RETRY}; quiet-hour deferral and
 * cart checks follow in M5. Only PENDING messages are sent, so duplicate timers change nothing.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.REACH_DELAYED, consumerGroup = ConsumerGroups.REACH_DELAYED,
        maxReconsumeTimes = 5)
public class DelayedListener extends EnvelopeListener<JsonNode> {

    private final RetryService retries;
    private final ObjectMapper objectMapper;

    public DelayedListener(MqConsumerSupport support, RetryService retries, ObjectMapper objectMapper) {
        super(JsonNode.class, support);
        this.retries = retries;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void handle(MqEnvelope<JsonNode> envelope, MessageExt message) {
        String tag = message.getTags() == null ? envelope.eventType() : message.getTags();
        if (!SendRetryEvent.TAG.equals(tag)) {
            return;
        }
        SendRetryEvent event = read(envelope.payload());
        if (event.messageId() == null) {
            throw new NonRetryableMessageException("Retry without messageId");
        }
        retries.retry(event.messageId());
    }

    private SendRetryEvent read(JsonNode payload) {
        try {
            return objectMapper.treeToValue(payload, SendRetryEvent.class);
        } catch (JsonProcessingException e) {
            throw new NonRetryableMessageException("Unreadable SEND_RETRY payload", e);
        }
    }
}
