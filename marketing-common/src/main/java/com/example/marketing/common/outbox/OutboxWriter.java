package com.example.marketing.common.outbox;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.mq.MqEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Appends events to {@code outbox_message} inside the caller's DB transaction; after the transaction commits the
 * relay sends them right away (ADR-0001).
 */
public class OutboxWriter {

    private final OutboxMapper mapper;
    private final OutboxRelay relay;
    private final IdGenerator idGenerator;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Supplier<Map<String, String>> traceHeaders;
    private final String source;
    private final OutboxProperties properties;

    public OutboxWriter(OutboxMapper mapper, OutboxRelay relay, IdGenerator idGenerator, ObjectMapper objectMapper,
                        Clock clock, Supplier<Map<String, String>> traceHeaders, String source,
                        OutboxProperties properties) {
        this.mapper = mapper;
        this.relay = relay;
        this.idGenerator = idGenerator;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.traceHeaders = traceHeaders;
        this.source = source;
        this.properties = properties;
    }

    /**
     * Writes one event. Must run inside an active transaction so the event commits or rolls back with the
     * business change.
     *
     * @return the event id ({@code MqEnvelope.eventId}, also the outbox record id)
     */
    public long append(String topic, String tag, String key, String eventType, Object payload) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Outbox events must be written inside a transaction");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        long id = idGenerator.nextId();
        MqEnvelope<Object> envelope = new MqEnvelope<>(id, eventType, now, source,
                MqEnvelope.CURRENT_SCHEMA_VERSION, payload);

        OutboxMessage message = new OutboxMessage();
        message.setId(id);
        message.setTopic(topic);
        message.setTag(tag == null ? "" : tag);
        message.setMsgKey(key);
        message.setPayload(serialize(new OutboxPayload(traceHeaders.get(), objectMapper.valueToTree(envelope))));
        message.setStatus(OutboxStatus.NEW);
        message.setRetryCount(0);
        message.setNextRetryAt(now.plus(properties.initialDelay()));
        message.setCreatedAt(now);
        mapper.insert(message);

        Instant expectedNextRetryAt = message.getNextRetryAt();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                relay.sendAsync(id, expectedNextRetryAt);
            }
        });
        return id;
    }

    private String serialize(OutboxPayload payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Outbox payload is not serializable", e);
        }
    }
}
