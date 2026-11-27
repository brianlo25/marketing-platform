package com.example.marketing.reach.application;

import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.message.RetryPolicy;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.port.ChannelRateLimiter;
import com.example.marketing.reach.domain.port.ChannelSender;
import com.example.marketing.reach.domain.port.ChannelSender.Accepted;
import com.example.marketing.reach.domain.port.ChannelSender.CircuitOpen;
import com.example.marketing.reach.domain.port.ChannelSender.Rejected;
import com.example.marketing.reach.domain.port.ChannelSender.Retryable;
import com.example.marketing.reach.domain.port.ChannelSender.SendResult;
import com.example.marketing.reach.domain.port.ReachMessaging;
import com.example.marketing.reach.domain.port.ReachOutbox;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends one PENDING message through its external channel (PRD 6.15 steps 9–10, 6.18): validity check, channel
 * rate limit, provider call, then SENT / retry with backoff / FAILED. Retries are timer messages
 * ({@code MKT_REACH_DELAYED:SEND_RETRY}), sent after the state change committed; the compensation job resends
 * overdue ones (ADR-0003). Every state change is a conditional update, so concurrent attempts cannot regress it.
 */
@Service
public class SendService {

    static final Duration RATE_LIMIT_WAIT = Duration.ofSeconds(2);
    /** Longer than one attempt: rate-limit wait (2 s) + provider timeout (3 s) with margin. */
    static final Duration SEND_LEASE = Duration.ofSeconds(60);
    private static final Logger log = LoggerFactory.getLogger(SendService.class);

    private final MessageRepository messages;
    private final ChannelSender sender;
    private final ChannelRateLimiter rateLimiter;
    private final ReachMessaging messaging;
    private final ReachOutbox outbox;
    private final TransactionTemplate tx;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public SendService(MessageRepository messages, ChannelSender sender, ChannelRateLimiter rateLimiter,
                       ReachMessaging messaging, ReachOutbox outbox, TransactionTemplate tx,
                       MeterRegistry meterRegistry, Clock clock) {
        this.messages = messages;
        this.sender = sender;
        this.rateLimiter = rateLimiter;
        this.messaging = messaging;
        this.outbox = outbox;
        this.tx = tx;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    /**
     * @param recipient address for the channel ({@code null}: skipped as NO_CONTACT)
     * @param notify    write a read-model notice with the change (the shard path writes one notice per shard)
     */
    public void send(ReachMessage message, String recipient, boolean notify) {
        Instant now = now();
        if (message.expired(now)) {
            change(message.getId(), notify, () -> messages.skip(message.getId(), SkipReason.EXPIRED, now));
            count(message, "SKIPPED");
            return;
        }
        if (recipient == null) {
            change(message.getId(), notify, () -> messages.skip(message.getId(), SkipReason.NO_CONTACT, now));
            count(message, "SKIPPED");
            return;
        }
        if (!messages.claim(message.getId(), now, now.plus(SEND_LEASE))) {
            // another consumer is sending it, or its retry is not due yet
            return;
        }
        if (!rateLimiter.tryAcquire(message.getChannel(), 1, RATE_LIMIT_WAIT)) {
            postpone(message, RetryPolicy.RATE_LIMITED_DELAY);
            return;
        }
        SendResult result = sender.send(message.getChannel(), new ChannelSender.Outgoing(message.getId(),
                recipient, message.getTitle(), message.getContent(), message.getLink()));
        Instant at = now();
        if (result instanceof Accepted accepted) {
            change(message.getId(), notify, () -> messages.markSent(message.getId(), accepted.providerMsgId(), at));
            count(message, "SENT");
        } else if (result instanceof Rejected rejected) {
            change(message.getId(), notify, () -> messages.markFailed(message.getId(), rejected.reason(), at));
            count(message, "FAILED");
        } else if (result instanceof CircuitOpen) {
            postpone(message, RetryPolicy.CIRCUIT_OPEN_DELAY);
        } else {
            retry(message, ((Retryable) result).reason(), notify);
        }
    }

    private void retry(ReachMessage message, String reason, boolean notify) {
        int next = message.getRetryCount() + 1;
        Optional<Duration> delay = RetryPolicy.backoff(next);
        Instant at = now();
        if (delay.isEmpty()) {
            change(message.getId(), notify,
                    () -> messages.markFailed(message.getId(), "retries exhausted: " + reason, at));
            count(message, "FAILED");
            return;
        }
        Instant due = at.plus(delay.get());
        if (messages.scheduleRetry(message.getId(), message.getRetryCount(), next, due, at)) {
            sendTimer(message.getId(), next, due);
        }
    }

    /** Waits without using a retry: open circuit or busy rate limiter (PRD 6.18 rule 3). */
    private void postpone(ReachMessage message, Duration delay) {
        Instant at = now();
        Instant due = at.plus(delay);
        if (messages.scheduleRetry(message.getId(), message.getRetryCount(), message.getRetryCount(), due, at)) {
            sendTimer(message.getId(), 0, due);
        }
    }

    private void sendTimer(long messageId, int attempt, Instant due) {
        try {
            messaging.sendRetry(messageId, attempt, due);
        } catch (RuntimeException e) {
            // next_retry_at is stored; the compensation job resends overdue retries (ADR-0003)
            log.warn("Cannot send retry timer for message {}: {}", messageId, e.toString());
        }
    }

    private void change(long messageId, boolean notify, java.util.function.BooleanSupplier update) {
        if (!notify) {
            update.getAsBoolean();
            return;
        }
        tx.executeWithoutResult(s -> {
            if (update.getAsBoolean()) {
                outbox.recordsChanged(List.of(messageId));
            }
        });
    }

    private void count(ReachMessage message, String status) {
        meterRegistry.counter("mkt_reach_message_total", "channel", message.getChannel().name(), "status", status)
                .increment();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
