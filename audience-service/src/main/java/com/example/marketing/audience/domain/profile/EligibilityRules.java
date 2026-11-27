package com.example.marketing.audience.domain.profile;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Campaign participation thresholds evaluated on the profile copy (PRD 6.3), in the order of
 * docs/design/03-api.md section 2.4: user exists → member level → new customer. Audience membership is checked
 * after these (M3).
 */
public final class EligibilityRules {

    /** New customer: registered within 30 days and no paid order (PRD 6.3【假設】). */
    public static final Duration NEW_CUSTOMER_WINDOW = Duration.ofDays(30);

    private EligibilityRules() {
    }

    /**
     * @return the first failed rule, or empty when eligible
     */
    public static Optional<FailedRule> check(UserProfile profile, MemberLevel minLevel, boolean newCustomerOnly,
                                             Instant now) {
        if (profile == null) {
            return Optional.of(FailedRule.USER_NOT_FOUND);
        }
        if (minLevel != null && !profile.memberLevel().isAtLeast(minLevel)) {
            return Optional.of(FailedRule.MEMBER_LEVEL);
        }
        if (newCustomerOnly && !isNewCustomer(profile, now)) {
            return Optional.of(FailedRule.NEW_CUSTOMER);
        }
        return Optional.empty();
    }

    public static boolean isNewCustomer(UserProfile profile, Instant now) {
        return profile.totalOrderCount() == 0 && !profile.registerAt().isBefore(now.minus(NEW_CUSTOMER_WINDOW));
    }

    public enum FailedRule {
        USER_NOT_FOUND,
        MEMBER_LEVEL,
        NEW_CUSTOMER,
        AUDIENCE
    }
}
