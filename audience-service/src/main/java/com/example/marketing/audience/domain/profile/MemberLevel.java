package com.example.marketing.audience.domain.profile;

/**
 * Member level, ordered from lowest to highest (PRD 6.3).
 */
public enum MemberLevel {
    NORMAL,
    SILVER,
    GOLD,
    PLATINUM;

    public boolean isAtLeast(MemberLevel required) {
        return ordinal() >= required.ordinal();
    }
}
