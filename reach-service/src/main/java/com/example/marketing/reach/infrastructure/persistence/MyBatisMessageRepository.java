package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.common.api.CursorPage;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.message.StatusCount;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link MessageRepository}; inserts are batched by {@link #BATCH}.
 */
@Repository
public class MyBatisMessageRepository implements MessageRepository {

    static final int BATCH = 500;
    static final int DEADLOCK_ATTEMPTS = 3;
    private static final int REASON_MAX = 255;

    private final MessageMapper mapper;
    private final ReachPersistenceConverter converter;

    public MyBatisMessageRepository(MessageMapper mapper, ReachPersistenceConverter converter) {
        this.mapper = mapper;
        this.converter = converter;
    }

    /**
     * Rows are inserted in dedup-key order, so concurrent deliveries of the same shard lock the unique index in
     * the same order; a deadlock victim (still possible with gap locks) retries its batch.
     */
    @Override
    public int insertIgnore(List<ReachMessage> messages) {
        List<MessagePO> sorted = messages.stream().map(converter::toPO)
                .sorted(java.util.Comparator.comparing(MessagePO::getDedupKey)).toList();
        int inserted = 0;
        for (int from = 0; from < sorted.size(); from += BATCH) {
            List<MessagePO> batch = sorted.subList(from, Math.min(sorted.size(), from + BATCH));
            for (int attempt = 1; ; attempt++) {
                try {
                    inserted += mapper.insertIgnore(batch);
                    break;
                } catch (org.springframework.dao.PessimisticLockingFailureException e) {
                    if (attempt >= DEADLOCK_ATTEMPTS) {
                        throw e;
                    }
                }
            }
        }
        return inserted;
    }

    @Override
    public Optional<ReachMessage> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public List<ReachMessage> findByIds(Collection<Long> ids) {
        return ids.isEmpty() ? List.of() : mapper.findByIds(ids).stream().map(converter::toDomain).toList();
    }

    @Override
    public List<ReachMessage> page(long afterId, int limit) {
        return mapper.page(afterId, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public List<ReachMessage> findPending(long executionId, Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        return mapper.findPending(executionId, userIds).stream().map(converter::toDomain).toList();
    }

    @Override
    public boolean claim(long id, Instant now, Instant leaseUntil) {
        return mapper.claim(id, now, leaseUntil) == 1;
    }

    @Override
    public boolean markSent(long id, String providerMsgId, Instant at) {
        return mapper.markSent(id, providerMsgId, at) == 1;
    }

    @Override
    public boolean markFailed(long id, String reason, Instant at) {
        return mapper.markFailed(id, truncate(reason), at) == 1;
    }

    @Override
    public boolean skip(long id, SkipReason reason, Instant at) {
        return mapper.skip(id, reason, at) == 1;
    }

    @Override
    public boolean scheduleRetry(long id, int expectedRetryCount, int retryCount, Instant nextRetryAt, Instant at) {
        return mapper.scheduleRetry(id, expectedRetryCount, retryCount, nextRetryAt, at) == 1;
    }

    @Override
    public boolean applyReceipt(long id, MessageStatus target, Instant occurredAt, String failReason) {
        return mapper.applyReceipt(id, target, target.rank(), occurredAt, truncate(failReason)) == 1;
    }

    @Override
    public boolean markRead(long id, long userId, Instant at) {
        return mapper.markRead(id, userId, at) == 1;
    }

    @Override
    public List<Long> openIds(long taskId, int limit) {
        return mapper.openIds(taskId, limit);
    }

    @Override
    public int cancel(Collection<Long> ids, Instant at) {
        return ids.isEmpty() ? 0 : mapper.cancel(ids, at);
    }

    @Override
    public List<Long> idsOf(long executionId, Collection<Long> userIds) {
        return userIds.isEmpty() ? List.of() : mapper.idsOf(executionId, userIds);
    }

    @Override
    public List<ReachMessage> findOverdueRetries(Instant before, int limit) {
        return mapper.findOverdueRetries(before, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public List<StatusCount> countByTask(long taskId) {
        return mapper.countByTask(taskId).stream().map(converter::toDomain).toList();
    }

    @Override
    public CursorPage<ReachMessage> searchByTask(long taskId, MessageStatus status, SkipReason skipReason,
                                                 Long userId, Long cursor, int size) {
        List<ReachMessage> items = mapper.searchByTask(taskId, status, skipReason, userId, cursor, size).stream()
                .map(converter::toDomain).toList();
        return new CursorPage<>(items, items.size() < size ? null : items.get(items.size() - 1).getId().toString());
    }

    @Override
    public CursorPage<ReachMessage> inbox(long userId, Long cursor, int size) {
        List<ReachMessage> items = mapper.inbox(userId, cursor, size).stream().map(converter::toDomain).toList();
        return new CursorPage<>(items, items.size() < size ? null : items.get(items.size() - 1).getId().toString());
    }

    @Override
    public Optional<Long> findOwner(long id) {
        return Optional.ofNullable(mapper.findOwner(id));
    }

    private static String truncate(String reason) {
        return reason == null || reason.length() <= REASON_MAX ? reason : reason.substring(0, REASON_MAX);
    }
}
