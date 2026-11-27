package com.example.marketing.common.mq;

import com.example.marketing.common.id.IdGenerator;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.function.Consumer;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;

/**
 * Shared consumption logic (docs/design/04-mq.md sections 3 and 5, ADR-0005):
 * <ul>
 *   <li>parses the {@link MqEnvelope} and restores the trace context from {@code traceparent};</li>
 *   <li>unparseable messages and {@link NonRetryableMessageException} go straight to the DLQ table;</li>
 *   <li>other failures are rethrown so RocketMQ retries, until the last attempt, which goes to the DLQ table and is
 *       acknowledged. If writing the DLQ fails, the error is rethrown and RocketMQ's native DLQ is the backstop.</li>
 * </ul>
 */
public class MqConsumerSupport {

    private static final Logger log = LoggerFactory.getLogger(MqConsumerSupport.class);
    private static final int MAX_ERROR_LENGTH = 1000;

    private final ObjectMapper objectMapper;
    private final DeadLetterMapper deadLetterMapper;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final MeterRegistry meterRegistry;
    private final ObjectProvider<Tracer> tracer;
    private final ObjectProvider<Propagator> propagator;

    public MqConsumerSupport(ObjectMapper objectMapper, DeadLetterMapper deadLetterMapper, IdGenerator idGenerator,
                             Clock clock, MeterRegistry meterRegistry, ObjectProvider<Tracer> tracer,
                             ObjectProvider<Propagator> propagator) {
        this.objectMapper = objectMapper;
        this.deadLetterMapper = deadLetterMapper;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /**
     * @param maxReconsumeTimes retries configured for the group; the attempt with this reconsume count is the last
     */
    public <T> void consume(String consumerGroup, int maxReconsumeTimes, MessageExt message, Class<T> payloadType,
                            Consumer<MqEnvelope<T>> handler) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "success";
        Span span = startSpan(message, consumerGroup);
        try (Tracer.SpanInScope scope = span == null ? null : tracer.getObject().withSpan(span)) {
            MqEnvelope<T> envelope;
            try {
                envelope = parse(message, payloadType);
            } catch (RuntimeException e) {
                outcome = "dlq";
                deadLetter(consumerGroup, message, e);
                return;
            }
            try {
                handler.accept(envelope);
            } catch (NonRetryableMessageException e) {
                outcome = "dlq";
                deadLetter(consumerGroup, message, e);
            } catch (RuntimeException e) {
                if (message.getReconsumeTimes() >= maxReconsumeTimes) {
                    outcome = "dlq";
                    deadLetter(consumerGroup, message, e);
                } else {
                    outcome = "retry";
                    log.warn("Consume failed (group {}, key {}, attempt {}), will retry: {}", consumerGroup,
                            message.getKeys(), message.getReconsumeTimes() + 1, e.toString());
                    throw e;
                }
            }
        } finally {
            if (span != null) {
                span.end();
            }
            sample.stop(meterRegistry.timer("mkt_mq_consume_seconds", "group", consumerGroup, "outcome", outcome));
        }
    }

    /**
     * Records that {@code key} was processed by {@code consumerGroup}, inside the caller's transaction
     * ({@code mq_consume_record}, for consumers without a business unique key).
     *
     * @return {@code false} if it had already been processed
     */
    public boolean markProcessed(String consumerGroup, String key) {
        try {
            deadLetterMapper.insertConsumeRecord(idGenerator.nextId(), consumerGroup, key, now());
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    <T> MqEnvelope<T> parse(MessageExt message, Class<T> payloadType) {
        JavaType type = objectMapper.getTypeFactory().constructParametricType(MqEnvelope.class, payloadType);
        try {
            MqEnvelope<T> envelope = objectMapper.readValue(message.getBody(), type);
            if (envelope == null || envelope.payload() == null) {
                throw new NonRetryableMessageException("Message has no payload");
            }
            return envelope;
        } catch (java.io.IOException e) {
            throw new NonRetryableMessageException("Unreadable message body: " + e.getMessage(), e);
        }
    }

    private void deadLetter(String consumerGroup, MessageExt message, Exception cause) {
        Instant now = now();
        DeadLetter deadLetter = new DeadLetter();
        deadLetter.setId(idGenerator.nextId());
        deadLetter.setConsumerGroup(consumerGroup);
        deadLetter.setTopic(message.getTopic());
        deadLetter.setTag(message.getTags() == null ? "" : message.getTags());
        deadLetter.setMsgId(message.getMsgId());
        deadLetter.setMsgKey(message.getKeys() == null ? "" : message.getKeys());
        deadLetter.setPayload(new String(message.getBody(), StandardCharsets.UTF_8));
        deadLetter.setErrorMessage(truncate(cause.getClass().getName() + ": " + cause.getMessage()));
        deadLetter.setReconsumeTimes(message.getReconsumeTimes());
        deadLetter.setStatus(DeadLetterStatus.NEW);
        deadLetter.setCreatedAt(now);
        deadLetter.setUpdatedAt(now);
        deadLetterMapper.insert(deadLetter);
        meterRegistry.counter("mkt_dlq_messages_total", "group", consumerGroup).increment();
        log.error("Message moved to DLQ (group {}, topic {}, key {}, attempts {})", consumerGroup,
                message.getTopic(), message.getKeys(), message.getReconsumeTimes() + 1, cause);
    }

    private Span startSpan(MessageExt message, String consumerGroup) {
        Tracer t = tracer.getIfAvailable();
        Propagator p = propagator.getIfAvailable();
        if (t == null || p == null) {
            return null;
        }
        Span.Builder builder = p.extract(message, (carrier, key) -> carrier.getUserProperty(key));
        return builder.name("mq consume " + consumerGroup).kind(Span.Kind.CONSUMER).start();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static String truncate(String value) {
        return value.length() <= MAX_ERROR_LENGTH ? value : value.substring(0, MAX_ERROR_LENGTH);
    }
}
