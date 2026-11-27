package com.example.marketing.reach.infrastructure.mq;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.reach.DelayedEvents;
import com.example.marketing.api.reach.ReachReceiptEvent;
import com.example.marketing.api.reach.SendRetryEvent;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.reach.domain.message.ReceiptType;
import com.example.marketing.reach.domain.port.ReachMessaging;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.stereotype.Component;

/**
 * Direct RocketMQ sends of reach-service (ADR-0003): timer messages on {@code MKT_REACH_DELAYED} and app
 * receipts on {@code MKT_REACH_RECEIPT}. Callers send after their DB change committed.
 */
@Component
public class RocketMqReachMessaging implements ReachMessaging {

    static final String SOURCE = "reach-service";
    private static final long TIMEOUT_MILLIS = 3000;

    private final DefaultMQProducer producer;
    private final ObjectMapper objectMapper;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public RocketMqReachMessaging(RocketMQTemplate rocketMQTemplate, ObjectMapper objectMapper,
                                  IdGenerator idGenerator, Clock clock) {
        this.producer = rocketMQTemplate.getProducer();
        this.objectMapper = objectMapper;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Override
    public void sendRetry(long messageId, int attempt, Instant deliverAt) {
        Message message = message(MqTopics.REACH_DELAYED, SendRetryEvent.TAG, Long.toString(messageId),
                SendRetryEvent.TAG, new SendRetryEvent(messageId, attempt));
        message.setDeliverTimeMs(Math.max(deliverAt.toEpochMilli(), clock.millis()));
        send(message);
    }

    @Override
    public void deferredSend(long messageId, Instant deliverAt) {
        Message message = message(MqTopics.REACH_DELAYED, DelayedEvents.DEFERRED_SEND, Long.toString(messageId),
                DelayedEvents.DEFERRED_SEND, new DelayedEvents.DeferredSend(messageId));
        message.setDeliverTimeMs(Math.max(deliverAt.toEpochMilli(), clock.millis()));
        send(message);
    }

    @Override
    public void cartCheck(long taskId, long userId, Instant cartAddAt, String skuId, Instant deliverAt) {
        Message message = message(MqTopics.REACH_DELAYED, DelayedEvents.CART_CHECK,
                taskId + ":" + userId + ":" + cartAddAt.toEpochMilli(), DelayedEvents.CART_CHECK,
                new DelayedEvents.CartCheck(taskId, userId, cartAddAt, skuId));
        message.setDeliverTimeMs(Math.max(deliverAt.toEpochMilli(), clock.millis()));
        send(message);
    }

    @Override
    public void receipt(long messageId, ReceiptType type, Instant occurredAt) {
        ReachReceiptEvent event = new ReachReceiptEvent(messageId, type.name(), occurredAt, null, null);
        send(message(MqTopics.REACH_RECEIPT, type.name(), event.key(), type.name(), event));
    }

    private Message message(String topic, String tag, String key, String eventType, Object payload) {
        MqEnvelope<Object> envelope = new MqEnvelope<>(idGenerator.nextId(), eventType, clock.instant(), SOURCE,
                MqEnvelope.CURRENT_SCHEMA_VERSION, payload);
        try {
            return new Message(topic, tag, key, objectMapper.writeValueAsBytes(envelope));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private void send(Message message) {
        try {
            producer.send(message, TIMEOUT_MILLIS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Cannot send to " + message.getTopic(), e);
        }
    }
}
