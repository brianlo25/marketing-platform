package com.example.marketing.reach.application;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.time.BusinessClock;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.port.AudienceGateway;
import com.example.marketing.reach.domain.port.ContactDirectory;
import com.example.marketing.reach.domain.port.ContactDirectory.Contact;
import com.example.marketing.reach.domain.port.EventState;
import com.example.marketing.reach.domain.port.ReachMessaging;
import com.example.marketing.reach.domain.port.ReachOutbox;
import com.example.marketing.reach.domain.task.ReachTask;
import com.example.marketing.reach.domain.task.TaskRepository;
import com.example.marketing.reach.domain.task.TaskStatus;
import com.example.marketing.reach.domain.task.TriggerType;
import com.example.marketing.reach.domain.template.MessageTemplate;
import com.example.marketing.reach.domain.template.MessageVariables;
import com.example.marketing.reach.domain.template.TemplateRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Event-triggered reach (PRD RCH-015, RCH-016, 6.14 rule 2, 6.16; docs/design/01-architecture.md section 3.7).
 * One message per event and user ({@code dedup_key}); the processing order is audience filter → cooldown →
 * contact and variables → the send pipeline of {@link SendService} (quiet hours, frequency, channel).
 */
@Service
public class EventTriggerService {

    static final Duration ACTIVE_TASKS_TTL = Duration.ofSeconds(10);
    static final Duration CART_PENDING_EXTRA = Duration.ofMinutes(10);
    static final DateTimeFormatter EXPIRE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(BusinessClock.ZONE);
    private static final Logger log = LoggerFactory.getLogger(EventTriggerService.class);

    private final TaskRepository tasks;
    private final TemplateRepository templates;
    private final MessageRepository messages;
    private final AudienceGateway audience;
    private final ContactDirectory contacts;
    private final EventState state;
    private final ReachMessaging messaging;
    private final SendService sendService;
    private final ReachOutbox outbox;
    private final IdGenerator idGenerator;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Map<TriggerType, Cached> active = new ConcurrentHashMap<>();

