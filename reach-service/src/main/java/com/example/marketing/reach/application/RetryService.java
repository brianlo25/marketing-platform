package com.example.marketing.reach.application;

import com.example.marketing.common.lock.JobLock;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.port.ContactDirectory;
import com.example.marketing.reach.domain.port.ContactDirectory.Contact;
import com.example.marketing.reach.domain.port.ReachLockKeys;
import com.example.marketing.reach.domain.port.ReachMessaging;
import com.example.marketing.reach.domain.port.ReachOutbox;
import com.example.marketing.reach.domain.task.TaskRepository;
import com.example.marketing.reach.domain.task.TaskStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Send retries (ADR-0003): the {@code SEND_RETRY} timer message sends a PENDING message again; the compensation
 * job resends timers for retries overdue by more than {@link #GRACE} (the timer was lost). A retry of a
 * cancelled task skips the message; a paused task leaves it for later.
 */
@Service
public class RetryService {

    static final Duration GRACE = Duration.ofMinutes(2);
    static final int BATCH = 200;
    private static final Logger log = LoggerFactory.getLogger(RetryService.class);

    private final MessageRepository messages;
    private final TaskRepository tasks;
    private final ContactDirectory contacts;
    private final SendService sendService;
    private final ReachMessaging messaging;
    private final ReachOutbox outbox;
    private final JobLock jobLock;
    private final ReachLockKeys lockKeys;
    private final TransactionTemplate tx;
    private final Clock clock;

    public RetryService(MessageRepository messages, TaskRepository tasks, ContactDirectory contacts,
                        SendService sendService, ReachMessaging messaging, ReachOutbox outbox, JobLock jobLock,
                        ReachLockKeys lockKeys, TransactionTemplate tx, Clock clock) {
        this.messages = messages;
        this.tasks = tasks;
        this.contacts = contacts;
        this.sendService = sendService;
        this.messaging = messaging;
        this.outbox = outbox;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.tx = tx;
        this.clock = clock;
    }

    public void retry(long messageId) {
        ReachMessage message = messages.findById(messageId).orElse(null);
        if (message == null || message.getStatus() != MessageStatus.PENDING) {
            return;
        }
        resend(message);
    }

    /**
     * Quiet hours are over: DEFERRED → PENDING, then the usual checks again (PRD 6.13 rule 4).
     */
    public void deferred(long messageId) {
        ReachMessage message = messages.findById(messageId).orElse(null);
        if (message == null || message.getStatus() != MessageStatus.DEFERRED) {
            return;
        }
        if (message.getDeferredUntil() != null && message.getDeferredUntil().isAfter(now())) {
            // delivered early (clock skew): the compensation job brings it back later
            return;
        }
        if (!messages.resumeDeferred(messageId, now())) {
            return;
        }
        resend(messages.findById(messageId).orElseThrow());
    }

    private void resend(ReachMessage message) {
        long messageId = message.getId();
        TaskStatus status = tasks.findStatus(message.getTaskId()).orElse(TaskStatus.CANCELLED);
        if (status == TaskStatus.PAUSED) {
            return;
        }
        if (status != TaskStatus.RUNNING && status != TaskStatus.ACTIVE) {
            tx.executeWithoutResult(s -> {
                if (messages.skip(messageId, SkipReason.TASK_CANCELLED, now())) {
                    outbox.recordsChanged(List.of(messageId));
                }
            });
            return;
        }
        Map<Long, Contact> found = message.getChannel().external()
                ? contacts.contacts(List.of(message.getUserId())) : Map.of();
        com.example.marketing.reach.domain.task.QuietPolicy policy = tasks.findById(message.getTaskId())
                .map(com.example.marketing.reach.domain.task.ReachTask::getQuietPolicy)
                .orElse(com.example.marketing.reach.domain.task.QuietPolicy.DEFER);
        sendService.send(message, found.get(message.getUserId()), policy, true);
    }

    /**
     * Resends the timers of deferrals overdue by more than {@link #GRACE} (ADR-0003).
     *
     * @return timers resent
     */
    public int compensateDeferred() {
        int[] resent = {0};
        jobLock.runExclusive(lockKeys.deferredCompensation(), () -> {
            Instant now = now();
            for (ReachMessage message : messages.findOverdueDeferred(now.minus(GRACE), BATCH)) {
                try {
                    messaging.deferredSend(message.getId(), now);
                    resent[0]++;
                } catch (RuntimeException e) {
                    log.warn("Cannot resend deferral timer of message {}: {}", message.getId(), e.toString());
                    return;
                }
            }
        });
        return resent[0];
    }

    /**
     * @return timers resent
     */
    public int compensate() {
        int[] resent = {0};
        jobLock.runExclusive(lockKeys.retryCompensation(), () -> {
            Instant now = now();
            for (ReachMessage message : messages.findOverdueRetries(now.minus(GRACE), BATCH)) {
                try {
                    messaging.sendRetry(message.getId(), message.getRetryCount(), now);
                    resent[0]++;
                } catch (RuntimeException e) {
                    log.warn("Cannot resend retry timer of message {}: {}", message.getId(), e.toString());
                    return;
                }
            }
        });
        return resent[0];
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
