package com.example.marketing.audience.domain.rule;

import com.example.marketing.audience.domain.profile.UserProfile;
import java.util.Map;

/**
 * Everything a rule is evaluated on for one user (ADR-0007).
 *
 * @param profile      {@code null} when the user is unknown
 * @param customValues typed custom tag values by tag code (only the tags the rule needs)
 */
public record UserFacts(long userId, UserProfile profile, Map<String, Object> customValues, BehaviorStats behavior) {

    public UserFacts {
        customValues = customValues == null ? Map.of() : Map.copyOf(customValues);
        behavior = behavior == null ? BehaviorStats.EMPTY : behavior;
    }

    public static UserFacts unknown(long userId) {
        return new UserFacts(userId, null, Map.of(), BehaviorStats.EMPTY);
    }
}
