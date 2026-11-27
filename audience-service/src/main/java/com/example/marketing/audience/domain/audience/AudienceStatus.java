package com.example.marketing.audience.domain.audience;

/**
 * A disabled audience keeps serving existing references but cannot be selected by new ones (PRD 6.9.4 rule 4).
 */
public enum AudienceStatus {
    ACTIVE,
    DISABLED
}
