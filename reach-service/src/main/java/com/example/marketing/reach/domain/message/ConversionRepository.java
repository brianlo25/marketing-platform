package com.example.marketing.reach.domain.message;

import com.example.marketing.reach.domain.task.ConversionGoal;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Conversions (docs/design/02-erd.md section 3.6): {@code uk_type_ref} makes a conversion event count once.
 */
public interface ConversionRepository {

    /**
     * @return {@code false} when the event was already attributed
     */
    boolean insert(long id, long messageId, long taskId, long userId, ConversionGoal type, long refId,
                   BigDecimal amount, Instant convertedAt, Instant now);

    /**
     * The latest message of the user clicked in {@code [since, until]} whose task goal is {@code goal}, and for
     * CAMPAIGN_PARTICIPATION whose goal campaign is {@code campaignId} (PRD 6.17, design README C2).
     */
    Optional<Attributable> findAttributable(long userId, ConversionGoal goal, Long campaignId, Instant since,
                                            Instant until);

    /** Converted messages and the converted amount of a task. */
    Totals totals(long taskId);

    /** Converted amount per message (read model). */
    Map<Long, BigDecimal> amounts(Collection<Long> messageIds);

    record Attributable(long messageId, long taskId) {
    }

    record Totals(long conversions, BigDecimal amount) {
    }
}
