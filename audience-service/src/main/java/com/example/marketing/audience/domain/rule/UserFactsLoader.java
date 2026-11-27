package com.example.marketing.audience.domain.rule;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Loads {@link UserFacts} with fixed queries (ADR-0007): profiles, then only the custom values and behaviour rows
 * the rule needs.
 */
public interface UserFactsLoader {

    /**
     * Facts of the next page of known users in ascending user id order.
     *
     * @param sampleModulo when not {@code null}, only users with {@code user_id % sampleModulo == 0}
     */
    List<UserFacts> page(long afterUserId, int limit, FactNeeds needs, Integer sampleModulo, LocalDate today);

    /**
     * Facts of the given users; unknown users are returned as {@link UserFacts#unknown(long)}.
     */
    Map<Long, UserFacts> load(Collection<Long> userIds, FactNeeds needs, LocalDate today);

    /**
     * @return number of known users
     */
    int countUsers();
}
