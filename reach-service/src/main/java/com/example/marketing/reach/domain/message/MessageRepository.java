package com.example.marketing.reach.domain.message;

import com.example.marketing.common.api.CursorPage;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Message persistence. State changes are conditional updates, so concurrent consumers, retries and receipts
 * cannot move a message backwards.
 */
public interface MessageRepository {

    /**
     * Inserts the messages, ignoring those whose {@code dedup_key} exists (PRD 6.14 rule 1).
     *
     * @return number of new rows
     */
    int insertIgnore(List<ReachMessage> messages);

    Optional<ReachMessage> findById(long id);

    List<ReachMessage> findByIds(Collection<Long> ids);

    /** Messages after {@code afterId} in id order (read-model rebuild). */
    List<ReachMessage> page(long afterId, int limit);

    /** PENDING messages of the execution for the given users. */
    List<ReachMessage> findPending(long executionId, Collection<Long> userIds);

    /**
     * Claims a PENDING message for one send attempt: only one caller gets it while the lease runs (redelivered
     * shards, concurrent retry timers). The lease also marks the attempt for the compensation job.
     */
    boolean claim(long id, Instant now, Instant leaseUntil);

    Optional<ReachMessage> findByDedupKey(String dedupKey);

    /** Records that the message was counted for {@code bizDate} (released on a final failure). */
    boolean markFreqCounted(long id, java.time.LocalDate bizDate, Instant at);

    /** PENDING → DEFERRED until {@code until} (quiet hours). */
    boolean defer(long id, Instant until, Instant at);

    /** DEFERRED → PENDING when the deferral is due. */
    boolean resumeDeferred(long id, Instant at);

    /** PENDING → DELIVERED (in-app). */
    boolean markDelivered(long id, Instant at);

    /** First conversion of the message. */
    boolean markConverted(long id, Instant at);

    /** DEFERRED messages overdue by more than the grace period (ADR-0003 compensation). */
    List<ReachMessage> findOverdueDeferred(Instant before, int limit);

    /**
     * Channel accepted the message: SENT unless a receipt already moved it further.
     */
    boolean markSent(long id, String providerMsgId, Instant at);

    /** PENDING or SENT → FAILED. */
    boolean markFailed(long id, String reason, Instant at);

    /** PENDING → SKIPPED. */
    boolean skip(long id, SkipReason reason, Instant at);

    /**
     * Keeps the message PENDING and records the next attempt; {@code expectedRetryCount} guards against two
     * consumers retrying the same message.
     */
    boolean scheduleRetry(long id, int expectedRetryCount, int retryCount, Instant nextRetryAt, Instant at);

    /**
     * Moves the message to {@code target} if its rank is lower, filling the earlier timestamps that are still
     * empty (PRD 6.11: an out-of-order receipt implies the earlier states).
     */
    boolean applyReceipt(long id, MessageStatus target, Instant occurredAt, String failReason);

    /** In-app read: sets {@code read_at} and moves the message to OPENED. */
    boolean markRead(long id, long userId, Instant at);

    /** Ids of PENDING / DEFERRED messages of the task, at most {@code limit}. */
    List<Long> openIds(long taskId, int limit);

    /**
     * PENDING / DEFERRED → SKIPPED(TASK_CANCELLED) for the given messages.
     *
     * @return rows changed
     */
    int cancel(Collection<Long> ids, Instant at);

    /** Users of the execution who already have a message (redelivered shard). */
    java.util.Set<Long> usersWithMessages(long executionId, Collection<Long> userIds);

    /** Ids of the messages of the execution for the given users (one shard). */
    List<Long> idsOf(long executionId, Collection<Long> userIds);

    /** PENDING messages whose retry is overdue by more than the grace period (ADR-0003 compensation). */
    List<ReachMessage> findOverdueRetries(Instant before, int limit);

    List<StatusCount> countByTask(long taskId);

    /** MySQL outcome summary of one task by channel or business day (fallback of the ES summary). */
    List<com.example.marketing.reach.domain.port.ReachRecordSummary.Row> summary(long taskId,
            com.example.marketing.reach.domain.template.Channel channel,
            com.example.marketing.reach.domain.port.ReachRecordSummary.GroupBy groupBy);

    CursorPage<ReachMessage> searchByTask(long taskId, MessageStatus status, SkipReason skipReason, Long userId,
                                          Long cursor, int size);

    /** Delivered in-app messages of the user, newest first. */
    CursorPage<ReachMessage> inbox(long userId, Long cursor, int size);

    Optional<Long> findOwner(long id);
}
