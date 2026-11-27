package com.example.marketing.reach.domain.message;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Channel send retries (PRD 6.18 rules 2 and 3): retryable errors wait 1 s, 4 s, 16 s (at most 3 retries); an
 * open circuit or a busy rate limiter postpones the message without using a retry.
 */
public final class RetryPolicy {

    public static final List<Duration> BACKOFF = List.of(Duration.ofSeconds(1), Duration.ofSeconds(4),
            Duration.ofSeconds(16));
    public static final int MAX_RETRIES = BACKOFF.size();
    public static final Duration CIRCUIT_OPEN_DELAY = Duration.ofSeconds(30);
    public static final Duration RATE_LIMITED_DELAY = Duration.ofSeconds(1);

    private RetryPolicy() {
    }

    /**
     * Delay before retry number {@code retry} (1-based), or empty when the retries are used up.
     */
    public static Optional<Duration> backoff(int retry) {
        if (retry < 1 || retry > MAX_RETRIES) {
            return Optional.empty();
        }
        return Optional.of(BACKOFF.get(retry - 1));
    }
}
