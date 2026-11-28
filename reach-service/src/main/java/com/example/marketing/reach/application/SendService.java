package com.example.marketing.reach.application;

import com.example.marketing.common.time.BusinessClock;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.message.RetryPolicy;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.message.SubscriptionRepository;
import com.example.marketing.reach.domain.port.ChannelRateLimiter;
import com.example.marketing.reach.domain.port.ChannelSender;
import com.example.marketing.reach.domain.port.ChannelSender.Accepted;
import com.example.marketing.reach.domain.port.ChannelSender.CircuitOpen;
import com.example.marketing.reach.domain.port.ChannelSender.Rejected;
import com.example.marketing.reach.domain.port.ChannelSender.Retryable;
import com.example.marketing.reach.domain.port.ChannelSender.SendResult;
import com.example.marketing.reach.domain.port.ContactDirectory.Contact;
import com.example.marketing.reach.domain.port.FrequencyLimiter;
import com.example.marketing.reach.domain.port.ReachMessaging;
import com.example.marketing.reach.domain.port.ReachOutbox;
import com.example.marketing.reach.domain.setting.QuietHours;
import com.example.marketing.reach.domain.task.QuietPolicy;
import com.example.marketing.reach.domain.template.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends one PENDING message (PRD 6.15 steps 4–10, 6.12, 6.13, 6.18): claim → validity → subscription and consent →
 * contact → quiet hours (defer or skip) → frequency cap (atomic check and count) → channel rate limit → provider
 * call → SENT / retry with backoff / FAILED (the frequency count is given back). In-app messages are delivered
 * after the frequency check. Retries and deferrals are timer messages sent after the state change; compensation
 * jobs resend lost ones (ADR-0003). Every state change is a conditional update.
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
    private final FrequencyLimiter frequency;
    private final SubscriptionRepository subscriptions;
    private final SettingService settings;
    private final ReachMessaging messaging;
    private final ReachOutbox outbox;
    private final TransactionTemplate tx;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public SendService(MessageRepository messages, ChannelSender sender, ChannelRateLimiter rateLimiter,
                       FrequencyLimiter frequency, SubscriptionRepository subscriptions, SettingService settings,
                       ReachMessaging messaging, ReachOutbox outbox, TransactionTemplate tx,
                       MeterRegistry meterRegistry, Clock clock) {
        this.messages = messages;
        this.sender = sender;
        this.rateLimiter = rateLimiter;
        this.frequency = frequency;
        this.subscriptions = subscriptions;
        this.settings = settings;
        this.messaging = messaging;
        this.outbox = outbox;
        this.tx = tx;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    /**
     * @param contact member contact ({@code null}: unknown, skipped as NO_CONTACT for external channels)
     * @param notify  write a read-model notice with the change (the shard path writes one notice per shard)
     */
    public void send(ReachMessage message, Contact contact, QuietPolicy quietPolicy, boolean notify) {
        send(message, contact, quietPolicy, notify, context(null));
    }

    /**
     * Settings for a batch of sends (one shard): read once instead of per message.
     *
     * @param unsubscribedUsers users of the batch who unsubscribed from the channel; {@code null} = look up per message
     */
    public SendContext context(java.util.Set<Long> unsubscribedUsers) {
        return new SendContext(settings.frequencyCap(), settings.quietHours(), unsubscribedUsers);
    }

    public void send(ReachMessage message, Contact contact, QuietPolicy quietPolicy, boolean notify,
                     SendContext context) {
        Instant now = now();
        if (!messages.claim(message.getId(), now, now.plus(SEND_LEASE))) {
            // another consumer is sending it, or its retry is not due yet
            return;
        }
        Channel channel = message.getChannel();
        if (message.expired(now)) {
            skip(message, SkipReason.EXPIRED, notify, now);
            return;
        }
        if (unsubscribed(message, contact, context)) {
            skip(message, SkipReason.UNSUBSCRIBED, notify, now);
            return;
        }
        String recipient = channel.external() ? (contact == null ? null : contact.recipient(channel))
                : Long.toString(message.getUserId());
        if (recipient == null) {
            skip(message, SkipReason.NO_CONTACT, notify, now);
            return;
        }
        if (quiet(message, quietPolicy, notify, now, context.quiet())) {
            return;
        }
        if (!message.isFreqCounted()) {
            LocalDate bizDate = BusinessClock.bizDate(now);
            // the dedup key makes the count idempotent: a retried send does not count twice
            FrequencyLimiter.Result result = frequency.acquire(message.getUserId(), channel, bizDate,
                    context.cap(), message.getDedupKey());
            if (result != FrequencyLimiter.Result.OK) {
                meterRegistry.counter("mkt_freq_capped_total", "channel", channel.name(), "scope",
                        result == FrequencyLimiter.Result.GLOBAL_CAPPED ? "GLOBAL" : "CHANNEL").increment();
                long cappedId = message.getId();
                change(cappedId, notify, () -> messages.skip(cappedId, SkipReason.FREQ_CAPPED, now));
                count(message, "SKIPPED");
                return;
            }
            messages.markFreqCounted(message.getId(), bizDate, now);
            message = message.toBuilder().freqCounted(true).freqBizDate(bizDate).build();
        }
        if (!channel.external()) {
            long id = message.getId();
            change(id, notify, () -> messages.markDelivered(id, now));
            count(message, "DELIVERED");
            return;
        }
        if (!rateLimiter.tryAcquire(channel, 1, RATE_LIMIT_WAIT)) {
            postpone(message, RetryPolicy.RATE_LIMITED_DELAY);
            return;
        }
        ReachMessage sending = message;
        SendResult result = sender.send(channel, new ChannelSender.Outgoing(sending.getId(), recipient,
                sending.getTitle(), sending.getContent(), sending.getLink()));
        Instant at = now();
        if (result instanceof Accepted accepted) {
            change(sending.getId(), notify, () -> messages.markSent(sending.getId(), accepted.providerMsgId(), at));
            count(sending, "SENT");
        } else if (result instanceof Rejected rejected) {
            fail(sending, rejected.reason(), notify, at);
        } else if (result instanceof CircuitOpen) {
            postpone(sending, RetryPolicy.CIRCUIT_OPEN_DELAY);
        } else {
            retry(sending, ((Retryable) result).reason(), notify);
        }
    }

    /**
     * Gives back the frequency count of a message that finally failed (PRD 6.12 rule 5).
     */
    public void releaseFrequency(ReachMessage message) {
        if (message.isFreqCounted() && message.getFreqBizDate() != null) {
            try {
                frequency.release(message.getUserId(), message.getChannel(), message.getFreqBizDate(),
                        message.getDedupKey());
            } catch (RuntimeException e) {
                log.warn("Cannot give back the frequency count of message {}: {}", message.getId(), e.toString());
            }
        }
    }

    private boolean unsubscribed(ReachMessage message, Contact contact, SendContext context) {
        Channel channel = message.getChannel();
        if (channel == Channel.SMS && contact != null && !contact.marketingConsentSms()) {
            return true;
        }
        if (channel == Channel.EMAIL && contact != null && !contact.marketingConsentEmail()) {
            return true;
        }
        if (context.unsubscribedUsers() != null) {
            return context.unsubscribedUsers().contains(message.getUserId());
        }
        return subscriptions.unsubscribedChannels(message.getUserId()).contains(channel);
    }

    /**
     * @return {@code true} when the message was deferred or skipped for quiet hours
     */
    private boolean quiet(ReachMessage message, QuietPolicy policy, boolean notify, Instant now,
                          QuietHours quiet) {
        if (!quiet.applies(message.getChannel())) {
            return false;
        }
        Optional<Instant> end = quiet.quietUntil(now);
        if (end.isEmpty()) {
            return false;
        }
        if (policy == QuietPolicy.SKIP) {
            skip(message, SkipReason.QUIET_HOURS, notify, now);
            return true;
        }
        Instant until = quiet.deferredSendAt(end.get(), ThreadLocalRandom.current().nextDouble());
        change(message.getId(), notify, () -> messages.defer(message.getId(), until, now));
        count(message, "DEFERRED");
        try {
            messaging.deferredSend(message.getId(), until);
        } catch (RuntimeException e) {
            // deferred_until is stored; the compensation job resends overdue deferrals (ADR-0003)
            log.warn("Cannot send the deferral timer of message {}: {}", message.getId(), e.toString());
        }
        return true;
    }

    private void retry(ReachMessage message, String reason, boolean notify) {
        int next = message.getRetryCount() + 1;
        Optional<Duration> delay = RetryPolicy.backoff(next);
        Instant at = now();
        if (delay.isEmpty()) {
            fail(message, "retries exhausted: " + reason, notify, at);
            return;
        }
        Instant due = at.plus(delay.get());
        if (messages.scheduleRetry(message.getId(), message.getRetryCount(), next, due, at)) {
            sendTimer(message.getId(), next, due);
        }
    }

    private void fail(ReachMessage message, String reason, boolean notify, Instant at) {
        change(message.getId(), notify, () -> messages.markFailed(message.getId(), reason, at));
        releaseFrequency(message);
        count(message, "FAILED");
    }

    private void skip(ReachMessage message, SkipReason reason, boolean notify, Instant at) {
        change(message.getId(), notify, () -> messages.skip(message.getId(), reason, at));
        releaseFrequency(message);
        count(message, "SKIPPED");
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

    private void change(long messageId, boolean notify, BooleanSupplier update) {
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

    public record SendContext(com.example.marketing.reach.domain.setting.FrequencyCap cap, QuietHours quiet,
                              java.util.Set<Long> unsubscribedUsers) {
    }
}
