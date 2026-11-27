package com.example.marketing.audience.domain.tag;

/**
 * Disabled tags stay valid in existing versions but cannot be used by new rule trees.
 */
public enum TagStatus {
    ACTIVE,
    DISABLED
}
