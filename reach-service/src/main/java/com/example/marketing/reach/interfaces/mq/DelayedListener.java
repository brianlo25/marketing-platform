package com.example.marketing.reach.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.reach.SendRetryEvent;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.example.marketing.api.reach.DelayedEvents;
import com.example.marketing.reach.application.EventTriggerService;
import com.example.marketing.reach.application.RetryService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_REACH_DELAYED}: timer messages (ADR-0003): send retries, quiet-hour deferrals and cart checks. Only
 * PENDING / DEFERRED messages are sent and cart checks are deduplicated, so duplicate timers change nothing.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.REACH_DELAYED, consumerGroup = ConsumerGroups.REACH_DELAYED,
        consumeThreadNumber = 4,
        maxReconsumeTimes = 5)
public class DelayedListener extends EnvelopeListener<JsonNode> {

    private final RetryService retries;
    private final EventTriggerService triggers;
    private final ObjectMapper objectMapper;

    public DelayedListener(MqConsumerSupport support, RetryService retries, EventTriggerService triggers,
                           ObjectMapper objectMapper) {
        super(JsonNode.class, support);
        this.retries = retries;
        this.triggers = triggers;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void handle(MqEnvelope<JsonNode> envelope, MessageExt message) {
        String tag = message.getTags() == null ? envelope.eventType() : message.getTags();
        switch (tag == null ? "" : tag) {
            case SendRetryEvent.TAG -> {
                SendRetryEvent event = read(envelope.payload(), SendRetryEvent.class);
                if (event.messageId() == null) {
                    throw new NonRetryableMessageException("Retry without messageId");
                }
                retries.retry(event.messageId());
            }
            case DelayedEvents.DEFERRED_SEND -> {
                DelayedEvents.DeferredSend event = read(envelope.payload(), DelayedEvents.DeferredSend.class);
                if (event.messageId() == null) {
                    throw new NonRetryableMessageException("Deferred send without messageId");
                }
                retries.deferred(event.messageId());
            }
            case DelayedEvents.CART_CHECK -> {
                DelayedEvents.CartCheck event = read(envelope.payload(), DelayedEvents.CartCheck.class);
                if (event.taskId() == null || event.userId() == null || event.cartAddAt() == null) {
                    throw new NonRetryableMessageException("Cart check without task, user or time");
                }
                triggers.cartCheck(event.taskId(), event.userId(), event.cartAddAt(), event.skuId());
            }
            default -> {
                // unknown tags are ignored
            }
        }
    }

    private <T> T read(JsonNode payload, Class<T> type) {
        try {
            return objectMapper.treeToValue(payload, type);
        } catch (JsonProcessingException e) {
            throw new NonRetryableMessageException("Unreadable " + type.getSimpleName() + " payload", e);
        }
    }
}
