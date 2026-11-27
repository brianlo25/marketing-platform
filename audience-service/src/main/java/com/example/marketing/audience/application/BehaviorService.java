package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.behavior.BehaviorRepository;
import com.example.marketing.audience.domain.port.ProfileChangeNotifier;
import com.example.marketing.audience.domain.profile.UserProfileReader;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.time.BusinessClock;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Behaviour aggregation (PRD AUD-003): one event adds 1 (and its amount) to the user's row of that event type and
 * business day (Asia/Taipei). Counting is not idempotent by itself, so the event id is recorded in
 * {@code mq_consume_record} in the same transaction (docs/design/02-erd.md section 2.4); a redelivered event
 * changes nothing. Paid orders also update the profile's order count used by the new-customer rule.
 */
@Service
public class BehaviorService {

    private final BehaviorRepository behavior;
    private final UserProfileRepository profiles;
    private final UserProfileReader profileCache;
    private final MqConsumerSupport consumerSupport;
    private final ProfileChangeNotifier changes;
    private final TransactionTemplate tx;
    private final Clock clock;

    public BehaviorService(BehaviorRepository behavior, UserProfileRepository profiles,
                           UserProfileReader profileCache, MqConsumerSupport consumerSupport,
                           ProfileChangeNotifier changes, TransactionTemplate tx, Clock clock) {
        this.behavior = behavior;
        this.profiles = profiles;
        this.profileCache = profileCache;
        this.consumerSupport = consumerSupport;
        this.changes = changes;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * @param eventKey   unique key of the event (eventId) for {@code consumerGroup}
     * @param occurredAt when the behaviour happened; decides the business day
     * @param amount     paid amount for {@code ORDER_PAID}, otherwise {@code null}
     * @return {@code false} when the event had already been counted
     * @throws UnknownUserException for a paid order of a user the profile copy does not know yet (retried, as
     *                              the registration may still be on its way)
     */
    public boolean record(String consumerGroup, String eventKey, long userId, BehaviorEventType type,
                          Instant occurredAt, BigDecimal amount) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Boolean recorded = tx.execute(status -> {
            if (!consumerSupport.markProcessed(consumerGroup, eventKey)) {
                return false;
            }
            behavior.increment(userId, type, BusinessClock.bizDate(occurredAt), amount, now);
            if (type == BehaviorEventType.ORDER_PAID
                    && !profiles.recordPaidOrder(userId, occurredAt.truncatedTo(ChronoUnit.MILLIS), now)) {
                throw new UnknownUserException(userId);
            }
            changes.changed(List.of(userId));
            return true;
        });
        if (Boolean.TRUE.equals(recorded) && type == BehaviorEventType.ORDER_PAID) {
            profileCache.evict(userId);
        }
        return Boolean.TRUE.equals(recorded);
    }

    /**
     * Retryable: the user's registration has not been copied yet.
     */
    public static class UnknownUserException extends RuntimeException {
        public UnknownUserException(long userId) {
            super("User " + userId + " is not in the profile copy yet");
        }
    }
}
