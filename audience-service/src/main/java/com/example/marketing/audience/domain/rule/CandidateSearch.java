package com.example.marketing.audience.domain.rule;

import java.time.Instant;
import java.util.List;

/**
 * Candidate users of a rule from the read model (ADR-0009): always a superset of the users who match, and exactly
 * them when {@link Count#exact()} is true. Membership is still decided by {@link RuleEvaluator} on MySQL data.
 * Every method throws {@link CandidateSearchUnavailableException} when the read model cannot answer; callers then
 * fall back to MySQL.
 */
public interface CandidateSearch {

    /**
     * Opens a scan over the candidates in ascending user id order.
     */
    Scan open(RuleNode rule, Instant now);

    Count count(RuleNode rule, Instant now);

    /**
     * A random sample of at most {@code size} candidates.
     */
    List<Long> sample(RuleNode rule, Instant now, int size);

    interface Scan extends AutoCloseable {

        /**
         * @return the next candidates (at most {@code size}); empty at the end
         */
        List<Long> next(int size);

        @Override
        void close();
    }

    /**
     * @param exact the query is an exact translation of the rule
     */
    record Count(long candidates, boolean exact) {
    }

    class CandidateSearchUnavailableException extends RuntimeException {

        public CandidateSearchUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
