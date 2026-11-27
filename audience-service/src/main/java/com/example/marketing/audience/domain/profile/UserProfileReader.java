package com.example.marketing.audience.domain.profile;

import java.util.Optional;

/**
 * Fast read of the profile fields eligibility needs (member level, registration time, paid orders); may serve
 * data up to a minute old (PRD 6.9.6 rule 2).
 */
public interface UserProfileReader {

    /**
     * @return a profile with at least memberLevel, registerAt and totalOrderCount
     */
    Optional<UserProfile> basic(long userId);

    void evict(long userId);
}