    public EventTriggerService(TaskRepository tasks, TemplateRepository templates, MessageRepository messages,
                               AudienceGateway audience, ContactDirectory contacts, EventState state,
                               ReachMessaging messaging, SendService sendService, ReachOutbox outbox,
                               IdGenerator idGenerator, TransactionTemplate tx, Clock clock) {
        this.tasks = tasks;
        this.templates = templates;
        this.messages = messages;
        this.audience = audience;
        this.contacts = contacts;
        this.state = state;
        this.messaging = messaging;
        this.sendService = sendService;
        this.outbox = outbox;
        this.idGenerator = idGenerator;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * CART_ADD at {@code at}: schedule a check after the task delay unless one is already waiting (PRD 6.16).
     */
    public void cartAdded(long userId, String skuId, Instant at) {
        for (ReachTask task : active(TriggerType.CART_ABANDONED)) {
            if (!task.acceptsEventAt(at)) {
                continue;
            }
            Duration delay = Duration.ofMinutes(task.getDelayMinutes());
            if (!state.markCartPending(task.getId(), userId, at, delay.plus(CART_PENDING_EXTRA))) {
                continue;
            }
            try {
                messaging.cartCheck(task.getId(), userId, at, skuId, at.plus(delay));
            } catch (RuntimeException e) {
                // no DB row backs the timer: clear the marker so the redelivered CART_ADD schedules it again
                state.clearCartPending(task.getId(), userId);
                throw e;
            }
        }
    }

    /** ORDER_PAID: remembered for cart checks (25 hours). */
    public void orderPaid(long userId, Instant paidAt) {
        state.recordPaid(userId, paidAt);
    }

    /**
     * The cart check is due: no message when the user paid after adding to the cart.
     */
    public Optional<ReachMessage> cartCheck(long taskId, long userId, Instant cartAddAt, String skuId) {
        state.clearCartPending(taskId, userId);
        ReachTask task = tasks.findById(taskId).orElse(null);
        if (task == null || task.getStatus() != TaskStatus.ACTIVE) {
            return Optional.empty();
        }
        Optional<Instant> paid = state.lastPaid(userId);
        if (paid.isPresent() && paid.get().isAfter(cartAddAt)) {
            return Optional.empty();
        }
        String dedupKey = "E:" + taskId + ":" + userId + ":" + cartAddAt.toEpochMilli() / 60_000;
        return fire(task, userId, dedupKey, skuId == null ? Map.of() : Map.of("skuId", skuId), now(), null);
    }

    /** USER_REGISTERED: welcome message (P1). */
    public void registered(long userId, Instant at) {
        for (ReachTask task : active(TriggerType.USER_REGISTERED)) {
            if (task.acceptsEventAt(at)) {
                fire(task, userId, "E:" + task.getId() + ":" + userId, Map.of(), now(), null);
            }
        }
    }

    /**
     * {@code MKT_COUPON_EXPIRING}: one reminder per coupon; a deferral past the coupon end skips it (PRD 6.16).
     */
    public void couponExpiring(long userCouponId, long userId, long campaignId, String couponName, Instant expireAt) {
        Instant now = now();
        for (ReachTask task : active(TriggerType.COUPON_EXPIRING)) {
            if (!task.acceptsEventAt(now)) {
                continue;
            }
            if (task.getTriggerCampaignId() != null && task.getTriggerCampaignId() != campaignId) {
                continue;
            }
            Map<String, String> variables = Map.of("couponName", couponName == null ? "" : couponName,
                    "expireAt", EXPIRE_FORMAT.format(expireAt));
            fire(task, userId, "E:" + task.getId() + ":" + userCouponId, variables, now, expireAt);
        }
    }

    private Optional<ReachMessage> fire(ReachTask task, long userId, String dedupKey, Map<String, String> event,
                                        Instant planAt, Instant hardExpiry) {
        Optional<ReachMessage> existing = messages.findByDedupKey(dedupKey);
        Contact contact;
        ReachMessage message;
        if (existing.isPresent()) {
            // redelivered event: finish what the first delivery started
            if (existing.get().getStatus() != MessageStatus.PENDING) {
                return existing;
            }
            message = existing.get();
            contact = contacts.contacts(List.of(userId)).get(userId);
        } else {
            if (task.getAudienceId() != null && !audience.match(task.getAudienceId(), task.getAudienceVersion(),
                    task.getAudienceSnapshotId(), List.of(userId)).contains(userId)) {
                return Optional.of(insert(skipped(task, userId, dedupKey, planAt, hardExpiry,
                        SkipReason.AUDIENCE_MISMATCH)));
            }
            if (!state.startCooldown(task.getId(), userId, task.cooldown(), dedupKey)) {
                return Optional.of(insert(skipped(task, userId, dedupKey, planAt, hardExpiry, SkipReason.DUPLICATE)));
            }
            try {
                MessageTemplate template = templates.findById(task.getTemplateId())
                        .orElseThrow(() -> new IllegalStateException("Template " + task.getTemplateId() + " is gone"));
                contact = contacts.contacts(List.of(userId)).get(userId);
                message = insert(build(task, template, userId, dedupKey, event, planAt, hardExpiry, contact));
            } catch (RuntimeException e) {
                // nothing was created (a concurrent copy of the event may have): let the redelivery pass again
                if (messages.findByDedupKey(dedupKey).isEmpty()) {
                    state.clearCooldown(task.getId(), userId);
                }
                throw e;
            }
            if (message.getStatus() != MessageStatus.PENDING) {
                return Optional.of(message);
            }
        }
        sendService.send(message, contact, task.getQuietPolicy(), true);
        return messages.findById(message.getId());
    }

    private ReachMessage build(ReachTask task, MessageTemplate template, long userId, String dedupKey,
                               Map<String, String> event, Instant planAt, Instant hardExpiry, Contact contact) {
        ReachMessage.ReachMessageBuilder message = base(task, userId, dedupKey, planAt, hardExpiry);
        long id = idGenerator.nextId();
        message.id(id);
        if (task.getChannel().external() && (contact == null || contact.recipient(task.getChannel()) == null)) {
            return message.status(MessageStatus.SKIPPED).skipReason(SkipReason.NO_CONTACT).build();
        }
        MessageVariables.Rendered rendered = MessageVariables.render(template, id, task.getParams(), event,
                contact == null ? null : contact.nickname());
        message.title(rendered.title()).content(rendered.content()).link(rendered.link());
        if (!rendered.complete()) {
            return message.status(MessageStatus.SKIPPED).skipReason(SkipReason.MISSING_VARIABLE)
                    .failReason("missing " + String.join(",", rendered.missing())).build();
        }
        return message.status(MessageStatus.PENDING).build();
    }

    private ReachMessage skipped(ReachTask task, long userId, String dedupKey, Instant planAt, Instant hardExpiry,
                                 SkipReason reason) {
        return base(task, userId, dedupKey, planAt, hardExpiry).id(idGenerator.nextId()).status(MessageStatus.SKIPPED)
                .skipReason(reason).build();
    }

    private ReachMessage.ReachMessageBuilder base(ReachTask task, long userId, String dedupKey, Instant planAt,
                                                  Instant hardExpiry) {
        Instant expireAt = task.expireAt(planAt);
        if (hardExpiry != null && hardExpiry.isBefore(expireAt)) {
            expireAt = hardExpiry;
        }
        Instant now = now();
        return ReachMessage.builder().taskId(task.getId()).dedupKey(dedupKey).userId(userId)
                .channel(task.getChannel()).planSendAt(planAt).expireAt(expireAt).createdAt(now).updatedAt(now);
    }

    /** Inserts the message with its read-model notice; a duplicate returns the stored one. */
    private ReachMessage insert(ReachMessage message) {
        tx.executeWithoutResult(s -> {
            if (messages.insertIgnore(List.of(message)) == 1) {
                outbox.recordsChanged(List.of(message.getId()));
            }
        });
        return messages.findByDedupKey(message.getDedupKey()).orElse(message);
    }

    private List<ReachTask> active(TriggerType type) {
        Instant now = clock.instant();
        Cached cached = active.get(type);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.tasks();
        }
        List<ReachTask> loaded = tasks.findActiveEvents(type);
        active.put(type, new Cached(loaded, now.plus(ACTIVE_TASKS_TTL)));
        return loaded;
    }

    /** Drops the local cache of active tasks (task status changes in this replica). */
    public void evictActiveTasks() {
        active.clear();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private record Cached(List<ReachTask> tasks, Instant expiresAt) {
    }
}
