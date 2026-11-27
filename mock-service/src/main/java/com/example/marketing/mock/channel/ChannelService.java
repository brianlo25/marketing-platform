package com.example.marketing.mock.channel;

import com.example.marketing.api.channel.ChannelSendRequest;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.reach.ReachReceiptEvent;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.util.MaskUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Simulated channel providers (PRD RCH-007, 6.18; docs/design/03-api.md section 5): configurable latency,
 * failure rate and QPS limit; a message id is accepted once (repeats return the first acceptance); the delivery
 * result follows 0..{@code receiptMaxDelayMs} later as {@code MKT_REACH_RECEIPT}.
 */
@Service
public class ChannelService {

    public static final Set<String> CHANNELS = Set.of("APP_PUSH", "SMS", "EMAIL");
    private static final Pattern PHONE = Pattern.compile("^09\\d{8}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+$");
    private static final int SMS_MAX = 70;
    private static final int PUSH_CONTENT_MAX = 200;
    private static final Logger log = LoggerFactory.getLogger(ChannelService.class);

    private final ChannelMapper mapper;
    private final DefaultMQProducer producer;
    private final ObjectMapper objectMapper;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final ScheduledExecutorService receipts = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "mock-receipts");
        thread.setDaemon(true);
        return thread;
    });
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public ChannelService(ChannelMapper mapper, RocketMQTemplate rocketMQTemplate, ObjectMapper objectMapper,
                          IdGenerator idGenerator, Clock clock) {
        this.mapper = mapper;
        this.producer = rocketMQTemplate.getProducer();
        this.objectMapper = objectMapper;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    public Result send(String channel, ChannelSendRequest request) {
        ChannelConfig config = config(channel);
        if (request == null || request.messageId() == null || request.content() == null) {
            return Result.rejected("messageId and content are required");
        }
        String invalid = validate(channel, request);
        if (invalid != null) {
            return Result.rejected(invalid);
        }
        ChannelRecord existing = mapper.findRecord(channel, request.messageId());
        if (existing != null) {
            return Result.accepted(existing.getProviderMsgId());
        }
        if (!windows.computeIfAbsent(channel, c -> new Window()).tryAcquire(clock.millis(), config.getQpsLimit())) {
            return Result.throttled();
        }
        sleep(config.getLatencyMs());
        if (chance(config.getFailureRate())) {
            return Result.failed();
        }
        ChannelRecord record = new ChannelRecord();
        record.setId(idGenerator.nextId());
        record.setChannel(channel);
        record.setMessageId(request.messageId());
        record.setProviderMsgId("p-" + record.getId());
        record.setRecipient(mask(channel, request.recipient()));
        record.setTitle(request.title());
        record.setContent(request.content());
        record.setLink(request.link());
        record.setResult("ACCEPTED");
        record.setCreatedAt(clock.instant().truncatedTo(ChronoUnit.MILLIS));
        if (mapper.insertIgnore(record) == 0) {
            return Result.accepted(mapper.findRecord(channel, request.messageId()).getProviderMsgId());
        }
        boolean delivered = !chance(config.getDeliveryFailureRate());
        long delay = config.getReceiptMaxDelayMs() <= 0 ? 0
                : ThreadLocalRandom.current().nextLong(config.getReceiptMaxDelayMs() + 1L);
        receipts.schedule(() -> deliver(record, delivered), delay, TimeUnit.MILLISECONDS);
        return Result.accepted(record.getProviderMsgId());
    }

    public ChannelConfig config(String channel) {
        ChannelConfig config = mapper.findConfig(channel);
        if (config == null) {
            throw new IllegalArgumentException("Unknown channel " + channel);
        }
        return config;
    }

    public ChannelConfig updateConfig(String channel, ChannelConfig changes) {
        ChannelConfig config = config(channel);
        config.setLatencyMs(Math.max(0, changes.getLatencyMs()));
        config.setFailureRate(rate(changes.getFailureRate()));
        config.setDeliveryFailureRate(rate(changes.getDeliveryFailureRate()));
        config.setQpsLimit(Math.max(1, changes.getQpsLimit()));
        config.setReceiptMaxDelayMs(Math.max(0, changes.getReceiptMaxDelayMs()));
        config.setUpdatedAt(clock.instant().truncatedTo(ChronoUnit.MILLIS));
        mapper.updateConfig(config);
        return config(channel);
    }

    public List<ChannelRecord> records(String channel, Long messageId, int limit) {
        config(channel);
        return mapper.findRecords(channel, messageId, Math.max(1, Math.min(limit, 500)));
    }

    private void deliver(ChannelRecord record, boolean delivered) {
        String type = delivered ? ReachReceiptEvent.TYPE_DELIVERED : ReachReceiptEvent.TYPE_DELIVERY_FAILED;
        ReachReceiptEvent event = new ReachReceiptEvent(record.getMessageId(), type, clock.instant(),
                record.getProviderMsgId(), delivered ? null : "simulated delivery failure");
        try {
            MqEnvelope<Object> envelope = new MqEnvelope<>(idGenerator.nextId(), type, event.occurredAt(),
                    "mock-service", MqEnvelope.CURRENT_SCHEMA_VERSION, event);
            producer.send(new Message(MqTopics.REACH_RECEIPT, type, event.key(),
                    objectMapper.writeValueAsBytes(envelope)), 3000);
            mapper.updateDelivery(record.getId(), type);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Cannot send receipt of message {}: {}", record.getMessageId(), e.toString());
        }
    }

    private static String validate(String channel, ChannelSendRequest request) {
        String recipient = request.recipient();
        return switch (channel) {
            case "SMS" -> recipient == null || !PHONE.matcher(recipient).matches() ? "invalid phone number"
                    : request.content().length() > SMS_MAX ? "content longer than " + SMS_MAX : null;
            case "EMAIL" -> recipient == null || !EMAIL.matcher(recipient).matches() ? "invalid email" : null;
            default -> recipient == null || recipient.isBlank() ? "missing push token"
                    : request.content().length() > PUSH_CONTENT_MAX ? "content longer than " + PUSH_CONTENT_MAX
                    : null;
        };
    }

    private static String mask(String channel, String recipient) {
        return switch (channel) {
            case "SMS" -> MaskUtils.phone(recipient);
            case "EMAIL" -> MaskUtils.email(recipient);
            default -> recipient.length() <= 6 ? "***" : recipient.substring(0, 6) + "***";
        };
    }

    private static boolean chance(BigDecimal rate) {
        return rate != null && rate.signum() > 0 && ThreadLocalRandom.current().nextDouble() < rate.doubleValue();
    }

    private static BigDecimal rate(BigDecimal rate) {
        if (rate == null || rate.signum() < 0) {
            return BigDecimal.ZERO;
        }
        return rate.compareTo(BigDecimal.ONE) > 0 ? BigDecimal.ONE : rate;
    }

    private static void sleep(int millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** One-second fixed window per channel (the mock runs as a single replica). */
    private static final class Window {

        private final AtomicLong second = new AtomicLong();
        private final AtomicInteger used = new AtomicInteger();

        synchronized boolean tryAcquire(long nowMillis, int limit) {
            long current = nowMillis / 1000;
            if (second.get() != current) {
                second.set(current);
                used.set(0);
            }
            return used.incrementAndGet() <= limit;
        }
    }

    /**
     * @param status HTTP status: 200 accepted, 400 rejected, 429 throttled, 503 simulated failure
     */
    public record Result(int status, String providerMsgId, String reason) {

        static Result accepted(String providerMsgId) {
            return new Result(200, providerMsgId, null);
        }

        static Result rejected(String reason) {
            return new Result(400, null, reason);
        }

        static Result throttled() {
            return new Result(429, null, "over the provider QPS limit");
        }

        static Result failed() {
            return new Result(503, null, "simulated provider failure");
        }
    }
}
