package com.example.marketing.reach.application;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.reach.domain.execution.ExecutionRepository;
import com.example.marketing.reach.domain.execution.Shard;
import com.example.marketing.reach.domain.execution.ShardStatus;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.port.ChannelRateLimiter;
import com.example.marketing.reach.domain.port.ContactDirectory;
import com.example.marketing.reach.domain.port.ContactDirectory.Contact;
import com.example.marketing.reach.domain.port.ReachOutbox;
import com.example.marketing.reach.domain.task.ReachTask;
import com.example.marketing.reach.domain.task.TaskRepository;
import com.example.marketing.reach.domain.task.TaskStatus;
import com.example.marketing.reach.domain.template.MessageTemplate;
import com.example.marketing.reach.domain.template.MessageVariables;
import com.example.marketing.reach.domain.template.TemplateRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Processes one {@code MKT_REACH_DISPATCH:SHARD} (docs/design/01-architecture.md section 3.6, PRD 6.15):
 * builds one message per user with {@code INSERT IGNORE} on the dedup key (redeliveries create nothing), then
 * sends the PENDING ones. In-app messages are delivered by being written. The task status is checked before the
 * shard and every {@link #STATUS_CHECK_EVERY} messages: a paused task suspends the shard, a cancelled one stops.
 * The shard is marked DONE (counted once) together with the read-model notice of its messages.
 */
@Service
public class DispatchService {

    static final int STATUS_CHECK_EVERY = 50;
    static final Duration IN_APP_RATE_WAIT = Duration.ofSeconds(10);
    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final TaskRepository tasks;
    private final TemplateRepository templates;
    private final ExecutionRepository executions;
    private final MessageRepository messages;
    private final ContactDirectory contacts;
    private final ChannelRateLimiter rateLimiter;
    private final com.example.marketing.reach.domain.port.FrequencyLimiter frequency;
    private final com.example.marketing.reach.domain.message.SubscriptionRepository subscriptions;
    private final SendService sendService;
    private final ReachOutbox outbox;
    private final IdGenerator idGenerator;
    private final TransactionTemplate tx;
    private final Clock clock;

    public DispatchService(TaskRepository tasks, TemplateRepository templates, ExecutionRepository executions,
                           MessageRepository messages, ContactDirectory contacts, ChannelRateLimiter rateLimiter,
                           com.example.marketing.reach.domain.port.FrequencyLimiter frequency,
                           com.example.marketing.reach.domain.message.SubscriptionRepository subscriptions,
                           SendService sendService, ReachOutbox outbox, IdGenerator idGenerator,
                           TransactionTemplate tx, Clock clock) {
        this.frequency = frequency;
        this.subscriptions = subscriptions;
        this.tasks = tasks;
        this.templates = templates;
        this.executions = executions;
        this.messages = messages;
        this.contacts = contacts;
        this.rateLimiter = rateLimiter;
        this.sendService = sendService;
        this.outbox = outbox;
        this.idGenerator = idGenerator;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * @return what happened to the shard
     */
    public Outcome process(long taskId, long executionId, int shardNo, List<Long> userIds) {
        Optional<Shard> shard = executions.findShard(executionId, shardNo);
        if (shard.isEmpty()) {
            throw new IllegalStateException("Shard " + executionId + ":" + shardNo + " does not exist");
        }
        if (shard.get().status() != ShardStatus.PENDING) {
            return Outcome.ALREADY_PROCESSED;
        }
        ReachTask task = tasks.findById(taskId).orElseThrow(() -> new IllegalStateException("Task " + taskId
                + " does not exist"));
        if (task.getStatus() == TaskStatus.PAUSED) {
            executions.suspendShard(executionId, shardNo, now());
            return Outcome.SUSPENDED;
        }
        if (task.getStatus() != TaskStatus.RUNNING) {
            finish(executionId, shardNo, userIds);
            return Outcome.STOPPED;
        }
        MessageTemplate template = templates.findById(task.getTemplateId())
                .orElseThrow(() -> new IllegalStateException("Template " + task.getTemplateId() + " is gone"));

        boolean needsContacts = task.getChannel().external()
                || template.getVariables().contains(MessageVariables.NICKNAME);
        Map<Long, Contact> contactsById = needsContacts ? contacts.contacts(userIds) : Map.of();
        java.util.Set<Long> unsubscribed = subscriptions.unsubscribedUsers(userIds, task.getChannel());
        SendService.SendContext context = sendService.context(unsubscribed);
        // a redelivered shard creates nothing for users who already have a message (and counts nothing twice)
        java.util.Set<Long> existing = messages.usersWithMessages(executionId, userIds);
        List<Long> fresh = userIds.stream().filter(id -> !existing.contains(id)).toList();
        List<ReachMessage> built = build(task, template, executionId, fresh, contactsById, unsubscribed, context);
        if (!task.getChannel().external()) {
            long delivered = built.stream().filter(m -> m.getStatus() == MessageStatus.DELIVERED).count();
            if (delivered > 0 && !rateLimiter.tryAcquire(task.getChannel(), (int) delivered, IN_APP_RATE_WAIT)) {
                throw new IllegalStateException("IN_APP rate limit busy; the shard is redelivered");
            }
        }
        messages.insertIgnore(built);

        if (task.getChannel().external()) {
            List<ReachMessage> pending = messages.findPending(executionId, userIds);
            for (int i = 0; i < pending.size(); i++) {
                if (i > 0 && i % STATUS_CHECK_EVERY == 0) {
                    TaskStatus status = tasks.findStatus(taskId).orElse(TaskStatus.CANCELLED);
                    if (status == TaskStatus.PAUSED) {
                        // the remaining PENDING messages are sent when the shard is dispatched again
                        executions.suspendShard(executionId, shardNo, now());
                        notifyRecords(executionId, userIds);
                        return Outcome.SUSPENDED;
                    }
                    if (status != TaskStatus.RUNNING) {
                        break;
                    }
                }
                ReachMessage message = pending.get(i);
                Contact contact = contactsById.get(message.getUserId());
                sendService.send(message, contact, task.getQuietPolicy(), false, context);
            }
        }
        finish(executionId, shardNo, userIds);
        return Outcome.DONE;
    }

    private List<ReachMessage> build(ReachTask task, MessageTemplate template, long executionId,
                                     List<Long> userIds, Map<Long, Contact> contactsById,
                                     java.util.Set<Long> unsubscribed, SendService.SendContext context) {
        Instant now = now();
        Instant planSendAt = task.getScheduleAt() == null ? now : task.getScheduleAt();
        Instant expireAt = task.expireAt(planSendAt);
        boolean expired = !now.isBefore(expireAt);
        List<ReachMessage> built = new ArrayList<>(userIds.size());
        for (Long userId : userIds) {
            long id = idGenerator.nextId();
            ReachMessage.ReachMessageBuilder message = ReachMessage.builder().id(id).taskId(task.getId())
                    .executionId(executionId).dedupKey(ReachMessage.batchDedupKey(executionId, userId))
                    .userId(userId).channel(task.getChannel()).planSendAt(planSendAt).expireAt(expireAt)
                    .createdAt(now).updatedAt(now);
            Contact contact = contactsById.get(userId);
            if (expired) {
                built.add(message.status(MessageStatus.SKIPPED).skipReason(SkipReason.EXPIRED).build());
                continue;
            }
            if (!task.getChannel().external() && unsubscribed.contains(userId)) {
                built.add(message.status(MessageStatus.SKIPPED).skipReason(SkipReason.UNSUBSCRIBED).build());
                continue;
            }
            if (task.getChannel().external() && (contact == null || contact.recipient(task.getChannel()) == null)) {
                built.add(message.status(MessageStatus.SKIPPED).skipReason(SkipReason.NO_CONTACT).build());
                continue;
            }
            MessageVariables.Rendered rendered = MessageVariables.render(template, id, task.getParams(), null,
                    contact == null ? null : contact.nickname());
            message.title(rendered.title()).content(rendered.content()).link(rendered.link());
            if (!rendered.complete()) {
                built.add(message.status(MessageStatus.SKIPPED).skipReason(SkipReason.MISSING_VARIABLE)
                        .failReason("missing " + String.join(",", rendered.missing())).build());
            } else if (task.getChannel().external()) {
                built.add(message.status(MessageStatus.PENDING).build());
            } else {
                // in-app: the platform inbox is the channel, written = delivered (design README C4); its own daily
                // cap, outside the global one (PRD 6.12)
                java.time.LocalDate bizDate = com.example.marketing.common.time.BusinessClock.bizDate(now);
                if (frequency.acquire(userId, task.getChannel(), bizDate, context.cap())
                        != com.example.marketing.reach.domain.port.FrequencyLimiter.Result.OK) {
                    built.add(message.status(MessageStatus.SKIPPED).skipReason(SkipReason.FREQ_CAPPED).build());
                } else {
                    built.add(message.status(MessageStatus.DELIVERED).sentAt(now).deliveredAt(now)
                            .freqCounted(true).freqBizDate(bizDate).build());
                }
            }
        }
        return built;
    }

    private void finish(long executionId, int shardNo, List<Long> userIds) {
        tx.executeWithoutResult(s -> {
            if (executions.completeShard(executionId, shardNo, now())) {
                outbox.recordsChanged(messages.idsOf(executionId, userIds));
            }
        });
    }

    private void notifyRecords(long executionId, List<Long> userIds) {
        tx.executeWithoutResult(s -> outbox.recordsChanged(messages.idsOf(executionId, userIds)));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    public enum Outcome {
        DONE,
        SUSPENDED,
        STOPPED,
        ALREADY_PROCESSED
    }
}
