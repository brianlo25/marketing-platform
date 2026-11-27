package com.example.marketing.api.audience;

/**
 * Eligibility result.
 *
 * @param failedRule {@code null} when eligible; otherwise one of the {@code RULE_*} constants
 */
public record EligibilityCheckResponse(boolean eligible, String failedRule) {

    public static final String RULE_USER_NOT_FOUND = "USER_NOT_FOUND";
    public static final String RULE_MEMBER_LEVEL = "MEMBER_LEVEL";
    public static final String RULE_NEW_CUSTOMER = "NEW_CUSTOMER";
    public static final String RULE_AUDIENCE = "AUDIENCE";

    public static EligibilityCheckResponse ok() {
        return new EligibilityCheckResponse(true, null);
    }

    public static EligibilityCheckResponse failed(String rule) {
        return new EligibilityCheckResponse(false, rule);
    }
}
