package com.example.marketing.audience.domain.rule;

import com.example.marketing.audience.domain.tag.BehaviorEventType;
import java.util.Set;

/**
 * Data a rule needs besides the profile, so loaders read only that (ADR-0007): custom tag values, and behaviour
 * rows of the used event types within the largest window.
 *
 * @param maxWindowDays 0 when the rule has no behaviour condition
 */
public record FactNeeds(Set<String> customTags, Set<BehaviorEventType> eventTypes, int maxWindowDays) {

    public static final FactNeeds PROFILE_ONLY = new FactNeeds(Set.of(), Set.of(), 0);

    public FactNeeds {
        customTags = Set.copyOf(customTags);
        eventTypes = Set.copyOf(eventTypes);
    }

    public boolean needsBehavior() {
        return !eventTypes.isEmpty() && maxWindowDays > 0;
    }
}
