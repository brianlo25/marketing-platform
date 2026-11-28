package com.example.marketing.reach.domain.port;

import com.example.marketing.reach.domain.setting.FrequencyCap;
import com.example.marketing.reach.domain.template.Channel;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Daily frequency caps per user (PRD 6.12): an atomic check-and-count per message.
 *
 * <p>A <em>marker</em> (the message's dedup key) makes counting idempotent: a message that was counted already is
 * {@link Result#OK} again without a second count, and gives its count back at most once. Shard redeliveries and
 * retried sends whose first reply was lost therefore never count a message twice.
 */
public interface FrequencyLimiter {

    /**
     * @param marker the message's dedup key, or {@code null} to count without idempotency
     */
    Result acquire(long userId, Channel channel, LocalDate bizDate, FrequencyCap cap, String marker);

    default Result acquire(long userId, Channel channel, LocalDate bizDate, FrequencyCap cap) {
        return acquire(userId, channel, bizDate, cap, null);
    }

    /**
     * {@link #acquire} for many messages at once (a shard): each is still checked and counted atomically.
     *
     * @param markers marker per user (the message's dedup key), in the order to check them
     * @return the result per user
     */
    default Map<Long, Result> acquireAll(Map<Long, String> markers, Channel channel, LocalDate bizDate,
                                         FrequencyCap cap) {
        Map<Long, Result> results = new HashMap<>();
        markers.forEach((userId, marker) -> results.put(userId, acquire(userId, channel, bizDate, cap, marker)));
        return results;
    }

    /** {@link #acquireAll(Map, Channel, LocalDate, FrequencyCap)} without markers. */
    default Map<Long, Result> acquireAll(List<Long> userIds, Channel channel, LocalDate bizDate, FrequencyCap cap) {
        Map<Long, String> markers = new LinkedHashMap<>();
        userIds.forEach(userId -> markers.put(userId, null));
        return acquireAll(markers, channel, bizDate, cap);
    }

    /**
     * Gives a count back after a final failure (never below zero; with a marker, only once and only if counted).
     */
    void release(long userId, Channel channel, LocalDate bizDate, String marker);

    default void release(long userId, Channel channel, LocalDate bizDate) {
        release(userId, channel, bizDate, null);
    }

    /** Counts of the day: {@code TOTAL} and per channel. */
    Map<String, Integer> counts(long userId, LocalDate bizDate);

    enum Result {
        OK,
        CHANNEL_CAPPED,
        GLOBAL_CAPPED
    }
}
