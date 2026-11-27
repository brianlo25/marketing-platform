package com.example.marketing.common.outbox;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * MyBatis mapper for {@code outbox_message}; SQL in {@code resources/mapper/common/OutboxMapper.xml}.
 */
public interface OutboxMapper {

    int insert(OutboxMessage message);

    OutboxMessage findById(@Param("id") long id);

    List<OutboxMessage> findDue(@Param("now") Instant now, @Param("limit") int limit);

    /**
     * Claims a record by moving its {@code next_retry_at} forward (a lease). Compare-and-set on the value the
     * caller observed, so concurrent relays on other replicas cannot claim the same record.
     */
    int claim(@Param("id") long id, @Param("expectedNextRetryAt") Instant expectedNextRetryAt,
              @Param("leaseUntil") Instant leaseUntil);

    int markSent(@Param("id") long id, @Param("sentAt") Instant sentAt);

    int markFailedAttempt(@Param("id") long id, @Param("retryCount") int retryCount,
                          @Param("nextRetryAt") Instant nextRetryAt, @Param("status") OutboxStatus status);

    /**
     * {@code FAILED → NEW} with a fresh retry budget, due immediately (manual resend).
     */
    int resetFailed(@Param("id") long id, @Param("now") Instant now);

    long countByStatus(@Param("status") OutboxStatus status);

    int deleteSentBefore(@Param("before") Instant before, @Param("limit") int limit);
}
