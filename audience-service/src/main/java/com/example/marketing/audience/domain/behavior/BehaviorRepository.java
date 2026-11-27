package com.example.marketing.audience.domain.behavior;

import com.example.marketing.audience.domain.rule.BehaviorStats;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Set;

/**
 * Daily behaviour aggregation per user, event type and business day (PRD AUD-003; docs/design/02-erd.md 2.4).
 */
public interface BehaviorRepository {

    /**
     * Adds one event; not idempotent by itself, so callers record the event id in the same transaction.
     */
    void increment(long userId, BehaviorEventType type, LocalDate bizDate, BigDecimal amount, Instant now);

    /**
     * @return stats of the given users for {@code types} since {@code from} (inclusive); users without rows are
     *         absent
     */
    Map<Long, BehaviorStats> load(Collection<Long> userIds, Set<BehaviorEventType> types, LocalDate from);
}
