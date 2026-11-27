package com.example.marketing.audience.domain.tag;

import java.util.Locale;
import java.util.Optional;

/**
 * Behaviour event types aggregated per user and business day (PRD 6.9.3, AUD-003). Each has a built-in
 * {@code BEHAVIOR} tag whose code is the lower-case name.
 */
public enum BehaviorEventType {
    PAGE_VIEW,
    CART_ADD,
    ORDER_PAID,
    LOGIN,
    CAMPAIGN_PARTICIPATED;

    public String tagCode() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Only paid orders carry an amount that {@code SUM} can add up. */
    public boolean hasAmount() {
        return this == ORDER_PAID;
    }

    public static Optional<BehaviorEventType> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (BehaviorEventType type : values()) {
            if (type.name().equals(value)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
