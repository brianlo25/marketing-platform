package com.example.marketing.reach.domain.port;

import com.example.marketing.reach.domain.setting.FrequencyCap;
import com.example.marketing.reach.domain.template.Channel;
import java.time.LocalDate;
import java.util.Map;

/**
 * Per-user daily counts (PRD 6.12): check and count in one atomic step right before a send. A Redis failure
 * propagates, so the message is retried later instead of being sent over the cap (fail-closed, PRD 7.2).
 */
public interface FrequencyLimiter {

    Result acquire(long userId, Channel channel, LocalDate bizDate, FrequencyCap cap);

    /** Gives a count back after a final failure (never below zero). */
    void release(long userId, Channel channel, LocalDate bizDate);

    /** Counts of the day: {@code TOTAL} and per channel. */
    Map<String, Integer> counts(long userId, LocalDate bizDate);

    enum Result {
        OK,
        CHANNEL_CAPPED,
        GLOBAL_CAPPED
    }
}
