package com.example.marketing.reach.domain.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Short-lived event-trigger state in Redis (docs/design/05-redis-keys.md section 3).
 */
public interface EventState {

    /**
     * Registers a pending cart check unless one is already waiting (PRD 6.16.3).
     *
     * @return {@code false} when the user already has a pending check for the task
     */
    boolean markCartPending(long taskId, long userId, Instant cartAddAt, Duration ttl);

    void clearCartPending(long taskId, long userId);

    /** Keeps the latest paid time of the user for 25 hours. */
    void recordPaid(long userId, Instant paidAt);

    Optional<Instant> lastPaid(long userId);

    /**
     * Starts the cooldown of the task for the user (PRD 6.14 rule 2), owned by the event that started it.
     *
     * @param owner the dedup key of the event; a copy of the same event (redelivered or concurrent) is not blocked
     * @return {@code false} when the user is in a cooldown started by another event
     */
    boolean startCooldown(long taskId, long userId, Duration cooldown, String owner);

    void clearCooldown(long taskId, long userId);
}
