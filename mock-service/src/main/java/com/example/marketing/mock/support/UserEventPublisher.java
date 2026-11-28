package com.example.marketing.mock.support;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.mq.MqEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Sends {@code MKT_USER_EVENT} messages directly (docs/design/04-mq.md: the mock member system has no outbox).
 * Tag = event type, keys = eventId.
 */
@Component
public class UserEventPublisher {

    /** RocketMQ batch limit is 4 MB; user events are small. */
    private static final int BATCH = 100;
    private static final long TIMEOUT_MILLIS = 3000;
    private static final int ATTEMPTS = 3;
    private static final long RETRY_PAUSE_MILLIS = 500;
    private static final Logger log = LoggerFactory.getLogger(UserEventPublisher.class);

    private final DefaultMQProducer producer;
    private final ObjectMapper objectMapper;
    private final IdGenerator idGenerator;

    public UserEventPublisher(RocketMQTemplate rocketMQTemplate, ObjectMapper objectMapper, IdGenerator idGenerator) {
        this.producer = rocketMQTemplate.getProducer();
        this.objectMapper = objectMapper;
        this.idGenerator = idGenerator;
    }

    public void publish(String eventType, Object payload, Instant occurredAt) {
        publishAll(eventType, List.of(payload), occurredAt);
    }

    public void publishAll(String eventType, List<?> payloads, Instant occurredAt) {
        List<Message> batch = new ArrayList<>(BATCH);
        for (Object payload : payloads) {
            batch.add(message(eventType, payload, occurredAt));
            if (batch.size() == BATCH) {
                send(batch);
                batch = new ArrayList<>(BATCH);
            }
        }
        if (!batch.isEmpty()) {
            send(batch);
        }
    }

    private Message message(String eventType, Object payload, Instant occurredAt) {
        long eventId = idGenerator.nextId();
        MqEnvelope<Object> envelope = new MqEnvelope<>(eventId, eventType, occurredAt, "mock-service",
                MqEnvelope.CURRENT_SCHEMA_VERSION, payload);
        try {
            return new Message(MqTopics.USER_EVENT, eventType, Long.toString(eventId),
                    objectMapper.writeValueAsBytes(envelope));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Sends with up to {@link #ATTEMPTS} attempts: the first send after an idle period can time out looking up the
     * route in the name server. A resend carries the same event ids, which the consumers deduplicate.
     */
    private void send(List<Message> batch) {
        for (int attempt = 1; ; attempt++) {
            try {
                if (batch.size() == 1) {
                    producer.send(batch.get(0), TIMEOUT_MILLIS);
                } else {
                    producer.send(batch, TIMEOUT_MILLIS);
                }
                return;
            } catch (Exception e) {
                if (attempt >= ATTEMPTS) {
                    throw new IllegalStateException("Cannot send user events", e);
                }
                log.warn("Sending {} user event(s) failed (attempt {}), retrying: {}", batch.size(), attempt,
                        e.toString());
                try {
                    Thread.sleep(RETRY_PAUSE_MILLIS * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while sending user events", interrupted);
                }
            }
        }
    }
}
